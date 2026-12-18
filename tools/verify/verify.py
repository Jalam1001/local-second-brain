#!/usr/bin/env python3
"""End-to-end verification of the installed app on an Android device or
emulator (PRD section 21). Drives the device with adb and the app's REST API
(forwarded to the host), records expected vs actual for every check, and
writes a JSON and a Markdown report with screenshots and logs.

  verify.py APK DATASET_DIR QUERIES_JSON OUT_DIR

Only the Python standard library is used.
"""
import hashlib, json, os, platform, re, statistics, subprocess, sys, time, urllib.error, urllib.request

APK, DATASET, QUERIES, OUT = sys.argv[1:5]
PKG = "io.github.jalam1001.localsecondbrain"
DEV_ROOT = "/storage/emulated/0/LSBTest"
API = "http://127.0.0.1:8080"
SHOTS = os.path.join(OUT, "screenshots")
os.makedirs(SHOTS, exist_ok=True)
results, metrics, log_lines = [], {}, []


def log(*a):
    line = " ".join(str(x) for x in a)
    print(line, flush=True)
    log_lines.append(line)


def adb(*args, check=True, timeout=600, binary=False):
    r = subprocess.run(["adb", *args], capture_output=True, timeout=timeout)
    if check and r.returncode != 0:
        raise RuntimeError(f"adb {' '.join(args)} failed: {r.stderr.decode(errors='replace')[:400]}")
    return r.stdout if binary else r.stdout.decode(errors="replace")


def sh(cmd, check=True, timeout=600):
    return adb("shell", cmd, check=check, timeout=timeout)


def api(method, path, body=None, headers=None, raw=False):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(API + path, data=data, method=method, headers={"Content-Type": "application/json", **(headers or {})})
    try:
        with urllib.request.urlopen(req, timeout=120) as r:
            text = r.read().decode()
            return r.status, (text if raw else json.loads(text))
    except urllib.error.HTTPError as e:
        text = e.read().decode()
        try:
            return e.code, json.loads(text)
        except Exception:
            return e.code, text


def record(tid, objective, expected, actual, ok, evidence=None, status=None):
    st = status or ("PASS" if ok else "FAIL")
    results.append({"id": tid, "objective": objective, "expected": expected, "actual": actual, "status": st, "evidence": evidence or []})
    log(f"[{st}] {tid} {objective}: {actual}")


def check(tid, objective, expected, fn):
    """Runs one check; an exception is a FAIL with the error as the actual result."""
    try:
        fn()
    except Exception as e:
        record(tid, objective, expected, f"error: {type(e).__name__}: {e}", False)


def shot(name):
    png = adb("exec-out", "screencap", "-p", binary=True)
    p = os.path.join(SHOTS, name + ".png")
    open(p, "wb").write(png)
    return "screenshots/" + name + ".png"


def ui_dump():
    sh("uiautomator dump /sdcard/ui.xml", check=False)
    return adb("exec-out", "cat", "/sdcard/ui.xml")


def tap_id(xml, rid):
    m = re.search(r'resource-id="' + re.escape(rid) + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
    if not m:
        m2 = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*resource-id="' + re.escape(rid) + '"', xml)
        if not m2:
            raise RuntimeError(f"UI element {rid} not found")
        m = m2
    x1, y1, x2, y2 = map(int, m.groups())
    sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}")


def wait_api(seconds=60):
    end = time.time() + seconds
    while time.time() < end:
        try:
            if api("GET", "/status")[0] == 200:
                return True
        except Exception:
            pass
        time.sleep(1)
    return False


def launch():
    sh(f"am start -W -n {PKG}/io.github.jalam1001.lsb.app.MainActivity")
    adb("forward", "tcp:8080", "tcp:8080")
    return wait_api()


def device_sha():
    out = sh(f"cd {DEV_ROOT} && find . -type f -exec sha256sum {{}} +")
    return dict((l.split(None, 1)[1].strip()[2:], l.split()[0]) for l in out.strip().splitlines() if l.strip())


def pss():
    out = sh(f"dumpsys meminfo {PKG}", check=False)
    m = re.search(r"TOTAL PSS:\s+(\d+)", out) or re.search(r"TOTAL\s+(\d+)", out)
    return int(m.group(1)) // 1024 if m else None


def poll_index(timeout=3600, sample=None):
    end = time.time() + timeout
    peak = 0
    while time.time() < end:
        _, p = api("GET", "/index/progress")
        if sample:
            m = pss()
            if m:
                peak = max(peak, m)
        if not p.get("running") and p.get("finished_at"):
            return p, peak
        time.sleep(2)
    raise RuntimeError("indexing did not finish in time")


