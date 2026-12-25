#!/usr/bin/env python3
"""Phone screenshots of the built Models pages (v0.3.3), for the tester to compare with the drawings he approved on Dec 25.
A fresh install, then two models downloaded (one through Hugging Face: the LFM3-VL 2B Q4_K_M file that v0.3.2 never
counted), then each screen and menu. models_shots.py APK OUTDIR"""
import json, os, re, subprocess, sys, time, urllib.request, urllib.error

PKG = "io.github.jalam1001.localsecondbrain"
API = "http://127.0.0.1:8080"
apk, out = sys.argv[1:3]
os.makedirs(out, exist_ok=True)
log = []


def say(*a):
    s = " ".join(str(x) for x in a); print(s, flush=True); log.append(s)


def adb(*a, binary=False, timeout=600):
    r = subprocess.run(["adb", *a], capture_output=True, timeout=timeout)
    return r.stdout if binary else r.stdout.decode(errors="replace")


def sh(c): return adb("shell", c)


def api(method, path, body=None, timeout=300):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(API + path, data=data, method=method, headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r: return r.status, json.loads(r.read().decode())
    except urllib.error.HTTPError as e:
        t = e.read().decode()
        try: return e.code, json.loads(t)
        except Exception: return e.code, t
    except Exception as e:
        return 0, str(e)


def ui():
    for _ in range(5):
        sh("rm -f /sdcard/ui.xml"); sh("uiautomator dump /sdcard/ui.xml")
        x = adb("exec-out", "cat", "/sdcard/ui.xml")
        if "<hierarchy" in x: return x
        time.sleep(2)
    return ""


def tap(xml, rid):
    m = re.search(r'resource-id="' + re.escape(rid) + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
    if not m: say("not found:", rid); return False
    x1, y1, x2, y2 = map(int, m.groups()); sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}"); time.sleep(1.5); return True


def shot(name):
    open(os.path.join(out, name + ".png"), "wb").write(adb("exec-out", "screencap", "-p", binary=True)); say("shot", name)


def back(n=1):
    for _ in range(n): sh("input keyevent 4"); time.sleep(1.2)


def wait_install(limit=1500):
    end = time.time() + limit
    while time.time() < end:
        _, l = api("GET", "/llm")
        if isinstance(l, dict) and not (l.get("install") or {}).get("running"): return l
        time.sleep(5)
    return None


def start_app():
    sh(f"am force-stop {PKG}"); sh(f"am start -W -n {PKG}/io.github.jalam1001.lsb.app.MainActivity"); time.sleep(6)
    adb("forward", "tcp:8080", "tcp:8080")
    for _ in range(30):
        if api("GET", "/status")[0] == 200: break
        time.sleep(1)


def open_models():
    start_app()
    for _ in range(10):
        if tap(ui(), "tab_setup"): break
        time.sleep(2)
    time.sleep(1.5)
    tap(ui(), "setup_models"); time.sleep(1.5)


for c in ("svc power stayon true", "settings put system screen_off_timeout 1800000", "input keyevent KEYCODE_WAKEUP", "wm dismiss-keyguard"):
    sh(c)
say(adb("install", "-r", "-g", apk).strip())
sh(f"appops set {PKG} MANAGE_EXTERNAL_STORAGE allow")
start_app()

# 1. A new person: Setup's Models row, the empty Models page, Add a model.
for _ in range(10):
    if tap(ui(), "tab_setup"): break
    time.sleep(2)
time.sleep(1.5); shot("01_setup_models_row")
tap(ui(), "setup_models"); time.sleep(1.5); shot("02_models_new_person")
tap(ui(), "add_model"); time.sleep(1.5); shot("03_add_suggested")
tap(ui(), "tab_hf"); time.sleep(1.5); shot("04_add_hugging_face")

# 2. Two models: Qwen2.5 0.5B (built in), then the Hugging Face LFM3-VL 2B Q4_K_M file, shown while it downloads.
say("download qwen2.5-0.5b", api("POST", "/llm/download", {"model": "qwen2.5-0.5b-instruct-q4_k_m"}))
say("after qwen:", (wait_install() or {}).get("install"))
say("hf add", api("POST", "/hf/add", {"repo": "LiquidAI/LFM3-VL-2B-GGUF", "file": "LFM3-VL-2B-Q4_K_M.gguf"}))
time.sleep(8)
# The app stays open (stopping it would stop the download): back to Suggested on the page already open.
tap(ui(), "tab_suggested"); time.sleep(2); shot("05_add_suggested_downloading")
l = wait_install()
say("install end:", (l or {}).get("install"))
say("installed:", [m["id"] for m in (l or {}).get("models", []) if m.get("installed")])
# A file left by v0.3.2's broken download, as on the tester's phone.
sh("dd if=/dev/zero of=/sdcard/LocalSecondBrain/models/answer/hf__LiquidAI__LFM3-VL-2B-GGUF__LFM3-VL-2B-Q4_K_M.gguf bs=1048576 count=8")

# 3. The Models page with models, and each of its menus.
open_models(); time.sleep(1); shot("06_models")
tap(ui(), "llm_menu"); time.sleep(1.5); shot("07_in_use_dropdown"); back()
tap(ui(), "llm_more_lfm3-vl-2b-q4_k_m"); time.sleep(1); shot("08_row_menu")
tap(ui(), "llm_remove_lfm3-vl-2b-q4_k_m"); time.sleep(1); shot("09_remove_dialog"); tap(ui(), "remove_cancel")
tap(ui(), "models_more"); time.sleep(1); shot("10_top_menu"); back()
tap(ui(), "llm_row_lfm3-vl-2b-q4_k_m"); time.sleep(2); shot("11_details"); back()
tap(ui(), "leftover_more"); time.sleep(1); tap(ui(), "leftover_remove"); time.sleep(1); shot("12_leftover_dialog"); tap(ui(), "remove_cancel")

# 4. Add a model with models on the phone; the Hugging Face repository's files.
tap(ui(), "add_model"); time.sleep(1.5); shot("13_add_suggested_with_models")
tap(ui(), "tab_hf"); time.sleep(2)
for _ in range(4):
    x = ui(); tap(x, "hf_query"); time.sleep(1.2)
    if re.search(r'resource-id="hf_query"[^>]*focused="true"', ui()) or re.search(r'focused="true"[^>]*resource-id="hf_query"', ui()): break
sh("input text LiquidAI/LFM3-VL-2B-GGUF"); time.sleep(1); sh("input keyevent 66")
end = time.time() + 90
while time.time() < end and 'resource-id="hf_file_' not in ui(): time.sleep(3)
time.sleep(1); shot("14_hf_files")
x = ui()
f = re.search(r'resource-id="hf_file_(LFM3-VL-2B-Q5_K_M\.gguf)"', x)
if f: tap(x, "hf_file_" + f.group(1)); time.sleep(2); shot("15_hf_details"); back()
back(); shot("16_back_to_add")
open(os.path.join(out, "log.txt"), "w").write("\n".join(log))
print("done")
