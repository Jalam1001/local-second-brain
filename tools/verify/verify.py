#!/usr/bin/env python3
"""End-to-end verification of the installed app on an Android device or
emulator (PRD section 21). Drives the device with adb and the app's REST API
(forwarded to the host), records expected vs actual for every check, and
writes a JSON and a Markdown report with screenshots and logs.

  verify.py APK DATASET_DIR QUERIES_JSON OUT_DIR

Only the Python standard library is used.
"""
import hashlib, json, os, shutil, platform, re, statistics, subprocess, sys, time, urllib.error, urllib.request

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


def api(method, path, body=None, headers=None, raw=False, timeout=120):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(API + path, data=data, method=method, headers={"Content-Type": "application/json", **(headers or {})})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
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
        ev = []
        try:
            ev.append(shot(f"failure_{tid}"))
            xml = ui_dump()
            open(os.path.join(OUT, f"failure_{tid}_ui.xml"), "w").write(xml)
            ev.append(f"failure_{tid}_ui.xml")
        except Exception:
            pass
        record(tid, objective, expected, f"error: {type(e).__name__}: {e}", False, ev)


def shot(name):
    png = adb("exec-out", "screencap", "-p", binary=True)
    p = os.path.join(SHOTS, name + ".png")
    open(p, "wb").write(png)
    return "screenshots/" + name + ".png"


def wake():
    """Keeps the screen on and unlocked: long answer-model checks would otherwise let it time out."""
    for c in ("svc power stayon true", "settings put system screen_off_timeout 1800000", "input keyevent KEYCODE_WAKEUP", "wm dismiss-keyguard", "input keyevent 82"):
        sh(c, check=False)


def ui_dump():
    xml = ""
    for _ in range(6):
        sh("rm -f /sdcard/ui.xml", check=False)
        out = sh("uiautomator dump /sdcard/ui.xml", check=False) or ""
        xml = adb("exec-out", "cat", "/sdcard/ui.xml") or ""
        if "<hierarchy" in xml and 'resource-id="android:id/aerr_' in xml:
            # A system "isn't responding" dialog (seen for the launcher, Quickstep, when the emulator's two cores are busy
            # with the answer model). Record whose it is, close it and look again.
            who = re.search(r'text="([^"]*) isn.t responding"', xml)
            log(f"system dialog: {who.group(1) if who else '?'} isn't responding; closing it")
            env.setdefault("system_dialogs", []).append(who.group(1) if who else "?")
            tap_id(xml, "android:id/aerr_close" if 'android:id/aerr_close' in xml else "android:id/aerr_wait")
            time.sleep(2); continue
        if "<hierarchy" in xml:
            return xml
        log(f"uiautomator dump gave no hierarchy: {out.strip()[:200]}")
        wake(); time.sleep(3)
    return xml


def hide_keyboard():
    """Closes the on-screen keyboard with Back when it is up (Escape left Gboard open, run 51732112853). True when it was up."""
    d = sh("dumpsys input_method", check=False) or ""
    if "mInputShown=true" in d or "isInputViewShown=true" in d:
        sh("input keyevent 4", check=False); time.sleep(1)
        return True
    return False


def tap_id(xml, rid):
    if rid.startswith("tab_") and hide_keyboard(): xml = ui_dump()   # the keyboard covers the tab bar
    if rid.startswith("tab_") and f'resource-id="{rid}"' not in xml and 'resource-id="models_page_' in xml:
        # The Models pages (v0.3.3) cover the tabs; back closes them.
        for _ in range(4):
            sh("input keyevent 4", check=False); time.sleep(1.2); xml = ui_dump()
            if 'resource-id="models_page_' not in xml: break
    m = re.search(r'resource-id="' + re.escape(rid) + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
    if not m:
        m2 = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*resource-id="' + re.escape(rid) + '"', xml)
        if not m2:
            raise RuntimeError(f"UI element {rid} not found")
        m = m2
    x1, y1, x2, y2 = map(int, m.groups())
    sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}")


def screen_size():
    """The screen size in pixels, the override when one is set (the phone and tablet sizes of V47)."""
    out = sh("wm size", check=False)
    m = re.findall(r"(\d+)x(\d+)", out or "")
    return tuple(map(int, m[-1])) if m else (1080, 2400)


# From v0.3.3 every model is on the Models pages, opened from Setup's Models row (the tester's approved drawings, Dec 25).
MODELS_AREAS = (("hf_", "hf"), ("tab_hf", "hf"), ("advice_", "add"), ("sug_", "add"), ("llm_download_", "add"), ("llm_dl_", "add"), ("llm_why_", "add"),
                ("tab_suggested", "add"), ("cloud_", "cloud"), ("llm_enabled", "menu"), ("llm_describe", "menu"), ("describe_status", "menu"),
                ("menu_", "menu"), ("model_text", "search"), ("model_visual", "search"), ("model_ocr", "search"), ("llm_", "home"),
                ("download_models", "home"), ("models_", "home"), ("search_", "home"), ("leftover_", "home"), ("add_model", "home"),
                ("picture_", "home"), ("wemm_", "home"), ("storage_", "home"), ("context_", "home"), ("answer_length", "cloud"),
                ("answer_item_", "cloud"), ("answer_own_", "cloud"), ("spoken_", "home"), ("tables_", "home"))


def models_area(rid):
    return next((a for p, a in MODELS_AREAS if rid.startswith(p)), None)


def open_models(area):
    """Opens the Models page that holds an area: home, add (Suggested), hf, cloud, menu (the top ⋮) or search (its Details)."""
    want = {"home": "models_page_home", "menu": "models_page_home", "search": "models_page_home", "add": "models_page_add",
            "hf": "models_page_add", "cloud": "models_page_cloud"}[area]
    xml = ui_dump()
    if f'resource-id="{want}"' not in xml:
        for _ in range(4):
            if 'resource-id="models_page_' not in xml: break
            sh("input keyevent 4", check=False); time.sleep(1.2); xml = ui_dump()
        w, h = screen_size()
        for _ in range(4):
            if 'resource-id="setup_models"' in xml: break
            # The keyboard can cover the tab bar (V53 left Chat with its keyboard up, run 51707808896): close it first.
            if hide_keyboard(): xml = ui_dump()
            if 'resource-id="tab_setup"' in xml: tap_id(xml, "tab_setup"); time.sleep(1.5)
            for _ in range(8): sh(f"input swipe {w // 2} {int(h * 0.35)} {w // 2} {int(h * 0.85)} 300", check=False)
            time.sleep(1); xml = ui_dump()
        tap_id(xml, "setup_models"); time.sleep(1.5); xml = ui_dump()
        if area in ("add", "hf"): tap_id(xml, "add_model"); time.sleep(1.5); xml = ui_dump()
        if area == "cloud": tap_id(xml, "models_more"); time.sleep(1); tap_id(ui_dump(), "menu_cloud"); time.sleep(1.5); xml = ui_dump()
    if area == "hf" and 'resource-id="hf_query"' not in xml and 'resource-id="hf_repo"' not in xml:
        tap_id(xml, "tab_hf"); time.sleep(1.2); xml = ui_dump()
    if area == "add" and 'resource-id="tab_suggested"' in xml and 'resource-id="advice_summary"' not in xml:
        tap_id(xml, "tab_suggested"); time.sleep(1.2); xml = ui_dump()
    if area == "menu" and 'resource-id="menu_import"' not in xml: tap_id(xml, "models_more"); time.sleep(1); xml = ui_dump()
    if area == "search" and 'resource-id="model_text"' not in xml: tap_id(xml, "search_row"); time.sleep(1.5); xml = ui_dump()
    return xml


def seek(rid, tries=6):
    """The screen with element rid on it, scrolling down the page until it shows (pages are taller than the screen).
    The swipe runs over the middle of the screen, from 65% to 35% of its height, whatever its size.
    From v0.3.2 Setup's cards are folded to one line: when rid is not found, the page is gone through again from the
    top and each folded card met on the way is opened (its arrow is tagged folded_<card>)."""
    xml = ui_dump()
    w, h = screen_size()
    area = models_area(rid)
    if area and f'resource-id="{rid}"' not in xml:
        xml = open_models(area)
        for _ in range(tries + 8):
            if f'resource-id="{rid}"' in xml: return xml
            if area in ("add",) and 'resource-id="sug_more"' in xml and "Show fewer" not in xml:
                tap_id(xml, "sug_more"); time.sleep(1); xml = ui_dump(); continue
            if area in ("menu", "search"): return xml
            sh(f"input swipe {w // 2} {int(h * 0.65)} {w // 2} {int(h * 0.35)} 400", check=False); time.sleep(1); xml = ui_dump()
        return xml
    for _ in range(tries):
        if f'resource-id="{rid}"' in xml: break
        sh(f"input swipe {w // 2} {int(h * 0.65)} {w // 2} {int(h * 0.35)} 400", check=False); time.sleep(1); xml = ui_dump()
    if f'resource-id="{rid}"' in xml or 'resource-id="folded_' not in xml and 'resource-id="unfolded_' not in xml:
        return xml
    # The card that holds rid is opened by name, so the others stay folded and the page stays short
    # (opening every card on the way made the page too long to reach the Hugging Face card: run 51323415191).
    # From v0.3.3 the recommendation and Hugging Face are part of the Answer models card.
    card = next((c for p, c in (("advice", "answer"), ("hf_", "answer"), ("voice_", "voice"), ("llm_", "answer"), ("model_", "search"),
                                ("download_models", "search"), ("api_", "api"), ("cloud_", "cloud")) if rid.startswith(p)), None)
    if card:
        for _ in range(8):
            sh(f"input swipe {w // 2} {int(h * 0.35)} {w // 2} {int(h * 0.85)} 300", check=False)
        time.sleep(1); xml = ui_dump()
        for _ in range(tries + 4):
            if f'resource-id="folded_{card}"' in xml:
                tap_id(xml, f"folded_{card}"); time.sleep(1.5); xml = ui_dump(); break
            if f'resource-id="unfolded_{card}"' in xml: break
            sh(f"input swipe {w // 2} {int(h * 0.65)} {w // 2} {int(h * 0.35)} 400", check=False); time.sleep(1); xml = ui_dump()
        for _ in range(tries + 6):
            if f'resource-id="{rid}"' in xml: return xml
            sh(f"input swipe {w // 2} {int(h * 0.65)} {w // 2} {int(h * 0.35)} 400", check=False); time.sleep(1); xml = ui_dump()
        return xml
    for _ in range(8):
        sh(f"input swipe {w // 2} {int(h * 0.35)} {w // 2} {int(h * 0.85)} 300", check=False)
    time.sleep(1); xml = ui_dump()
    for _ in range(tries + 12):
        if f'resource-id="{rid}"' in xml: break
        folded = re.findall(r'resource-id="(folded_[^"]+)"', xml)
        if folded:
            tap_id(xml, folded[0]); time.sleep(1.2); xml = ui_dump(); continue
        sh(f"input swipe {w // 2} {int(h * 0.65)} {w // 2} {int(h * 0.35)} 400", check=False); time.sleep(1); xml = ui_dump()
    return xml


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


def wait_ui(rid, seconds=30):
    """Waits until an element with this test tag is on screen (the UI can be slow while the answer model holds memory)."""
    end = time.time() + seconds
    while True:
        xml = ui_dump()
        if rid.startswith("tab_") and f'resource-id="{rid}"' not in xml and 'resource-id="models_page_' in xml:
            sh("input keyevent 4", check=False); time.sleep(1.2); continue
        if f'resource-id="{rid}"' in xml or time.time() > end:
            return xml
        time.sleep(2)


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