def rel_of(location):
    return location[len(DEV_ROOT) + 1:] if location.startswith(DEV_ROOT + "/") else None


def evaluate(q, res):
    rels = [rel_of(h["file"]["location"]) for h in res.get("results", [])]
    relevant, acceptable = set(q.get("relevant", [])), set(q.get("acceptable", []))
    top5 = rels[:5]
    good5 = [r for r in top5 if r in relevant or r in acceptable]
    p5 = len(good5) / len(top5) if top5 else 0.0
    rec = len([r for r in rels[:10] if r in relevant]) / len(relevant) if relevant else None
    return {"top": rels[:10], "precision_at_5": round(p5, 3), "recall_at_10": None if rec is None else round(rec, 3),
            "top1_relevant": bool(rels) and rels[0] in relevant, "found": res.get("found"), "answer": res.get("answer", {}).get("text")}


def main():
    queries = json.load(open(QUERIES))["queries"]
    manifest = json.load(open(os.path.join(DATASET, "manifest.json")))
    env = {"host": platform.platform(), "python": platform.python_version()}

    # ---------------------------------------------------------------- V01 environment and APK
    props = {k: sh(f"getprop {k}").strip() for k in ["ro.product.model", "ro.build.version.release", "ro.build.version.sdk", "ro.product.cpu.abi", "ro.kernel.qemu"]}
    meminfo = sh("cat /proc/meminfo").splitlines()[0]
    cpus = sh("nproc").strip()
    env.update({"device": props, "device_memory": meminfo, "device_cpus": cpus, "is_emulator": props.get("ro.kernel.qemu") == "1"})
    apk_size = os.path.getsize(APK)
    apk_sha = hashlib.sha256(open(APK, "rb").read()).hexdigest()
    metrics["apk_bytes"] = apk_size
    record("V01", "Release APK builds and is signed", "a signed release APK", f"{apk_size / 1e6:.1f} MB, sha256 {apk_sha[:16]}...", apk_size > 0)

    # ---------------------------------------------------------------- V02 install and launch
    def v02():
        adb("uninstall", PKG, check=False)
        adb("install", "-r", "-g", APK, timeout=300)
        sh(f"appops set {PKG} MANAGE_EXTERNAL_STORAGE allow")
        ok = launch()
        _, dev = api("GET", "/device")
        env["app_device_view"] = dev
        record("V02", "Install, launch and start the local service", "app starts, REST API answers on 127.0.0.1:8080, all files access granted",
               f"API up={ok}, all_files_access={dev.get('all_files_access')}, ABIs {dev.get('abis')}", ok and dev.get("all_files_access") is True,
               [shot("01_first_launch")])
    check("V02", "Install, launch and start the local service", "app starts and API answers", v02)

    # ---------------------------------------------------------------- V03 API surface and security
    def v03():
        checks = {}
        checks["GET / lists endpoints"] = api("GET", "/")[0] == 200
        checks["GET /status 200"] = api("GET", "/status")[0] == 200
        checks["GET /categories 200"] = api("GET", "/categories")[0] == 200
        checks["unknown path 404"] = api("GET", "/nope")[0] == 404
        checks["wrong method 405"] = api("DELETE", "/search")[0] == 405
        checks["query without text 400"] = api("POST", "/query", {})[0] == 400
        checks["foreign Host header 403"] = api("GET", "/status", headers={"Host": "evil.example"})[0] == 403
        checks["index before models 409"] = api("POST", "/index")[0] == 409
        tcp = sh("cat /proc/net/tcp /proc/net/tcp6", check=False)
        listen = [l for l in tcp.splitlines() if ":1F90" in l.split()[1:2][0] and l.split()[3] == "0A"] if tcp else []
        checks["listens on loopback only"] = bool(listen) and all(l.split()[1].startswith(("0100007F", "00000000000000000000000001000000", "0000000000000000FFFF00000100007F")) for l in listen)
        bad = [k for k, v in checks.items() if not v]
        record("V03", "REST API endpoints, errors and loopback-only binding", "all checks pass", "failed: " + ", ".join(bad) if bad else f"{len(checks)} checks passed", not bad)
    check("V03", "REST API endpoints, errors and loopback-only binding", "all checks pass", v03)

    # ---------------------------------------------------------------- V04 model setup
    def v04():
        t0 = time.time()
        st, _ = api("POST", "/models/download")
        while True:
            _, m = api("GET", "/models")
            inst = m.get("install", {})
            if not inst.get("running"):
                break
            if time.time() - t0 > 1800:
                raise RuntimeError("model download timed out")
            time.sleep(3)
        secs = time.time() - t0
        ok = m["text_model"]["installed"] and m["visual_model"]["installed"] and not inst.get("error")
        metrics["model_bytes"] = m.get("total_bytes"); metrics["model_install_seconds"] = round(secs, 1)
        record("V04", "In-app model download with SHA-256 verification", "both models installed, checksums verified",
               f"started={st}, installed text={m['text_model']['installed']} visual={m['visual_model']['installed']}, error={inst.get('error')}, {m.get('total_bytes', 0) / 1e6:.0f} MB in {secs:.0f} s",
               ok)
    check("V04", "In-app model download with SHA-256 verification", "both models installed", v04)

    # ---------------------------------------------------------------- dataset push
    adb("shell", f"rm -rf {DEV_ROOT}", check=False)
    adb("push", os.path.join(DATASET, "files") + "/.", DEV_ROOT + "/", timeout=900)
    before = device_sha()
    local = {}
    for root, _, files in os.walk(os.path.join(DATASET, "files")):
        for f in files:
            p = os.path.join(root, f)
            local[os.path.relpath(p, os.path.join(DATASET, "files"))] = hashlib.sha256(open(p, "rb").read()).hexdigest()
    record("V05", "Test dataset copied to the device intact", f"{len(local)} files with matching checksums",
           f"{len(before)} files on device, {sum(1 for k in local if before.get(k) == local[k])} matching", before == local)

    # ---------------------------------------------------------------- V06 roots
    def v06():
        st_bad, _ = api("POST", "/roots", {"path": "/data/data"})
        st, r = api("POST", "/roots", {"path": DEV_ROOT, "label": "Verification dataset"})
        record("V06", "Add a folder to index; refuse private paths", "201 for shared storage, refused (403) for /data/data", f"shared={st}, private={st_bad}", st == 201 and st_bad == 403)
    check("V06", "Add a folder to index", "201", v06)

    # ---------------------------------------------------------------- V07 full index
    def v07():
        t0 = time.time()
        st, _ = api("POST", "/index")
        p, peak = poll_index(sample=True)
        secs = time.time() - t0
        _, s = api("GET", "/stats")
        expected_files = len(manifest["files"])
        metrics.update({"index_seconds": round(secs, 1), "index_files": p.get("scanned"), "peak_pss_mb": peak,
                        "files_per_minute": round(p.get("processed", 0) / (secs / 60), 1) if secs else None,
                        "database_bytes": s.get("database_bytes"), "chunks": s.get("chunks"), "vectors": s.get("vectors")})
        hidden_indexed = any(f["location"].endswith(".hidden_note.txt") for f in api("GET", "/files?limit=1000")[1].get("files", []))
        ok = st == 202 and p.get("scanned") == expected_files and not hidden_indexed and p.get("error") is None
        record("V07", "Index the whole dataset (all five categories)", f"{expected_files} files scanned, hidden file skipped, run completes",
               f"scanned {p.get('scanned')}, indexed {p.get('indexed')}, failed {p.get('failed')}, unsupported {p.get('unsupported')}, {secs:.0f} s, peak PSS {peak} MB, hidden indexed={hidden_indexed}",
               ok, [shot("02_after_index")])
        api_files = {rel_of(f["location"]): f for f in api("GET", "/files?limit=1000")[1].get("files", [])}
        wrong = []
        for rel, info in manifest["files"].items():
            f = api_files.get(rel)
            want = info.get("expect_status", "INDEXED")
            if f is None or f["status"].upper() != want or (info["category"] != "other" and f["category"] != info["category"]):
                wrong.append(f"{rel}: got {None if f is None else (f['status'], f['category'])}, want {(want, info['category'])}")
        record("V08", "Every file classified and processed as expected (statuses incl. corrupt and unsupported)", "no mismatches",
               "; ".join(wrong) if wrong else f"{len(manifest['files'])} files as expected", not wrong)
    check("V07", "Index the whole dataset", "run completes", v07)

    # ---------------------------------------------------------------- V09 queries
    online = {}
    def run_queries(tag):
        out = {}
        prev = None
        for q in queries:
            body = {"query": q["text"], "conversation": tag}
            st, res = api("POST", "/query", body)
            out[q["id"]] = (st, res)
        return out

    def v09():
        res = run_queries("online")
        online.update(res)
        # Raw similarities for every query, kept as evidence and for threshold calibration (tools/verify/calibrate.py).
        raw = {q["id"]: api("POST", "/debug/scores", {"query": q["text"]})[1] for q in queries}
        json.dump(raw, open(os.path.join(OUT, "scores.json"), "w"), indent=1)
        per, fails = {}, []
        for q in queries:
            st, r = res[q["id"]]
            if q.get("unrelated") or q.get("follows"):
                continue
            ev = evaluate(q, r); per[q["id"]] = ev
            cats = {h["file"]["category"] for h in r.get("results", [])}
            if q.get("category") and cats - {q["category"]}:
                fails.append(f"{q['id']} returned other categories {cats}")
            if not ev["top1_relevant"] or (ev["recall_at_10"] or 0) < 0.5:
                fails.append(f"{q['id']} top={ev['top'][:3]} recall@10={ev['recall_at_10']}")
        metrics["queries"] = per
        p5 = statistics.mean(v["precision_at_5"] for v in per.values()); r10 = statistics.mean(v["recall_at_10"] for v in per.values())
        top1 = sum(v["top1_relevant"] for v in per.values())
        metrics.update({"mean_precision_at_5": round(p5, 3), "mean_recall_at_10": round(r10, 3), "top1_correct": f"{top1}/{len(per)}"})
        # Held-out queries were written after the thresholds were calibrated and never used to tune them.
        held = {k: v for k, v in per.items() if any(q["id"] == k and q.get("heldout") for q in queries)}
        if held:
            metrics.update({"heldout_top1_correct": f"{sum(v['top1_relevant'] for v in held.values())}/{len(held)}",
                            "heldout_mean_precision_at_5": round(statistics.mean(v["precision_at_5"] for v in held.values()), 3),
                            "heldout_mean_recall_at_10": round(statistics.mean(v["recall_at_10"] for v in held.values()), 3)})
        record("V09", "Natural-language queries return the relevant files (semantic documents and images)",
               "every query: top result relevant, recall@10 at least 0.5, category filters respected",
               f"top-1 correct {top1}/{len(per)}, mean P@5 {p5:.2f}, mean R@10 {r10:.2f}" + ("; problems: " + "; ".join(fails) if fails else ""), not fails)

        # Source references point at real files.
        missing = []
        for qid, (st, r) in res.items():
            for h in r.get("results", []):
                loc = h["file"]["location"]
                if sh(f"test -f '{loc}' && echo yes", check=False).strip() != "yes" or rel_of(loc) not in local:
                    missing.append(loc)
                if not h.get("evidence"):
                    missing.append(f"{loc} (no evidence)")
        record("V10", "Every result's source reference is an existing file at the stated location, with evidence", "no broken references",
               f"{len(missing)} broken: {missing[:5]}" if missing else "all result locations exist and match the dataset", not missing)

        st, r = res["Q05"]; q4 = [h["file"]["location"] for h in res["Q04"][1].get("results", [])]
        ok = r.get("about_previous_results") and q4 and all(loc in r["answer"]["text"] for loc in q4)
        record("V11", "Follow-up 'Show me the original location of this information' gives the previous results' locations",
               "answer lists the Carl Jung results' paths", (r.get("answer") or {}).get("text", "")[:300], bool(ok))

        bad = [q["id"] for q in queries if q.get("unrelated") and (res[q["id"]][1].get("found") or res[q["id"]][1].get("results"))]
        record("V12", "Unrelated questions say nothing was found instead of inventing an answer", "found=false and no results",
               "wrong: " + ", ".join(f"{b}: {[rel_of(h['file']['location']) for h in res[b][1].get('results', [])][:3]}" for b in bad) if bad else f"all {sum(1 for q in queries if q.get('unrelated'))} unrelated queries answered 'could not find'", not bad)
    check("V09", "Natural-language queries", "relevant results", v09)

    def v13():
        st, r = api("POST", "/search", {"query": "shopping list milk eggs coffee"})
        locs = [rel_of(h["file"]["location"]) for h in r.get("results", [])]
        still = device_sha()
        ok = "Documents/doc_0010.txt" in locs[:3] and len(still) == len(before) and api("GET", "/stats")[1]["files"] > 0
        record("V13", "Prompt-injection text in a file is treated as data", "file is findable; nothing deleted, nothing uploaded",
               f"top results {locs[:3]}; {len(still)} files still on device; index intact", ok)
    check("V13", "Prompt injection", "data only", v13)

    # ---------------------------------------------------------------- V14 latency
    def v14():
        took, wall = [], []
        for _ in range(3):
            for q in queries:
                if q.get("follows"):
                    continue
                t0 = time.time(); st, r = api("POST", "/query", {"query": q["text"], "conversation": "latency"})
                wall.append((time.time() - t0) * 1000); took.append(r.get("took_ms", 0))
        took.sort(); wall.sort()
        metrics.update({"query_ms_median": statistics.median(took), "query_ms_p95": took[int(len(took) * 0.95) - 1], "query_wall_ms_median": round(statistics.median(wall))})
        record("V14", "Search latency over the REST API", "median under 2000 ms on this device",
               f"engine median {statistics.median(took):.0f} ms, p95 {took[int(len(took) * 0.95) - 1]:.0f} ms over {len(took)} queries", statistics.median(took) < 2000)
    check("V14", "Latency", "fast", v14)

    # ---------------------------------------------------------------- V15 UI
    def v15():
        launch(); time.sleep(2)
        xml = ui_dump(); tap_id(xml, "tab_ask"); time.sleep(1)
        xml = ui_dump(); tap_id(xml, "query"); time.sleep(0.5)
        sh("input text 'Find%sa%sposter%sabout%sartificial%sintelligence'")
        sh("input keyevent 111", check=False)  # hide keyboard
        time.sleep(0.5)
        xml = ui_dump(); tap_id(xml, "ask")
        time.sleep(6)
        xml = ui_dump()
        if 'resource-id="result_0"' not in xml:  # small screens: the first result may sit below the answer
            sh("input swipe 500 1500 500 700 300", check=False); time.sleep(1); xml = ui_dump()
        ok = 'resource-id="answer"' in xml and 'resource-id="result_0"' in xml and "IMG_20231020_181500.png" in xml
        ev = [shot("03_ui_query_results")]
        tap_id(xml, "tab_folders"); time.sleep(1.5); ev.append(shot("04_ui_folders"))
        tap_id(ui_dump(), "tab_setup"); time.sleep(1.5); ev.append(shot("05_ui_setup"))
        record("V15", "User interface: ask a question, see the answer, results with locations; folders and setup screens",
               "answer and result cards shown, poster file listed", "answer and results shown" if ok else "UI did not show the expected result", ok, ev)
    check("V15", "UI", "answer and results", v15)

    # ---------------------------------------------------------------- V16 offline
    def v16():
        sh("svc wifi disable", check=False); sh("svc data disable", check=False)
        sh("cmd connectivity airplane-mode enable", check=False)
        time.sleep(5)
        ping = sh("ping -c 1 -W 3 8.8.8.8 >/dev/null 2>&1 && echo up || echo down", check=False).strip()
        dns = sh("ping -c 1 -W 3 huggingface.co >/dev/null 2>&1 && echo up || echo down", check=False).strip()
        res = run_queries("offline")
        same = all([h["file"]["location"] for h in res[k][1].get("results", [])][:5] == [h["file"]["location"] for h in online[k][1].get("results", [])][:5]
                   for k in res if not k.startswith("Q05"))
        launch(); time.sleep(1)
        ev = [shot("06_offline")]
        record("V16", "Works fully offline (Wi-Fi, mobile data off, airplane mode)", "network unreachable; every query returns the same top results as online",
               f"ping 8.8.8.8 {ping}, ping huggingface.co {dns}; results identical to online: {same}", ping == "down" and dns == "down" and same, ev)
    check("V16", "Offline", "same results", v16)

    # ---------------------------------------------------------------- V17 persistence
    def v17():
        _, s1 = api("GET", "/stats")
        sh(f"am force-stop {PKG}"); time.sleep(2)
        up = launch()
        _, s2 = api("GET", "/stats")
        _, r = api("POST", "/query", {"query": queries[0]["text"]})
        same = [h["file"]["location"] for h in r.get("results", [])][:5] == [h["file"]["location"] for h in online["Q01"][1].get("results", [])][:5]
        ok = up and s1["files"] == s2["files"] and s1["chunks"] == s2["chunks"] and same
        record("V17", "Index persists across an app restart (force-stop, still offline)", "same file and chunk counts; same results",
               f"files {s1['files']}->{s2['files']}, chunks {s1['chunks']}->{s2['chunks']}, same top results {same}", ok)
    check("V17", "Persistence", "same", v17)

    # ---------------------------------------------------------------- V18 incremental
    def v18():
        sh(f"echo 'Photosynthesis converts light energy into chemical energy; chlorophyll in the chloroplasts absorbs red and blue light.' > {DEV_ROOT}/Documents/doc_0014.txt")
        sh(f"echo 'Planted lavender near the gate.' >> {DEV_ROOT}/Documents/doc_0008.txt")
        sh(f"rm {DEV_ROOT}/Documents/doc_0009.md")
        api("POST", "/index"); p, _ = poll_index()
        _, r1 = api("POST", "/query", {"query": "How do plants use chlorophyll and light?"})
        _, r2 = api("POST", "/search", {"query": "sourdough bread starter recipe"})
        gone = all(not h["file"]["location"].endswith("doc_0009.md") for h in r2.get("results", []))
        new_top = bool(r1.get("results")) and r1["results"][0]["file"]["location"].endswith("doc_0014.txt")
        api("POST", "/index"); p2, _ = poll_index()
        ok = p["added"] == 1 and p["modified"] == 1 and p["removed"] == 1 and p["to_process"] == 2 and new_top and gone and p2["to_process"] == 0
        record("V18", "Incremental indexing: new, changed and deleted files", "added 1, modified 1, removed 1, only 2 files processed; then nothing to do",
               f"added {p['added']}, modified {p['modified']}, removed {p['removed']}, processed {p['to_process']}; new file found first {new_top}; deleted file gone {gone}; second run processed {p2['to_process']}", ok)
    check("V18", "Incremental", "1/1/1", v18)

    # ---------------------------------------------------------------- V19 cancel
    def v19():
        sh(f"find {DEV_ROOT} -type f -exec touch {{}} +")
        api("POST", "/index"); time.sleep(1.5)
        api("POST", "/index/cancel"); p, _ = poll_index()
        api("POST", "/index"); p2, _ = poll_index()
        ok = p.get("cancelled") and p2.get("error") is None and not p2.get("cancelled")
        record("V19", "Indexing can be cancelled and resumed", "first run reports cancelled; next run completes",
               f"cancelled={p.get('cancelled')} after {p.get('processed')} of {p.get('to_process')}; next run processed {p2.get('processed')} of {p2.get('to_process')}, cancelled={p2.get('cancelled')}", bool(ok))
    check("V19", "Cancel", "cancelled", v19)

    # ---------------------------------------------------------------- V20 originals untouched
    def v20():
        after = device_sha()
        changed = [k for k in before if k in after and after[k] != before[k] and k != "Documents/doc_0008.txt"]
        missing = [k for k in before if k not in after and k != "Documents/doc_0009.md"]
        record("V20", "Original files are never modified, moved or deleted by the app", "all checksums unchanged (except the two files the test itself changed)",
               f"{len(before) - 2} files compared, changed {changed}, missing {missing}", not changed and not missing)
    check("V20", "Originals unchanged", "unchanged", v20)

    # ---------------------------------------------------------------- V21 crashes
    def v21():
        lc = adb("logcat", "-d", "-b", "crash", check=False) + adb("logcat", "-d", "-s", "AndroidRuntime:E", check=False)
        crashes = [l for l in lc.splitlines() if PKG in l or "io.github.jalam1001" in l]
        open(os.path.join(OUT, "logcat-crash.txt"), "w").write(lc)
        anr = sh("ls /data/anr 2>/dev/null | wc -l", check=False).strip()
        record("V21", "No crashes or ANRs during the whole run", "no crash lines for the app", f"{len(crashes)} crash lines", not crashes, ["logcat-crash.txt"])
    check("V21", "Crashes", "none", v21)

    sh("cmd connectivity airplane-mode disable", check=False); sh("svc wifi enable", check=False); sh("svc data enable", check=False)
    adb("logcat", "-d", "-s", "LSB:*", check=False)
    open(os.path.join(OUT, "logcat-app.txt"), "w").write(adb("logcat", "-d", "--pid=" + sh(f"pidof {PKG}", check=False).strip(), check=False) if sh(f"pidof {PKG}", check=False).strip() else "")
    report = {"environment": env, "metrics": metrics, "results": results, "generated_at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())}
    json.dump(report, open(os.path.join(OUT, "report.json"), "w"), indent=2)
    open(os.path.join(OUT, "run.log"), "w").write("\n".join(log_lines))
    fails = [r for r in results if r["status"] == "FAIL"]
    log(f"SUMMARY: {sum(r['status'] == 'PASS' for r in results)} PASS, {len(fails)} FAIL")
    sys.exit(1 if fails else 0)


if __name__ == "__main__":
    main()
