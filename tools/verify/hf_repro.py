#!/usr/bin/env python3
"""Reproduces the tester's S26 report on the released v0.3.2 (Dec 25): on Hugging Face, LFM3-VL-2B-Q4_K_M.gguf's
"Add and download" seems to do nothing. Taps it in the app as he did, records the API state, the screen and the log,
lets the download end, removes the model as he did, and taps again. hf_repro.py APK OUTDIR"""
import json, os, re, subprocess, sys, time, urllib.request, urllib.error

PKG = "io.github.jalam1001.localsecondbrain"
API = "http://127.0.0.1:8080"
apk, out = sys.argv[1:3]
os.makedirs(out, exist_ok=True)
REPO, FILE = "LiquidAI/LFM3-VL-2B-GGUF", "LFM3-VL-2B-Q4_K_M.gguf"
report = []


def log(*a):
    s = " ".join(str(x) for x in a); print(s, flush=True); report.append(s)


def adb(*a, binary=False, timeout=600):
    r = subprocess.run(["adb", *a], capture_output=True, timeout=timeout)
    return r.stdout if binary else r.stdout.decode(errors="replace")


def sh(c): return adb("shell", c)


def api(method, path, body=None, timeout=120):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(API + path, data=data, method=method, headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r: return r.status, json.loads(r.read().decode())
    except urllib.error.HTTPError as e:
        t = e.read().decode()
        try: return e.code, json.loads(t)
        except Exception: return e.code, t


def ui():
    for _ in range(5):
        sh("rm -f /sdcard/ui.xml"); sh("uiautomator dump /sdcard/ui.xml")
        x = adb("exec-out", "cat", "/sdcard/ui.xml")
        if "<hierarchy" in x: return x
        time.sleep(2)
    return ""


def bounds(xml, rid):
    m = re.search(r'resource-id="' + re.escape(rid) + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
    return tuple(map(int, m.groups())) if m else None


def tap(xml, rid):
    b = bounds(xml, rid)
    if not b: return False
    sh(f"input tap {(b[0] + b[2]) // 2} {(b[1] + b[3]) // 2}"); return True


def shot(name):
    open(os.path.join(out, name + ".png"), "wb").write(adb("exec-out", "screencap", "-p", binary=True)); log("screenshot", name)


def seek(rid, tries=14):
    for _ in range(tries):
        x = ui()
        if f'resource-id="{rid}"' in x:
            b = bounds(x, rid)
            if b and b[3] < 2100: return x
        if 'resource-id="folded_hf"' in x and rid.startswith("hf"): tap(x, "folded_hf"); time.sleep(1.5); continue
        sh("input swipe 540 1600 540 1000 400"); time.sleep(1)
    return ui()


def llm_state():
    _, s = api("GET", "/llm")
    if not isinstance(s, dict): return s
    inst = [m["id"] for m in s.get("models", []) if m.get("installed")]
    return {"install": s.get("install"), "installed": inst, "selected": s.get("selected")}


def open_hf_file():
    sh(f"am force-stop {PKG}"); sh(f"am start -W -n {PKG}/io.github.jalam1001.lsb.app.MainActivity"); time.sleep(5)
    adb("forward", "tcp:8080", "tcp:8080")
    for _ in range(10):
        if tap(ui(), "tab_setup"): break
        time.sleep(2)
    time.sleep(2)
    x = seek("hf_query"); tap(x, "hf_query"); time.sleep(0.6)
    sh("input keyevent " + " ".join(["67"] * 40)); sh("input text 'LFM3-VL-2B'"); time.sleep(0.4); sh("input keyevent 66")
    end = time.time() + 90
    while time.time() < end:
        x = ui()
        if f'resource-id="hf_hit_{REPO}"' in x: break
        time.sleep(3)
    x = seek(f"hf_hit_{REPO}", 6); tap(x, f"hf_hit_{REPO}"); time.sleep(6)
    return seek(f"hf_add_{FILE}", 20)


def controls(xml):
    """Every control on the screen: its tag, its words and whether it can be pressed."""
    out = []
    for n in re.finditer(r'<node [^>]*>', xml):
        a = n.group(0)
        g = lambda k: (re.search(k + r'="([^"]*)"', a) or [None, ""])[1]
        if g("clickable") == "true" or g("checkable") == "true":
            words = g("text") or g("content-desc")
            out.append(f'{g("resource-id") or "-"} | "{words}" | enabled={g("enabled")} | {g("bounds")}')
    return out


def walk(tag):
    """Goes down the Setup page from the top, opening every folded card it meets, a picture and a list of controls per screen."""
    sh(f"am force-stop {PKG}"); sh(f"am start -W -n {PKG}/io.github.jalam1001.lsb.app.MainActivity"); time.sleep(5)
    adb("forward", "tcp:8080", "tcp:8080")
    for _ in range(10):
        if tap(ui(), "tab_setup"): break
        time.sleep(2)
    time.sleep(2)
    for _ in range(8): sh("input swipe 540 700 540 1900 300")
    seen, last = [], ""
    for i in range(40):
        x = ui()
        folded = re.findall(r'resource-id="(folded_[a-z_]+)"', x)
        if folded:
            tap(x, folded[0]); log(f"[{tag}] opened {folded[0]}"); time.sleep(1.5); x = ui()
        shot(f"{tag}_screen_{i:02d}")
        for c in controls(x):
            key = c.split(" | ")[0] + c.split(" | ")[1]
            if key not in seen: seen.append(key); log(f"[{tag}] control: {c}")
        texts = "".join(re.findall(r'text="([^"]*)"', x))
        if texts == last: break
        last = texts
        sh("input swipe 540 1700 540 900 500"); time.sleep(1.2)


def tap_add(tag):
    x = open_hf_file()
    b = bounds(x, f"hf_add_{FILE}")
    node = re.search(r'<node [^>]*resource-id="hf_add_' + re.escape(FILE) + r'"[^>]*>', x)
    log(f"[{tag}] add button node before the tap:", node.group(0) if node else None)
    card = re.search(r'resource-id="hf_file_' + re.escape(FILE) + r'".*?(?=resource-id="hf_file_|$)', x, re.S)
    log(f"[{tag}] words on the Q4_K_M card:", re.findall(r'text="([^"]+)"', card.group(0)) if card else None)
    log(f"[{tag}] add button on screen: {b is not None}; card text:",
        re.findall(r'text="([^"]+)"[^>]*resource-id="[^"]*"', x)[:0] or "")
    shot(f"{tag}_1_before_tap")
    sh("logcat -c")
    tap(x, f"hf_add_{FILE}"); t0 = time.time()
    seen = []
    for i in range(10):
        time.sleep(2); st = llm_state(); seen.append(st)
        log(f"[{tag}] t+{time.time()-t0:4.1f}s", json.dumps(st)[:600])
        if i == 1: shot(f"{tag}_2_after_tap")
    x = ui()
    node = re.search(r'<node [^>]*resource-id="hf_add_' + re.escape(FILE) + r'"[^>]*>', x)
    log(f"[{tag}] add button node after the tap:", node.group(0) if node else None)
    log(f"[{tag}] add button still there:", bool(node),
        "| 'Downloading' text on this screen:", "Downloading" in x)
    for _ in range(8): sh("input swipe 540 700 540 1900 300")
    time.sleep(1); shot(f"{tag}_3_page_top")
    x = ui(); notes = re.findall(r'text="(Downloading[^"]*|[^"]*SHA-256[^"]*)"', x)
    log(f"[{tag}] notice text at the top of the page:", notes)
    pid = sh(f"pidof {PKG}").strip()
    open(os.path.join(out, f"{tag}_logcat.txt"), "w").write(adb("logcat", "-d", "-v", "time"))
    app_log = adb("logcat", "-d", "-v", "time", f"--pid={pid}") if pid else ""
    open(os.path.join(out, f"{tag}_logcat_app.txt"), "w").write(app_log)
    log(f"[{tag}] app log lines after the tap: {len(app_log.splitlines())}; errors:", [l for l in app_log.splitlines() if " E/" in l or "Exception" in l][:20])
    return seen


sh("svc power stayon true"); sh("settings put system screen_off_timeout 1800000"); sh("input keyevent KEYCODE_WAKEUP"); sh("wm dismiss-keyguard")
log(adb("install", "-r", "-g", apk).strip())
sh(f"appops set {PKG} MANAGE_EXTERNAL_STORAGE allow")
sh(f"am start -W -n {PKG}/io.github.jalam1001.lsb.app.MainActivity"); time.sleep(6); adb("forward", "tcp:8080", "tcp:8080")
for _ in range(30):
    try:
        if api("GET", "/status")[0] == 200: break
    except Exception: pass
    time.sleep(1)

_, files = api("POST", "/hf/files", {"repo": REPO}, timeout=180)
json.dump(files, open(os.path.join(out, "hf_files.json"), "w"), indent=1)
_, llm = api("GET", "/llm")
json.dump(llm, open(os.path.join(out, "llm_start.json"), "w"), indent=1)
builtin = next((m for m in llm.get("models", []) if m.get("id") == "lfm3-vl-2b-q4_k_m"), None)
log("built-in LFM3-VL 2B entry:", json.dumps(builtin)[:800])
f = next((c for c in files.get("files", []) if c.get("file") == FILE), None)
log("Hugging Face file entry:", json.dumps(f)[:800])
log("start state:", json.dumps(llm_state()))

walk("0_walk_fresh")

# 1: a phone without the model, as the tester's after he removed it.
seen = tap_add("A_fresh")
# Let whatever started finish, then see what is installed.
end = time.time() + 1500
while time.time() < end:
    st = llm_state()
    if not (st.get("install") or {}).get("running"): break
    time.sleep(10)
log("[A] after the download:", json.dumps(llm_state()))
_, llm2 = api("GET", "/llm"); json.dump(llm2, open(os.path.join(out, "llm_after_A.json"), "w"), indent=1)

# 2: removed as the tester did (Remove on the model's row), then the same tap again.
for mid in llm_state().get("installed", []):
    log("[B] remove", mid, api("POST", "/llm/remove", {"model": mid}))
log("[B] after remove:", json.dumps(llm_state()))
seen = tap_add("B_after_remove")
end = time.time() + 1500
while time.time() < end:
    st = llm_state()
    if not (st.get("install") or {}).get("running"): break
    time.sleep(10)
log("[B] after the download:", json.dumps(llm_state()))
x = open_hf_file(); shot("B_4_card_after_download")
log("[B] card shows 'In the library':", "In the library" in x, "| add button still shown:", f'hf_add_{FILE}' in x)

# 3: the tester's own state on his S26: LFM3-VL 2B Q4_0 from Hugging Face in the library, Q4_K_M removed.
for mid in llm_state().get("installed", []):
    log("[C] remove", mid, api("POST", "/llm/remove", {"model": mid}))
log("[C] add Q4_0", api("POST", "/hf/add", {"repo": REPO, "file": "LFM3-VL-2B-QAD-Q4_0.gguf"}, timeout=300))
end = time.time() + 1500
while time.time() < end:
    st = llm_state()
    if not (st.get("install") or {}).get("running"): break
    time.sleep(10)
log("[C] state with Q4_0:", json.dumps(llm_state()))
seen = tap_add("C_with_q4_0")
time.sleep(5); log("[C] state 30 s after the tap:", json.dumps(llm_state()))
walk("C_walk")
open(os.path.join(out, "report.txt"), "w").write("\n".join(report))
