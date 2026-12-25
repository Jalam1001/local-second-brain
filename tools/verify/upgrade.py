#!/usr/bin/env python3
"""Update check: the path a person takes when a new build arrives.

  upgrade.py OUT_DIR OLD_APK [OLDER_APK ...] -- NEW_APK

Installs the first APK (fresh), grants All files access, downloads the search models
and the answer model, indexes a few pictures and asks one question, exactly as on a
phone. Then it installs each following APK over the previous one (an update, keeping
data and models), and after the last one watches the app for several minutes: that it
stays up, does not restart in a loop, does not crash or freeze, keeps its models
without downloading again, opens every tab and still answers. Writes upgrade.json and
upgrade.md, logcat and screenshots into OUT_DIR.

Standard library only.
"""
import json, os, re, subprocess, sys, time, urllib.error, urllib.request

OUT = sys.argv[1]
rest = sys.argv[2:]
sep = rest.index("--")
CHAIN = rest[:sep] + rest[sep + 1:]
PKG = "io.github.jalam1001.localsecondbrain"
API = "http://127.0.0.1:8080"
MODEL = os.environ.get("UPGRADE_MODEL", "qwen3.5-4b-q4_k_m")
os.makedirs(os.path.join(OUT, "screenshots"), exist_ok=True)
results, log_lines = [], []


def log(*a):
    line = time.strftime("%H:%M:%S ") + " ".join(str(x) for x in a)
    print(line, flush=True); log_lines.append(line)


def adb(*args, check=True, timeout=900):
    r = subprocess.run(["adb", *args], capture_output=True, timeout=timeout)
    if check and r.returncode != 0:
        raise RuntimeError(f"adb {' '.join(args)} failed: {r.stderr.decode(errors='replace')[:400]} {r.stdout.decode(errors='replace')[:400]}")
    return r.stdout.decode(errors="replace")


def sh(cmd, check=False, timeout=600):
    return adb("shell", cmd, check=check, timeout=timeout)


def api(method, path, body=None, timeout=120):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(API + path, data=data, method=method, headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status, json.loads(r.read() or b"{}")
    except urllib.error.HTTPError as e:
        try: return e.code, json.loads(e.read() or b"{}")
        except Exception: return e.code, {}
    except Exception as e:
        return 0, {"error": str(e)}


def record(tid, what, expected, actual, ok):
    results.append({"id": tid, "check": what, "expected": expected, "actual": actual, "status": "PASS" if ok else "FAIL"})
    log(f"{tid} {'PASS' if ok else 'FAIL'}: {what} -- {actual}")


def wake():
    for c in ("svc power stayon true", "settings put system screen_off_timeout 1800000", "input keyevent KEYCODE_WAKEUP", "wm dismiss-keyguard"):
        sh(c)


def shot(name):
    p = os.path.join(OUT, "screenshots", name + ".png")
    with open(p, "wb") as f:
        f.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=60).stdout)
    return p


def ui():
    sh("rm -f /sdcard/ui.xml"); sh("uiautomator dump /sdcard/ui.xml")
    return adb("exec-out", "cat", "/sdcard/ui.xml", check=False)


def tap(xml, rid):
    m = re.search(r'resource-id="' + re.escape(rid) + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
    if not m: return False
    x1, y1, x2, y2 = map(int, m.groups()); sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}"); return True


def pid():
    return sh(f"pidof {PKG}").strip()


def launch():
    sh(f"am start -W -n {PKG}/io.github.jalam1001.lsb.app.MainActivity")
    adb("forward", "tcp:8080", "tcp:8080", check=False)
    end = time.time() + 120
    while time.time() < end:
        if api("GET", "/status")[0] == 200: return True
        time.sleep(2)
    return False


def wait_install(path, key=None, timeout=3600):
    t0 = time.time()
    while time.time() - t0 < timeout:
        _, m = api("GET", path)
        inst = (m.get(key) if key else m).get("install", {}) if m else {}
        if not inst.get("running"): return m, time.time() - t0
        time.sleep(5)
    raise RuntimeError(f"{path} install timed out")