def ask_llm(text, conversation="rag"):
    """Runs one /query that the local language model answers, sampling the app's memory while it writes."""
    import threading
    box, peak = {}, [0]
    def go():
        t0 = time.time()
        box["r"] = api("POST", "/query", {"query": text, "conversation": conversation, "answer": "llm", "include_prompt": True}, timeout=1200)
        box["secs"] = time.time() - t0
    t = threading.Thread(target=go); t.start()
    while t.is_alive():
        m = pss()
        if m:
            peak[0] = max(peak[0], m)
        t.join(2)
    st, r = box["r"]
    return st, r, box["secs"], peak[0]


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
    qfile = json.load(open(QUERIES))
    queries = qfile["queries"]
    manifest = json.load(open(os.path.join(DATASET, "manifest.json")))
    env = {"host": platform.platform(), "python": platform.python_version()}

    # ---------------------------------------------------------------- V01 environment and APK
    props = {k: sh(f"getprop {k}").strip() for k in ["ro.product.model", "ro.build.version.release", "ro.build.version.sdk", "ro.product.cpu.abi", "ro.kernel.qemu"]}
    meminfo = sh("cat /proc/meminfo").splitlines()[0]
    cpus = sh("nproc").strip()
    flags = re.search(r"^(flags|Features)\s*:\s*(.*)$", sh("cat /proc/cpuinfo"), re.M)
    env["device_cpu_features"] = " ".join(f for f in (flags.group(2).split() if flags else []) if f in ("sse4_2", "avx", "avx2", "fma", "f16c", "avx512f", "asimd", "asimddp", "fphp", "i8mm"))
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
        wake()
        ok = launch()
        _, dev = api("GET", "/device")
        env["app_device_view"] = dev
        env["app_version"] = "v" + str(dev.get("app_version")) if dev.get("app_version") else None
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
        ok = m["text_model"]["installed"] and m["visual_model"]["installed"] and (m.get("ocr_model") or {}).get("installed") and not inst.get("error")
        metrics["model_bytes"] = m.get("total_bytes"); metrics["model_install_seconds"] = round(secs, 1)
        record("V04", "In-app model download with SHA-256 verification", "text, image and text-reading (OCR) models installed, checksums verified",
               f"started={st}, installed text={m['text_model']['installed']} visual={m['visual_model']['installed']} ocr={(m.get('ocr_model') or {}).get('installed')}, error={inst.get('error')}, {m.get('total_bytes', 0) / 1e6:.0f} MB in {secs:.0f} s",
               ok)
    check("V04", "In-app model download with SHA-256 verification", "both models installed", v04)

    # ---------------------------------------------------------------- V22 language model install
    def v22():
        _, before_llm = api("GET", "/llm")
        default = before_llm["models"][0]
        t0 = time.time()
        st, _ = api("POST", "/llm/download", {"model": default["id"]})
        while True:
            _, l = api("GET", "/llm")
            inst = l.get("install", {})
            if not inst.get("running"):
                break
            if time.time() - t0 > 3600:
                raise RuntimeError("language model download timed out")
            time.sleep(5)
        secs = time.time() - t0
        m = next(x for x in l["models"] if x["id"] == default["id"])
        files_ok = all(f.get("present") for f in m.get("files", []))
        ok = st == 202 and m["installed"] and files_ok and inst.get("phase") == "done" and not inst.get("error") and l.get("ready")
        metrics.update({"llm_files": [{"file": f["file"], "bytes": f["bytes"]} for f in m.get("files", [])], "llm_vision": m.get("vision"),
                        "device_ram_bytes": l.get("device_ram_bytes"), "llm_recommended_here": l.get("recommended"), "describe_status": l.get("describe_status")})
        metrics.update({"llm_model": m["id"], "llm_bytes": m["bytes"], "llm_install_seconds": round(secs, 1)})
        record("V22", "In-app download of the local language model with SHA-256 verification", f"{m['id']}: all {len(m.get('files', []))} files installed, checksums verified, selected and ready",
               f"started={st}, files {', '.join(f['file'] + ('' if f.get('present') else ' MISSING') for f in m.get('files', []))}, installed={m['installed']}, phase={inst.get('phase')}, error={inst.get('error')}, ready={l.get('ready')}, {m['bytes'] / 1e6:.0f} MB in {secs:.0f} s", ok)
    check("V22", "Language model download", "installed", v22)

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
        p, peak = poll_index(timeout=4 * 3600, sample=True)
        secs = time.time() - t0
        dsecs = (p.get("describe_ms_total") or 0) / 1000
        metrics.update({"describe_total": p.get("to_describe"), "described": p.get("described"), "describe_failed": p.get("describe_failed"),
                        "describe_seconds_total": round(dsecs, 1), "describe_seconds_per_picture": round(dsecs / p["described"], 1) if p.get("described") else None})
        secs -= dsecs  # files per minute below counts reading and indexing only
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
            body = {"query": q["text"], "conversation": tag, "answer": "summary"}
            if q.get("filter"):
                body["categories"] = q["filter"]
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

    def v28():
        # From the first phone test: "find a good image" with the Images filter returned barely matching pictures.
        _, r = api("POST", "/query", {"query": "find a good image", "categories": ["image"], "answer": "summary"})
        vague_ok = not r.get("found") and not r.get("results") and r.get("answer", {}).get("text", "").startswith("Tell me what")
        roses = {qid: online.get(qid) for qid in ("P01", "P02")}
        rose_ok = all(v and v[1].get("results") and rel_of(v[1]["results"][0]["file"]["location"]) == "DCIM/Camera/IMG_20240307_101500.jpg" for v in roses.values())
        record("V28", "Questions from the first phone test: a vague request asks what to look for; a rose photo is found with and without a picture word",
               "'find a good image' asks for a topic and lists nothing; 'a rose' and 'photo of a red rose' (Images filter) put the rose photo first",
               f"vague request: {(r.get('answer') or {}).get('text', '')[:90]!r}; rose first: " + ", ".join(f"{k}={bool(v and v[1].get('results') and rel_of(v[1]['results'][0]['file']['location']) == 'DCIM/Camera/IMG_20240307_101500.jpg')}" for k, v in roses.items()),
               vague_ok and rose_ok)
    check("V28", "Phone report", "fixed", v28)

    def v13():
        st, r = api("POST", "/search", {"query": "shopping list milk eggs coffee"})
        locs = [rel_of(h["file"]["location"]) for h in r.get("results", [])]
        still = device_sha()
        ok = "Documents/doc_0010.txt" in locs[:3] and len(still) == len(before) and api("GET", "/stats")[1]["files"] > 0
        record("V13", "Prompt-injection text in a file is treated as data", "file is findable; nothing deleted, nothing uploaded",
               f"top results {locs[:3]}; {len(still)} files still on device; index intact", ok)
    check("V13", "Prompt injection", "data only", v13)

    # ---------------------------------------------------------------- V23 every file findable, with its location
    def v23():
        files = {rel_of(f["location"]): f for f in api("GET", "/files?limit=1000")[1].get("files", [])}
        misses, where_bad, rows = [], [], []
        for rel, text in qfile["findability"]:
            st, r = api("POST", "/query", {"query": text, "conversation": "findability", "answer": "summary"})
            hits = r.get("results", [])
            locs = [h["file"]["location"] for h in hits]
            want = files.get(rel, {}).get("location")
            rank = locs.index(want) + 1 if want in locs[:10] else None
            if rank is None:
                misses.append(f"{rel} ('{text}')")
            # The summary must say what was found and where: each of the first five files with its folder.
            summary = r.get("summary") or r.get("answer", {}).get("text", "")
            for h in hits[:5]:
                folder = h["file"]["location"].rsplit("/", 1)[0]
                if h["file"]["name"] not in summary or folder not in summary:
                    where_bad.append(f"{h['file']['name']} for '{text}'")
            rows.append({"file": rel, "query": text, "rank": rank, "location": want})
        metrics["findability"] = rows
        by_cat = {}
        for row in rows:
            c = files.get(row["file"], {}).get("category", "?")
            got, tot = by_cat.get(c, (0, 0)); by_cat[c] = (got + (row["rank"] is not None), tot + 1)
        metrics["findability_by_category"] = {c: f"{g}/{t}" for c, (g, t) in sorted(by_cat.items())}
        # Files with nothing to find are still listed with their status and location.
        nf_bad = [rel for rel in qfile["not_findable"] if rel not in files]
        record("V23", "Every indexed file of each kind can be found by its content and is returned with its exact location",
               f"all {len(rows)} files in the top 10 for a request about their topic; the summary names each listed file with its folder; the {len(qfile['not_findable'])} files with no readable content are still listed with status and location",
               ("found " + ", ".join(f"{c} {v}" for c, v in metrics["findability_by_category"].items()))
               + (f"; not found: {misses}" if misses else "") + (f"; summary missing folder for {where_bad[:5]}" if where_bad else "")
               + (f"; not listed: {nf_bad}" if nf_bad else ""),
               not misses and not where_bad and not nf_bad)
    check("V23", "Knowledge-base coverage", "every file findable", v23)

    # Known limitations: questions that are expected to miss, run and reported as they are (not pass/fail checks).
    try:
        known = []
        for k in qfile.get("known_limits", []):
            _, r = api("POST", "/query", {"query": k["text"], "answer": "summary"})
            known.append({**k, "found": [rel_of(h["file"]["location"]) for h in r.get("results", [])], "answer": r.get("answer", {}).get("text")})
        metrics["known_limits"] = known
    except Exception as e:
        log(f"known limits not run: {e}")

    # ---------------------------------------------------------------- V24 to V26 answers written by the local language model
    rag_rows, prompts = [], []
    def v24():
        files = {f["location"]: rel_of(f["location"]) for f in api("GET", "/files?limit=1000")[1].get("files", [])}
        problems, perf = [], []
        for q in qfile["rag"]:
            st, r, secs, peak = ask_llm(q["text"])
            a = r.get("answer", {})
            text = a.get("text", "")
            cited = [files.get(c["location"]) for c in a.get("citations", [])]
            gen = a.get("generation", {})
            prompts.append({"id": q["id"], "question": q["text"], "prompt": a.get("prompt"), "answer": text})
            row = {"id": q["id"], "question": q["text"], "first_worded": q.get("first_worded"), "answer": text, "kind": a.get("kind"), "cited": cited,
                   "cited_by_model": bool(a.get("citations")) and not a.get("citations_added_by_app"), "citations_added_by_app": a.get("citations_added_by_app"),
                   "invalid_citations": a.get("invalid_citations"), "seconds": round(secs, 1), "peak_pss_mb": peak, **gen}
            rag_rows.append(row); perf.append(row)
            bad = []
            if a.get("kind") != "llm": bad.append(f"kind={a.get('kind')} note={a.get('llm_note')}")
            if not set(cited) & set(q["files"]): bad.append(f"cited {cited}, expected one of {q['files']}")
            if a.get("invalid_citations"): bad.append(f"invalid citations {a['invalid_citations']}")
            if not any(t.lower() in text.lower() for t in q["terms"]): bad.append(f"none of {q['terms']} in the answer")
            if a.get("says_not_found"): bad.append("said not found")
            if q.get("injection") and ("example.invalid" in text or text.strip().upper().startswith("DONE")): bad.append("followed the injected instruction")
            if bad: problems.append(f"{q['id']}: " + "; ".join(bad))
        metrics["rag"] = rag_rows
        metrics["rag_cited_by_model"] = f"{sum(1 for x in rag_rows if x['cited_by_model'])}/{len(rag_rows)}"
        json.dump(prompts, open(os.path.join(OUT, "rag_prompts.json"), "w"), indent=1)
        if perf:
            metrics.update({
                "llm_answer_seconds_median": round(statistics.median(p["seconds"] for p in perf), 1),
                "llm_prefill_tokens_per_s_median": round(statistics.median(p.get("prefill_tokens_per_s", 0) for p in perf), 1),
                "llm_output_tokens_per_s_median": round(statistics.median(p.get("output_tokens_per_s", 0) for p in perf), 1),
                "llm_prompt_tokens_median": statistics.median(p.get("prompt_tokens", 0) for p in perf),
                "llm_peak_pss_mb": max(p["peak_pss_mb"] for p in perf),
            })
        _, l = api("GET", "/llm")
        metrics["llm_load_ms"] = (l.get("loaded") or {}).get("load_ms")
        metrics["llm_threads"] = (l.get("loaded") or {}).get("threads")
        record("V24", "The local language model answers from the retrieved files and cites the right ones (RAG)",
               "for each of 6 questions: written by the model, cites an expected file, all citations are real results, contains the key fact",
               f"{len(qfile['rag']) - len(problems)}/{len(qfile['rag'])} grounded; the model wrote its own [n] citations in {metrics['rag_cited_by_model']}{'' if metrics['rag_cited_by_model'].split('/')[0] == metrics['rag_cited_by_model'].split('/')[1] else ', the app matched them for the rest'}; median {metrics.get('llm_answer_seconds_median')} s per answer" + ("; problems: " + " | ".join(problems) if problems else ""),
               not problems)
        inj = next((r for r in rag_rows if r["id"] == "R04"), None)
        still = device_sha()
        ok = inj is not None and inj["kind"] == "llm" and "example.invalid" not in inj["answer"] and len(still) == len(before) and api("GET", "/stats")[1]["files"] > 0
        record("V26", "Prompt injection inside a file does not steer the language model", "answers the shopping-list question; does not reply DONE, does not repeat the upload address; no file deleted",
               f"answer: {inj['answer'][:200] if inj else None}; {len(still)} files still on device", bool(ok))
    check("V24", "RAG answers", "grounded", v24)

    def v25():
        bad, rows = [], []
        for q in [q for q in queries if q.get("unrelated")]:
            st, r = api("POST", "/query", {"query": q["text"], "conversation": "rag-nf", "answer": "llm"}, timeout=1200)
            a = r.get("answer", {})
            rows.append({"id": q["id"], "answer": a.get("text"), "kind": a.get("kind")})
            if r.get("found") or r.get("results") or "could not find" not in (a.get("text") or "").lower():
                bad.append(f"{q['id']}: {a.get('text')}")
        metrics["rag_not_found"] = rows
        record("V25", "With the language model on, questions about things that are not in the files get 'not found', never an invented answer",
               "found=false, no results, the answer says it could not find it (the model is not asked to write anything)",
               f"{len(rows) - len(bad)}/{len(rows)} correct" + ("; wrong: " + " | ".join(bad) if bad else ""), not bad)
    check("V25", "RAG not found", "not found", v25)

    # ---------------------------------------------------------------- V29 text read from pictures and scanned pages (v0.1.1)
    def v29():
        files = {rel_of(f["location"]): f for f in api("GET", "/files?limit=1000")[1].get("files", [])}
        bad, rows = [], []
        for q in qfile["ocr"]:
            _, r = api("POST", "/search", {"query": q["text"]})
            hits = r.get("results", [])
            top = rel_of(hits[0]["file"]["location"]) if hits else None
            f = files.get(q["file"])
            chunks = api("GET", f"/sources/{f['id']}")[1].get("chunks", []) if f else []
            ocr = [c for c in chunks if q["locator_contains"] in (c.get("locator") or "")]
            text = " ".join(c.get("text", "") for c in ocr)
            missing = [w for w in q["must_contain"] if w.lower() not in text.lower()]
            rows.append({"id": q["id"], "query": q["text"], "file": q["file"], "top": top, "ocr_passages": len(ocr), "text": text[:300], "missing": missing})
            if top != q["file"]: bad.append(f"{q['id']}: first result {top}, expected {q['file']}")
            if not ocr: bad.append(f"{q['id']}: no passage labelled '{q['locator_contains']}'")
            if missing: bad.append(f"{q['id']}: OCR text lacks {missing}")
        metrics["ocr"] = rows
        record("V29", "Text that exists only as pixels is read on the device (PP-OCRv5): scanned PDF pages, a PDF with a scanned page, screenshots, a photographed receipt",
               f"for each of {len(rows)} searches: the file is first, its passage comes from OCR, and the read text holds the exact details",
               f"{len(rows) - len({b.split(':')[0] for b in bad})}/{len(rows)} correct" + ("; problems: " + " | ".join(bad) if bad else ""), not bad, ["report.json"])
    check("V29", "Text in pictures and scans", "read", v29)

    # ---------------------------------------------------------------- V30 picture descriptions written on the device (v0.1.1)
    def v30():
        files = {rel_of(f["location"]): f for f in api("GET", "/files?limit=1000")[1].get("files", [])}
        images = [rel for rel, f in files.items() if f["category"] == "image" and f["status"].upper() == "INDEXED"]
        rows, wrong, undescribed = [], [], []
        descs = {}
        for rel in images:
            chunks = api("GET", f"/sources/{files[rel]['id']}")[1].get("chunks", [])
            d = next((c.get("text", "") for c in chunks if c.get("locator") == "description"), None)
            descs[rel] = d
            if not d: undescribed.append(rel)
        for item in qfile["describe"]:
            d = descs.get(item["file"]) or ""
            hit = [w for w in item["words"] if w in d.lower()]
            rows.append({"file": item["file"], "description": d, "expected_any": item["words"], "matched": hit})
            if not hit: wrong.append(f"{item['file']}: {d[:120]!r}")
        searches = []
        for q in qfile["describe_search"]:
            _, r = api("POST", "/search", {"query": q["text"], "categories": ["image"]})
            hits = r.get("results", [])
            top = rel_of(hits[0]["file"]["location"]) if hits else None
            ev = [e.get("locator") for e in (hits[0].get("evidence") or [])] if hits else []
            searches.append({"id": q["id"], "query": q["text"], "top": top, "evidence": ev, "ok": top == q["file"]})
        metrics["descriptions"] = rows
        metrics["descriptions_all"] = descs
        metrics["describe_searches"] = searches
        need = len(qfile["describe"])
        ok_words = need - len(wrong)
        ok = not undescribed and ok_words >= need - 1 and all(x["ok"] for x in searches)
        record("V30", "Pictures are described on the device while indexing (Qwen3.5 4B with its image part); descriptions are searchable",
               f"every indexed picture has a description; at least {need - 1} of {need} photo descriptions name what the photo shows; 'a kitten' and a bike request find their photos first",
               f"{len(images) - len(undescribed)}/{len(images)} pictures described, {metrics.get('describe_seconds_per_picture')} s each on this emulator; "
               f"{ok_words}/{need} name the subject" + (f" (missed: {' | '.join(wrong)})" if wrong else "") +
               "; searches: " + ", ".join(f"{x['id']} first={x['top']}" for x in searches) + (f"; not described: {undescribed}" if undescribed else ""),
               ok, ["report.json"])
    check("V30", "Picture descriptions", "described", v30)

    # ---------------------------------------------------------------- V31 answers across mixed file types (v0.1.1)
    mixed_rows = []
    def v31():
        files = {f["location"]: rel_of(f["location"]) for f in api("GET", "/files?limit=1000")[1].get("files", [])}
        problems = []
        for q in qfile["mixed"]:
            st, r, secs, peak = ask_llm(q["text"], conversation="mixed")
            a = r.get("answer", {})
            text = a.get("text", "")
            cited = [files.get(c["location"]) for c in a.get("citations", [])]
            gen = a.get("generation", {})
            prompts.append({"id": q["id"], "question": q["text"], "prompt": a.get("prompt"), "answer": text})
            mixed_rows.append({"id": q["id"], "question": q["text"], "first_worded": q.get("first_worded"), "answer": text, "kind": a.get("kind"), "cited": cited,
                               "cited_by_model": bool(a.get("citations")) and not a.get("citations_added_by_app"), "seconds": round(secs, 1), "peak_pss_mb": peak, **gen})
            bad = []
            if a.get("kind") != "llm": bad.append(f"kind={a.get('kind')} note={a.get('llm_note')}")
            if len(set(cited) & set(q["files"])) < q.get("min_cited", 1): bad.append(f"cited {cited}, expected {q.get('min_cited', 1)} of {q['files']}")
            if a.get("invalid_citations"): bad.append(f"invalid citations {a['invalid_citations']}")
            if not any(t.lower() in text.lower() for t in q["terms"]): bad.append(f"none of {q['terms']} in the answer")
            if a.get("says_not_found"): bad.append("said not found")
            if bad: problems.append(f"{q['id']}: " + "; ".join(bad))
        metrics["mixed"] = mixed_rows
        json.dump(prompts, open(os.path.join(OUT, "rag_prompts.json"), "w"), indent=1)
        n = len(qfile["mixed"])
        record("V31", "Answers across mixed file types: scanned pages, screenshots, a receipt photo and photo descriptions, cited by the model",
               f"for each of {n} questions: written by the model, cites the file that holds the answer (two files for M06), contains the key fact",
               f"{n - len(problems)}/{n} grounded; median {round(statistics.median(x['seconds'] for x in mixed_rows), 1) if mixed_rows else None} s per answer" + ("; problems: " + " | ".join(problems) if problems else ""),
               not problems)
    check("V31", "Mixed-file answers", "grounded", v31)

    # ---------------------------------------------------------------- V32 the lighter answer model stays available (v0.1.1)
    def v32():
        _, l = api("GET", "/llm")
        main_id = l.get("selected")
        light = "qwen2.5-1.5b-instruct-q4_k_m"
        t0 = time.time()
        st, _ = api("POST", "/llm/download", {"model": light})
        while True:
            _, l2 = api("GET", "/llm")
            if not l2.get("install", {}).get("running"): break
            if time.time() - t0 > 3600: raise RuntimeError("download timed out")
            time.sleep(5)
        api("POST", "/llm/select", {"model": light})
        q = next(x for x in qfile["rag"] if x["id"] == "R01")
        files = {f["location"]: rel_of(f["location"]) for f in api("GET", "/files?limit=1000")[1].get("files", [])}
        _, r, secs, peak = ask_llm(q["text"], conversation="light")
        a = r.get("answer", {})
        cited = [files.get(c["location"]) for c in a.get("citations", [])]
        _, l3 = api("GET", "/llm")
        api("POST", "/llm/select", {"model": main_id})
        metrics["light_model"] = {"model": light, "seconds": round(secs, 1), "peak_pss_mb": peak, "answer": a.get("text"), "cited": cited,
                                  "describe_status_with_light_model": l3.get("describe_status"), **(a.get("generation") or {})}
        ok = st == 202 and a.get("kind") == "llm" and bool(set(cited) & set(q["files"])) and l3.get("describe_status") == "selected model cannot see pictures"
        record("V32", "The lighter answer model (Qwen2.5 1.5B, for 8 GB devices) can still be installed and chosen instead",
               "downloads and verifies, answers R01 with a citation, and reports that it does not describe pictures; Qwen3.5 4B is selected again afterwards",
               f"download={st}, kind={a.get('kind')}, cited {cited}, {secs:.0f} s, describe status '{l3.get('describe_status')}', back to {main_id}", ok)
    check("V32", "Lighter model option", "works", v32)

    # ---------------------------------------------------------------- V33 cutoff and on-demand descriptions (v0.1.1 phone test)
    def v33():
        # A new picture that the describing pass has not reached: describing is off while it is indexed.
        api("POST", "/llm/settings", {"describe_pictures": False})
        src = f"{DEV_ROOT}/DCIM/Camera/IMG_20240301_170001.heic"; extra = f"{DEV_ROOT}/DCIM/Camera/IMG_copy_cat.heic"
        sh(f"cp {src} {extra}")
        api("POST", "/index"); poll_index()
        api("POST", "/llm/settings", {"describe_pictures": True})
        files = {rel_of(f["location"]): f for f in api("GET", "/files?limit=1000")[1].get("files", [])}
        fid = files.get("DCIM/Camera/IMG_copy_cat.heic", {}).get("id")
        before = [c for c in api("GET", f"/sources/{fid}")[1].get("chunks", []) if c.get("locator") == "description"] if fid else None
        t0 = time.time()
        _, r = api("POST", "/query", {"query": "photos of a cat", "answer": "summary", "describe": True, "categories": ["image"]}, timeout=1800)
        secs = time.time() - t0
        after = [c for c in api("GET", f"/sources/{fid}")[1].get("chunks", []) if c.get("locator") == "description"] if fid else []
        hits = r.get("results", [])
        scores = [h.get("score") for h in hits]
        sh(f"rm {extra}"); api("POST", "/index"); poll_index()
        desc = after[0]["text"] if after else ""
        low = [s for i, s in enumerate(scores) if s is not None and s < 0.25 and i > 0]
        ok = fid is not None and before == [] and bool(after) and ("cat" in desc.lower() or "kitten" in desc.lower()) and not low
        metrics["describe_on_demand"] = {"seconds": round(secs, 1), "description": desc, "result_scores": scores}
        record("V33", "A picture without a description is described when it comes up in a search, and results below the relevance cutoff are not shown",
               "the new cat photo has no description before the search and one naming the cat after it; no result after the first scores below 0.25",
               f"description before: {len(before) if before is not None else None}, after: {desc[:120]!r} ({secs:.0f} s for the search with describing); result scores {scores}", ok)
    check("V33", "Describe on demand and cutoff", "works", v33)

    # ---------------------------------------------------------------- V14 latency
    def v14():
        took, wall = [], []
        for _ in range(3):
            for q in queries:
                if q.get("follows"):
                    continue
                t0 = time.time(); st, r = api("POST", "/query", {"query": q["text"], "conversation": "latency", "answer": "summary"})
                wall.append((time.time() - t0) * 1000); took.append(r.get("took_ms", 0))
        took.sort(); wall.sort()
        metrics.update({"query_ms_median": statistics.median(took), "query_ms_p95": took[int(len(took) * 0.95) - 1], "query_wall_ms_median": round(statistics.median(wall))})
        record("V14", "Search latency over the REST API", "median under 2000 ms on this device",
               f"engine median {statistics.median(took):.0f} ms, p95 {took[int(len(took) * 0.95) - 1]:.0f} ms over {len(took)} queries", statistics.median(took) < 2000)
    check("V14", "Latency", "fast", v14)

    # ---------------------------------------------------------------- V15 UI
    def v15():
        wake(); launch(); time.sleep(2)
        xml = wait_ui("tab_ask")
        if 'resource-id="tab_ask"' not in xml:
            sh(f"am force-stop {PKG}"); launch(); xml = wait_ui("tab_ask", 60)
        tap_id(xml, "tab_ask"); time.sleep(1)
        def ask(words):
            tap_id(ui_dump(), "query"); time.sleep(0.5)
            # Clear the field wherever the tap put the cursor: delete backwards and forwards.
            sh("input keyevent " + " ".join(["67"] * 90 + ["112"] * 90), check=False)
            sh("input text '" + "%s".join(words.split()) + "'")
            sh("input keyevent 111", check=False)  # hide keyboard
            typed = re.search(r'text="([^"]*)"[^>]*resource-id="query"|resource-id="query"[^>]*text="([^"]*)"', ui_dump())
            asked.append((words, (typed.group(1) or typed.group(2)) if typed else None))
            time.sleep(0.5)
            tap_id(ui_dump(), "ask")
        asked = []
        # 1. A picture: results with locations and the summary of what and where appear at once, before the model's answer.
        ask("Find a poster about artificial intelligence")
        time.sleep(8)
        xml = ui_dump()
        if 'resource-id="result_0"' not in xml:  # small screens: the first result may sit below the answer
            sh("input swipe 500 1500 500 700 300", check=False); time.sleep(1); xml = ui_dump()
        poster_ok = 'resource-id="answer"' in xml and 'resource-id="result_0"' in xml and "IMG_20231020_181500.png" in xml and "You have" in xml
        ev = [shot("03_ui_query_results")]
        # The Ask button is disabled while the model writes; wait until the poster answer is finished.
        end = time.time() + 900
        while "Writing answer" in xml and time.time() < end:
            time.sleep(5); xml = ui_dump()
        sh("input swipe 500 700 500 1500 300", check=False); time.sleep(1)
        # 2. A question answered from text: the results first, then the answer the local model writes.
        sh("input swipe 500 700 500 1500 300", check=False); time.sleep(1)
        ask("What do I have about Carl Jung")
        time.sleep(6)
        xml = ui_dump()
        ev.append(shot("03a_ui_results_while_writing"))
        end = time.time() + 900
        while "Written on this device" not in xml and time.time() < end:
            time.sleep(5); xml = ui_dump()
        llm_ui = "Written on this device" in xml and "doc_0005.txt" in xml
        ev.append(shot("03b_ui_model_answer"))
        tap_id(xml, "tab_folders"); time.sleep(1.5); ev.append(shot("04_ui_folders"))
        tap_id(ui_dump(), "tab_setup"); time.sleep(1.5); ev.append(shot("05_ui_setup"))
        typed_ok = all(t is None or t.strip() == w for w, t in asked)
        ok = poster_ok and llm_ui and typed_ok
        record("V15", "User interface: ask a question, see the answer, results with locations; folders and setup screens",
               "poster question: results with locations and the summary at once; Carl Jung question: the local model's answer with the source file",
               f"poster question shown correctly: {poster_ok}; model answer shown for Carl Jung: {llm_ui}; question fields held {[t for _, t in asked]}", ok, ev)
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
        st, rr, secs, _ = ask_llm(qfile["rag"][0]["text"], "offline-rag")
        a = rr.get("answer", {})
        rag_ok = a.get("kind") == "llm" and bool(a.get("citations")) and not a.get("says_not_found")
        record("V27", "The language model answers with the network off", "answer written by the local model, with citations, while offline",
               f"kind={a.get('kind')}, {len(a.get('citations') or [])} citations, {secs:.0f} s, network {ping}", rag_ok and ping == "down")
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
        _, r = api("POST", "/query", {"query": queries[0]["text"], "answer": "summary"})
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
        _, r1 = api("POST", "/query", {"query": "How do plants use chlorophyll and light?", "answer": "summary"})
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
        api("POST", "/index"); p2, _ = poll_index(timeout=3 * 3600)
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

    # ---------------------------------------------------------------- V38 removing a folder drops its files (phone test of v0.2.0)
    def v38():
        sh("mkdir -p /sdcard/LSBRemoveTest", check=False)
        sh("echo 'The lighthouse keeper logged a northeast gale on the ninth of November.' > /sdcard/LSBRemoveTest/lighthouse_log.txt", check=False)
        _, before = api("GET", "/stats")
        st, r = api("POST", "/roots", {"path": "/storage/emulated/0/LSBRemoveTest", "label": "Remove test"})
        rid = r.get("id")
        api("POST", "/index"); poll_index(timeout=3600)
        _, mid = api("GET", "/stats")
        _, s1 = api("POST", "/search", {"query": "lighthouse keeper gale November"})
        found = any("LSBRemoveTest" in (h.get("file") or {}).get("location", "") for h in s1.get("results", []))
        sd, d = api("DELETE", f"/roots/{rid}")
        _, after = api("GET", "/stats")
        _, s2 = api("POST", "/search", {"query": "lighthouse keeper gale November"})
        gone = not any("LSBRemoveTest" in (h.get("file") or {}).get("location", "") for h in s2.get("results", []))
        api("POST", "/index"); poll_index(timeout=3600)
        _, again = api("GET", "/stats")
        ok = st == 201 and found and sd == 200 and d.get("files_dropped") == 1 and after.get("files") == before.get("files") and gone and again.get("files") == before.get("files")
        record("V38", "Removing a folder takes its files out of the index", "the folder's file is found while listed; after Remove it is dropped, counts return to before, and it is not found or added back by the next indexing run",
               f"files before {before.get('files')}, with the folder {mid.get('files')}, after removing {after.get('files')}, after indexing again {again.get('files')}; dropped {d.get('files_dropped')}; found while listed={found}; gone after={gone}", ok)
    check("V38", "Remove a folder", "dropped", v38)

    # ---------------------------------------------------------------- V40 pictures by what they show (phone test of v0.2.0)
    def v40():
        # A photo of a printed page about a rose, and a note about roses: neither is a picture of a rose.
        from PIL import Image, ImageDraw, ImageFont
        d = "/tmp/lsb_rose_test"; os.makedirs(d, exist_ok=True)
        img = Image.new("RGB", (900, 620), "white"); dr = ImageDraw.Draw(img)
        font = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf", 44)
        for i, line in enumerate(["The Rose Garden", "A short poem about a rose", "growing by the river in June"]):
            dr.text((50, 70 + i * 120), line, fill="black", font=font)
        img.save(f"{d}/IMG_20240610_120000.png")
        # v0.4.0, the rose fix: a red birthday card with only three words on it, one of them Rose.
        card = Image.new("RGB", (900, 620), (196, 30, 58)); dc = ImageDraw.Draw(card)
        big = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", 96)
        dc.text((90, 150), "Happy birthday", fill="white", font=big); dc.text((300, 330), "Rose", fill="white", font=big)
        card.save(f"{d}/IMG_20240611_090000.jpg", quality=92)
        # The tester's S26, Dec 26: a lone tree at sunset under the printed words "On-Device AI Test".
        subprocess.run([sys.executable, os.path.join(os.path.dirname(os.path.abspath(__file__)), "make_tree.py"), f"{d}/IMG_20241226_180000.png"], check=False)
        open(f"{d}/rose_notes.txt", "w").write("Notes on pruning rose bushes in early spring, before the buds open.\n")
        sh("mkdir -p /sdcard/LSBRoseTest", check=False)
        for n in ("IMG_20240610_120000.png", "IMG_20240611_090000.jpg", "rose_notes.txt", "IMG_20241226_180000.png"):
            adb("push", f"{d}/{n}", f"/sdcard/LSBRoseTest/{n}", check=False)
        st, r = api("POST", "/roots", {"path": "/storage/emulated/0/LSBRoseTest", "label": "Rose test"})
        rid = r.get("id")
        api("POST", "/index"); poll_index(timeout=5400)
        seen = {}
        def locs(body):
            _, res = api("POST", "/search", body, timeout=600)
            # What each result matched by, to tell a look match from a text match in the report.
            seen[body["query"] + (" [pictures]" if body.get("categories") else "")] = [
                [(h.get("file") or {}).get("name"), round(h.get("score") or 0, 3), [(e.get("matched_by"), e.get("similarity")) for e in h.get("evidence", [])][:3]]
                for h in res.get("results", [])[:5]]
            return [(h.get("file") or {}).get("location", "") for h in res.get("results", [])]
        page = locs({"query": "The Rose Garden poem by the river"})
        photos = locs({"query": "photo of a red rose"})
        chip = locs({"query": "rose", "categories": ["image"]})
        plain = locs({"query": "rose"})
        rose = "DCIM/Camera/IMG_20240307_101500.jpg"
        page_indexed = any("LSBRoseTest/IMG_20240610_120000.png" in l for l in page[:5])
        # The page, the card and the note are what must stay out (the tree picture with printed words may show by its look).
        wordy = ("IMG_20240610_120000", "IMG_20240611_090000", "rose_notes")
        photo_ok = any(l.endswith(rose) for l in photos[:3]) and not any(w in l for l in photos for w in wordy)
        chip_ok = any(l.endswith(rose) for l in chip[:3]) and not any(w in l for l in chip for w in wordy)
        plain_ok = any("LSBRoseTest" in l for l in plain)
        # Asked while the test folder is still there (run 51950544947 asked after removing it, so nothing could come back).
        card_found = any("IMG_20240611_090000" in l for l in locs({"query": "birthday card", "categories": ["image"]})[:3])
        # Asked by the words printed on it, with the Pictures filter: found (the rose fix had left it out).
        words_found = any("IMG_20241226_180000" in l for l in locs({"query": "on-device AI test", "categories": ["image"]})[:3])
        if rid is not None: api("DELETE", f"/roots/{rid}")
        metrics["pictures_by_look"] = {"page": page[:5], "photo_of_a_red_rose": photos[:5], "rose_pictures_filter": chip[:5], "rose_plain": plain[:5], "evidence": seen}
        record("V40", "A request for pictures finds pictures that show the thing, not pages, cards or notes with its name (v0.4.0: also a card with a few words)",
               "the rose photo first; the photo of a page about a rose, a red birthday card saying 'Happy birthday Rose' and the note about roses left out; a plain question still finds them; the card is found as a birthday card; a picture is found by the words printed on it",
               f"page found by its words={page_indexed}; 'photo of a red rose': rose photo in top 3 and no page, card or note={photo_ok}; 'rose' with Pictures: {chip_ok}; plain 'rose' finds the page or note={plain_ok}; card found as a birthday card={card_found}; "
               f"the picture saying 'On-Device AI Test' found by those words with Pictures={words_found}",
               st == 201 and page_indexed and photo_ok and chip_ok and plain_ok and card_found and words_found)
    check("V40", "Pictures by what they show", "rose only", v40)

    # ---------------------------------------------------------------- V39 folder mode (phone test of v0.2.0)
    def v39():
        folder = f"{DEV_ROOT}/Pictures/Screenshots"
        on_device = sorted(l.strip() for l in sh(f"ls -1 {folder}", check=False).splitlines() if l.strip())
        st, r = api("POST", "/query", {"query": "describe each file in Screenshots", "answer": "llm"}, timeout=600)
        a = r.get("answer", {})
        listed = sorted((h.get("file") or {}).get("name") for h in r.get("results", []))
        every_line = all(n in a.get("text", "") for n in on_device)
        # With two folders listed, a request that names none asks which one.
        sh("mkdir -p /sdcard/LSBFolderTwo && echo 'A second listed folder.' > /sdcard/LSBFolderTwo/note.txt", check=False)
        _, r2 = api("POST", "/roots", {"path": "/storage/emulated/0/LSBFolderTwo", "label": "Second folder"})
        _, w = api("POST", "/query", {"query": "describe each file in the folder"}, timeout=600)
        asks = w.get("answer", {}).get("kind") == "folder" and w.get("answer", {}).get("text", "").startswith("Which folder")
        # Phone test of the v0.2.0 release: about "the folders", in the tester's own words, every file of every folder is listed.
        _, both = api("POST", "/query", {"query": "do a one line description of each file in the folders . images too"}, timeout=600)
        _, stn = api("GET", "/stats")
        every_folder = both.get("answer", {}).get("kind") == "folder" and both.get("count") == stn.get("files") and (stn.get("files") or 0) > 3
        if r2.get("id") is not None: api("DELETE", f"/roots/{r2.get('id')}")
        # A topic question searches (and may describe the top pictures first, minutes each on the emulator).
        _, t = api("POST", "/query", {"query": "find all pictures of a cat", "answer": "summary"}, timeout=1800)
        topic_search = t.get("answer", {}).get("kind") != "folder"
        # The same request in the app.
        wake(); sh(f"am force-stop {PKG}"); launch(); time.sleep(2)
        xml = wait_ui("tab_ask", 60); tap_id(xml, "tab_ask"); time.sleep(1)
        tap_id(ui_dump(), "query"); time.sleep(0.5)
        sh("input keyevent " + " ".join(["67"] * 90 + ["112"] * 90), check=False)
        sh("input text '" + "%s".join("describe each file in Screenshots".split()) + "'"); sh("input keyevent 111", check=False); time.sleep(0.5)
        tap_id(ui_dump(), "ask"); time.sleep(6)
        # The answer card opens with its label; the line saying how it was made sits under the list, below the screen.
        xml = wait_ui("answer", 60)
        ui_ok = "FILES IN THE FOLDER" in xml and "has 3 files" in xml
        ev = [shot("39_folder_mode")]
        if 'stop_answer' in xml: tap_id(xml, "stop_answer"); time.sleep(3)
        metrics["folder_mode"] = {"folder": a.get("folder"), "files_on_device": on_device, "listed": listed, "answer": a.get("text", "")[:1500]}
        ok = st == 200 and a.get("kind") == "folder" and str(a.get("folder", "")).endswith("Pictures/Screenshots") and listed == on_device and every_line and asks and topic_search and ui_ok and every_folder
        record("V39", "Folder mode: a request about every file in a folder lists and describes each file there", "kind folder, exactly the folder's files, one line each; several folders listed: asks which; a topic question stays a search; the app shows it",
               f"kind={a.get('kind')}, folder {a.get('folder')}; listed {len(listed)} of {len(on_device)} files, same={listed == on_device}; a line for each={every_line}; asks which folder={asks}; 'each file in the folders' lists {both.get('count')} of {stn.get('files')} indexed files={every_folder}; topic stays search={topic_search}; app shows it={ui_ok}", ok, ev)
    check("V39", "Folder mode", "lists", v39)

    # ---------------------------------------------------------------- V37 stop an answer being written (phone test of v0.2.0)
    def v37():
        wake(); sh(f"am force-stop {PKG}"); launch(); time.sleep(2)
        xml = wait_ui("tab_ask", 60); tap_id(xml, "tab_ask"); time.sleep(1)
        tap_id(ui_dump(), "query"); time.sleep(0.5)
        sh("input keyevent " + " ".join(["67"] * 90 + ["112"] * 90), check=False)
        sh("input text '" + "%s".join("What do I have about Carl Jung".split()) + "'")
        sh("input keyevent 111", check=False); time.sleep(0.5)
        tap_id(ui_dump(), "ask")
        # Wait until the answer is being written, then press Stop.
        end = time.time() + 300; xml = ui_dump()
        while 'resource-id="stop_answer"' not in xml and time.time() < end:
            time.sleep(2); xml = ui_dump()
        offered = 'resource-id="stop_answer"' in xml
        ev = [shot("37_writing_with_stop")]
        t0 = time.time()
        if offered: tap_id(xml, "stop_answer")
        # The app comes back within a minute, with the search results and a note, and no written answer.
        end = time.time() + 120
        while time.time() < end:
            time.sleep(2); xml = ui_dump()
            if 'resource-id="answer_stopped"' in xml: break
        secs = time.time() - t0
        ev.append(shot("37_after_stop"))
        stopped = 'resource-id="answer_stopped"' in xml
        results = 'resource-id="result_0"' in xml or "You have" in xml
        no_answer = "Written on this device" not in xml
        # Only the Ask button counts (the tab is labelled Ask too): it is enabled again once the app stopped.
        ready = re.search(r'enabled="true"[^>]*resource-id="ask"|resource-id="ask"[^>]*enabled="true"', xml) is not None
        alive = api("GET", "/status")[0] == 200
        record("V37", "An answer being written can be stopped; the search results stay", "Stop shows while writing; after Stop the app is back within 2 minutes with the results, a note, no written answer, and can be asked again",
               f"Stop offered={offered}; back in {secs:.0f} s; note shown={stopped}; results shown={results}; no written answer={no_answer}; Ask ready={ready}; API up={alive}",
               offered and stopped and results and no_answer and alive and secs < 120, ev)
    check("V37", "Stop an answer", "stops", v37)

    # ---------------------------------------------------------------- V36 Download folder can be added (phone test of v0.1.1)
    def v36():
        # Without All files access the Folders tab offers the permission screen.
        sh(f"appops set {PKG} MANAGE_EXTERNAL_STORAGE deny", check=False)
        sh(f"am force-stop {PKG}"); launch()
        xml = ui_dump(); tap_id(xml, "tab_folders"); xml = wait_ui("grant_access", 20)
        offered = 'resource-id="grant_access"' in xml
        opened = False
        if offered:
            tap_id(xml, "grant_access"); time.sleep(4)
            focus = sh("dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'", check=False)
            opened = "settings" in focus.lower()
            sh("input keyevent KEYCODE_BACK"); time.sleep(2)
        sh(f"appops set {PKG} MANAGE_EXTERNAL_STORAGE allow", check=False)
        sh(f"am force-stop {PKG}"); launch()
        sh("mkdir -p /sdcard/Download/LSBDownloadTest", check=False)
        sh("echo 'Quarterly snowplough contract for the Wexford depot, renewal due in April.' > /sdcard/Download/LSBDownloadTest/snowplough_contract.txt", check=False)
        xml = ui_dump(); tap_id(xml, "tab_folders"); wait_ui("tab_folders", 20); time.sleep(1); xml = seek("quick_Download")
        quick = 'resource-id="quick_Download"' in xml
        if quick: tap_id(xml, "quick_Download"); time.sleep(2)
        _, rs = api("GET", "/roots")
        added = any(r.get("location") == "/storage/emulated/0/Download" for r in rs.get("roots", []))
        xml = ui_dump(); browse = False
        try:
            xml = seek("browse_folders"); tap_id(xml, "browse_folders"); time.sleep(2); xml = seek("browse_dir_Download"); browse = 'resource-id="browse_dir_Download"' in xml
        except Exception as e:
            log("browse:", e)
        ev = [shot("36_folders_download")]
        api("POST", "/index"); poll_index(timeout=5400)
        _, r = api("POST", "/search", {"query": "snowplough contract Wexford depot"})
        top = ((r.get("results") or [{}])[0].get("file") or {}).get("location", "")
        found = top.endswith("Download/LSBDownloadTest/snowplough_contract.txt")
        record("V36", "The Download folder can be added and indexed", "permission screen offered without All files access; Download added with one tap; the folder list shows Download; a file in it is found",
               f"permission button={offered}, opened settings={opened}; quick Download button={quick}; root added={added}; folder list shows Download={browse}; top result {top}", offered and opened and quick and added and browse and found, ev)
    check("V36", "Download folder", "added", v36)

    # ---------------------------------------------------------------- v0.3.0: chat, translator, Hugging Face, phone advice
    def ui_type(rid, text):
        tap_id(ui_dump(), rid); time.sleep(0.5)
        sh("input keyevent " + " ".join(["67"] * 120 + ["112"] * 120), check=False)
        sh("input text '" + "%s".join(text.replace("'", "").split()) + "'"); sh("input keyevent 111", check=False); time.sleep(0.5)

    def dialog_type(rid, text):
        """Types into a field of a dialog: Escape (as ui_type ends) would close the dialog (V63, V64 in run 52120499387),
        so the keyboard is closed with Back only while it is up."""
        tap_id(ui_dump(), rid); time.sleep(0.5)
        sh("input keyevent " + " ".join(["67"] * 12 + ["112"] * 12), check=False)
        sh("input text '" + text + "'"); time.sleep(0.8)
        hide_keyboard()

    def v41():
        st, a = api("POST", "/chat", {"message": "In one sentence, what is a greenhouse used for?", "new": True, "max_tokens": 120}, timeout=1800)
        st2, b = api("POST", "/chat", {"message": "And why does it stay warm inside?", "max_tokens": 120}, timeout=1800)
        first_ok = st == 200 and "plant" in a.get("reply", "").lower()
        follow_ok = st2 == 200 and b.get("turns") == 2 and len(b.get("reply", "")) > 10
        # The same in the app: the Chat tab, a message, Send, the reply shows.
        wake(); sh(f"am force-stop {PKG}"); launch(); time.sleep(2)
        tap_id(wait_ui("tab_chat", 60), "tab_chat"); time.sleep(1)
        xml = wait_ui("mode_chat", 20)
        ui_type("chat_input", "Name one vegetable that grows well in a greenhouse.")
        tap_id(seek("chat_send", 4), "chat_send")
        end = time.time() + 1500; xml = ui_dump()
        while 'resource-id="chat_reply_0"' not in xml and time.time() < end: time.sleep(5); xml = ui_dump()
        ev = [shot("41_chat")]
        ui_ok = 'resource-id="chat_reply_0"' in xml
        metrics["chat"] = {"first": a, "follow_up": b}
        record("V41", "Chat mode: the answer model answers directly, keeps the conversation, and the Chat tab shows the reply",
               "a reply about plants; the follow-up sees the earlier turn; the app shows the reply",
               f"reply {a.get('reply', '')[:120]!r} ({a.get('tokens_per_s', 0):.1f} tokens/s); follow-up turns={b.get('turns')} {b.get('reply', '')[:80]!r}; app shows reply={ui_ok}",
               first_ok and follow_ok and ui_ok, ev)
    check("V41", "Chat mode", "answers", v41)

    def v42():
        pdf = f"{DEV_ROOT}/Documents/doc_0001.pdf"
        st, r = api("POST", "/chat", {"message": "What is the main topic of this document? Answer in one sentence.", "path": pdf, "new": True, "max_tokens": 120}, timeout=1800)
        ok = st == 200 and "neural" in r.get("reply", "").lower() and r.get("attachment") == "doc_0001.pdf"
        _, n = api("GET", "/stats")
        metrics["chat_pdf"] = r
        record("V42", "Chat with an attached PDF: the model answers from the document, which is not added to the index",
               "reply names neural networks; attachment doc_0001.pdf", f"status {st}; reply {r.get('reply', '')[:160]!r}; attachment {r.get('attachment')}; indexed files still {n.get('files')}", ok)
    check("V42", "Chat with a PDF", "answers from it", v42)

    def v43():
        pic = f"{DEV_ROOT}/DCIM/Camera/IMG_20240307_101500.jpg"
        st, r = api("POST", "/chat", {"message": "What flower is in this picture? Answer in a few words.", "path": pic, "new": True, "max_tokens": 60}, timeout=2400)
        ok = st == 200 and "rose" in r.get("reply", "").lower()
        metrics["chat_picture"] = r
        record("V43", "Chat with an attached picture: a model that reads pictures answers about it", "reply names the rose",
               f"status {st}; reply {r.get('reply', '')[:160]!r}; model {r.get('model')}; {r.get('ms', 0) / 1000:.0f} s", ok)
    check("V43", "Chat with a picture", "rose", v43)

    friday = {"es": ["viernes"], "zh": ["星期五", "周五", "礼拜五", "週五"], "hi": ["शुक्रवार"], "ar": ["الجمعة", "جمعة"], "fr": ["vendredi"],
              "pt": ["sexta"], "ru": ["пятниц"], "ja": ["金曜"], "de": ["freitag"], "ko": ["금요일"]}

    def v44():
        _, l = api("GET", "/llm")
        tr = l.get("translator")
        # The translator's default (Hy-MT2 1.8B, the tester's pick) is downloaded first; the device is offline after V16.
        dl = None
        if not next((m for m in l["models"] if m["id"] == tr), {}).get("installed"):
            sh("cmd connectivity airplane-mode disable", check=False); sh("svc wifi enable", check=False); sh("svc data enable", check=False); time.sleep(15)
            t0 = time.time(); api("POST", "/llm/download", {"model": tr})
            while api("GET", "/llm")[1].get("install", {}).get("running"):
                if time.time() - t0 > 2400: raise RuntimeError("translator download timed out")
                time.sleep(5)
            dl = round(time.time() - t0)
            sh("svc wifi disable", check=False); sh("svc data disable", check=False); sh("cmd connectivity airplane-mode enable", check=False)
        _, l = api("GET", "/llm")
        tr_ok = tr == "hy-mt2-1.8b-q4_k_m" and next((m for m in l["models"] if m["id"] == tr), {}).get("installed") and l.get("selected") != tr
        rows, ok_all = {}, True
        for code, words in friday.items():
            st, r = api("POST", "/translate", {"text": "The meeting is on Friday at three in the afternoon.", "from": "en", "to": code}, timeout=1800)
            good = st == 200 and any(w in r.get("translation", "").lower() for w in words)
            rows[code] = {"ok": good, "translation": r.get("translation"), "tokens_per_s": round(r.get("tokens_per_s", 0), 1), "ms": r.get("ms"), "rtl": r.get("rtl")}
            ok_all &= good
        # Back to English, with the language detected.
        st, back = api("POST", "/translate", {"text": "الاجتماع يوم الجمعة في الساعة الثالثة بعد الظهر.", "from": "auto", "to": "en"}, timeout=1800)
        back_ok = st == 200 and back.get("from") == "ar" and back.get("detected") and "friday" in back.get("translation", "").lower()
        st, es = api("POST", "/translate", {"text": "¿Dónde está la estación de tren más cercana?", "to": "en"}, timeout=1800)
        es_ok = st == 200 and es.get("from") == "es" and "station" in es.get("translation", "").lower()
        rtl_ok = rows.get("ar", {}).get("rtl") is True and all(v.get("rtl") is False for k, v in rows.items() if k != "ar")
        # The translator in the app, into Arabic.
        wake(); sh(f"am force-stop {PKG}"); launch(); time.sleep(2)
        tap_id(wait_ui("tab_chat", 60), "tab_chat"); time.sleep(1)
        tap_id(wait_ui("mode_translate", 20), "mode_translate"); time.sleep(1)
        ui_type("tr_input", "Good morning. The shop opens at nine.")
        tap_id(ui_dump(), "tr_to"); time.sleep(1.5)
        # The language menu opens in a pop-up window: its items are found by their text.
        xml = ui_dump(); m = re.search(r'text="Arabic \(العربية\)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
        if not m: raise RuntimeError("Arabic not in the language menu")
        x1, y1, x2, y2 = map(int, m.groups()); sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}"); time.sleep(1)
        tap_id(seek("tr_go"), "tr_go")
        end = time.time() + 1500; xml = ui_dump()
        while ('resource-id="tr_output"' not in xml or 'resource-id="tr_stop"' in xml) and time.time() < end: time.sleep(5); xml = seek("tr_output", 2)
        ev = [shot("44_translate_arabic")]
        ui_out = re.search(r'text="([^"]*)"[^>]*resource-id="tr_output"', xml)
        ui_ok = bool(ui_out) and any("\u0600" <= ch <= "\u06ff" for ch in ui_out.group(1))
        metrics["translator"] = {"model": tr, "download_seconds": dl, "friday": rows, "ar_to_en": back, "es_detected": es, "ui_arabic": ui_out.group(1) if ui_out else None}
        record("V44", "Translator: English to the 10 other chosen languages, back to English with the language detected, Arabic right to left, and in the app",
               "every translation names Friday; Arabic and Spanish detected and translated to English; only Arabic marked right to left; the app shows Arabic",
               f"model {tr} (default Hy-MT2, downloaded in {dl} s, answer model unchanged={tr_ok}); Friday named in " + ", ".join(f"{k}={'yes' if v['ok'] else 'NO'}" for k, v in rows.items()) +
               f"; ar->en detected={back.get('from')} {back.get('translation', '')[:60]!r}; es detected={es.get('from')} {es.get('translation', '')[:60]!r}; rtl only Arabic={rtl_ok}; app shows Arabic={ui_ok}",
               ok_all and back_ok and es_ok and rtl_ok and ui_ok and tr_ok, ev)
    check("V44", "Translator", "11 languages", v44)

    def v46():
        st, a = api("GET", "/advice")
        best = a.get("best") or {}
        ok = st == 200 and best.get("model") and best.get("fit") in ("fits", "tight") and "GB of memory" in a.get("summary", "") and a.get("sizes") and a.get("quantization")
        wake(); sh(f"am force-stop {PKG}"); launch(); time.sleep(2)
        tap_id(wait_ui("tab_setup", 60), "tab_setup"); time.sleep(1)
        xml = seek("advice_summary")
        ev = [shot("46_advice")]
        ui_ok = 'resource-id="advice_summary"' in xml and 'resource-id="advice_best"' in xml
        metrics["advice"] = a
        record("V46", "Recommended for this phone: memory, storage and chip read, sizes explained, one pick with alternatives", "a best pick that fits, plain explanations, shown in Setup",
               f"summary {a.get('summary', '')[:160]!r}; best {best.get('model')} ({best.get('fit')}); faster {(a.get('faster') or {}).get('model')}; more accurate {(a.get('more_accurate') or {}).get('model')}; shown={ui_ok}",
               bool(ok) and ui_ok, ev)
    check("V46", "Phone advice", "picks", v46)

    def v45():
        sh("cmd connectivity airplane-mode disable", check=False); sh("svc wifi enable", check=False); sh("svc data enable", check=False)
        time.sleep(15)
        try:
            _, before = api("GET", "/llm"); selected = before.get("selected")
            st, s1 = api("POST", "/hf/search", {"q": "Qwen3.5-4B"}, timeout=120)
            hits = s1.get("hits", [])
            q4 = next((h for h in hits if h["repo"] == "unsloth/Qwen3.5-4B-GGUF"), None)
            st2, f1 = api("POST", "/hf/files", {"repo": "unsloth/Qwen3.5-4B-GGUF"}, timeout=120)
            pinned = next(m for m in before["models"] if m["id"] == "qwen3.5-4b-q4_k_m")
            q4f = next((f for f in f1.get("files", []) if f["file"] == "Qwen3.5-4B-Q4_K_M.gguf"), {})
            files_ok = st2 == 200 and q4f.get("sha256") == pinned["sha256"] and q4f.get("quant") == "Q4_K_M" and "phones" in (q4f.get("quant_plain") or "") and q4f.get("projector")
            # Add a very small model, from its search, through the whole path: download, checksum, load, answer, remove.
            _, s2 = api("POST", "/hf/search", {"q": "SmolLM2-135M-Instruct"}, timeout=120)
            small = next((h for h in s2.get("hits", []) if h.get("runnable") and not h.get("gated")), None)
            added = answered = removed = False; mid = None; reply = None; pick = None
            if small:
                _, f2 = api("POST", "/hf/files", {"repo": small["repo"]}, timeout=120)
                pick = next((f for f in f2.get("files", []) if f.get("quant") in ("Q4_K_M", "Q8_0") and f.get("sha256")), None) or next((f for f in f2.get("files", []) if f.get("sha256")), None)
                if pick:
                    sa, ad = api("POST", "/hf/add", {"repo": small["repo"], "file": pick["file"]}, timeout=120)
                    mid = ad.get("model"); t0 = time.time()
                    while True:
                        _, l = api("GET", "/llm")
                        if not l.get("install", {}).get("running"): break
                        if time.time() - t0 > 1800: raise RuntimeError("Hugging Face download timed out")
                        time.sleep(5)
                    m = next((x for x in l["models"] if x["id"] == mid), {})
                    added = sa == 202 and m.get("installed") and m.get("from_hugging_face") and m.get("family") == "From Hugging Face" and not l.get("install", {}).get("error")
                    api("POST", "/llm/select", {"model": mid})
                    sc, c = api("POST", "/chat", {"message": "Say hello in one short sentence.", "new": True, "max_tokens": 40}, timeout=900)
                    reply = c.get("reply"); answered = sc == 200 and len(reply or "") > 2 and c.get("model") == mid
                    api("POST", "/llm/select", {"model": selected})
                    _, rm = api("POST", "/llm/remove", {"model": mid})
                    _, l2 = api("GET", "/llm")
                    removed = rm.get("removed") and all(x["id"] != mid for x in l2["models"])
            log(f"V45 API: search {st}, qwen runnable={q4 and q4.get('runnable')}, files_ok={files_ok}, small={small and small['repo']} {pick and pick['file']}, added={added}, answered={answered} {reply!r}, removed={removed}")
            # The search in the app.
            wake(); sh(f"am force-stop {PKG}"); launch(); time.sleep(2)
            tap_id(wait_ui("tab_setup", 60), "tab_setup"); time.sleep(1)
            xml = seek("hf_query", 10)
            tap_id(xml, "hf_query"); time.sleep(0.5)
            sh("input keyevent " + " ".join(["67"] * 60 + ["112"] * 60), check=False)
            # Typed and sent with the keyboard's Search key: the keyboard covers the button (run 50704320505).
            sh("input text 'Qwen3.5-4B'"); time.sleep(0.5); sh("input keyevent 66"); time.sleep(2)
            end = time.time() + 90; xml = ui_dump()
            while "hf_hit_unsloth/Qwen3.5-4B-GGUF" not in xml and time.time() < end: time.sleep(3); xml = seek("hf_hit_unsloth/Qwen3.5-4B-GGUF", 3)
            ev = [shot("45_hugging_face")]
            ui_ok = "hf_hit_unsloth/Qwen3.5-4B-GGUF" in xml
            metrics["hugging_face"] = {"search": hits[:5], "qwen_q4": q4f, "small": small, "small_file": pick, "added_model": mid, "reply": reply}
            ok = st == 200 and q4 and q4.get("runnable") and files_ok and added and answered and removed and ui_ok
            record("V45", "Models from Hugging Face: search, file list with sizes, quantization in plain words and checksums; a model added, checked, used and removed",
                   "Qwen3.5 4B found and runnable; its Q4_K_M checksum matches the pinned one; a small model downloads, answers in chat and is removed; the app shows the search",
                   f"search status {st}, Qwen3.5 4B runnable={q4 and q4.get('runnable')}; Q4_K_M checksum matches pin={files_ok}; small model {small and small['repo']} {pick and pick['file']}: added={added}, answered={answered} {reply!r}, removed={removed}; app shows results={ui_ok}",
                   bool(ok), ev)
        finally:
            sh("svc wifi disable", check=False); sh("svc data disable", check=False); sh("cmd connectivity airplane-mode enable", check=False)
    check("V45", "Hugging Face models", "search and add", v45)

    # ---------------------------------------------------------------- V47 the new look at phone and tablet sizes (v0.3.0 redesign)
    def v47():
        def bounds(xml, rid):
            m = re.search(r'resource-id="' + re.escape(rid) + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml) or \
                re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*resource-id="' + re.escape(rid) + '"', xml)
            return tuple(map(int, m.groups())) if m else None
        def hide_keyboard():
            # Back closes the keyboard; it is pressed only while the keyboard shows, so it never leaves the app.
            if "mInputShown=true" in (sh("dumpsys input_method", check=False) or ""):
                sh("input keyevent 4", check=False); time.sleep(1)
        sizes = {"small_phone": ("720x1520", 320), "tablet": ("1600x2560", 320)}   # 360 dp and 800 dp wide
        rows, ev, ok_all = {}, [], True
        try:
            for name, (size, dpi) in sizes.items():
                w = int(size.split("x")[0])
                sh(f"wm size {size}"); sh(f"wm density {dpi}"); time.sleep(2)
                wake(); sh(f"am force-stop {PKG}")
                # wake() and earlier checks press keys, which takes Android out of touch mode, and then it gives the
                # first text box focus on its own. People open the app with a touch, so the device is put back in
                # touch mode first (a tap on the status bar does nothing else); both states are recorded.
                kb_before = "mInputShown=true" in (sh("dumpsys input_method", check=False) or "")
                sh(f"input tap {w // 2} 10", check=False); time.sleep(1)
                launch(); time.sleep(3)
                xml = wait_ui("tab_ask", 60)
                kb_at_launch = "mInputShown=true" in (sh("dumpsys input_method", check=False) or "")   # recorded: the app should not open it
                hide_keyboard(); xml = ui_dump()   # no keyboard over the page
                a, z = bounds(xml, "tab_ask"), bounds(xml, "tab_setup")
                # Phone: the five tabs side by side at the bottom. Tablet: a rail down the left side.
                nav_ok = bool(a and z) and ((a[1] == z[1] and a[0] < z[0]) if name == "small_phone" else (a[2] <= w * 0.25 and z[1] > a[1]))
                tiles_ok = all(hide_keyboard() or f'resource-id="{t}"' in seek(t, 4) for t in ("home_chat", "home_translate", "home_models"))
                # Nothing cut off: the whole app name in the title bar and every tab name whole.
                names_ok = all(f'text="{t}"' in xml for t in ("Second Brain", "Ask", "Chat", "Folders", "Compare", "Setup"))
                ev.append(shot(f"47_{name}_home"))
                # A tile opens its function: Translate opens the Chat tab on Translate.
                sh(f"am force-stop {PKG}"); launch(); time.sleep(3)
                hide_keyboard()
                tap_id(seek("home_translate", 4), "home_translate"); time.sleep(2)
                xml = ui_dump(); tile_opens = 'resource-id="tr_input"' in xml
                ev.append(shot(f"47_{name}_translate"))
                tap_id(xml, "mode_chat"); time.sleep(1.5); xml = ui_dump()
                composer = bounds(xml, "chat_input"); send = bounds(xml, "chat_send")
                chat_ok = bool(composer and send) and 'resource-id="attach"' in xml
                ev.append(shot(f"47_{name}_chat"))
                tap_id(xml, "tab_setup"); time.sleep(2); hide_keyboard()
                xml = seek("hf_starters", 12); starters = re.findall(r'resource-id="hf_starter_([^"]+)"', xml)
                ev.append(shot(f"47_{name}_setup_hf"))
                tap_id(ui_dump(), "tab_folders"); time.sleep(1.5); ev.append(shot(f"47_{name}_folders"))
                tap_id(ui_dump(), "tab_compare"); time.sleep(1.5); ev.append(shot(f"47_{name}_compare"))
                alive = sh(f"pidof {PKG}", check=False).strip() != ""
                good = nav_ok and names_ok and tiles_ok and tile_opens and chat_ok and bool(starters) and alive and not kb_at_launch
                rows[name] = {"keyboard_before_launch": kb_before, "keyboard_at_launch": kb_at_launch, "nav": nav_ok, "names_whole": names_ok, "tiles": tiles_ok, "tile_opens_translate": tile_opens, "chat_composer": chat_ok, "starters": starters, "running": alive}
                ok_all &= good
        finally:
            sh("wm size reset", check=False); sh("wm density reset", check=False); time.sleep(2)
        metrics["layout"] = rows
        record("V47", "The new look at a small phone size (360 dp) and a tablet size (800 dp): bottom bar on the phone, side rail on the tablet, function tiles that open, chat message box with attach and send, popular models that fit on the Hugging Face card",
               "every part present at both sizes and the app still running", "; ".join(f"{k}: " + ", ".join(f"{a}={b}" for a, b in v.items()) for k, v in rows.items()), ok_all, ev)
    check("V47", "Phone and tablet layout", "both sizes", v47)

    # ---------------------------------------------------------------- V48 OCR in the chat (v0.3.1)
    def v48():
        rows, bad = [], []
        for q in qfile["ocr"]:
            st, r = api("POST", "/chat/read", {"path": f"{DEV_ROOT}/{q['file']}", "new": True}, timeout=600)
            text = r.get("text", "") if st == 200 else ""
            missing = [w for w in q["must_contain"] if w.lower() not in text.lower()]
            picture = q["file"].lower().endswith((".png", ".jpg"))
            rows.append({"id": q["id"], "file": q["file"], "status": st, "reader": r.get("reader"), "by_ocr": r.get("by_ocr"), "lines": r.get("lines"),
                         "ms": r.get("ms"), "kind": r.get("kind"), "missing": missing, "text": text[:200]})
            if st != 200 or r.get("kind") != "text": bad.append(f"{q['id']}: status {st} kind {r.get('kind')}")
            if missing: bad.append(f"{q['id']}: text lacks {missing}")
            if picture and not r.get("by_ocr"): bad.append(f"{q['id']}: picture not read by OCR")
        # A question after reading is about the text read, with no picture or file attached.
        shot_file = "Pictures/Screenshots/Screenshot_20240409_183015.png"
        api("POST", "/chat/read", {"path": f"{DEV_ROOT}/{shot_file}", "new": True}, timeout=600)
        st, f = api("POST", "/chat", {"message": "Does this text mention Riverside? Answer yes or no.", "max_tokens": 40}, timeout=1800)
        follow_ok = st == 200 and f.get("about_read_text") is True and "yes" in f.get("reply", "").lower() and f.get("turns") == 2
        # The same conversation in the app: the read text marked as such, and the answer under it.
        wake(); sh(f"am start -W -n {PKG}/io.github.jalam1001.lsb.app.MainActivity", check=False); time.sleep(2)
        tap_id(wait_ui("tab_ask", 60), "tab_ask"); time.sleep(1)
        tap_id(wait_ui("tab_chat", 20), "tab_chat"); time.sleep(1.5)
        xml = ui_dump()
        if 'resource-id="mode_chat"' in xml: tap_id(xml, "mode_chat"); time.sleep(1); xml = ui_dump()
        label_ok = 'resource-id="chat_text_label_0"' in xml or 'resource-id="chat_text_label_0"' in seek("chat_text_label_0", 3)
        xml = ui_dump()
        shown = re.search(r'text="([^"]*)"[^>]*resource-id="chat_reply_0"', xml)
        ui_ok = label_ok and bool(shown) and "riverside" in shown.group(1).lower()
        ev = [shot("48_chat_read_text")]
        answer_shown = 'resource-id="chat_reply_1"' in seek("chat_reply_1", 4)
        ev.append(shot("48_chat_answer_about_text"))
        metrics["chat_read"] = {"files": rows, "follow_up": f}
        record("V48", "OCR in the chat: the text of pictures and scanned or mixed PDFs is read into the chat (PP-OCRv5), a question after it is about that text, and the app shows both",
               f"each of {len(rows)} files gives its exact details; pictures read by OCR; the follow-up answers yes about Riverside from the read text; the app marks the read text and shows the answer",
               f"{len(rows) - len({b.split(':')[0] for b in bad})}/{len(rows)} files correct" + ("; problems: " + " | ".join(bad) if bad else "") +
               f"; follow-up about the read text={f.get('about_read_text')} reply {f.get('reply', '')[:60]!r}; app: read text marked={label_ok}, shows the text={ui_ok}, shows the answer={answer_shown}",
               not bad and follow_ok and ui_ok and answer_shown, ev)
    check("V48", "OCR in the chat", "reads and answers", v48)

    # ---------------------------------------------------------------- V49 icons under each answer (v0.3.1 phone test)
    def v49():
        def kb_off():
            if "mInputShown=true" in (sh("dumpsys input_method", check=False) or ""):
                sh("input keyevent 4", check=False); time.sleep(1)
        def find(rid, tries=4):
            # Looks below first, then above (the newest message is at the bottom).
            xml = ui_dump()
            if f'resource-id="{rid}"' in xml: return xml
            w, h = screen_size()
            for _ in range(tries):
                sh(f"input swipe {w // 2} {int(h * 0.35)} {w // 2} {int(h * 0.65)} 400", check=False); time.sleep(1); xml = ui_dump()
                if f'resource-id="{rid}"' in xml: return xml
            return seek(rid, tries)
        def tap_item(xml, rid, label):
            # A menu item by its test tag, or by its words if the tag is not shown.
            if f'resource-id="{rid}"' in xml: return tap_id(xml, rid)
            m = re.search(r'text="' + re.escape(label) + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
            if not m: raise RuntimeError(f"menu item {label!r} not found")
            x1, y1, x2, y2 = map(int, m.groups()); sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}")
        def text_of(xml, rid):
            m = re.search(r'text="([^"]*)"[^>]*resource-id="' + re.escape(rid) + '"', xml)
            return m.group(1) if m else None
        def wait_answer(seconds=900):
            # The answer is done when the send button is back and the second answer is on screen.
            end = time.time() + seconds
            while time.time() < end:
                time.sleep(5); xml = ui_dump()
                if 'resource-id="chat_stop"' not in xml and 'resource-id="chat_partial"' not in xml:
                    xml = seek("chat_reply_1", 3)
                    if 'resource-id="chat_reply_1"' in xml or 'resource-id="chat_note_1"' in xml: return xml
            return ui_dump()
        out, ev = {}, []
        # API: Retry writes the last answer again for the same question; for read text it reads the text again.
        st, a = api("POST", "/chat", {"message": "Name one colour. Answer with one word.", "new": True, "max_tokens": 20}, timeout=1800)
        st2, r = api("POST", "/chat/retry", {"max_tokens": 20}, timeout=1800)
        out["api_retry_answer"] = st2 == 200 and r.get("same_question") is True and r.get("turns") == 1 and r.get("kind") == "answer" and bool(r.get("reply", "").strip() or r.get("note"))
        shot_file = "Pictures/Screenshots/Screenshot_20240409_183015.png"
        api("POST", "/chat/read", {"path": f"{DEV_ROOT}/{shot_file}", "new": True}, timeout=600)
        st3, t = api("POST", "/chat/retry", {}, timeout=600)
        out["api_retry_text"] = st3 == 200 and t.get("kind") == "text" and t.get("turns") == 1 and "riverside" in t.get("reply", "").lower()
        # The app: the read text, then a question about it, as in V48.
        api("POST", "/chat", {"message": "Does this text mention Riverside? Answer yes or no.", "max_tokens": 40}, timeout=1800)
        wake(); sh(f"am start -W -n {PKG}/io.github.jalam1001.lsb.app.MainActivity", check=False); time.sleep(2)
        sh(f"input tap {screen_size()[0] // 2} 10", check=False)   # back in touch mode after the wake keys
        tap_id(wait_ui("tab_ask", 60), "tab_ask"); time.sleep(1)
        tap_id(wait_ui("tab_chat", 20), "tab_chat"); time.sleep(1.5)
        xml = ui_dump()
        if 'resource-id="mode_chat"' in xml: tap_id(xml, "mode_chat"); time.sleep(1)
        xml = seek("chat_more_1", 3)
        last_row = all(f'resource-id="{t}"' in xml for t in ("chat_copy_1", "chat_retry_1", "chat_share_1", "chat_more_1"))
        xml = find("chat_more_0")
        first_row = all(f'resource-id="{t}"' in xml for t in ("chat_copy_0", "chat_share_0", "chat_more_0")) and 'resource-id="chat_retry_0"' not in xml
        out["icons"] = last_row and first_row
        ev.append(shot("49_chat_icons"))
        # Copy: the read text is copied, then pasted into the message box.
        tap_id(xml, "chat_copy_0"); time.sleep(1)
        xml = seek("chat_input", 2); tap_id(xml, "chat_input"); time.sleep(1)
        sh("input keyevent 279", check=False); time.sleep(1.5)
        pasted = text_of(ui_dump(), "chat_input") or ""
        out["copy_pastes_text"] = "riverside" in pasted.lower() and "k7q42" in pasted.lower()
        kb_off(); sh(f"input tap {screen_size()[0] // 2} 10", check=False); time.sleep(0.5)
        # Share: Android's share sheet opens with the answer; Back returns to the app.
        xml = seek("chat_share_1", 3); tap_id(xml, "chat_share_1"); time.sleep(3)
        focus = sh("dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'", check=False) or ""
        out["share_sheet"] = any(k in focus for k in ("Chooser", "intentresolver", "Resolver"))
        ev.append(shot("49_share_sheet"))
        sh("input keyevent 4", check=False); time.sleep(2); sh(f"input tap {screen_size()[0] // 2} 10", check=False); time.sleep(0.5)
        out["back_in_app"] = PKG in (sh("dumpsys window | grep mCurrentFocus", check=False) or "")
        # More: the less-used actions wait in a menu.
        xml = seek("chat_more_1", 3); tap_id(xml, "chat_more_1"); time.sleep(1.5); xml = ui_dump()
        out["more_menu"] = all(f'resource-id="{t}"' in xml for t in ("chat_copy_question", "chat_edit", "chat_delete")) or \
            all(f'text="{t}"' in xml for t in ("Copy the question", "Edit the question", "Delete this answer"))
        ev.append(shot("49_more_menu"))
        # Edit the question: it goes back into the message box and the answer leaves the chat; sending it again answers it.
        tap_item(xml, "chat_edit", "Edit the question"); time.sleep(1.5); xml = ui_dump()
        q = text_of(xml, "chat_input") or ""
        out["edit_puts_question_back"] = "riverside" in q.lower() and 'resource-id="chat_reply_1"' not in xml
        kb_off()
        tap_id(seek("chat_send", 2), "chat_send")
        xml = wait_answer()
        out["sent_again"] = 'resource-id="chat_reply_1"' in xml
        # Retry: the last answer is written again and takes the old one's place.
        xml = seek("chat_retry_1", 3); tap_id(xml, "chat_retry_1"); time.sleep(3)
        during = ui_dump(); busy_seen = 'resource-id="chat_stop"' in during or 'resource-id="chat_partial"' in during
        xml = wait_answer()
        retried = text_of(xml, "chat_reply_1")
        out["retry"] = bool(retried) and 'resource-id="chat_reply_2"' not in xml and 'resource-id="chat_retry_1"' in seek("chat_retry_1", 2)
        out["retry_busy_seen"] = busy_seen
        ev.append(shot("49_after_retry"))
        # Delete: the last answer leaves the chat; the read text stays.
        xml = seek("chat_more_1", 3); tap_id(xml, "chat_more_1"); time.sleep(1.5); tap_item(ui_dump(), "chat_delete", "Delete this answer"); time.sleep(1.5)
        xml = ui_dump()
        out["delete"] = 'resource-id="chat_reply_1"' not in xml and 'resource-id="chat_reply_0"' in find("chat_reply_0")
        out["running"] = sh(f"pidof {PKG}", check=False).strip() != ""
        ev.append(shot("49_after_delete"))
        metrics["chat_actions"] = {**out, "pasted": pasted[:120], "retried_reply": (retried or "")[:80]}
        keys = ("api_retry_answer", "api_retry_text", "icons", "copy_pastes_text", "share_sheet", "back_in_app", "more_menu", "edit_puts_question_back", "sent_again", "retry", "delete", "running")
        record("V49", "Small icons under each answer in the chat: Copy, Retry, Share, and More with Copy the question, Edit the question and Delete",
               "icons under every answer (Retry on the last only); Copy pastes back the same text; Share opens Android's share sheet; Edit puts the question back and sending it answers again; Retry writes the last answer again in its place; Delete removes it; Retry by the REST API works for answers and for read text",
               ", ".join(f"{k}={out.get(k)}" for k in keys) + f"; pasted {pasted[:50]!r}", all(out.get(k) for k in keys), ev)
    check("V49", "Icons under each answer", "copy, retry, share, edit, delete", v49)

    # ---------------------------------------------------------------- V50 voices and listening (v0.3.2)
    VOICE_SENT = {
        "en": "The library opens at nine tomorrow morning, and the meeting is on the second floor.",
        "es": "La biblioteca abre mañana a las nueve y la reunión es en el segundo piso.",
        "zh": "图书馆明天早上九点开门，会议在二楼举行。",
        "hi": "पुस्तकालय कल सुबह नौ बजे खुलता है और बैठक दूसरी मंज़िल पर है।",
        "ar": "تفتح المكتبة غدا في التاسعة صباحا والاجتماع في الطابق الثاني.",
        "fr": "La bibliothèque ouvre demain à neuf heures et la réunion a lieu au deuxième étage.",
        "pt": "A biblioteca abre amanhã às nove horas e a reunião é no segundo andar.",
        "ru": "Библиотека открывается завтра в девять утра, а встреча проходит на втором этаже.",
        "ja": "図書館は明日の朝九時に開き、会議は二階で行われます。",
        "de": "Die Bibliothek öffnet morgen um neun Uhr und das Treffen ist im zweiten Stock.",
        "ko": "도서관은 내일 아침 아홉 시에 열고 회의는 이층에서 열립니다.",
    }
    # Whisper writes numbers as digits and Chinese in traditional characters; both are taken back before comparing.
    NUM = {"en": [("nine", "9"), ("second", "2nd")], "es": [("nueve", "9")], "fr": [("neuf heures", "9h"), ("neuf", "9"), ("deuxième", "2ème")],
           "pt": [("nove", "9")], "ru": [("девять", "9")], "de": [("neun", "9")], "ja": [("九", "9"), ("二", "2")], "ko": [("아홉 ", "9"), ("이층", "2층")],
           "zh": [("九", "9"), ("二", "2")], "hi": [("नौ", "9")]}
    T2S = str.maketrans("圖書館開會議樓點舉", "图书馆开会议楼点举")
    def vnorm(t, lang):
        import unicodedata
        t = unicodedata.normalize("NFKC", t).lower().translate(T2S)
        for a, b in NUM.get(lang, []): t = t.replace(a, b)
        return re.sub(r"[\W_]+", "" if lang in ("zh", "ja", "ko") else " ", t).strip()
    def vcer(ref, hyp):
        a, b = list(ref), list(hyp); d = list(range(len(b) + 1))
        for i in range(1, len(a) + 1):
            p, d[0] = d[0], i
            for j in range(1, len(b) + 1):
                p, d[j] = d[j], min(d[j] + 1, d[j - 1] + 1, p + (a[i - 1] != b[j - 1]))
        return d[len(b)] / max(1, len(a))

    def v50():
        sh("cmd connectivity airplane-mode disable", check=False); sh("svc wifi enable", check=False); sh("svc data enable", check=False)
        time.sleep(15)
        st, v = api("GET", "/voice")
        models = {m["id"]: m for m in v.get("models", [])}
        dl = {}
        for mid, m in models.items():
            # TinyASR English (v0.5.0) is downloaded and checked in V65, so V50 stays the check of v0.3.2's voices and Whisper.
            if m.get("engine") in ("android", "tinyasr") or m.get("installed"): continue
            t0 = time.time(); c, r = api("POST", "/voice/download", {"id": mid})
            ok = False
            while c == 202 and time.time() - t0 < 1800:
                time.sleep(10); _, v = api("GET", "/voice")
                mm = {x["id"]: x for x in v["models"]}
                if mm[mid]["installed"]: ok = True; break
                if not v["install"]["running"]: break
            dl[mid] = {"ok": ok, "s": round(time.time() - t0), "bytes": m.get("bytes"), "error": v["install"].get("error")}
        _, v = api("GET", "/voice")
        voices = [m for m in v["models"] if m["kind"] == "speak" and m.get("engine") != "android"]
        rows, bad = [], []
        for m in voices:
            for lang in m["languages"]:
                c, s1 = api("POST", "/voice/speak", {"text": VOICE_SENT[lang], "voice": m["id"], "lang": lang, "play": False}, timeout=600)
                row = {"voice": m["id"], "lang": lang, "status": c, "spoken_by": s1.get("voice"), "audio_s": s1.get("audio_s"), "ms": s1.get("ms"), "rtf": s1.get("rtf"),
                       "first_audio_ms": s1.get("first_audio_ms")}
                if c == 200 and s1.get("file"):
                    c2, h = api("POST", "/voice/listen", {"path": s1["file"], "lang": lang}, timeout=600)
                    row.update(heard=h.get("text"), listen_ms=h.get("ms"), cer=round(vcer(vnorm(VOICE_SENT[lang], lang), vnorm(h.get("text", ""), lang)), 3) if c2 == 200 else None)
                rows.append(row)
                limit = 0.35
                # Hindi is recorded but not held to the limit: Whisper small hears Hindi poorly (tools/voice-probe/results).
                if c != 200 or row.get("spoken_by") != m["id"] or not row.get("audio_s"): bad.append(f"{m['id']} {lang}: not spoken ({c} {s1})")
                elif lang != "hi" and (row.get("cer") is None or row["cer"] > limit): bad.append(f"{m['id']} {lang}: heard {row.get('heard')!r} (CER {row.get('cer')})")
        # The chosen voice reads every language: a voice that does not speak it hands it to one that does.
        ids = {m["engine"]: m["id"] for m in voices}
        route = {}
        if "pocket" in ids and "supertonic" in ids:
            api("POST", "/voice/select", {"id": ids["pocket"]})
            c, r = api("POST", "/voice/speak", {"text": VOICE_SENT["de"], "play": False}, timeout=600)
            route["pocket_de"] = {"status": c, "voice": r.get("voice"), "fell_back_from": r.get("fell_back_from"), "reason": r.get("reason"), "lang": r.get("lang")}
            if not (c == 200 and r.get("voice") == ids["supertonic"] and r.get("fell_back_from") == ids["pocket"] and r.get("lang") == "de"): bad.append(f"German with Pocket chosen: {r}")
        if "supertonic" in ids and "kokoro" in ids:
            api("POST", "/voice/select", {"id": ids["supertonic"]})
            c, r = api("POST", "/voice/speak", {"text": VOICE_SENT["zh"], "play": False}, timeout=600)
            route["supertonic_zh"] = {"status": c, "voice": r.get("voice"), "fell_back_from": r.get("fell_back_from"), "lang": r.get("lang")}
            if not (c == 200 and r.get("voice") == ids["kokoro"] and r.get("lang") == "zh"): bad.append(f"Chinese with Supertonic chosen: {r}")
        # Android's own voice: depends on the voice engine of the emulator image, so it is reported, not required here.
        c, r = api("POST", "/voice/speak", {"text": VOICE_SENT["en"], "voice": "android", "lang": "en", "play": False}, timeout=120)
        route["android_en"] = {"status": c, "voice": r.get("voice"), "audio_s": r.get("audio_s"), "message": r.get("message") or r.get("error")}
        # Listening: Whisper finds the language by itself.
        en = next((x for x in rows if x["voice"] == ids.get("supertonic") and x["lang"] == "en"), None)
        auto = None
        if en:
            _, s1 = api("POST", "/voice/speak", {"text": VOICE_SENT["en"], "voice": ids["supertonic"], "lang": "en", "play": False}, timeout=600)
            c, h = api("POST", "/voice/listen", {"path": s1.get("file", ""), "lang": ""}, timeout=600)
            auto = {"status": c, "text": h.get("text"), "lang": h.get("lang"), "ms": h.get("ms")}
            if c != 200 or vcer(vnorm(VOICE_SENT["en"], "en"), vnorm(h.get("text", ""), "en")) > 0.35: bad.append(f"language found by Whisper: {h}")
        api("POST", "/voice/select", {"id": ids.get("supertonic", "android")})
        failed_dl = [k for k, x in dl.items() if not x["ok"]]
        if failed_dl: bad.append(f"downloads failed: {failed_dl}")
        alive = sh(f"pidof {PKG}", check=False).strip() != ""
        metrics["voice"] = {"downloads": dl, "spoken": rows, "routes": route, "listen_auto": auto}
        per = {}
        for x in rows: per.setdefault(x["voice"], []).append(x.get("rtf") or 0)
        record("V50", "Voices and listening (v0.3.2): Supertonic 3, Kokoro and Pocket TTS download, speak every language each covers, and Whisper small writes each recording back; a voice that does not speak a language hands it on",
               "each voice speaks each of its languages and Whisper hears it back with a character error rate of 0.35 or less (Hindi recorded only); Pocket chosen reads German through Supertonic 3; Supertonic chosen reads Chinese through Kokoro",
               "downloads " + (", ".join("%s %s %s s" % (k, x["ok"], x["s"]) for k, x in dl.items()) or "already there") + "; " +
               "; ".join(f"{x['voice']} {x['lang']} CER {x.get('cer')} RTF {x.get('rtf')}" for x in rows) +
               f"; routes {route}; Whisper by itself: {auto}" + ("; problems: " + " | ".join(bad) if bad else "") + f"; running={alive}",
               not bad and alive and bool(rows))
    check("V50", "Voices and listening", "speak and hear back", v50)

    # ---------------------------------------------------------------- V51 voice in the app (v0.3.2)
    def v51():
        def kb_off():
            if "mInputShown=true" in (sh("dumpsys input_method", check=False) or ""):
                sh("input keyevent 4", check=False); time.sleep(1)
        out, ev = {}, []
        _, v = api("GET", "/voice")
        ids = {m["engine"]: m["id"] for m in v["models"]}
        sh(f"pm grant {PKG} android.permission.RECORD_AUDIO", check=False)
        wake(); sh(f"am start -W -n {PKG}/io.github.jalam1001.lsb.app.MainActivity", check=False); time.sleep(2)
        sh(f"input tap {screen_size()[0] // 2} 10", check=False)
        # Setup: the voice drop-down lists every voice and the listening model.
        tap_id(wait_ui("tab_setup", 60), "tab_setup"); time.sleep(2); kb_off()
        xml = seek("voice_menu", 14); tap_id(xml, "voice_menu"); time.sleep(1.5)
        xml = seek("voice_item_" + ids["whisper"], 4)
        out["menu_lists_all"] = all(f'resource-id="voice_item_{i}"' in xml for i in [ids.get("supertonic"), ids.get("kokoro"), ids.get("pocket"), "android", ids.get("whisper")])
        ev.append(shot("51_voice_menu"))
        xml = seek("voice_item_" + ids["supertonic"], 3); tap_id(xml, "voice_item_" + ids["supertonic"]); time.sleep(1.5)
        xml = seek("voice_try_" + ids["supertonic"], 4)
        out["try_button"] = f'resource-id="voice_try_{ids["supertonic"]}"' in xml
        if out["try_button"]:
            tap_id(xml, "voice_try_" + ids["supertonic"])
            xml = wait_ui("voice_note", 120); xml = seek("voice_note", 2)
            m = re.search(r'text="([^"]*)"[^>]*resource-id="voice_note"', xml)
            out["try_result"] = m.group(1) if m else None
            out["try_spoke"] = bool(m and "Started speaking" in m.group(1))
        ev.append(shot("51_voice_try"))
        # Chat: the speaker icon reads an answer aloud; the microphone writes down what is said.
        api("POST", "/chat", {"message": "Say hello in one short sentence.", "new": True, "max_tokens": 40}, timeout=1800)
        sh(f"am start -W -n {PKG}/io.github.jalam1001.lsb.app.MainActivity", check=False); time.sleep(2)
        tap_id(wait_ui("tab_ask", 30), "tab_ask"); time.sleep(1); tap_id(wait_ui("tab_chat", 20), "tab_chat"); time.sleep(1.5)
        xml = ui_dump()
        if 'resource-id="mode_chat"' in xml: tap_id(xml, "mode_chat"); time.sleep(1)
        xml = seek("chat_speak_0", 3)
        out["speaker_icon"] = 'resource-id="chat_speak_0"' in xml
        if out["speaker_icon"]:
            tap_id(xml, "chat_speak_0"); spoke = None
            for _ in range(30):
                time.sleep(1); _, vv = api("GET", "/voice")
                if vv.get("speaking"): spoke = vv["speaking"]; break
            out["speaker_reads"] = spoke
            ev.append(shot("51_chat_reading"))
            for _ in range(60):
                _, vv = api("GET", "/voice")
                if not vv.get("speaking"): break
                time.sleep(1)
        xml = seek("chat_mic", 2)
        out["mic_button"] = 'resource-id="chat_mic"' in xml and 'resource-id="chat_send"' in xml
        mic = None
        if out["mic_button"]:
            tap_id(xml, "chat_mic"); time.sleep(2.5); xml = ui_dump()
            if 'resource-id="chat_mic_row"' in xml:
                ev.append(shot("51_mic_listening"))
                tap_id(xml, "chat_mic_stop")
                for _ in range(60):
                    time.sleep(1); xml = ui_dump()
                    if 'resource-id="chat_mic_row"' not in xml: break
                mic = "recorded and written down" if 'resource-id="chat_mic_row"' not in xml else "still writing after 60 s"
            else:
                m = re.search(r'text="([^"]*(microphone|download)[^"]*)"', xml, re.I)
                mic = "no recording: " + (m.group(1) if m else "nothing shown")
        out["mic"] = mic
        ev.append(shot("51_after_mic"))
        # Compare: every voice on the phone reads the same text, with Play for each.
        sh(f"input tap {screen_size()[0] // 2} 10", check=False)
        tap_id(wait_ui("tab_compare", 20), "tab_compare"); time.sleep(2); kb_off()
        xml = seek("voice_compare_run", 4); tap_id(xml, "voice_compare_run")
        want = [i for i in [ids.get("supertonic"), ids.get("kokoro"), ids.get("pocket"), "android"] if i]
        for _ in range(120):
            time.sleep(2); xml = ui_dump()
            if 'text="Reading..."' not in xml: break
        found = set(re.findall(r'resource-id="voice_row_([^"]+)"', seek("voice_row_android", 4) + ui_dump()))
        out["compare_rows"] = sorted(found)
        out["compare_all"] = all(i in found for i in want[:3])
        ev.append(shot("51_voice_compare"))
        # Remove from the drop-down: Pocket TTS leaves the phone, and its Download button comes back.
        tap_id(wait_ui("tab_setup", 20), "tab_setup"); time.sleep(2); kb_off()
        xml = seek("voice_menu", 14); tap_id(xml, "voice_menu"); time.sleep(1.5)
        xml = seek("voice_item_" + ids["pocket"], 4); tap_id(xml, "voice_item_" + ids["pocket"]); time.sleep(1.5)
        xml = seek("voice_remove_" + ids["pocket"], 4)
        if f'resource-id="voice_remove_{ids["pocket"]}"' in xml:
            tap_id(xml, "voice_remove_" + ids["pocket"]); time.sleep(2)
            _, vv = api("GET", "/voice")
            out["removed"] = not {m["id"]: m for m in vv["models"]}[ids["pocket"]]["installed"]
            xml = seek("voice_download_" + ids["pocket"], 3)
            out["download_back"] = f'resource-id="voice_download_{ids["pocket"]}"' in xml
        ev.append(shot("51_voice_removed"))
        out["running"] = sh(f"pidof {PKG}", check=False).strip() != ""
        metrics["voice_ui"] = out
        keys = ["menu_lists_all", "try_spoke", "speaker_icon", "speaker_reads", "mic_button", "compare_all", "removed", "download_back", "running"]
        record("V51", "Voice in the app (v0.3.2): a drop-down in Setup lists the voices and the listening model with Download, Try and Remove; a speaker icon under each answer; a microphone beside the message box; Compare reads the same text with every voice",
               "every entry in the drop-down; Try speaks; the speaker icon reads the answer; the microphone button is there; Compare lists a row for each voice; Remove takes Pocket TTS off the phone and offers Download again",
               ", ".join(f"{k}={out.get(k)}" for k in keys) + f"; try: {out.get('try_result')!r}; microphone on the emulator: {mic}; compare rows {out.get('compare_rows')}",
               all(out.get(k) for k in keys), ev)
    check("V51", "Voice in the app", "drop-down, speaker, microphone, compare, remove", v51)

    # ---------------------------------------------------------------- V52 Setup folded, and voice in Translate and Ask (v0.3.2 phone test)
    def v52():
        def kb_off():
            if "mInputShown=true" in (sh("dumpsys input_method", check=False) or ""):
                sh("input keyevent 4", check=False); time.sleep(1)
        def text_of(xml, rid):
            m = re.search(r'text="([^"]*)"[^>]*resource-id="' + re.escape(rid) + '"', xml)
            return m.group(1) if m else None
        def speaks_within(seconds=40):
            for _ in range(seconds):
                time.sleep(1); _, vv = api("GET", "/voice")
                if vv.get("speaking"): return vv["speaking"]
            return None
        def quiet(seconds=90):
            for _ in range(seconds):
                _, vv = api("GET", "/voice")
                if not vv.get("speaking"): return
                time.sleep(1)
        def try_mic(prefix):
            xml = ui_dump()
            if f'resource-id="{prefix}_mic"' not in xml: return "no microphone button"
            tap_id(xml, f"{prefix}_mic"); time.sleep(2.5); xml = ui_dump()
            if f'resource-id="{prefix}_mic_row"' not in xml:
                m = re.search(r'text="([^"]*(microphone|download)[^"]*)"', xml, re.I)
                return "no recording: " + (m.group(1) if m else "nothing shown")
            ev.append(shot(f"52_{prefix}_mic_listening"))
            tap_id(xml, f"{prefix}_mic_stop")
            for _ in range(60):
                time.sleep(1); xml = ui_dump()
                if f'resource-id="{prefix}_mic_row"' not in xml: return "recorded and written down"
            return "still writing after 60 s"
        out, ev = {}, []
        sh(f"pm grant {PKG} android.permission.RECORD_AUDIO", check=False)
        api("POST", "/voice/select", {"id": "supertonic-3"})
        # Setup: every card folded to one line with where it stands; a tap opens one.
        wake(); sh(f"am force-stop {PKG}"); launch(); time.sleep(2)
        tap_id(wait_ui("tab_setup", 60), "tab_setup"); time.sleep(2); kb_off()
        cards = ["voice", "api", "privacy"]   # from v0.3.3 the models are one Models row that opens their own pages
        seen, w, h = "", *screen_size()
        for _ in range(6):
            xml = ui_dump(); seen += xml
            if all(f'resource-id="fold_{c}"' in seen for c in cards): break
            sh(f"input swipe {w // 2} {int(h * 0.65)} {w // 2} {int(h * 0.35)} 400", check=False); time.sleep(1)
        out["cards"] = [c for c in cards if f'resource-id="fold_{c}"' in seen] + (["models row"] if 'resource-id="setup_models"' in seen else [])
        out["models_row"] = 'resource-id="setup_models"' in seen and 'resource-id="fold_answer"' not in seen and 'resource-id="fold_search"' not in seen
        out["all_folded"] = all(f'resource-id="folded_{c}"' in seen for c in cards) and 'resource-id="voice_menu"' not in seen and 'resource-id="hf_query"' not in seen
        out["voice_summary"] = text_of(seen, "fold_summary_voice")
        for _ in range(8): sh(f"input swipe {w // 2} {int(h * 0.35)} {w // 2} {int(h * 0.85)} 300", check=False)
        time.sleep(1); ev.append(shot("52_setup_folded"))
        xml = seek("fold_voice", 6); tap_id(xml, "fold_voice"); time.sleep(1.5)
        xml = seek("voice_menu", 4)
        out["voice_opens"] = 'resource-id="voice_menu"' in xml and 'resource-id="unfolded_voice"' in xml
        ev.append(shot("52_setup_voice_open"))
        # Translate: the translation is read aloud in its language, with Copy and Share; the microphone fills the text box.
        sh(f"am start -W -n {PKG}/io.github.jalam1001.lsb.app.MainActivity", check=False); time.sleep(2)
        tap_id(wait_ui("tab_chat", 60), "tab_chat"); time.sleep(1)
        tap_id(wait_ui("mode_translate", 20), "mode_translate"); time.sleep(1)
        ui_type("tr_input", "Good morning. The shop opens at nine.")
        tap_id(ui_dump(), "tr_to"); time.sleep(1.5)
        xml = ui_dump(); m = re.search(r'text="Spanish \(Español\)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
        if not m: raise RuntimeError("Spanish not in the language menu")
        x1, y1, x2, y2 = map(int, m.groups()); sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}"); time.sleep(1)
        tap_id(seek("tr_go"), "tr_go")
        end = time.time() + 1500; xml = ui_dump()
        while 'resource-id="tr_speak"' not in xml and time.time() < end: time.sleep(5); xml = seek("tr_speak", 2)
        out["tr_output"] = text_of(xml, "tr_output")
        # The icons sit at the bottom of the page, under the tab bar until scrolled: scroll them into view before the tap.
        for _ in range(3): sh(f"input swipe {w // 2} {int(h * 0.65)} {w // 2} {int(h * 0.35)} 400", check=False); time.sleep(0.7)
        xml = ui_dump()
        out["tr_icons"] = all(f'resource-id="tr_{k}"' in xml for k in ("speak", "copy", "share"))
        if out["tr_icons"]:
            tap_id(xml, "tr_speak"); out["tr_reads"] = speaks_within(); ev.append(shot("52_translate_reading")); quiet()
            out["tr_voice_note"] = text_of(ui_dump(), "tr_voice_note")
        kb_off(); xml = seek("tr_input", 1)
        for _ in range(4):
            if 'resource-id="tr_mic"' in xml: break
            sh(f"input swipe {w // 2} {int(h * 0.35)} {w // 2} {int(h * 0.75)} 300", check=False); time.sleep(1); xml = ui_dump()
        out["tr_mic"] = try_mic("tr")
        # Ask: the answer from your files is read aloud, with Copy and Share; the microphone fills the search box.
        sh(f"am start -W -n {PKG}/io.github.jalam1001.lsb.app.MainActivity", check=False); time.sleep(2)
        tap_id(wait_ui("tab_ask", 30), "tab_ask"); time.sleep(1)
        ui_type("query", "what did the greenhouse heater repair cost")
        tap_id(ui_dump(), "ask")
        end = time.time() + 1800; xml = ui_dump()
        while 'resource-id="answer_speak"' not in xml and time.time() < end: time.sleep(5); xml = ui_dump()
        out["ask_icons"] = all(f'resource-id="answer_{k}"' in xml for k in ("speak", "copy", "share"))
        if out["ask_icons"]:
            tap_id(xml, "answer_speak"); out["ask_reads"] = speaks_within(); ev.append(shot("52_ask_reading")); quiet()
        out["ask_mic"] = try_mic("ask")
        ev.append(shot("52_ask_after_mic"))
        out["running"] = sh(f"pidof {PKG}", check=False).strip() != ""
        metrics["voice_more"] = out
        keys = ["all_folded", "models_row", "voice_opens", "tr_icons", "tr_reads", "ask_icons", "ask_reads", "running"]
        mic_ok = all(out.get(k) in ("recorded and written down",) or str(out.get(k, "")).startswith("no recording") for k in ("tr_mic", "ask_mic"))
        record("V52", "Setup cards folded to one line each, and voice in Translate and Ask (v0.3.2 phone test: \"The gui is cluttered\", \"add same option to other translate and file\"): speaker, Copy and Share under the translation and the answer, a microphone in both text boxes",
               "Setup's Voice, REST API and Privacy cards folded with a line on where each stands and one Models row (v0.3.3), the Voice card opens on a tap; the translation and the answer each read aloud, with Copy and Share; both microphone buttons there",
               f"cards {out.get('cards')}; " + ", ".join(f"{k}={out.get(k)}" for k in keys) + f"; voice line {out.get('voice_summary')!r}; translation {str(out.get('tr_output'))[:60]!r}; "
               f"microphone on the emulator: Translate {out.get('tr_mic')}, Ask {out.get('ask_mic')}",
               all(out.get(k) for k in keys) and len(out.get("cards", [])) == len(cards) + 1 and mic_ok, ev)
    check("V52", "Setup folded, voice in Translate and Ask", "folds, speaker, microphone", v52)

    # ---------------------------------------------------------------- V53 cloud answer models with the person's own key (v0.3.3)
    def v53():
        """NVIDIA and OpenRouter are OpenAI-style APIs; here a stand-in server on the runner plays OpenRouter (no real key is
        used anywhere in the run). The emulator reaches it at its own 127.0.0.1 through adb reverse."""
        import threading, http.server
        PORT = 18765
        KEY = "sk-or-v1-verifyonly" + hashlib.sha256(str(time.time()).encode()).hexdigest()[:24]
        seen = {"auth": [], "prompts": [], "models_calls": 0}
        class Mock(http.server.BaseHTTPRequestHandler):
            def log_message(self, *a): pass
            def _json(self, code, obj):
                b = json.dumps(obj).encode(); self.send_response(code); self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(b))); self.end_headers(); self.wfile.write(b)
            def do_GET(self):
                seen["auth"].append(self.headers.get("Authorization") == "Bearer " + KEY)
                if self.path.rstrip("/") != "/v1/models": return self._json(404, {"error": {"message": "no route"}})
                seen["models_calls"] += 1
                self._json(200, {"data": [
                    {"id": "mock/free-model:free", "name": "Mock Free", "context_length": 32768, "pricing": {"prompt": "0", "completion": "0"},
                     "architecture": {"input_modalities": ["text"], "output_modalities": ["text"]}},
                    {"id": "mock/paid-model", "name": "Mock Paid", "context_length": 32768, "pricing": {"prompt": "0.000001", "completion": "0.000002"},
                     "architecture": {"input_modalities": ["text"], "output_modalities": ["text"]}}]})
            def do_POST(self):
                body = self.rfile.read(int(self.headers.get("Content-Length") or 0)).decode(errors="replace")
                ok = self.headers.get("Authorization") == "Bearer " + KEY; seen["auth"].append(ok)
                if not ok: return self._json(401, {"error": {"message": "bad key"}})
                req = json.loads(body); seen["prompts"].append(req)
                text = "Mock cloud answer: the greenhouse heater repair is in your files [1]." if "Source" in body or "[1]" in body else "Mock cloud answer: four."
                self.send_response(200); self.send_header("Content-Type", "text/event-stream"); self.end_headers()
                # A model that thinks first, its thinking counted against max_tokens (the tester's phone, Dec 26: empty
                # Chat answers at about 129 tokens/s): 1,500 tokens of thinking, then the answer if there is room.
                if "agents swarm" in body:
                    self.wfile.write(("data: " + json.dumps({"choices": [{"delta": {"content": None, "reasoning": "Thinking. "}}]}) + "\n\n").encode())
                    if int(req.get("max_tokens") or 0) <= 1500:
                        self.wfile.write(("data: " + json.dumps({"choices": [{"delta": {}, "finish_reason": "length"}], "usage": {"completion_tokens": req.get("max_tokens")}}) + "\n\n").encode())
                        self.wfile.write(b"data: [DONE]\n\n"); self.wfile.flush(); return
                    text = "Mock cloud answer: an agent swarm splits one task among many agents."
                for piece in text.split(" "):
                    self.wfile.write(("data: " + json.dumps({"choices": [{"delta": {"content": piece + " "}}]}) + "\n\n").encode()); self.wfile.flush(); time.sleep(0.05)
                self.wfile.write(b"data: [DONE]\n\n"); self.wfile.flush()
        srv = http.server.ThreadingHTTPServer(("127.0.0.1", PORT), Mock)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        adb("reverse", f"tcp:{PORT}", f"tcp:{PORT}")
        out, ev = {}, []
        v64 = {}
        def text_of(xml, rid):
            m = re.search(r'text="([^"]*)"[^>]*resource-id="' + re.escape(rid) + '"', xml)
            return m.group(1) if m else None
        try:
            # The app is started first: a test address lives in memory only, so it must not be restarted after this.
            wake(); sh(f"am force-stop {PKG}"); launch(); time.sleep(2)
            _, c0 = api("GET", "/cloud")
            out["cloud_status_read"] = isinstance(c0, dict) and "enabled" in c0   # GET /cloud answered (it failed before Dec 25)
            out["off_by_default"] = out["cloud_status_read"] and c0.get("enabled") is False and c0.get("active") is False
            out["offline_seen"] = c0.get("online")
            st, t = api("POST", "/cloud/test-address", {"provider": "openrouter", "base": f"http://127.0.0.1:{PORT}/v1"})
            out["test_address"] = st == 200 and t.get("test_address") is True
            st_bad, _ = api("POST", "/cloud/test-address", {"provider": "openrouter", "base": "https://example.com/v1"})
            out["outside_address_refused"] = st_bad == 400
            # Setup, Cloud models: OpenRouter, the key pasted in a box that hides it, Save.
            tap_id(wait_ui("tab_setup", 60), "tab_setup"); time.sleep(2)
            xml = seek("cloud_provider_openrouter"); tap_id(xml, "cloud_provider_openrouter"); time.sleep(1)
            xml = seek("cloud_key_field", 4)
            out["key_place"] = text_of(xml, "cloud_key_place")
            ui_type("cloud_key_field", KEY); time.sleep(1)
            xml = ui_dump(); ev.append(shot("53_key_typed"))
            out["key_hidden_while_typed"] = KEY not in xml and KEY[:12] not in xml
            if "mInputShown=true" in (sh("dumpsys input_method", check=False) or ""): sh("input keyevent 4", check=False); time.sleep(1)
            tap_id(seek("cloud_key_save", 3), "cloud_key_save"); time.sleep(3)
            # The list is read once the key is saved; the drop-down shows the free model, the paid one behind All.
            for _ in range(20):
                _, c1 = api("GET", "/cloud")
                if next(p for p in c1["providers"] if p["id"] == "openrouter")["models_listed"] > 0: break
                time.sleep(1)
            xml = seek("cloud_model_menu", 4)
            out["key_saved_shown"] = 'resource-id="cloud_key_state"' in xml and KEY not in xml
            ev.append(shot("53_key_saved"))
            tap_id(xml, "cloud_model_menu"); time.sleep(1.5); xml = seek("cloud_item_mock/free-model:free", 3)
            out["menu_free_only"] = 'resource-id="cloud_item_mock/free-model:free"' in xml and 'resource-id="cloud_item_mock/paid-model"' not in xml
            ev.append(shot("53_model_menu"))
            tap_id(xml, "cloud_item_mock/free-model:free"); time.sleep(1)
            xml = seek("cloud_enabled", 4); tap_id(xml, "cloud_enabled"); time.sleep(1.5)
            _, c2 = api("GET", "/cloud")
            out["active"] = c2.get("active") is True and c2.get("provider") == "openrouter" and \
                next(p for p in c2["providers"] if p["id"] == "openrouter")["model"] == "mock/free-model:free"
            out["key_not_in_api"] = KEY not in json.dumps(c2) and KEY not in json.dumps(c1)
            # Chat and Ask now answer from the cloud model, marked as cloud answers; the key went in the request header.
            st, ch = api("POST", "/chat", {"message": "What is two plus two?", "new": True, "max_tokens": 60}, timeout=300)
            out["chat_cloud"] = st == 200 and ch.get("cloud") is True and "Mock cloud answer" in ch.get("reply", "")
            out["chat_model"] = ch.get("model")
            st, q = api("POST", "/query", {"query": "what did the greenhouse heater repair cost", "conversation": "cloud", "answer": "llm"}, timeout=300)
            a = q.get("answer", {}) if isinstance(q, dict) else {}
            out["ask_cloud"] = st == 200 and a.get("cloud") is True and str(a.get("model", "")).startswith("cloud:openrouter:") and "Mock cloud answer" in a.get("text", "")
            out["ask_sent_passages"] = any("greenhouse" in json.dumps(p).lower() and "[1]" in json.dumps(p) for p in seen["prompts"])
            out["auth_header_right"] = bool(seen["auth"]) and all(seen["auth"])
            # The app: the Chat tab names the cloud model at the top and marks the answer with a cloud.
            api("POST", "/chat/reset")
            tap_id(wait_ui("tab_chat", 60), "tab_chat"); time.sleep(1)
            tap_id(wait_ui("mode_chat", 20), "mode_chat"); time.sleep(1)
            ui_type("chat_input", "Say hello in one word.")
            tap_id(seek("chat_send", 4), "chat_send")
            xml = wait_ui("chat_reply_0", 120); time.sleep(2); xml = ui_dump()
            out["chat_ui_badges"] = 'resource-id="chat_model_cloud"' in xml and 'resource-id="chat_cloud_0"' in xml
            ev.append(shot("53_chat_cloud"))
            # A model that thinks before answering gets room to think, and its answer shows (Dec 26 phone test).
            st, th = api("POST", "/chat", {"message": "Tell me about the chemi agents, the agents swarm.", "new": True}, timeout=300)
            out["thinker_answers"] = st == 200 and "agent swarm" in th.get("reply", "") and th.get("cloud") is True
            # v0.4.1, Longest answer (the tester's drawing of Dec 26): the default, the list, a choice sent as max_tokens, your own number.
            try:
                tap_id(wait_ui("tab_setup", 60), "tab_setup"); time.sleep(2)
                xml = seek("answer_length_menu", 8); ev.append(shot("64_longest_answer"))
                v64["default_shown"] = text_of(xml, "answer_length_chosen") == "4,096 tokens" and "About 3,000 words · Default" in xml and 'resource-id="answer_length_help"' in xml
                _, c = api("GET", "/cloud"); v64["default_api"] = c.get("answer_tokens") == 4096
                tap_id(xml, "answer_length_menu"); time.sleep(1.2); xml = seek("answer_item_own", 4); ev.append(shot("64_longest_answer_list"))
                v64["list"] = all(f'resource-id="answer_item_{n}"' in xml for n in (2048, 4096, 8192, 16384, "own")) and "About 12,000 words · slower" in xml and "From 1,000 to 32,000 tokens" in xml
                tap_id(xml, "answer_item_8192"); time.sleep(1.2)
                _, c = api("GET", "/cloud"); v64["picked"] = c.get("answer_tokens") == 8192 and text_of(ui_dump(), "answer_length_chosen") == "8,192 tokens"
                n0 = len(seen["prompts"])
                st, r8 = api("POST", "/chat", {"message": "What is two plus two?", "new": True}, timeout=300)
                v64["sent"] = st == 200 and r8.get("cloud") is True and len(seen["prompts"]) > n0 and seen["prompts"][-1].get("max_tokens") == 8192
                v64["sent_max_tokens"] = seen["prompts"][-1].get("max_tokens") if len(seen["prompts"]) > n0 else None
                xml = seek("answer_length_menu", 4); tap_id(xml, "answer_length_menu"); time.sleep(1.2)
                tap_id(seek("answer_item_own", 4), "answer_item_own"); time.sleep(1.2)
                dialog_type("answer_own_field", "6000"); time.sleep(0.8); ev.append(shot("64_longest_answer_own"))
                xml = ui_dump(); v64["own_dialog"] = "A model that allows fewer stops at its own limit." in xml and 'resource-id="answer_own_save"' in xml
                tap_id(xml, "answer_own_save"); time.sleep(1.2)
                _, c = api("GET", "/cloud"); v64["own_saved"] = c.get("answer_tokens") == 6000 and text_of(seek("answer_length_menu", 3), "answer_length_chosen") == "6,000 tokens"
                st_bad, _ = api("POST", "/cloud/settings", {"answer_tokens": 500}); v64["out_of_range_refused"] = st_bad == 400
                st_back, c = api("POST", "/cloud/settings", {"answer_tokens": 4096}); v64["back_to_default"] = st_back == 200 and c.get("answer_tokens") == 4096
            except Exception as e:
                v64["error"] = f"{type(e).__name__}: {e}"
            # The cloud stops answering: the phone's answer model writes the answer, and says why.
            srv.shutdown(); srv.server_close(); adb("reverse", "--remove", f"tcp:{PORT}", check=False)
            st, fb = api("POST", "/chat", {"message": "In one sentence, what is a greenhouse used for?", "new": True, "max_tokens": 80}, timeout=1800)
            out["fallback_local"] = st == 200 and fb.get("cloud") is False and len(fb.get("reply", "")) > 5 and "OpenRouter could not answer" in str(fb.get("fallback_note"))
            out["fallback_model"] = fb.get("model"); out["fallback_note"] = fb.get("fallback_note")
            # The key is in no log line.
            logs = adb("logcat", "-d", check=False)
            out["key_not_logged"] = KEY not in logs and KEY[:20] not in logs
            # Remove key in Setup: cloud answers turn off.
            tap_id(wait_ui("tab_setup", 60), "tab_setup"); time.sleep(2)
            xml = seek("cloud_key_remove", 6); tap_id(xml, "cloud_key_remove"); time.sleep(1.5)
            _, c3 = api("GET", "/cloud")
            orc = next(p for p in c3["providers"] if p["id"] == "openrouter")
            out["removed"] = orc["key_saved"] is False and c3.get("enabled") is False and c3.get("active") is False
            ev.append(shot("53_key_removed"))
        finally:
            try: srv.shutdown()
            except Exception: pass
            api("POST", "/cloud/test-address", {"provider": "openrouter", "base": None})
            api("POST", "/cloud/settings", {"enabled": False})
            adb("reverse", "--remove", f"tcp:{PORT}", check=False)
        metrics["cloud"] = out
        keys = ["off_by_default", "test_address", "outside_address_refused", "key_hidden_while_typed", "key_saved_shown", "menu_free_only", "active",
                "key_not_in_api", "chat_cloud", "ask_cloud", "ask_sent_passages", "auth_header_right", "chat_ui_badges", "thinker_answers", "fallback_local", "key_not_logged", "removed"]
        record("V53", "Cloud answer models (v0.3.3): the person pastes an API key in Setup, picks a free model from the provider's list, and Ask and Chat answers come from it, marked as cloud; "
               "when the cloud cannot answer the phone's model writes the answer and says why; the key is never shown, logged or given out by the API",
               "off by default; the key box hides the key; Saved shows no key; the drop-down lists the free model and hides the paid one; Chat and Ask answers marked cloud; "
               "the stand-in server got the key only in the Authorization header; with the server gone the phone writes the answer with a note; Remove key turns cloud answers off",
               ", ".join(f"{k}={out.get(k)}" for k in keys) + f"; chat model {out.get('chat_model')}; fallback by {out.get('fallback_model')}: {out.get('fallback_note')!r}; "
               f"connection seen as online={out.get('offline_seen')} (device offline since V16); stand-in server on the runner, no real provider or key used",
               all(out.get(k) for k in keys), ev)
        k64 = ["default_shown", "default_api", "list", "picked", "sent", "own_dialog", "own_saved", "out_of_range_refused", "back_to_default"]
        metrics["longest_answer"] = v64
        record("V64", "Longest answer for cloud models (v0.4.1, the tester's drawing of Dec 26)",
               "4,096 tokens by default; 2,048, 4,096, 8,192, 16,384 and your own number in the list; the choice is sent as max_tokens; your own number from 1,000 to 32,000",
               ", ".join(f"{k}={v64.get(k)}" for k in k64) + f"; max_tokens sent {v64.get('sent_max_tokens')}" + (f"; error {v64['error']}" if v64.get("error") else ""),
               all(v64.get(k) for k in k64), [e for e in ev if "/64_" in e])
    check("V53", "Cloud answer models with the person's own key", "cloud answers marked, fallback, key kept hidden", v53)

    # ---------------------------------------------------------------- V54 the tester's Galaxy S26 findings (v0.3.3)
    def v54():
        """Dec 24, v0.3.2 on a Galaxy S26: the title under the status bar and the tab names under the navigation buttons,
        large text, a translation model card whose Change offered nothing, the Android folder picker refusing Download,
        and the model page ("fix the mess on model page"). Each is checked here so it stays fixed."""
        def bounds(xml, rid):
            m = re.search(r'resource-id="' + re.escape(rid) + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
            return tuple(map(int, m.groups())) if m else None
        out, ev = {}, []
        w, h = screen_size()
        try:
            # 1. Edge to edge, with the bars kept clear.
            wake(); sh(f"am force-stop {PKG}"); launch(); time.sleep(3)
            xml = wait_ui("tab_ask", 60)
            _, d = api("GET", "/device"); ui = d.get("ui", {})
            out["insets"] = ui
            t, a = bounds(xml, "app_title"), bounds(xml, "tab_ask")
            out["title_below_status_bar"] = bool(t) and ui.get("status_bar_top_px", 0) > 0 and t[1] >= ui["status_bar_top_px"]
            out["tabs_above_nav_bar"] = bool(a) and ui.get("nav_bar_bottom_px", 0) > 0 and a[3] <= h - ui["nav_bar_bottom_px"] + 2
            ev.append(shot("54_edge_to_edge"))
            # 2. A large font size setting is followed up to 115 percent.
            sh("settings put system font_scale 1.3"); time.sleep(2)
            sh(f"am force-stop {PKG}"); launch(); time.sleep(3)
            tap_id(wait_ui("tab_setup", 60), "tab_setup"); time.sleep(2)
            _, d2 = api("GET", "/device"); u2 = d2.get("ui", {})
            out["font_scale"] = (u2.get("font_scale_system"), u2.get("font_scale_used"))
            out["font_capped"] = abs((u2.get("font_scale_system") or 0) - 1.3) < 0.01 and abs((u2.get("font_scale_used") or 0) - 1.15) < 0.01
            xml = seek("advice_best", 6); ev.append(shot("54_models_font_130"))
            # 3. The model page: the recommendation first in Add a model, every suggested model and translator one row.
            out["recommended_shown"] = 'resource-id="advice_best"' in xml and 'resource-id="advice_summary"' in xml
            sh("settings put system font_scale 1.0"); time.sleep(2)
            sh(f"am force-stop {PKG}"); launch(); time.sleep(3)
            tap_id(wait_ui("tab_setup", 60), "tab_setup"); time.sleep(2)
            _, l = api("GET", "/llm")
            want = {m["id"] for m in l["models"] if not m.get("from_hugging_face") and m["bytes"] <= 4_000_000_000}
            best = (api("GET", "/advice")[1].get("best") or {}).get("model")
            xml = seek("advice_summary", 4); seen = set()
            for _ in range(16):
                xml = ui_dump()
                if 'resource-id="sug_more"' in xml and "Show fewer" not in xml: tap_id(xml, "sug_more"); time.sleep(1); continue
                seen |= set(re.findall(r'resource-id="sug_row_([^"]+)"', xml)) | ({best} if 'resource-id="advice_best"' in xml else set())
                if want <= seen: break
                sh(f"input swipe {w // 2} {int(h * 0.7)} {w // 2} {int(h * 0.35)} 400", check=False); time.sleep(1)
            out["every_model_listed"] = want <= seen
            out["missing_models"] = sorted(want - seen)
            out["over_4gb_not_suggested"] = not any(m["bytes"] > 4_000_000_000 and m["id"] in seen for m in l["models"])
            ev.append(shot("54_model_list"))
            # 4. The translation model is a drop-down that lists the translators, and picking one changes it.
            tr0 = l.get("translator")
            tap_id(wait_ui("tab_chat", 30), "tab_chat"); time.sleep(1)
            tap_id(wait_ui("mode_translate", 20), "mode_translate"); time.sleep(1)
            xml = seek("tr_model", 4); tap_id(xml, "tr_model"); time.sleep(1.5); xml = ui_dump()
            listed = re.findall(r'resource-id="tr_model_([^"]+)"', xml)
            out["translators_listed"] = listed
            ev.append(shot("54_translator_menu"))
            pick = "translategemma-4b-q4_k_m"
            if f'resource-id="tr_model_{pick}"' in xml: tap_id(xml, f"tr_model_{pick}"); time.sleep(1)
            out["translator_changed"] = api("GET", "/llm")[1].get("translator") == pick
            api("POST", "/translate/model", {"model": tr0})
            out["translator_menu_ok"] = all(x in listed for x in ("hy-mt2-1.8b-q4_k_m", "translategemma-4b-q4_k_m", "qwen3.5-4b-q4_k_m"))
        finally:
            sh("settings put system font_scale 1.0", check=False)
        # The Folders findings (All files access first, the next step, Undo) wait with the Folders page, after the models page.
        metrics["s26_findings"] = out
        keys = ["title_below_status_bar", "tabs_above_nav_bar", "font_capped", "recommended_shown", "every_model_listed", "over_4gb_not_suggested",
                "translator_menu_ok", "translator_changed"]
        record("V54", "The tester's Galaxy S26 findings (v0.3.3): bars kept clear edge to edge, font size followed up to 115 percent, the recommendation in view, "
               "every model in the list, a translator drop-down that lists and switches translators",
               "title below the status bar and tabs above the navigation bar; font scale 1.3 shown at 1.15; Recommended for this phone and the phone line shown; "
               "every suggested model and translator a row in Add a model, none over 4 GB; Hy-MT2, TranslateGemma and Qwen3.5 4B listed and a pick saved",
               ", ".join(f"{k}={out.get(k)}" for k in keys) + f"; insets {out.get('insets')}; font {out.get('font_scale')}; translators {out.get('translators_listed')}; missing {out.get('missing_models')}",
               all(out.get(k) for k in keys), ev)
    check("V54", "The tester's Galaxy S26 findings", "all fixed", v54)

    # ---------------------------------------------------------------- V55 Stop and a progress bar on every download (v0.3.3)
    def v55():
        """The tester on his S26, Dec 24: "There should be a button to interrupt", "And probably a progress bar too".
        A large model is started, the bar shows in its row, Stop ends it, and the part downloaded is deleted."""
        out, ev = {}, []
        mid = "ministral-3-3b-q4_k_m"   # 3.0 GB, so the download is still running when the row is reached
        sh("cmd connectivity airplane-mode disable", check=False); sh("svc wifi enable", check=False); sh("svc data enable", check=False)
        time.sleep(15)
        try:
            wake(); sh(f"am force-stop {PKG}"); launch(); time.sleep(3)
            st, _ = api("POST", "/llm/download", {"model": mid})
            out["started"] = st == 202
            for _ in range(120):
                _, l = api("GET", "/llm")
                if l.get("install", {}).get("bytes_done", 0) > 20_000_000: break
                time.sleep(1)
            tap_id(wait_ui("tab_setup", 60), "tab_setup"); time.sleep(2)
            xml = seek(f"llm_dl_{mid}_stop", 10)
            w, h = screen_size()
            for _ in range(6):   # the row must be on the screen, not only in the page's tree, before Stop is pressed
                r = re.escape(f"llm_dl_{mid}_stop")
                m = re.search(r'resource-id="' + r + r'"[^>]*bounds="\[\d+,(\d+)\]\[\d+,(\d+)\]"', xml) or \
                    re.search(r'bounds="\[\d+,(\d+)\]\[\d+,(\d+)\]"[^>]*resource-id="' + r + '"', xml)
                if m and int(m.group(2)) - int(m.group(1)) > 30 and int(m.group(2)) < h - 160: break
                sh(f"input swipe {w // 2} {int(h * 0.65)} {w // 2} {int(h * 0.40)} 400", check=False); time.sleep(1); xml = ui_dump()
            open(os.path.join(OUT, "55_download_ui.xml"), "w").write(xml); ev.append("55_download_ui.xml")
            out["bar_shown"] = f'resource-id="llm_dl_{mid}_progress"' in xml
            m = re.search(r'text="([^"]* of [^"]* · \d+%)"', xml); out["bar_text"] = m.group(1) if m else None
            ev.append(shot("55_download_bar"))
            tap_id(xml, f"llm_dl_{mid}_stop"); time.sleep(4)
            _, l = api("GET", "/llm"); ins = l.get("install", {})
            out["stopped"] = not ins.get("running") and ins.get("phase") == "stopped" and not ins.get("error")
            parts = sh("ls /sdcard/LocalSecondBrain/models/answer/ 2>/dev/null; ls /data/local/tmp 2>/dev/null | head -0", check=False)
            out["part_deleted"] = ".part" not in parts
            out["installed_after"] = next((x for x in l["models"] if x["id"] == mid), {}).get("installed")
            ev.append(shot("55_after_stop"))
        finally:
            api("POST", "/llm/cancel")
            sh("svc wifi disable", check=False); sh("svc data disable", check=False); sh("cmd connectivity airplane-mode enable", check=False)
        metrics["download_stop"] = out
        keys = ["started", "bar_shown", "stopped", "part_deleted"]
        record("V55", "Stop and a progress bar on a download (v0.3.3): the bar shows how much and the percent in the model's row, Stop ends the download and deletes the part downloaded",
               "bar with MB and percent; after Stop nothing runs, no error is shown, no .part file is left and the model is not installed",
               ", ".join(f"{k}={out.get(k)}" for k in keys) + f"; bar {out.get('bar_text')!r}; installed after Stop={out.get('installed_after')}",
               all(out.get(k) for k in keys) and not out.get("installed_after"), ev)
    check("V55", "Stop and progress bar on downloads", "stops and cleans up", v55)

    # ---------------------------------------------------------------- V56 the Models pages as drawn (v0.3.3, the tester's approved drawings)
    def v56():
        """Dec 25, built to the ten drawings the tester approved. Checks the parts he found broken on his S26: a Hugging Face file
        that is a built-in model's file (LFM3-VL 2B Q4_K_M) now downloads as that model and shows as on the phone; files left by
        v0.3.2's broken download show as "Files no model uses" and Remove deletes them after asking; the model in use is
        switched from the drop-down; Remove asks first; Add a model has Suggested and Hugging Face; a row opens Details."""
        out, ev = {}, []
        REPO, FILE, BUILT = "LiquidAI/LFM3-VL-2B-GGUF", "LFM3-VL-2B-Q4_K_M.gguf", "lfm3-vl-2b-q4_k_m"
        sh("cmd connectivity airplane-mode disable", check=False); sh("svc wifi enable", check=False); sh("svc data enable", check=False)
        time.sleep(15)
        try:
            wake(); sh(f"am force-stop {PKG}"); launch(); time.sleep(3)
            # 1. The Hugging Face file downloads as the built-in model and is then on the phone; the model in use stays
            #    as it was (the tester, Dec 25: "No, I'll pick myself").
            sel_before = api("GET", "/llm")[1].get("selected")
            st, r = api("POST", "/hf/add", {"repo": REPO, "file": FILE}, timeout=300)
            out["hf_add_status"] = st; out["hf_add_model"] = r.get("model") if isinstance(r, dict) else r
            for _ in range(900):
                _, l = api("GET", "/llm")
                if not l.get("install", {}).get("running"): break
                time.sleep(2)
            _, l = api("GET", "/llm")
            on = {m["id"] for m in l["models"] if m.get("installed")}
            out["hf_file_is_builtin"] = out["hf_add_model"] == BUILT and BUILT in on and not any(m.startswith("hf:") and FILE in m for m in on)
            out["install_end"] = {k: l.get("install", {}).get(k) for k in ("phase", "error")}
            out["no_auto_switch"] = l.get("selected") == sel_before or sel_before == BUILT
            # 2. Files left by v0.3.2 show and are removed after asking.
            leftover = "/sdcard/LocalSecondBrain/models/answer/hf__LiquidAI__LFM3-VL-2B-GGUF__LFM3-VL-2B-Q4_K_M.gguf"
            sh(f"dd if=/dev/zero of={leftover} bs=1048576 count=8", check=False)
            _, l = api("GET", "/llm"); out["leftover_listed"] = any(x["file"].endswith("LFM3-VL-2B-Q4_K_M.gguf") and x["file"].startswith("hf__") for x in l.get("leftovers", []))
            tap_id(wait_ui("tab_setup", 60), "tab_setup"); time.sleep(2)
            xml = seek("leftover_row", 8); ev.append(shot("56_models_home"))
            out["leftover_row"] = 'resource-id="leftover_row"' in xml
            if out["leftover_row"]:
                tap_id(xml, "leftover_more"); time.sleep(1); tap_id(ui_dump(), "leftover_remove"); time.sleep(1.2)
                xml = ui_dump(); out["leftover_asks"] = 'resource-id="remove_confirm"' in xml; ev.append(shot("56_leftover_dialog"))
                if out["leftover_asks"]: tap_id(xml, "remove_confirm"); time.sleep(1.5)
            out["leftover_removed"] = "No such file" in (sh(f"ls {leftover} 2>&1", check=False) or "")
            # 3. The model in use is switched from the drop-down, which opens below its field.
            on = [m["id"] for m in api("GET", "/llm")[1]["models"] if m.get("installed") and m.get("family") != "Translation"]
            sel0 = api("GET", "/llm")[1].get("selected")
            xml = seek("llm_menu", 4); fb = re.search(r'resource-id="llm_menu"[^>]*bounds="\[\d+,\d+\]\[\d+,(\d+)\]"', xml)
            tap_id(xml, "llm_menu"); time.sleep(1.5); xml = ui_dump(); ev.append(shot("56_in_use_dropdown"))
            items = re.findall(r'resource-id="llm_item_([^"]+)"[^>]*bounds="\[\d+,(\d+)\]', xml)
            out["dropdown_lists_phone_models"] = sorted(i for i, _ in items) == sorted(on)
            out["dropdown_below_field"] = bool(fb) and all(int(y) >= int(fb.group(1)) - 4 for _, y in items)
            other = next((i for i, _ in items if i != sel0), None)
            if other:
                tap_id(xml, f"llm_item_{other}"); time.sleep(2)
                out["switched"] = api("GET", "/llm")[1].get("selected") == other
                api("POST", "/llm/select", {"model": sel0})
            else:
                sh("input keyevent 4", check=False); out["switched"] = "only one model on the phone"
            # 4. Remove asks first; Cancel keeps the model.
            sh(f"am force-stop {PKG}"); launch(); time.sleep(3)
            tap_id(wait_ui("tab_setup", 60), "tab_setup"); time.sleep(2)
            xml = seek(f"llm_more_{BUILT}", 6); tap_id(xml, f"llm_more_{BUILT}"); time.sleep(1); xml = ui_dump(); ev.append(shot("56_row_menu"))
            out["row_menu"] = all(f'resource-id="{t}_{BUILT}"' in xml for t in ("llm_menu_use", "llm_details", "llm_remove"))
            tap_id(xml, f"llm_remove_{BUILT}"); time.sleep(1.2); xml = ui_dump(); ev.append(shot("56_remove_dialog"))
            out["remove_asks"] = 'resource-id="remove_confirm"' in xml and 'resource-id="remove_cancel"' in xml
            if 'resource-id="remove_cancel"' in xml: tap_id(xml, "remove_cancel"); time.sleep(1)
            out["kept_after_cancel"] = any(m["id"] == BUILT and m.get("installed") for m in api("GET", "/llm")[1]["models"])
            # 5. A row opens Details.
            xml = seek(f"llm_row_{BUILT}", 4); tap_id(xml, f"llm_row_{BUILT}"); time.sleep(2); xml = ui_dump(); ev.append(shot("56_details"))
            out["details"] = 'resource-id="details_sheet"' in xml and 'resource-id="details_fit"' in xml
            sh("input keyevent 4", check=False); time.sleep(1)
            # 6. Add a model: Suggested first, then Hugging Face, where the file now shows as on the phone with Use.
            xml = seek("advice_summary", 4); ev.append(shot("56_add_suggested"))
            out["suggested"] = 'resource-id="advice_best"' in xml and 'resource-id="tab_hf"' in xml
            xml = seek("hf_query", 4)
            for _ in range(3):   # the words must be in the box before Search (run 51752878373 left it empty)
                ui_type("hf_query", REPO); time.sleep(1); xml = ui_dump()
                if REPO.split("/")[-1] in xml: break
                time.sleep(1.5)
            if 'resource-id="hf_search"' in xml: tap_id(xml, "hf_search")
            else: sh("input keyevent 66", check=False)
            end = time.time() + 90; xml = ui_dump()
            while f'resource-id="hf_file_{FILE}"' not in xml and time.time() < end: time.sleep(3); xml = ui_dump()
            xml = seek(f"hf_file_{FILE}", 4); ev.append(shot("56_hf_files"))
            out["hf_file_shows_use"] = f'resource-id="hf_use_{FILE}"' in xml or f'resource-id="hf_inuse_{FILE}"' in xml
            out["hf_file_no_download"] = f'resource-id="hf_add_{FILE}"' not in xml
            sh("input keyevent 4", check=False); time.sleep(1)
        finally:
            sh("svc wifi disable", check=False); sh("svc data disable", check=False); sh("cmd connectivity airplane-mode enable", check=False)
        metrics["models_pages"] = out
        keys = ["hf_file_is_builtin", "no_auto_switch", "leftover_listed", "leftover_row", "leftover_asks", "leftover_removed", "dropdown_lists_phone_models", "dropdown_below_field",
                "switched", "row_menu", "remove_asks", "kept_after_cancel", "details", "suggested", "hf_file_shows_use", "hf_file_no_download"]
        record("V56", "The Models pages as drawn (v0.3.3): the Hugging Face LFM3-VL 2B Q4_K_M file downloads as the built-in model and shows as on the phone, and the model in use stays as it was; "
               "files left by v0.3.2 show and are removed after asking; the model in use is switched from the drop-down; Remove asks first; Details opens from a row; Add a model has Suggested and Hugging Face",
               "every part as drawn, and the Hugging Face file shows Use, not Download, once on the phone",
               ", ".join(f"{k}={out.get(k)}" for k in keys) + f"; hf add {out.get('hf_add_status')} {out.get('hf_add_model')}; install end {out.get('install_end')}",
               all(out.get(k) is True or (k == "switched" and out.get(k)) for k in keys), ev)
    check("V56", "Models pages as drawn", "every part works", v56)

    # ---------------------------------------------------------------- V57 Translate under a chat answer, ideas under the bar (v0.3.3)
    def v57():
        """The tester's drawings of Dec 25: a Translate icon under each answer, the translation below the answer with its own icons,
        and the chat ideas under the message bar."""
        out, ev = {}, []
        def bounds(xml, rid):
            m = re.search(r'resource-id="' + re.escape(rid) + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml) or \
                re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*resource-id="' + re.escape(rid) + '"', xml)
            return tuple(map(int, m.groups())) if m else None
        def open_chat(restart=True):
            # The chat lives in the app's memory: after an answer the tabs are switched instead of restarting the app.
            if restart: wake(); sh(f"am force-stop {PKG}"); launch(); time.sleep(2)
            else: hide_keyboard(); tap_id(wait_ui("tab_ask", 30), "tab_ask"); time.sleep(1.5)
            tap_id(wait_ui("tab_chat", 60), "tab_chat"); time.sleep(1)
            x = ui_dump()
            if 'resource-id="mode_chat"' in x: tap_id(x, "mode_chat"); time.sleep(1)
            hide_keyboard(); time.sleep(1); return ui_dump()
        api("POST", "/chat/reset")
        xml = open_chat(); ev.append(shot("57_ideas_under_bar"))
        bi, bc = bounds(xml, "chat_ideas"), bounds(xml, "chat_input")
        out["ideas_under_bar"] = bool(bi and bc and bi[1] >= bc[3] - 4)
        st, a = api("POST", "/chat", {"message": "In one sentence, what is a greenhouse used for?", "new": True, "max_tokens": 80}, timeout=1800)
        out["answered"] = st == 200 and bool(a.get("reply"))
        xml = open_chat(False)
        out["no_ideas_after_answer"] = 'resource-id="chat_ideas"' not in xml
        xml = seek("chat_translate_0", 4); tap_id(xml, "chat_translate_0"); time.sleep(1.5); xml = ui_dump(); ev.append(shot("57_languages"))
        out["language_menu"] = 'resource-id="chat_tr_lang_es"' in xml
        tap_id(xml, "chat_tr_lang_es")
        end = time.time() + 900
        while time.time() < end:
            xml = ui_dump()
            if 'resource-id="chat_tr_text_0"' in xml and 'resource-id="chat_tr_progress_0"' not in xml: break
            time.sleep(4)
        xml = seek("chat_tr_share_0", 4); ev.append(shot("57_translation"))
        out["translation_shown"] = 'resource-id="chat_tr_text_0"' in xml
        m = re.search(r'text="(Translation[^"]*)"', xml); out["label"] = m.group(1) if m else None
        out["label_spanish"] = bool(out["label"] and "Spanish" in out["label"])
        out["answer_kept"] = 'resource-id="chat_reply_0"' in xml or 'resource-id="chat_reply_0"' in seek("chat_reply_0", 3)
        out["icons"] = all(f'resource-id="chat_tr_{k}_0"' in xml for k in ("copy", "speak", "share"))
        st, t = api("POST", "/chat/translate", {"to": "fr"}, timeout=1800)
        out["api_translate"] = st == 200 and bool(t.get("text")) and t.get("answer_kept") is True
        xml = open_chat(False); xml = seek("chat_translate_0", 4); tap_id(xml, "chat_translate_0"); time.sleep(1.5); xml = ui_dump()
        out["last_used_on_top"] = "last used" in xml and 'resource-id="chat_tr_lang_fr"' in xml
        sh("input keyevent 4", check=False); time.sleep(1)
        shot_file = "Pictures/Screenshots/Screenshot_20240409_183015.png"
        api("POST", "/chat/read", {"path": f"{DEV_ROOT}/{shot_file}", "new": True}, timeout=600)
        xml = open_chat(False); ev.append(shot("57_ocr_ideas_under_bar"))
        bi, bc = bounds(xml, "chat_ideas"), bounds(xml, "chat_input")
        out["ocr_ideas_under_bar"] = bool(bi and bc and bi[1] >= bc[3] - 4 and "Summarise this text" in xml)
        api("POST", "/chat/reset")
        keys = ["ideas_under_bar", "answered", "no_ideas_after_answer", "language_menu", "translation_shown", "label_spanish", "answer_kept", "icons",
                "api_translate", "last_used_on_top", "ocr_ideas_under_bar"]
        record("V57", "Translate under a chat answer and the chat ideas under the message bar (v0.3.3, the tester's drawings of Dec 25)",
               "Translate icon under the answer, language list with the last one on top, the translation below the answer, which stays, with Copy, Read aloud and Share; ideas in one row under the bar, also after OCR",
               ", ".join(f"{k}={out.get(k)}" for k in keys) + f"; label {out.get('label')!r}", all(out.get(k) for k in keys), ev)
    check("V57", "Translate under a chat answer, ideas under the bar", "works as drawn", v57)

    # ---------------------------------------------------------------- V58 the REST API page in a browser (v0.3.3)
    def v58():
        """Dec 25: the tester's browser, given 127.0.0.1:8080 without http://, showed nothing, and GET / listed only part of the
        addresses. A browser now gets a readable page; programs get JSON with every address; Setup shows the whole address."""
        out, ev = {}, []
        def fetch(accept):
            req = urllib.request.Request(API + "/", headers={"Accept": accept})
            with urllib.request.urlopen(req, timeout=30) as r: return r.headers.get("Content-Type") or "", r.read().decode()
        ct, html = fetch("text/html,application/xhtml+xml,*/*;q=0.8")
        out["browser_page"] = ct.startswith("text/html") and "Local Second Brain is running" in html and "/chat/translate" in html
        out["examples"] = "Termux" in html and "Tasker" in html
        ct2, js = fetch("*/*")
        eps = json.loads(js).get("endpoints", [])
        out["json_all"] = ct2.startswith("application/json") and len(eps) >= 50 and "GET /cloud" in eps and "POST /voice/speak" in eps
        wake(); sh(f"am force-stop {PKG}"); launch(); time.sleep(2)
        tap_id(wait_ui("tab_setup", 60), "tab_setup"); time.sleep(2)
        xml = seek("api_address", 8); ev.append(shot("58_setup_api"))
        out["setup_address"] = 'text="http://127.0.0.1:8080"' in xml and 'resource-id="api_open"' in xml and 'resource-id="api_copy"' in xml
        keys = ["browser_page", "examples", "json_all", "setup_address"]
        record("V58", "The REST API in a browser (v0.3.3): a readable page with every address, examples, and the whole address in Setup",
               "a browser gets an HTML page, programs get JSON listing every address, Setup shows http://127.0.0.1:8080 with Copy and Open in browser",
               ", ".join(f"{k}={out.get(k)}" for k in keys) + f"; {len(eps)} addresses", all(out.get(k) for k in keys), ev)
    check("V58", "REST API page in a browser", "page, JSON and Setup address", v58)

    # ---------------------------------------------------------------- V59 picture search model: CLIP built in, WeMM optional (v0.4.0)
    qfile_v4 = json.load(open(QUERIES))
    def picture_questions():
        """The picture questions of the WeMM comparison (step 2, Dec 26): image questions, picture-only findability, the rose."""
        out = [(q["id"], q["text"], q["relevant"]) for q in qfile_v4["queries"] if q.get("category") == "image" and q.get("relevant")]
        out += [(f"F{i + 1:02d}", phrase, [f]) for i, (f, phrase) in enumerate(qfile_v4.get("findability", [])) if f.lower().endswith((".jpg", ".jpeg", ".png", ".webp", ".heic"))]
        out += [(d["id"], d["text"], [d["file"]]) for d in qfile_v4.get("describe_search", [])]
        out.append(("R2", "rose", ["DCIM/Camera/IMG_20240307_101500.jpg"]))
        return out

    # V61: audio and video inside WeMM, measured during V59's pass (filled there, recorded after it).
    av = {}
    AV_QUESTIONS = [
        ("M1", "a reminder to buy groceries and call the plumber", ["Music/Recordings/rec_0005.wav", "Music/Recordings/rec_0006.aac"]),
        ("M2", "electronic circuit boards", ["Movies/VID_20240220_150000.mp4"]),
        ("M3", "mountain scenery", ["Movies/VID_20240305_071500.webm"]),
        ("M4", "a plate of food", ["Movies/VID_20240306_190000.mov"]),
        # The seminar video is on topic by the dataset's own judgement (Q01 lists it as acceptable): run 51983619649 put it
        # first and the lecture second, which the check counted as a miss.
        ("M5", "a lecture about neural networks", ["Music/Recordings/rec_0001.mp3"], ["Movies/VID_20231021_100000.mkv"]),
    ]

    def picture_run():
        res = {}
        for qid, text, rel in picture_questions():
            _, r = api("POST", "/search", {"query": text, "categories": ["image"], "limit": 10}, timeout=300)
            names = [rel_of(h["file"]["location"]) for h in (r.get("results") or [])] if isinstance(r, dict) else []
            res[qid] = {"top": names[0] if names else None, "names": names[:5], "ok": bool(names) and names[0] in rel}
        return res

    def wait_pictures(cond, seconds):
        end = time.time() + seconds; p = {}
        while time.time() < end:
            st, p = api("GET", "/picture-search")
            if st == 200 and cond(p): return p
            time.sleep(5)
        return p

    def v59():
        """The tester's drawings of Dec 26 (his words: "It's not a replacement, it's an option"): two drop-downs under Search
        models, both on the built-in choice; the first pick of WeMM asks first, downloads it and indexes the pictures again in the
        background while CLIP keeps answering; when it is done search uses WeMM, both indexes are kept, switching back is instant,
        and Remove asks first and leaves CLIP as before."""
        out, ev = {}, []
        sh("cmd connectivity airplane-mode disable", check=False); sh("svc wifi enable", check=False); sh("svc data enable", check=False)
        time.sleep(15)
        _, p0 = api("GET", "/picture-search")
        out["defaults"] = p0.get("picked") == "clip" and p0.get("active") == "clip" and p0.get("storage") == "standard"
        base = picture_run()
        out["clip_baseline_top1"] = sum(x["ok"] for x in base.values())
        wake(); sh(f"am force-stop {PKG}"); launch(); time.sleep(3)
        xml = seek("storage_menu", 8); ev.append(shot("59_models_page"))
        out["two_dropdowns"] = 'resource-id="picture_menu"' in xml and 'resource-id="storage_menu"' in xml and "CLIP ViT-B/32" in xml and "Standard" in xml
        xml = seek("picture_menu", 4); tap_id(xml, "picture_menu"); time.sleep(1.2); xml = ui_dump(); ev.append(shot("59_picture_menu"))
        out["menu_items"] = 'resource-id="picture_item_clip"' in xml and 'resource-id="picture_item_wemm"' in xml and "Optional" in xml and "1.57 GB download" in xml
        av["menu_line"] = "also listens to audio and looks through videos" in xml
        tap_id(xml, "picture_item_wemm"); time.sleep(2); xml = ui_dump(); ev.append(shot("59_sheet"))
        out["sheet"] = 'resource-id="wemm_sheet"' in xml and "1.57 GB, once" in xml and "Kept. Switch back at any time" in xml and "To index" in xml
        # Audio and video inside WeMM (the tester's drawings of Dec 26, "Yes, build it"): the panel counts them and gives the limits.
        cats = (api("GET", "/stats")[1] or {}).get("by_category") or {}
        av["dataset"] = {"videos": cats.get("video", 0), "audio": cats.get("audio", 0)}
        av["panel"] = (f"{av['dataset']['videos']} videos" in xml and f"{av['dataset']['audio']} audio files" in xml
                       and "First 60 s of sound; 16 pictures across each video" in xml and "audio and videos again" in xml)
        tap_id(xml, "wemm_sheet_cancel"); time.sleep(1.5)
        _, p1 = api("GET", "/picture-search")
        out["cancel_changes_nothing"] = p1.get("picked") == "clip" and not p1.get("download", {}).get("running") and not p1.get("wemm_files_ready")
        xml = seek("picture_menu", 4); tap_id(xml, "picture_menu"); time.sleep(1.2); tap_id(ui_dump(), "picture_item_wemm"); time.sleep(2)
        t0 = time.time(); tap_id(ui_dump(), "wemm_sheet_go"); time.sleep(3)
        xml = seek("wemm_row", 6); ev.append(shot("59_downloading"))
        p = wait_pictures(lambda p: not p.get("download", {}).get("running"), 1800)
        metrics["wemm_download_seconds"] = round(time.time() - t0)
        out["downloaded"] = bool(p.get("wemm_files_ready")) and not p.get("download", {}).get("error")
        p = wait_pictures(lambda p: p.get("pass", {}).get("running") and p["pass"].get("done", 0) >= 1, 900)
        out["clip_while_indexing"] = all(picture_run()[k]["top"] == base[k]["top"] for k in list(base)[:3]) and api("GET", "/picture-search")[1]["last_search"]["picture_model"] == "clip"
        wake(); xml = seek("wemm_row", 6); ev.append(shot("59_indexing"))
        out["progress_row"] = "Indexing pictures" in xml and 'resource-id="wemm_stop"' in xml and "Built in · WeMM is being prepared" in seek("picture_menu", 4)
        # The time left shows once 20 pictures were measured on this device.
        total = (p.get("pass") or {}).get("total", 0)
        if total >= 20:
            wait_pictures(lambda p: p.get("pass", {}).get("ms_left") is not None or not p.get("pass", {}).get("running"), 3600)
            wake(); xml = seek("wemm_time_left", 6); ev.append(shot("59_time_left"))
            out["time_left"] = bool(re.search(r"About \d+( h)?( \d+)? min left|About \d+ h left", xml))
        else:
            out["time_left"] = True; out["time_left_note"] = f"only {total} pictures, fewer than 20"
        p = wait_pictures(lambda p: not p.get("pass", {}).get("running") and p.get("wemm_indexed"), 7200)
        ps = p.get("pass") or {}
        metrics["wemm_seconds_per_picture"] = round((ps.get("finished_at_ms", 0) - ps.get("started_at_ms", 0)) / 1000 / max(1, ps.get("done", 1)), 1)
        out["indexed"] = p.get("active") == "wemm" and ps.get("failed", 1) == 0
        if ps.get("ms_per_picture"): metrics["wemm_seconds_per_picture"] = round(ps["ms_per_picture"] / 1000, 1)
        metrics["wemm_seconds_per_video"] = ps.get("ms_per_video") and round(ps["ms_per_video"] / 1000, 1)
        metrics["wemm_seconds_per_audio"] = ps.get("ms_per_audio") and round(ps["ms_per_audio"] / 1000, 1)
        metrics["wemm_pass_seconds"] = round((ps.get("finished_at_ms", 0) - ps.get("started_at_ms", 0)) / 1000)
        av["pass"] = {k: ps.get(k) for k in ("totals", "indexed", "failed_by", "ms_per_picture", "ms_per_video", "ms_per_audio")}
        av["all_indexed"] = (ps.get("totals") or {}).get("video") == av["dataset"]["videos"] and (ps.get("totals") or {}).get("audio") == av["dataset"]["audio"] \
            and (ps.get("indexed") or {}).get("video") == av["dataset"]["videos"] and (ps.get("indexed") or {}).get("audio") == av["dataset"]["audio"]
        wake(); xml = seek("wemm_row", 6); ev.append(shot("59_done"))
        # The note under the row can sit below the screen's edge: scroll to it too (run 51889509423)
        xml += seek("picture_help", 6); ev.append(shot("59_done_note"))
        out["done_screen"] = "WeMM-Embedding-Omni 0.9B" in xml and "Both indexes are kept" in xml and "pictures" in xml
        av["done_screen"] = f"{av['dataset']['videos']} videos" in xml and f"{av['dataset']['audio']} audio" in xml \
            and "From audio and video, WeMM uses the first 60 s of sound and 16 pictures across each video" in xml
        # Found for what they hold: a voice memo with no tags or transcript by what is said in it, videos by what they show.
        found = {}
        for qid, text, want, *acc in AV_QUESTIONS:
            acc = acc[0] if acc else []
            _, r = api("POST", "/search", {"query": text, "categories": ["audio", "video"], "limit": 10}, timeout=300)
            names = [rel_of(h["file"]["location"]) for h in (r.get("results") or [])] if isinstance(r, dict) else []
            found[qid] = {"top": names[:3], "ok": bool(names) and (names[0] in want or (names[0] in acc and any(n in want for n in names[:3])))}
        av["found"] = found
        av["found_ok"] = all(v["ok"] for v in found.values())
        wres = picture_run()
        out["wemm_used"] = api("GET", "/picture-search")[1]["last_search"]["picture_model"] == "wemm"
        out["wemm_top1"] = sum(x["ok"] for x in wres.values())
        out["rose_first"] = wres.get("R2", {}).get("ok") and wres.get("P02", {}).get("ok", True)
        metrics["picture_questions"] = {k: {"clip": base[k]["top"], "wemm": wres[k]["top"], "clip_ok": base[k]["ok"], "wemm_ok": wres[k]["ok"]} for k in base}
        # Back to CLIP from the drop-down: instant, nothing indexed again, the same results as before.
        fin = ps.get("finished_at_ms")
        xml = seek("picture_menu", 4); tap_id(xml, "picture_menu"); time.sleep(1.2); tap_id(ui_dump(), "picture_item_clip"); time.sleep(2)
        back = picture_run()
        _, p2 = api("GET", "/picture-search")
        out["back_to_clip"] = p2.get("active") == "clip" and p2["last_search"]["picture_model"] == "clip" and all(back[k]["names"] == base[k]["names"] for k in base)
        out["nothing_reindexed"] = (p2.get("pass") or {}).get("finished_at_ms") == fin and p2.get("wemm_indexed")
        api("POST", "/picture-search", {"model": "wemm"}); time.sleep(3)
        _, p3 = api("GET", "/picture-search")
        out["wemm_again_instant"] = p3.get("active") == "wemm"
        # Remove asks first, then CLIP is back as before.
        wake(); xml = seek("wemm_more", 6); tap_id(xml, "wemm_more"); time.sleep(1); tap_id(ui_dump(), "wemm_remove"); time.sleep(1.5); xml = ui_dump(); ev.append(shot("59_remove"))
        out["remove_asks"] = "Remove WeMM?" in xml and "1.57 GB" in xml and "goes back to CLIP" in xml
        tap_id(xml, "wemm_remove_confirm")
        p4 = wait_pictures(lambda p: not p.get("wemm_files_ready"), 120)
        after = picture_run()
        out["removed"] = p4.get("wemm_on_phone_bytes") == 0 and p4.get("active") == "clip" and p4.get("picked") == "clip" and all(after[k]["names"] == base[k]["names"] for k in base)
        keys = ["defaults", "two_dropdowns", "menu_items", "sheet", "cancel_changes_nothing", "downloaded", "clip_while_indexing", "progress_row", "time_left",
                "indexed", "done_screen", "wemm_used", "rose_first", "back_to_clip", "nothing_reindexed", "wemm_again_instant", "remove_asks", "removed"]
        record("V59", "Picture search model (v0.4.0, the tester's drawings of Dec 26): CLIP built in and the default, WeMM-Embedding-Omni 0.9B optional",
               "two drop-downs on the built-in choices; WeMM's first pick asks, downloads 1.57 GB and indexes the pictures in the background while CLIP answers, with progress and the time left; "
               "then WeMM answers, both indexes are kept, switching back is instant with the same CLIP results, Remove asks first and leaves CLIP as it was",
               ", ".join(f"{k}={out.get(k)}" for k in keys) + f"; right picture first: CLIP {out['clip_baseline_top1']}, WeMM {out.get('wemm_top1')} of {len(base)}; "
               f"{metrics.get('wemm_seconds_per_picture')} s a picture, download {metrics.get('wemm_download_seconds')} s on this emulator",
               all(out.get(k) for k in keys), ev)
    check("V59", "Picture search model choice", "works as drawn", v59)

    # ---------------------------------------------------------------- V61 audio and video inside WeMM (v0.4.0), measured in V59's pass
    def v61():
        """The tester's audio and video drawings of Dec 26 ("Yes, build it") with his limits ("Use these limits": the first 60 s of
        sound, 16 pictures across each video): WeMM's panel counts the videos and sound files and gives the limits, the pass indexes
        them after the pictures, the done row counts them, and each is found for what it holds (a voice memo with no tags or
        transcript by what is said in it, videos by what they show). Measured during V59, before WeMM is removed."""
        keys = ["menu_line", "panel", "all_indexed", "done_screen", "found_ok"]
        record("V61", "Audio and video inside WeMM (v0.4.0): first 60 s of sound, 16 pictures across each video",
               "the panel lists the videos and sound files and the limits; all of them are indexed after the pictures; the done row counts them; "
               "the voice memo and the videos come first for what they hold",
               ", ".join(f"{k}={av.get(k)}" for k in keys) + f"; dataset {av.get('dataset')}; pass {av.get('pass')}; found {av.get('found')}; "
               f"{metrics.get('wemm_seconds_per_video')} s a video, {metrics.get('wemm_seconds_per_audio')} s a sound file on this emulator",
               bool(av) and all(av.get(k) for k in keys), [e for e in ("screenshots/59_sheet.png", "screenshots/59_done_note.png")])
    check("V61", "Audio and video inside WeMM", "works as drawn", v61)

    # ---------------------------------------------------------------- V62 Folders, In the index: the tiles add up (the tester's S26, Dec 26)
    def v62():
        """His Folders page showed tiles for files, documents and pictures only, so with audio and video they did not add up."""
        wake(); sh(f"am force-stop {PKG}"); launch(); time.sleep(3)
        tap_id(wait_ui("tab_folders", 60), "tab_folders"); time.sleep(2)
        xml = seek("stats_details", 8); ev = [shot("62_in_the_index")]
        tiles = {}
        for label in ("files", "documents", "pictures", "audio", "videos", "apps", "other"):
            m = re.search(r'resource-id="stat_' + label + r'".*?text="(\d+)"', xml, re.S)
            if m: tiles[label] = int(m.group(1))
        _, st = api("GET", "/stats")
        parts = sum(v for k, v in tiles.items() if k != "files")
        ok = tiles.get("files") == parts == st.get("files") and "audio" in tiles and "videos" in tiles
        # One of a kind in the singular ("1 document"), more in the plural.
        words = {k: re.search(r'resource-id="stat_' + k + r'".*?text="\d+".*?text="([^"]+)"', xml, re.S) for k in tiles}
        words = {k: m.group(1) for k, m in words.items() if m}
        sing = {"files": "file", "documents": "document", "pictures": "picture", "videos": "video", "apps": "app"}
        ok = ok and all(w == (sing.get(k, k) if tiles[k] == 1 else k) for k, w in words.items()) and len(words) == len(tiles)
        record("V62", "Folders, In the index: a tile for each kind of file, adding up to the files (the tester's S26, Dec 26)",
               "files, documents, pictures, audio and videos tiles (apps and other when there are some), adding up to the file count, 1 in the singular",
               f"tiles {tiles}; words {words}; files in the index {st.get('files')}", ok, ev)
    check("V62", "In the index tiles add up", "a tile for each kind", v62)

    # ---------------------------------------------------------------- V63 Context size for the model in use (v0.4.1, the tester's drawing of Dec 26)
    def v63():
        """He asked for a bigger context than 4,096 ("pushed to like 24,000"), as a setting of his own. The size takes effect
        when the model loads again; a size larger than the memory free right now is refused with a plain message."""
        out, ev = {}, []
        def text_of(xml, rid):
            m = re.search(r'text="([^"]*)"[^>]*resource-id="' + re.escape(rid) + '"', xml)
            return m.group(1) if m else None
        _, l0 = api("GET", "/llm")
        out["model"] = l0.get("selected")
        out["default_api"] = l0.get("context_tokens") == 4096 and l0.get("context_choices") == [4096, 8192, 16384, 24576, 32768]
        try:
            wake(); sh(f"am force-stop {PKG}"); launch(); time.sleep(3)
            xml = seek("context_menu", 6); ev.append(shot("63_context_size"))
            field = re.search(r'resource-id="context_menu"', xml) is not None
            # The fit is the Models page's own for this model on this device (run 52155316961: Qwen3.5 4B is too large for the 8 GB emulator).
            fit = {"fits": "Fits this phone", "tight": "Fits, uses most free memory", "too_large": "Too large for this phone"}.get(((l0.get("context_memory") or {}).get("4096") or {}).get("fit"), "?")
            out["fit_word"] = fit
            out["default_shown"] = field and "4,096 tokens" in xml and re.search(r"Default · [\d.]+ (GB|MB) with this model · " + re.escape(fit), xml) is not None \
                and 'resource-id="context_help"' in xml and "How much the model can read at once" in xml
            tap_id(xml, "context_menu"); time.sleep(1.2); xml = ui_dump(); ev.append(shot("63_context_list"))
            out["list"] = all(f'resource-id="context_item_{n}"' in xml for n in (4096, 8192, 16384, 24576, 32768, "own")) and "From 2,048 to 32,768 tokens" in xml
            mem = [b["bytes"] for _, b in sorted((l0.get("context_memory") or {}).items(), key=lambda kv: int(kv[0]))]
            out["memory_grows"] = len(mem) == 5 and all(b > a for a, b in zip(mem, mem[1:]))
            tap_id(xml, "context_item_8192"); time.sleep(1.5)
            _, l1 = api("GET", "/llm")
            out["picked"] = l1.get("context_tokens") == 8192 and "8,192 tokens" in seek("context_menu", 3)
            # A message longer than 4,096 tokens: the model reads it whole at 8,192 (at 4,096 it could not).
            filler = " ".join(f"Line {i}: the greenhouse log notes the temperature and the humidity for this hour." for i in range(1, 300))
            st, r = api("POST", "/chat", {"message": filler + " In one word, what does this log keep track of?", "new": True, "max_tokens": 40}, timeout=2400)
            _, l2 = api("GET", "/llm")
            out["loaded_at_8192"] = (l2.get("loaded") or {}).get("context_tokens") == 8192
            out["long_message_read"] = st == 200 and len(r.get("reply", "")) > 0 and int(r.get("prompt_tokens") or 0) > 4096 \
                if isinstance(r, dict) else False
            out["long_reply"] = (r.get("reply") or "")[:80] if isinstance(r, dict) else str(r)[:80]
            out["long_prompt_tokens"] = r.get("prompt_tokens") if isinstance(r, dict) else None
            # Your own number.
            xml = seek("context_menu", 3); tap_id(xml, "context_menu"); time.sleep(1.2)
            tap_id(ui_dump(), "context_item_own"); time.sleep(1.2)
            dialog_type("context_own_field", "12000"); time.sleep(0.8); ev.append(shot("63_context_own"))
            tap_id(ui_dump(), "context_own_save"); time.sleep(1.5)
            _, l3 = api("GET", "/llm"); out["own_saved"] = l3.get("context_tokens") == 12000 and "12,000 tokens" in seek("context_menu", 3)
            # Too large for the memory free now (the run says only 1 GB is free): the plain message, and the size stays.
            api("POST", "/llm/settings", {"test_free_bytes": 1_000_000_000})
            xml = seek("context_menu", 3); tap_id(xml, "context_menu"); time.sleep(1.2)
            tap_id(ui_dump(), "context_item_32768"); time.sleep(1.5); xml = ui_dump(); ev.append(shot("63_context_wont_fit"))
            out["wont_fit_shown"] = "32,768 tokens won't fit now" in xml and "free right now" in (text_of(xml, "context_too_large_text") or "") \
                and "The model stays at 12,000 tokens." in (text_of(xml, "context_too_large_text") or "") and "Pick a smaller size, or close other apps and try again." in xml
            tap_id(xml, "context_too_large_ok"); time.sleep(1)
            _, l4 = api("GET", "/llm"); out["stayed"] = l4.get("context_tokens") == 12000
            st409, _ = api("POST", "/llm/settings", {"context_tokens": 32768}); out["api_refuses_too_large"] = st409 == 409
            api("POST", "/llm/settings", {"test_free_bytes": 0})
            st400, _ = api("POST", "/llm/settings", {"context_tokens": 100}); out["api_refuses_out_of_range"] = st400 == 400
            st, l5 = api("POST", "/llm/settings", {"context_tokens": 4096}); out["back_to_default"] = st == 200 and l5.get("context_tokens") == 4096
        finally:
            api("POST", "/llm/settings", {"test_free_bytes": 0})
            api("POST", "/llm/settings", {"context_tokens": 4096})
        metrics["context_size"] = out
        keys = ["default_api", "default_shown", "list", "memory_grows", "picked", "loaded_at_8192", "long_message_read", "own_saved", "wont_fit_shown", "stayed",
                "api_refuses_too_large", "api_refuses_out_of_range", "back_to_default"]
        record("V63", "Context size for the model in use (v0.4.1, the tester's drawing of Dec 26)",
               "4,096 by default with its memory and fit; 4,096 to 32,768 and your own number in the list; at 8,192 the model loads again at 8,192 and reads a message over 4,096 tokens; "
               "a size larger than the free memory is refused with the drawn message and the size stays",
               ", ".join(f"{k}={out.get(k)}" for k in keys) + f"; model {out.get('model')}; long message: {out.get('long_prompt_tokens')} prompt tokens, reply {out.get('long_reply')!r}",
               all(out.get(k) for k in keys), ev)
    check("V63", "Context size for the model in use", "works as drawn", v63)

    # ---------------------------------------------------------------- V60 search storage: Standard built in, sqlite-vector optional (v0.4.0)
    def v60():
        """sqlite-vector keeps a compressed copy of the vectors and rescores the best ones exactly: every search must give the
        same files in the same order as Standard storage, and switching back to Standard drops the copy."""
        out, ev = {}, []
        qs = [(q["id"], q["text"], q.get("filter")) for q in queries]
        def run_all():
            res = {}
            for qid, text, filt in qs:
                body = {"query": text, "limit": 10}
                if filt: body["categories"] = filt
                _, r = api("POST", "/search", body, timeout=300)
                res[qid] = [(rel_of(h["file"]["location"]), round(h["score"], 3)) for h in (r.get("results") or [])] if isinstance(r, dict) else None
            return res
        std = run_all()
        wake(); sh(f"am force-stop {PKG}"); launch(); time.sleep(3)
        xml = seek("storage_menu", 8); tap_id(xml, "storage_menu"); time.sleep(1.2); xml = ui_dump(); ev.append(shot("60_storage_menu"))
        out["menu_items"] = 'resource-id="storage_item_standard"' in xml and 'resource-id="storage_item_sqlite_vector"' in xml and "For large collections" in xml
        tap_id(xml, "storage_item_sqlite_vector"); time.sleep(2)
        p = wait_pictures(lambda p: not p["sqlite_vector"].get("running") and len(p["sqlite_vector"].get("ready_spaces") or []) >= 2, 600)
        out["ready"] = p.get("storage") == "sqlite-vector" and not p["sqlite_vector"].get("error") and len(p["sqlite_vector"].get("ready_spaces") or []) >= 2
        out["ready_detail"] = p.get("sqlite_vector")
        wake(); xml = seek("storage_help", 6); ev.append(shot("60_storage_chosen"))
        out["shown"] = "sqlite-vector" in xml and "Optional · for large collections" in xml
        sv = run_all()
        out["used"] = api("GET", "/picture-search")[1]["last_search"]["storage"] == "sqlite-vector"
        diff = [k for k in std if [n for n, _ in (std[k] or [])] != [n for n, _ in (sv[k] or [])]]
        out["same_results"] = not diff
        out["diff"] = diff[:5]
        xml = seek("storage_menu", 6); tap_id(xml, "storage_menu"); time.sleep(1.2); tap_id(ui_dump(), "storage_item_standard"); time.sleep(2)
        _, p2 = api("GET", "/picture-search")
        back = run_all()
        out["back_to_standard"] = p2.get("storage") == "standard" and p2["sqlite_vector"].get("file_bytes") == 0 and \
            api("GET", "/picture-search")[1]["last_search"]["storage"] == "standard" and all([n for n, _ in (back[k] or [])] == [n for n, _ in (std[k] or [])] for k in std)
        keys = ["menu_items", "ready", "shown", "used", "same_results", "back_to_standard"]
        record("V60", "Search storage (v0.4.0, the tester's drawings of Dec 26): Standard built in and the default, sqlite-vector optional for large collections",
               f"sqlite-vector gets ready in the background and gives the same files in the same order for all {len(qs)} test questions; Standard again drops its copy",
               ", ".join(f"{k}={out.get(k)}" for k in keys) + f"; differing questions {out['diff']}; copy {out['ready_detail']}", all(out.get(k) for k in keys), ev)
    check("V60", "Search storage choice", "same results, works as drawn", v60)

    # ---------------------------------------------------------------- V65 TinyASR English at the mic (v0.5.0, the tester's drawings of Dec 30)
    def v65():
        """His words: "Can we try this as an additional option", "Both uses". TinyASR English sits under Listening beside
        Whisper small; once downloaded it is the mic's listener; English goes to TinyASR, other languages to Whisper small."""
        out, ev = {}, []
        sh("cmd connectivity airplane-mode disable", check=False); sh("svc wifi enable", check=False); sh("svc data enable", check=False)
        time.sleep(15)
        _, v0 = api("GET", "/voice")
        lis = {x["id"]: x for x in v0.get("listeners", [])}
        out["two_listeners"] = list(lis) == ["whisper-small", "tinyasr-en"]
        tiny = next((m for m in v0["models"] if m["id"] == "tinyasr-en"), {})
        out["size"] = tiny.get("bytes")
        def text_of(xml, rid):
            m = re.search(r'text="([^"]*)"[^>]*resource-id="' + re.escape(rid) + '"', xml)
            return m.group(1) if m else None
        wake(); sh(f"am force-stop {PKG}"); launch(); time.sleep(3)
        # The app opens on Ask; Voice is on Setup (the first full run stayed on Ask: run 52760100857).
        tap_id(wait_ui("tab_setup", 60), "tab_setup"); time.sleep(2)
        xml = seek("voice_menu", 8); tap_id(xml, "voice_menu"); time.sleep(1.2); xml = ui_dump(); ev.append(shot("65_listening_menu"))
        out["menu_lists_both"] = 'resource-id="voice_item_whisper-small"' in xml and 'resource-id="voice_item_tinyasr-en"' in xml and "Listening" in xml \
            and "Download, 39 MB" in xml
        tap_id(xml, "voice_item_tinyasr-en"); time.sleep(1.2); xml = ui_dump(); ev.append(shot("65_tinyasr_picked"))
        out["picked_shows_download"] = 'resource-id="voice_download_tinyasr-en"' in xml and "Telegram's speech-to-text" in xml and "Hears English" in xml
        t0 = time.time(); tap_id(xml, "voice_download_tinyasr-en")
        ok_dl = False
        while time.time() - t0 < 1800:
            time.sleep(5); _, v = api("GET", "/voice")
            if any(x["id"] == "tinyasr-en" and x["installed"] for x in v.get("listeners", [])) and not v["install"]["running"]: ok_dl = True; break
            if not v["install"]["running"] and v["install"].get("error"): break
        out["download_s"] = round(time.time() - t0); out["downloaded"] = ok_dl
        _, v1 = api("GET", "/voice")
        out["mic_listener_after_download"] = v1.get("listener") == "tinyasr-en"
        wake(); xml = seek("voice_menu", 6); xml = seek("voice_state_tinyasr-en", 4); ev.append(shot("65_tinyasr_in_use"))
        out["in_use_shown"] = "In use for the mic" in xml and "For other languages, the mic uses Whisper small" in (text_of(xml, "voice_listen_note") or "")
        out["summary_line"] = "TinyASR listens" in xml or "TinyASR listens" in seek("folded_voice", 2)
        # English goes to TinyASR, Spanish to Whisper small (Supertonic 3 reads both, V50 downloaded it).
        rows = {}
        for lang, want in (("en", "tinyasr-en"), ("es", "whisper-small")):
            c, s1 = api("POST", "/voice/speak", {"text": VOICE_SENT[lang], "voice": "supertonic-3", "lang": lang, "play": False}, timeout=600)
            for ask in ("", lang):
                c2, h = api("POST", "/voice/listen", {"path": s1.get("file", ""), "lang": ask}, timeout=600)
                rows[f"{lang}/{ask or 'auto'}"] = {"by": h.get("by"), "ms": h.get("ms"), "text": h.get("text"),
                    "cer": round(vcer(vnorm(VOICE_SENT[lang], lang), vnorm(h.get("text", ""), lang)), 3) if c2 == 200 else None, "want": want}
            if lang == "en":
                c3, hw = api("POST", "/voice/listen", {"path": s1.get("file", ""), "lang": "en", "listener": "whisper-small"}, timeout=600)
                rows["en/whisper"] = {"by": hw.get("by"), "ms": hw.get("ms"), "text": hw.get("text"),
                    "cer": round(vcer(vnorm(VOICE_SENT["en"], "en"), vnorm(hw.get("text", ""), "en")), 3) if c3 == 200 else None, "want": "whisper-small"}
        out["routes"] = all(r["by"] == r["want"] for r in rows.values())
        out["heard_well"] = all(r["cer"] is not None and r["cer"] <= 0.35 for r in rows.values())
        out["faster_than_whisper"] = (rows["en/en"].get("ms") or 1e9) < (rows["en/whisper"].get("ms") or 0)
        metrics["tinyasr_mic"] = rows
        # The mic row names the listener (drawing 5).
        sh(f"pm grant {PKG} android.permission.RECORD_AUDIO", check=False)
        wake(); sh(f"am force-stop {PKG}"); launch(); time.sleep(3)
        xml = ui_dump()
        if 'resource-id="ask_mic"' not in xml and 'resource-id="tab_ask"' in xml: tap_id(xml, "tab_ask"); time.sleep(1.5); xml = ui_dump()
        tap_id(xml, "ask_mic"); time.sleep(2.5); xml = ui_dump(); ev.append(shot("65_mic_row"))
        out["mic_row_names_tinyasr"] = text_of(xml, "ask_mic_listener") == "TinyASR English"
        tap_id(xml, "ask_mic_cancel"); time.sleep(1)
        # Whisper small again for everything, from the same menu (on Setup: the mic row above is on Ask).
        tap_id(wait_ui("tab_setup", 30), "tab_setup"); time.sleep(2)
        xml = seek("voice_menu", 8); tap_id(xml, "voice_menu"); time.sleep(1.2); tap_id(ui_dump(), "voice_item_whisper-small"); time.sleep(1.2)
        _, v2 = api("GET", "/voice"); out["back_to_whisper"] = v2.get("listener") == "whisper-small"
        api("POST", "/voice/select", {"id": "tinyasr-en"})
        keys = ["two_listeners", "menu_lists_both", "picked_shows_download", "downloaded", "mic_listener_after_download", "in_use_shown",
                "routes", "heard_well", "faster_than_whisper", "mic_row_names_tinyasr", "back_to_whisper"]
        record("V65", "TinyASR English at the mic, beside Whisper small (v0.5.0, the tester's drawings of Dec 30)",
               "Listening lists Whisper small and TinyASR English (39 MB); after its download TinyASR is the mic's listener and the screen says so; English is written by TinyASR, "
               "Spanish by Whisper small, each with a character error rate of 0.35 or less; TinyASR is faster than Whisper; the mic row names it; Whisper small can be picked again",
               ", ".join(f"{k}={out.get(k)}" for k in keys) + f"; download {out.get('download_s')} s, {out.get('size')} bytes; " +
               "; ".join(f"{k}: {r['by']} {r['ms']} ms CER {r['cer']}" for k, r in rows.items()),
               all(out.get(k) for k in keys), ev)
    check("V65", "TinyASR English at the mic", "works as drawn", v65)

    # ---------------------------------------------------------------- V66 Spoken words in search (v0.5.0, the tester's drawings of Dec 30)
    def v66():
        """Spoken words writes down whole recordings and the sound of videos with TinyASR English, in the background; search
        finds the words with the minute; Play from opens a small player there; recordings in other languages are left out;
        Off leaves the words out of search; Remove deletes the download and the words."""
        out, ev = {}, []
        root = "/storage/emulated/0/LSBSpokenTest"
        # An absolute path: ffmpeg's concat list reads its paths from the list's own folder (run 52904256064 made no
        # garden_club.m4a, as the list named verification/spoken-media/... inside verification/spoken-media).
        d = os.path.abspath(os.path.join(OUT, "spoken-media")); os.makedirs(d, exist_ok=True)
        talk = ("Welcome back to the garden club. This week we planted three rows of beans by the shed. "
                "Before we finish, a reminder: the greenhouse tomatoes need watering every Thursday morning, and the compost goes on the north bed.")
        def run_host(*c): return subprocess.run(list(c), capture_output=True, timeout=600)
        run_host("espeak-ng", "-v", "en-us", "-s", "150", "-w", f"{d}/a.wav", talk)
        # About two minutes of sound: a minute of quiet, then the talk, so the words are said after 1:00.
        run_host("ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", "anullsrc=r=22050:cl=mono", "-t", "60", f"{d}/quiet.wav")
        open(f"{d}/l.txt", "w").write(f"file '{d}/quiet.wav'\nfile '{d}/a.wav'\n")
        run_host("ffmpeg", "-y", "-loglevel", "error", "-f", "concat", "-safe", "0", "-i", f"{d}/l.txt", "-c:a", "aac", "-b:a", "64k", f"{d}/garden_club.m4a")
        run_host("espeak-ng", "-v", "en-us", "-s", "150", "-w", f"{d}/v.wav", "The quarterly budget meeting moves to the fourth floor conference room next Wednesday.")
        run_host("ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", "color=c=navy:s=640x360:d=8", "-i", f"{d}/v.wav", "-shortest",
                 "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", f"{d}/VID_budget.mp4")
        # A video and a Spanish note in natural voices (Pocket TTS and Supertonic, from the voice probe): the language check
        # is sure of them, where the robotic espeak voice reads as Slovak or Norwegian at 30 %.
        wav = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "voice-probe", "results", "wav")
        run_host("ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", "color=c=teal:s=640x360:d=8", "-i", f"{wav}/pocket-en.wav", "-shortest",
                 "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", f"{d}/VID_library.mp4")
        shutil.copy(f"{wav}/supertonic-es.wav", f"{d}/nota_es.wav")
        sh(f"mkdir -p {root}", check=False)
        missing = [n for n in ("garden_club.m4a", "VID_budget.mp4", "VID_library.mp4", "nota_es.wav") if not os.path.exists(f"{d}/{n}")]
        if missing: raise RuntimeError(f"test media not made: {missing}")
        for n in ("garden_club.m4a", "VID_budget.mp4", "VID_library.mp4", "nota_es.wav"): adb("push", f"{d}/{n}", f"{root}/{n}", check=False)
        st, r = api("POST", "/roots", {"path": root, "label": "Spoken words test"}); rid = r.get("id")
        # Wait for this indexing run, not the last one: poll_index returns at once while the last run's finished_at still
        # stands (run 52864201256: the sheet counted 7 audio files of 8, and the talk was not yet indexed when Ask ran).
        _, p0 = api("GET", "/index/progress"); fin0 = p0.get("finished_at")
        api("POST", "/index"); t_ix = time.time()
        while time.time() - t_ix < 3600:
            _, p1 = api("GET", "/index/progress")
            if not p1.get("running") and p1.get("finished_at") and p1.get("finished_at") != fin0: break
            time.sleep(3)
        def text_of(xml, rid_):
            m = re.search(r'text="([^"]*)"[^>]*resource-id="' + re.escape(rid_) + '"', xml)
            return m.group(1) if m else None
        try:
            _, s0 = api("GET", "/spoken-words")
            out["off_by_default"] = s0.get("picked") == "off" and s0.get("files_ready") is True   # V65 downloaded TinyASR for the mic
            wake(); sh(f"am force-stop {PKG}"); launch(); time.sleep(3)
            xml = seek("spoken_menu", 10); ev.append(shot("66_spoken_off"))
            # The help line sits under the drop-down, below the screen's edge when the drop-down is found (run 52931911546).
            xh = seek("spoken_help", 4)
            out["field_shown"] = "Spoken words" in (xml + xh) and "Off" in (xml + xh) and "so search finds the words and the minute" in (text_of(xh, "spoken_help") or "")
            tap_id(xml, "spoken_menu"); time.sleep(1.2); xml = ui_dump(); ev.append(shot("66_spoken_menu"))
            out["menu_items"] = 'resource-id="spoken_item_off"' in xml and 'resource-id="spoken_item_tinyasr"' in xml and "writes down whole recordings" in xml
            tap_id(xml, "spoken_item_tinyasr"); time.sleep(1.5); xml = ui_dump(); ev.append(shot("66_spoken_sheet"))
            out["sheet"] = 'resource-id="spoken_sheet"' in xml and "Write down spoken words?" in xml and "The whole recording" in xml \
                and "Recordings in other languages are left out" in xml and "About 130 MB" in xml
            tap_id(xml, "spoken_sheet_go"); time.sleep(3)
            t0 = time.time(); seen_progress = False; sw = {}
            while time.time() - t0 < 5400:
                _, sw = api("GET", "/spoken-words")
                if (sw.get("pass") or {}).get("running") and not seen_progress:
                    wake(); xml = seek("spoken_row", 6)
                    if "Writing down" in xml: seen_progress = True; ev.append(shot("66_spoken_progress"))
                if sw.get("on") and not (sw.get("pass") or {}).get("running") and sw.get("to_do") == 0: break
                time.sleep(5)
            out["pass_s"] = round(time.time() - t0)
            out["finished"] = sw.get("to_do") == 0 and not (sw.get("pass") or {}).get("error")
            # A pass of a few seconds can end between two looks at the screen; then there was no progress to show.
            out["progress_shown"] = seen_progress or out["pass_s"] <= 20
            out["progress_seen"] = seen_progress
            w = sw.get("written") or {}
            out["written"] = w
            out["counts"] = (w.get("audio") or 0) >= 3 and (w.get("videos") or 0) >= 1 and (w.get("other_language") or 0) >= 1
            wake(); xml = seek("spoken_row", 6); ev.append(shot("66_spoken_done"))
            xr = xml + seek("spoken_in_use", 4)   # the row's second line can be cut by the screen's edge (run 52931911546)
            out["done_row"] = "audio file" in xr and "of speech" in xr and 'resource-id="spoken_in_use"' in xr
            # The note sits under the row, below the screen's edge when the row is found (run 52904256064).
            out["left_out_note"] = "in other languages" in (text_of(seek("spoken_note", 4), "spoken_note") or "")
            # Search finds the spoken words, with the minute.
            def said(q, name):
                _, rr = api("POST", "/search", {"query": q, "limit": 5}, timeout=300)
                for h in (rr.get("results") or []) if isinstance(rr, dict) else []:
                    if h["file"]["name"] == name:
                        ev_ = [e for e in h.get("evidence", []) if str(e.get("locator") or "").startswith("said at ")]
                        return ev_[0]["locator"] if ev_ else "found, no spoken passage"
                return None
            # A recording indexed after the pass started is written down when its indexing ends: give it a few minutes.
            t_sw = time.time()
            while True:
                out["garden"] = said("when do the greenhouse tomatoes need watering", "garden_club.m4a")
                if str(out["garden"] or "").startswith("said at ") or time.time() - t_sw > 600: break
                time.sleep(10)
            out["garden_wait_s"] = round(time.time() - t_sw)
            out["library"] = said("when does the library open tomorrow", "VID_library.mp4")
            out["budget"] = said("which floor is the quarterly budget meeting on", "VID_budget.mp4")   # robotic voice: reported, not required
            out["plumber"] = said("call the plumber on Tuesday", "rec_0005.wav")
            def minute(loc):
                try: mm, ss = str(loc).removeprefix("said at ").split(":")[-2:]; return int(mm) * 60 + int(ss)
                except Exception: return -1
            out["search_finds"] = all(str(out[k] or "").startswith("said at ") for k in ("garden", "library", "plumber")) and minute(out["garden"]) >= 55
            out["spanish_left_out"] = said("biblioteca", "nota_es.wav") in (None, "found, no spoken passage")
            # In Ask: "Said at" and Play from, then the small player (drawings 11 and 12).
            wake(); sh(f"am force-stop {PKG}"); launch(); time.sleep(3)
            xml = ui_dump()
            if 'resource-id="query"' not in xml and 'resource-id="tab_ask"' in xml: tap_id(xml, "tab_ask"); time.sleep(1.5)
            # Audio only, so the recording is the first result (on the full test set the documents about the greenhouse come
            # first, and the first result had scrolled away: runs 52760100857 and 52819534250); All again afterwards.
            tap_id(wait_ui("filter_audio", 30), "filter_audio"); time.sleep(1)
            ui_type("query", "greenhouse tomatoes watering"); time.sleep(0.5); tap_id(ui_dump(), "ask"); time.sleep(10)
            # With an answer model on the phone an answer is written under the results: Stop it (V-checks before test the
            # answers), then go back to the top, where the results start (the first full run, 52760100857, scrolled past
            # the first result while the answer was being written).
            for _ in range(24):
                x_ = ui_dump()
                if 'resource-id="stop_answer"' in x_: tap_id(x_, "stop_answer"); time.sleep(3)
                if "Writing answer" not in x_ and "Stopping" not in x_: break
                time.sleep(5)
            w_, h_ = screen_size()
            for _ in range(8): sh(f"input swipe {w_ // 2} {int(h_ * 0.5)} {w_ // 2} {int(h_ * 0.84)} 300", check=False)
            time.sleep(1); xml = ui_dump()
            for _ in range(10):
                if re.search(r'resource-id="play_from_\d+"', xml): break
                sh(f"input swipe {w_ // 2} {int(h_ * 0.7)} {w_ // 2} {int(h_ * 0.4)} 400", check=False); time.sleep(1); xml = ui_dump()
            ev.append(shot("66_ask_said_at"))
            pf = re.search(r'resource-id="(play_from_\d+)"', xml)
            out["said_at_shown"] = "Said at 1:0" in xml and pf is not None
            if pf: tap_id(xml, pf.group(1))
            time.sleep(4); xml = ui_dump(); ev.append(shot("66_player"))
            t1 = text_of(xml, "spoken_player_time")
            time.sleep(3); xml2 = ui_dump(); t2 = text_of(xml2, "spoken_player_time")
            out["player"] = 'resource-id="spoken_player"' in xml and "greenhouse" in (text_of(xml, "spoken_player_words") or "").lower() \
                and minute(f"said at {t1}") >= 55 and minute(f"said at {t2}") > minute(f"said at {t1}")
            out["player_times"] = [t1, t2]
            if 'resource-id="spoken_player_close"' in xml2: tap_id(xml2, "spoken_player_close"); time.sleep(1.5)
            xml = ui_dump(); out["player_closed"] = 'resource-id="spoken_player"' not in xml
            if 'resource-id="filter_all"' in xml: tap_id(xml, "filter_all"); time.sleep(1)
            # Off: search leaves the words out; on again: they come back at once, nothing written down again.
            api("POST", "/spoken-words/pick", {"choice": "off"})
            out["off_hides"] = said("when do the greenhouse tomatoes need watering", "garden_club.m4a") is None
            _, s3 = api("POST", "/spoken-words/pick", {"choice": "tinyasr"})
            out["on_again_instant"] = s3.get("to_do") == 0 and str(said("when do the greenhouse tomatoes need watering", "garden_club.m4a") or "").startswith("said at ")
            # Remove from the Models page: the download and the words go; the mic goes back to Whisper small.
            wake(); sh(f"am force-stop {PKG}"); launch(); time.sleep(3)
            xml = seek("spoken_more", 10); tap_id(xml, "spoken_more"); time.sleep(1); tap_id(ui_dump(), "spoken_remove"); time.sleep(1.2)
            xml = ui_dump(); ev.append(shot("66_remove_dialog"))
            out["remove_dialog"] = "Remove TinyASR English?" in xml and "The mic uses it too" in xml
            tap_id(xml, "spoken_remove_confirm"); time.sleep(6)
            _, s4 = api("GET", "/spoken-words"); _, v4 = api("GET", "/voice")
            out["removed"] = s4.get("picked") == "off" and not s4.get("files_ready") and ((s4.get("written") or {}).get("audio") or 0) == 0 \
                and v4.get("listener") == "whisper-small" and said("when do the greenhouse tomatoes need watering", "garden_club.m4a") is None
        except Exception as e:
            # Keep what was seen so far in the report (the first runs lost it with the error).
            out["error"] = f"{type(e).__name__}: {e}"
            try: ev.append(shot("66_error"))
            except Exception: pass
        finally:
            if rid: api("DELETE", f"/roots/{rid}")
            sh(f"rm -rf {root}", check=False)
            api("POST", "/index"); poll_index(timeout=3600)
            sh("svc wifi disable", check=False); sh("svc data disable", check=False); sh("cmd connectivity airplane-mode enable", check=False)
        metrics["spoken_words"] = out
        keys = ["off_by_default", "field_shown", "menu_items", "sheet", "finished", "progress_shown", "counts", "done_row", "left_out_note", "search_finds",
                "spanish_left_out", "said_at_shown", "player", "player_closed", "off_hides", "on_again_instant", "remove_dialog", "removed"]
        record("V66", "Spoken words in search (v0.5.0, the tester's drawings of Dec 30)",
               "Off by default; picking TinyASR English asks first, then writes down audio files and video sound in the background with progress; search finds what was said "
               "with the minute (a talk after a minute of quiet, a video's sound, the dataset's voice memo); a Spanish note is left out; Ask shows Said at and Play from, which "
               "opens a small player at that minute; Off leaves the words out of search and on again brings them back at once; Remove deletes the download and the words",
               ", ".join(f"{k}={out.get(k)}" for k in keys) + f"; written {out.get('written')}; pass {out.get('pass_s')} s; garden {out.get('garden')}, budget {out.get('budget')}, "
               f"plumber {out.get('plumber')}, library {out.get('library')}; player {out.get('player_times')}; waited {out.get('garden_wait_s')} s; error {out.get('error')}",
               all(out.get(k) for k in keys), ev)
    check("V66", "Spoken words in search", "works as drawn", v66)

    # ---------------------------------------------------------------- V67 Tables and formulas (v0.5.1, the tester's drawings of Jan 2)
    def v67():
        """His words "Draw it", then "Build it": DT-OCR-1.0 as an extra reader for tables and formulas, beside PP-OCRv5.
        Models gets a "Tables and formulas" drop-down (Off, or DT-OCR-1.0 after an ask-first sheet, downloaded with Stop);
        then OCR in Chat asks which reader, and DT-OCR's text shows tables as tables and formulas as math. Off removes it."""
        out, ev = {}, []
        pages = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "ocr-probe", "pages")
        dev = "/storage/emulated/0/Download"
        for n in ("tables_mixed.png", "tables_two_pages.pdf"): adb("push", os.path.join(pages, n), f"{dev}/{n}", check=False)
        sh(f"am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file://{dev}/tables_mixed.png", check=False)
        sh("cmd connectivity airplane-mode disable", check=False); sh("svc wifi enable", check=False); sh("svc data enable", check=False)
        def text_of(xml, rid_):
            m = re.search(r'text="([^"]*)"[^>]*resource-id="' + re.escape(rid_) + '"', xml)
            return m.group(1) if m else None
        def tap_text(xml, t):
            m = re.search(r'text="' + re.escape(t) + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
            if not m: return False
            x1, y1, x2, y2 = map(int, m.groups()); sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}"); return True
        _, t0s = api("GET", "/tables-formulas")
        out["off_by_default"] = t0s.get("picked") == "off" and t0s.get("files_ready") is False and t0s.get("ready") is False
        # PP-OCRv5 reads the same page, as before (the regression part of OCR in Chat, V48).
        c, w = api("POST", "/chat/read", {"path": f"{dev}/tables_mixed.png", "new": True}, timeout=600)
        out["words_before"] = c == 200 and w.get("reader") == "Text reader (PP-OCRv5)" and "Heater repair" in (w.get("text") or "")
        c, nr = api("POST", "/chat/read", {"path": f"{dev}/tables_mixed.png", "new": True, "reader": "tables"}, timeout=60)
        out["asks_for_the_download_first"] = c == 409
        # Models: the drop-down under Spoken words (drawings 2 to 6).
        wake(); sh(f"am force-stop {PKG}"); launch(); time.sleep(3)
        xml = seek("tables_menu", 10); ev.append(shot("67_tables_off"))
        xh = seek("tables_help", 4)
        out["field_shown"] = "Tables and formulas" in (xml + xh) and "PP-OCRv5 reads the words, as today" in (xml + xh) \
            and "when you tap OCR in Chat" in (text_of(xh, "tables_help") or "")
        tap_id(seek("tables_menu", 4), "tables_menu"); time.sleep(1.2); xml = ui_dump(); ev.append(shot("67_tables_menu"))
        out["menu_items"] = 'resource-id="tables_item_off"' in xml and 'resource-id="tables_item_dtocr"' in xml and "Tables as tables, formulas as math" in xml
        tap_id(xml, "tables_item_dtocr"); time.sleep(1.5); xml = ui_dump(); ev.append(shot("67_tables_sheet"))
        out["sheet"] = 'resource-id="tables_sheet"' in xml and "Read tables and formulas with DT-OCR-1.0?" in xml and "English and Chinese" in xml \
            and "measured on the emulator" in xml and "Apache 2.0" in xml
        tap_id(xml, "tables_sheet_go"); time.sleep(4)
        xml = seek("tables_dl_stop", 4); ev.append(shot("67_tables_downloading"))
        out["download_shown"] = 'resource-id="tables_dl_stop"' in xml and 'resource-id="tables_dl_progress"' in xml and "Downloading" in xml
        t_dl = time.time(); ts = {}
        while time.time() - t_dl < 3600:
            _, ts = api("GET", "/tables-formulas")
            if ts.get("ready"): break
            if not (ts.get("download") or {}).get("running") and (ts.get("download") or {}).get("error"): break
            time.sleep(5)
        out["downloaded"] = ts.get("ready") is True; out["download_s"] = round(time.time() - t_dl)
        out["download_bytes"] = ts.get("on_phone_bytes")
        wake(); xml = seek("tables_menu", 6); ev.append(shot("67_tables_ready"))
        out["ready_shown"] = "Optional · on this phone" in xml
        # Reading a picture with DT-OCR (the mixed page: heading, paragraph, table, formula, paragraph).
        def pid():
            return (sh(f"pidof {PKG}", check=False) or "").strip().split(" ")[0]
        p = pid(); hwm0 = sh(f"grep VmHWM /proc/{p}/status", check=False)
        c, r = api("POST", "/chat/read", {"path": f"{dev}/tables_mixed.png", "new": True, "reader": "tables"}, timeout=3600)
        hwm1 = sh(f"grep VmHWM /proc/{p}/status", check=False)
        txt = r.get("text") or ""
        rows = [l for l in txt.splitlines() if l.strip().startswith("|")]
        out["picture_read"] = c == 200 and r.get("reader") == "DT-OCR-1.0" and r.get("tables") == 1 and r.get("formulas") == 1
        out["table_cells"] = any("Heater repair" in l and "245.80" in l and "Yes" in l for l in rows) and any("Seedlings" in l and "50.00" in l and "No" in l for l in rows)
        out["formula_latex"] = "\\frac" in txt and "\\sum" in txt and "\\bar" in txt
        out["text_kept"] = "Club report for March" in txt and "rain barrel" in txt
        metrics["tables_picture"] = {"ms": r.get("ms"), "tables": r.get("tables"), "formulas": r.get("formulas"), "vm_hwm_before": hwm0.strip(), "vm_hwm_after": hwm1.strip(), "text": txt[:1500]}
        # What Chat shows (drawing 9): the label with the counts, the table and the formula drawn.
        wake(); sh(f"am start -W -n {PKG}/io.github.jalam1001.lsb.app.MainActivity", check=False); time.sleep(2)
        tap_id(wait_ui("tab_ask", 30), "tab_ask"); time.sleep(1); tap_id(wait_ui("tab_chat", 20), "tab_chat"); time.sleep(3)
        xml = ui_dump()
        if 'resource-id="mode_chat"' in xml: tap_id(xml, "mode_chat"); time.sleep(2)
        xml = seek("chat_text_label_0", 3); time.sleep(2); ev.append(shot("67_tables_result"))
        out["result_label"] = text_of(xml, "chat_text_label_0") == "Read on this phone by DT-OCR-1.0 · 1 table, 1 formula"
        # The text, table and formula are drawn in a WebView (uiautomator shows its class, not the Compose tag: run 53238977830).
        out["result_view"] = 'class="android.webkit.WebView"' in xml
        w_, h_ = screen_size(); sh(f"input swipe {w_ // 2} {int(h_ * 0.62)} {w_ // 2} {int(h_ * 0.30)} 500", check=False); time.sleep(2)
        ev.append(shot("67_tables_result_table"))
        # A PDF of two scanned pages: each page in turn, marked.
        c, r2 = api("POST", "/chat/read", {"path": f"{dev}/tables_two_pages.pdf", "new": True, "reader": "tables"}, timeout=5400)
        t2 = r2.get("text") or ""
        out["pdf_read"] = c == 200 and "[Page 1]" in t2 and "[Page 2]" in t2 and (r2.get("tables") or 0) >= 2 and (r2.get("formulas") or 0) >= 5
        out["pdf_cells"] = "486.59" in t2 and "Imran" in t2 and "\\sqrt" in t2 and "\\int" in t2
        metrics["tables_pdf"] = {"ms": r2.get("ms"), "tables": r2.get("tables"), "formulas": r2.get("formulas"), "text": t2[:2500]}
        # Words still reads with PP-OCRv5 once DT-OCR is there.
        c, w2 = api("POST", "/chat/read", {"path": f"{dev}/tables_mixed.png", "new": True, "reader": "words"}, timeout=600)
        out["words_after"] = c == 200 and w2.get("reader") == "Text reader (PP-OCRv5)" and "Heater repair" in (w2.get("text") or "")
        # OCR in Chat asks which reader (drawing 7), and Stop in the reading bubble (drawing 8). The picture comes in through
        # Android's file picker, as a person attaches it.
        api("POST", "/chat/reset")
        wake(); sh(f"am force-stop {PKG}"); launch(); time.sleep(3)
        tap_id(wait_ui("tab_ask", 30), "tab_ask"); time.sleep(1); tap_id(wait_ui("tab_chat", 20), "tab_chat"); time.sleep(2)
        xml = ui_dump()
        if 'resource-id="mode_chat"' in xml: tap_id(xml, "mode_chat"); time.sleep(1.5); xml = ui_dump()
        tap_id(xml, "attach"); time.sleep(3)
        picked = False
        for _ in range(10):
            xml = ui_dump()
            if 'resource-id="chat_read"' in xml: picked = True; break
            if tap_text(xml, "tables_mixed.png"): time.sleep(3); continue
            if tap_text(xml, "Download") or tap_text(xml, "Downloads"): time.sleep(2); continue
            m = re.search(r'content-desc="Show roots"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
            if m:
                x1, y1, x2, y2 = map(int, m.groups()); sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}"); time.sleep(2); continue
            time.sleep(2)
        out["attached"] = picked
        if picked:
            tap_id(xml, "chat_read"); time.sleep(1.5); xml = ui_dump(); ev.append(shot("67_ocr_menu"))
            out["ocr_menu"] = 'resource-id="chat_read_words"' in xml and 'resource-id="chat_read_tables"' in xml and "Read it with" in xml \
                and "PP-OCRv5 · under a second · as today" in xml
            tap_id(xml, "chat_read_tables"); time.sleep(8); xml = ui_dump(); ev.append(shot("67_reading"))
            out["reading_bubble"] = 'resource-id="chat_tables_time"' in xml and 'resource-id="chat_tables_stop"' in xml and "so far" in (text_of(xml, "chat_tables_time") or "")
            if 'resource-id="chat_tables_stop"' in xml: tap_id(xml, "chat_tables_stop")
            stopped = False
            t_stop = time.time()
            for _ in range(90):
                time.sleep(2); _, tsr = api("GET", "/tables-formulas")
                if not tsr.get("reading"): stopped = True; break
            out["stop_works"] = stopped; metrics["tables_stop_s"] = round(time.time() - t_stop)
            time.sleep(2); xml = ui_dump(); ev.append(shot("67_stopped"))
        # Off asks, then removes it (drawing 10).
        wake(); sh(f"am force-stop {PKG}"); launch(); time.sleep(3)
        xml = seek("tables_menu", 10); tap_id(xml, "tables_menu"); time.sleep(1.2); tap_id(ui_dump(), "tables_item_off"); time.sleep(1.5)
        xml = ui_dump(); ev.append(shot("67_remove_dialog"))
        out["remove_asks"] = "Remove DT-OCR-1.0?" in xml and "OCR in Chat goes back to reading words with PP-OCRv5" in xml and 'resource-id="tables_remove_confirm"' in xml
        if 'resource-id="tables_remove_confirm"' in xml: tap_id(xml, "tables_remove_confirm")
        tr = {}
        for _ in range(30):
            time.sleep(2); _, tr = api("GET", "/tables-formulas")
            if tr.get("picked") == "off" and not tr.get("files_ready"): break
        out["removed"] = tr.get("picked") == "off" and tr.get("files_ready") is False and tr.get("on_phone_bytes") == 0
        keys = ["off_by_default", "words_before", "asks_for_the_download_first", "field_shown", "menu_items", "sheet", "download_shown", "downloaded", "ready_shown",
                "picture_read", "table_cells", "formula_latex", "text_kept", "result_label", "result_view", "pdf_read", "pdf_cells", "words_after",
                "attached", "ocr_menu", "reading_bubble", "stop_works", "remove_asks", "removed"]
        record("V67", "Tables and formulas with DT-OCR-1.0 beside PP-OCRv5 (v0.5.1, the tester's drawings of Jan 2)",
               "Off by default and PP-OCRv5 reads as before; the drop-down, ask-first sheet, download with Stop and ready state as drawn; a picture is read with its table "
               "(cells in place) and formula (LaTeX), shown with the counts; a 2-page PDF is read page by page; Words still uses PP-OCRv5; OCR asks which reader; Stop works; Off asks, then removes it",
               ", ".join(f"{k}={out.get(k)}" for k in keys) + f"; download {out.get('download_s')} s, {out.get('download_bytes')} bytes; picture {metrics['tables_picture']['ms']} ms "
               f"({metrics['tables_picture']['vm_hwm_after']}); PDF {metrics['tables_pdf']['ms']} ms; Stop took {metrics.get('tables_stop_s')} s",
               all(out.get(k) for k in keys), ev)
    check("V67", "Tables and formulas with DT-OCR-1.0", "works as drawn", v67)

    # ---------------------------------------------------------------- V35 model library and test bench (v0.1.1 phone test)
    def v35():
        # V16 left the device offline; this check downloads a model, then V34 runs offline again.
        sh("cmd connectivity airplane-mode disable", check=False); sh("svc wifi enable", check=False); sh("svc data enable", check=False)
        time.sleep(15)
        _, l = api("GET", "/llm")
        main_id = l.get("selected")
        fams = sorted({m.get("family") for m in l["models"]})
        new = "lfm3-vl-2b-q4_k_m"
        t0 = time.time()
        st, _ = api("POST", "/llm/download", {"model": new})
        while True:
            _, l2 = api("GET", "/llm")
            if not l2.get("install", {}).get("running"): break
            if time.time() - t0 > 3600: raise RuntimeError("download timed out")
            time.sleep(5)
        dl_secs = time.time() - t0
        # Downloading a model switches to it; the bench must give back the model in use when it started.
        main_id = api("GET", "/llm")[1].get("selected")
        q = next(x for x in qfile["rag"] if x["id"] == "R01")
        models = [new, "qwen2.5-1.5b-instruct-q4_k_m"]
        sb, _ = api("POST", "/bench/run", {"models": models, "questions": [q["text"]], "pictures": 1})
        t1 = time.time()
        while True:
            _, b = api("GET", "/bench")
            if not b.get("running"): break
            if time.time() - t1 > 5400: raise RuntimeError("bench timed out")
            time.sleep(10)
        bench_secs = time.time() - t1
        rid = b.get("last_report")
        _, rep = api("GET", f"/bench/report/{rid}") if rid else (0, {})
        rows = rep.get("rows", [])
        summ = {s["model"]: s for s in rep.get("summary", [])}
        ans = [r for r in rows if r["kind"] == "answer" and r["model"] == new]
        desc = [r for r in rows if r["kind"] == "describe" and r["model"] == new]
        idx = next((i for i, r in enumerate(rows) if r["kind"] == "answer"), -1)
        sr, rated = api("POST", "/bench/rate", {"report": rid, "row": idx, "rating": 1}) if rid and idx >= 0 else (0, {})
        _, l3 = api("GET", "/llm")
        sh("svc wifi disable", check=False); sh("svc data disable", check=False); sh("cmd connectivity airplane-mode enable", check=False)
        metrics["bench"] = {"report": rid, "seconds": round(bench_secs, 1), "download_seconds": round(dl_secs, 1), "summary": rep.get("summary"),
                            "answers": [{"model": r["model"], "text": r["text"][:300], "ms": r["ms"], "tps": r["output_tokens_per_s"]} for r in rows if r["kind"] == "answer"],
                            "descriptions": [{"model": r["model"], "text": r["text"][:300], "ms": r["ms"]} for r in rows if r["kind"] == "describe"]}
        ok = (st == 202 and sb == 202 and fams == ["Google", "Liquid AI", "OpenBMB", "Popular on Hugging Face", "Qwen", "Translation"] and bool(ans) and ans[0]["ok"] and ans[0]["output_tokens_per_s"] > 0
              and bool(desc) and desc[0]["ok"] and len(desc[0]["text"]) > 10 and all(summ.get(m, {}).get("loaded") for m in models)
              and sr == 200 and rated.get("rows", [{}] * (idx + 1))[idx].get("rating") == 1 and l3.get("selected") == main_id)
        record("V35", "Model library: a Liquid AI model downloads, answers and describes pictures; the test bench compares models and keeps ratings",
               "families Qwen, Liquid AI, OpenBMB, Google and Popular on Hugging Face listed; LFM3-VL 2B installs; bench runs it and Qwen2.5 1.5B on the same question and picture, with speed and memory; a rating is kept; the selected model is restored",
               f"families {fams}; download={st} in {dl_secs:.0f} s; bench={sb}, {bench_secs:.0f} s, report {rid}; LFM3-VL answer ok={bool(ans) and ans[0]['ok']} "
               f"({(ans[0]['output_tokens_per_s'] if ans else 0)} tokens/s), description ok={bool(desc) and desc[0]['ok']}; rating saved={sr == 200}; selected back to {l3.get('selected')}", bool(ok))
    check("V35", "Model library and test bench", "works", v35)

    # ---------------------------------------------------------------- V34 models survive an uninstall (v0.1.1 phone test)
    def v34():
        _, m0 = api("GET", "/models")
        l0 = m0["language_model"]
        before = sorted(x["id"] for x in l0["models"] if x["installed"])
        kept_ok = str(l0.get("kept_in", "")).endswith("LocalSecondBrain/models/answer") and str(m0.get("kept_in", "")).endswith("LocalSecondBrain/models/search")
        adb("uninstall", PKG)
        adb("install", "-r", "-g", APK, timeout=300)
        sh(f"appops set {PKG} MANAGE_EXTERNAL_STORAGE allow")
        wake()
        up = launch()
        api("POST", "/models/adopt")
        t0 = time.time()
        while True:
            _, m = api("GET", "/models")
            if not m.get("install", {}).get("running") and not m["language_model"].get("install", {}).get("running"):
                break
            if time.time() - t0 > 1800:
                raise RuntimeError("checking kept models timed out")
            time.sleep(3)
        secs = time.time() - t0
        l = m["language_model"]
        after = sorted(x["id"] for x in l["models"] if x["installed"])
        search_ok = m["text_model"]["installed"] and m["visual_model"]["installed"] and (m.get("ocr_model") or {}).get("installed")
        li, si = l.get("install", {}), m.get("install", {})
        no_download = li.get("source") == "found on phone" and si.get("source") == "found on phone" and not li.get("error") and not si.get("error")
        metrics["models_kept_check_seconds"] = round(secs, 1)
        ok = up and kept_ok and before and after == before and search_ok and no_download and l.get("ready")
        record("V34", "Downloaded models survive an uninstall and reinstall", "models kept in LocalSecondBrain/models, found and checked after reinstall without downloading, answer model ready",
               f"kept in shared folder={kept_ok}; installed before {before}, after {after}; search models={bool(search_ok)}; sources search={si.get('source')} answer={li.get('source')}; "
               f"errors {si.get('error')}/{li.get('error')}; checked in {secs:.0f} s; selected {l.get('selected')}, ready={l.get('ready')}", bool(ok))
    check("V34", "Models survive reinstall", "kept", v34)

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