def crashes_since(mark):
    lc = adb("logcat", "-d", "-b", "crash", "-T", mark, check=False) if mark else adb("logcat", "-d", "-b", "crash", check=False)
    return [l for l in lc.splitlines() if PKG in l or "io.github.jalam1001" in l or "FATAL" in l]


def main():
    env = {"chain": [os.path.basename(a) for a in CHAIN], "model": MODEL}
    wake()
    adb("uninstall", PKG, check=False)
    sh("rm -rf /sdcard/LocalSecondBrain /sdcard/UpTest")
    # A few pictures and a note to index, as on a phone.
    # The emulator's shared storage can still be starting just after boot; push until the files are there.
    for _ in range(5):
        adb("push", os.environ.get("UPGRADE_FILES", "/tmp/uptest"), "/sdcard/UpTest", check=False)
        if len(sh("ls /sdcard/UpTest", check=False).split()) >= 3: break
        time.sleep(10)
    env["test_files_on_device"] = sh("ls /sdcard/UpTest", check=False).split()
    first = CHAIN[0]
    adb("install", "-g", first)
    sh(f"appops set {PKG} MANAGE_EXTERNAL_STORAGE allow")
    up = launch()
    _, dev = api("GET", "/device")
    env["first_version"] = dev.get("app_version")
    api("POST", "/models/download"); m, s1 = wait_install("/models")
    api("POST", "/llm/download", {"model": MODEL}); l, s2 = wait_install("/llm")
    api("POST", "/llm/select", {"model": MODEL})
    api("POST", "/roots", {"path": "/storage/emulated/0/UpTest", "label": "Update test"})
    api("POST", "/index")
    t0 = time.time()
    while time.time() - t0 < 3600:
        _, p = api("GET", "/index/progress")
        if not p.get("running") and p.get("finished_at"): break
        time.sleep(5)
    # A folder added and removed on the older build: before 0.2.0 its files stayed in the index.
    sh("mkdir -p /sdcard/UpOld && echo 'Old folder note about a lighthouse.' > /sdcard/UpOld/old_note.txt")
    _, ro = api("POST", "/roots", {"path": "/storage/emulated/0/UpOld", "label": "Old"})
    api("POST", "/index")
    t1 = time.time()
    while time.time() - t1 < 1800:
        _, p = api("GET", "/index/progress")
        if not p.get("running") and p.get("finished_at"): break
        time.sleep(5)
    if ro.get("id") is not None: api("DELETE", f"/roots/{ro['id']}")
    _, st_old = api("GET", "/stats")
    _, st_first = api("GET", "/index/progress")
    env["first_index_progress"] = st_first
    env["files_on_old_build_after_removing_folder"] = st_old.get("files")
    st, before = api("POST", "/query", {"query": "find a picture of a flower", "answer": "summary"}, timeout=300)
    # The three test files must be indexed on the older build, or the later checks have nothing to look at.
    ok = up and m.get("text_model", {}).get("installed") and any(x["id"] == MODEL and x["installed"] for x in l.get("models", [])) and (st_old.get("files") or 0) >= 3
    record("U01", f"First build {env['first_version']} installs, downloads models and indexes", "models installed, the 3 test files indexed",
           f"API up={up}, search models in {s1:.0f} s, {MODEL} in {s2:.0f} s (download error {(l.get('install') or {}).get('error')}), files on the phone {len(env['test_files_on_device'])}, indexed {st_old.get('files')}, query {st} with {len(before.get('results', []))} results", bool(ok))
    shot("u01_before_update")

    for i, apk in enumerate(CHAIN[1:], start=2):
        mark = time.strftime("%m-%d %H:%M:%S.000")
        log(f"updating to {os.path.basename(apk)}")
        r = subprocess.run(["adb", "install", "-r", "-g", apk], capture_output=True, timeout=900)
        out = (r.stdout + r.stderr).decode(errors="replace")
        installed = "Success" in out
        log("install:", out.strip()[-500:])
        sh(f"appops set {PKG} MANAGE_EXTERNAL_STORAGE allow")
        wake()
        up = launch()
        _, dev = api("GET", "/device")
        version = dev.get("app_version")
        # Watch the app for six minutes: same process, no crash, models taken up without a download.
        # (The first runs stopped watching after one quiet minute; now the whole six minutes are watched.)
        pids, states, t0 = set(), [], time.time()
        while time.time() - t0 < 360:
            p = pid()
            if p: pids.add(p)
            sc, mm = api("GET", "/models", timeout=30)
            li = (mm.get("language_model") or {}).get("install", {}) if sc == 200 else {}
            si = mm.get("install", {}) if sc == 200 else {}
            states.append({"t": round(time.time() - t0), "pid": p, "api": sc, "search": [si.get("running"), si.get("source"), si.get("error")],
                           "answer": [li.get("running"), li.get("source"), li.get("phase"), li.get("bytes_done"), li.get("error")]})
            time.sleep(5)
        cr = crashes_since(mark)
        anr = sh("ls /data/anr").split()
        _, mm = api("GET", "/models")
        l = mm.get("language_model", {})
        kept = any(x["id"] == MODEL and x["installed"] for x in l.get("models", []))
        downloads = [s for s in states if (s["answer"][1] == "download") or (s["search"][1] == "download")]
        stable = installed and up and len(pids) == 1 and not cr
        _, stn = api("GET", "/stats")
        _, fl = api("GET", "/files?limit=1000")
        outside = [f["location"] for f in fl.get("files", []) if not f["location"].startswith("/storage/emulated/0/UpTest/")]
        env[f"files_after_update_{i}"] = stn.get("files")
        record(f"U{i:02d}c", f"After the update to {version}, files of removed folders are gone from the index", "no indexed file outside the listed folder",
               f"files {stn.get('files')}; outside the listed folder {outside[:5]}", not outside) if version and version >= "0.2.0" else None
        record(f"U{i:02d}", f"Update to {version} keeps running with its models", "installs as an update, one process for 6 minutes, no crash, models kept and not downloaded",
               f"install {'Success' if installed else out.strip()[:200]}; API up={up}; processes {sorted(pids)}; crash lines {len(cr)}; ANR files {anr}; "
               f"answer model kept={kept}; downloads seen={len(downloads)}; last state {states[-1] if states else None}", bool(stable and kept and not downloads))
        env[f"states_{i}"] = states
        open(os.path.join(OUT, f"logcat-crash-{i}.txt"), "w").write("\n".join(cr))
        shot(f"u{i:02d}_after_update")

    # Every tab opens without a crash, and an answer is still written.
    mark = time.strftime("%m-%d %H:%M:%S.000")
    tabs = {}
    for t in ("tab_setup", "tab_compare", "tab_folders", "tab_chat", "tab_ask"):
        xml = ui(); tapped = tap(xml, t); time.sleep(4)
        xml = ui()
        tabs[t] = tapped and PKG in xml and "isn't responding" not in xml and "keeps stopping" not in xml
        shot("tab_" + t)
    # The model list opens downward, below its field, and every model can be seen (v0.1.1 phone test). From v0.3.3 the
    # models are on their own pages: Setup's Models row opens them; the drop-down lists the models on the phone and
    # Add a model lists every suggested model and translator.
    _, lm = api("GET", "/llm")
    on = sorted(m["id"] for m in lm.get("models", []) if m.get("installed") and m.get("family") != "Translation")
    want = [m["id"] for m in lm.get("models", []) if not m.get("from_hugging_face") and m.get("bytes", 0) <= 4_000_000_000]
    xml = ui(); tap(xml, "tab_setup"); time.sleep(3)
    for _ in range(8):
        xml = ui()
        if tap(xml, "setup_models"): break
        sh("input swipe 500 700 500 1500 300"); time.sleep(1)
    time.sleep(2); xml = ui()
    mm = re.search(r'resource-id="llm_menu"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
    anchor_y = int(mm.group(4)) if mm else None
    if mm: tap(xml, "llm_menu"); time.sleep(2)
    xml = ui(); shot("model_list_open"); shots = 1
    items = re.findall(r'resource-id="llm_item_([^"]+)"[^>]*bounds="\[\d+,(\d+)\]', xml)
    above = [i for i, y in items if anchor_y is not None and int(y) < anchor_y - 4]
    dropdown_ok = sorted(i for i, _ in items) == on
    sh("input keyevent KEYCODE_BACK"); time.sleep(1)
    tap(ui(), "add_model"); time.sleep(2)
    seen = {}
    for k in range(16):
        xml = ui()
        if 'resource-id="sug_more"' in xml and "Show fewer" not in xml: tap(xml, "sug_more"); time.sleep(1.5); continue
        for mid in re.findall(r'resource-id="sug_row_([^"]+)"', xml): seen[mid] = True
        if 'resource-id="advice_best"' in xml:
            _, adv = api("GET", "/advice"); b = (adv.get("best") or {}).get("model")
            if b: seen[b] = True
        if all(w in seen for w in want): break
        sh("input swipe 500 1500 500 900 500"); time.sleep(1.5)
        if k in (2, 5): shot(f"model_list_scrolled_{k}"); shots += 1
    missing = [w for w in want if w not in seen]
    menu_ok = anchor_y is not None and dropdown_ok and not above and not missing
    record("U80", "The model list opens downward and every model in it can be seen",
           f"the drop-down lists the {len(on)} models on the phone below its field; Add a model lists all {len(want)} suggested models and translators",
           f"field found={anchor_y is not None}; drop-down {sorted(i for i, _ in items)} (phone {on}); drawn above the field {above}; "
           f"Add a model seen {len(seen)} of {len(want)}; missing {missing}; screenshots {shots}", menu_ok)
    sh("input keyevent KEYCODE_BACK"); time.sleep(1)
    sh("input keyevent KEYCODE_BACK")
    t0 = time.time()
    # A question a text file answers, so a text-only answer model (0.1.0 had only those) is asked too;
    # a picture with no description gives such a model nothing to read and the summary is shown instead.
    st, r = api("POST", "/query", {"query": "what did the greenhouse heater repair cost", "answer": "llm"}, timeout=1800)
    secs = time.time() - t0
    cr = crashes_since(mark)
    a = r.get("answer", {}) if isinstance(r, dict) else {}
    _, mm = api("GET", "/models")
    search_err = (mm.get("install") or {}).get("error")
    record("U90", "After the update every tab opens and the answer model still answers", "no crash, every tab opens, answer kind llm, no model reported damaged",
           f"tabs {tabs}; query {st} kind={a.get('kind')} in {secs:.0f} s; note {a.get('llm_note') or r.get('llm_note')}; search model error {search_err}; crash lines {len(cr)}",
           all(tabs.values()) and st == 200 and a.get("kind") == "llm" and not search_err and not cr)
    full = adb("logcat", "-d", check=False)
    open(os.path.join(OUT, "logcat-app.txt"), "w").write("\n".join(l for l in full.splitlines() if "LSB" in l or "AndroidRuntime" in l or "lsb" in l or "ActivityManager" in l)[-200000:])
    env["crash_buffer"] = adb("logcat", "-d", "-b", "crash", check=False)[-20000:]
    json.dump({"environment": env, "results": results, "generated_at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())}, open(os.path.join(OUT, "upgrade.json"), "w"), indent=2)
    md = ["# Update check", "", f"Chain: {' -> '.join(env['chain'])}; answer model {MODEL}.", "", "| Check | Expected | Actual | Result |", "|---|---|---|---|"]
    md += [f"| {r['id']} {r['check']} | {r['expected']} | {r['actual'].replace('|', '/')} | {r['status']} |" for r in results]
    if env["crash_buffer"].strip():
        md += ["", "## Crash log", "", "```", env["crash_buffer"][-6000:], "```"]
    open(os.path.join(OUT, "upgrade.md"), "w").write("\n".join(md) + "\n")
    print(env["crash_buffer"][-8000:])
    fails = [r for r in results if r["status"] == "FAIL"]
    log(f"SUMMARY: {len(results) - len(fails)} PASS, {len(fails)} FAIL")
    sys.exit(1 if fails else 0)


if __name__ == "__main__":
    try:
        main()
    except Exception as e:
        log("ERROR", repr(e))
        print(adb("logcat", "-d", "-b", "crash", check=False)[-8000:])
        raise
