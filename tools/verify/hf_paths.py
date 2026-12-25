#!/usr/bin/env python3
"""Every way to search Hugging Face in the Models pages (v0.3.3), shot on the emulator at a 1.15 font size like the tester's S26,
for his question of Dec 25: "When you search Hugging Face, then it shows a bunch of models, but no option to download".
Nothing is downloaded. hf_paths.py APK OUTDIR"""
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



def type_query(text):
    for _ in range(4):
        x = ui(); tap(x, "hf_query"); time.sleep(1.2)
        y = ui()
        if re.search(r'resource-id="hf_query"[^>]*focused="true"', y) or re.search(r'focused="true"[^>]*resource-id="hf_query"', y): break
    sh("input keyevent " + " ".join(["67"] * 60)); sh("input text " + text); time.sleep(1); sh("input keyevent 66")


def wait_for(prefix, limit=90):
    end = time.time() + limit
    while time.time() < end:
        x = ui()
        if f'resource-id="{prefix}' in x: return x
        time.sleep(3)
    return ui()


def ids(x, prefix): return re.findall(r'resource-id="(' + re.escape(prefix) + r'[^"]*)"', x)


for c in ("svc power stayon true", "settings put system screen_off_timeout 1800000", "input keyevent KEYCODE_WAKEUP", "wm dismiss-keyguard",
          "settings put system font_scale 1.15"):
    sh(c)
say(adb("install", "-r", "-g", apk).strip())
sh(f"appops set {PKG} MANAGE_EXTERNAL_STORAGE allow")
open_models(); time.sleep(1); shot("01_models_home")
# A. The Search models row on the Models page.
tap(ui(), "search_row"); time.sleep(2); shot("02_search_models_row_tapped"); say("after search_row:", ids(ui(), "")[:40]); back()
# B. Add a model > Hugging Face, a word search: the list of repositories.
tap(ui(), "add_model"); time.sleep(1.5); tap(ui(), "tab_hf"); time.sleep(1.5); shot("03_hf_tab")
type_query("LFM3"); x = wait_for("hf_hit_"); time.sleep(1); shot("04_hf_word_search_results")
say("results:", ids(x, "hf_hit_")); say("download buttons on results page:", ids(x, "hf_add_"))
sh("input swipe 540 1700 540 700 400"); time.sleep(1); shot("05_hf_results_scrolled")
# C. A result tapped: that repository's files, with Download.
hits = ids(ui(), "hf_hit_") or ids(x, "hf_hit_")
if hits:
    tap(ui(), hits[0]) or (sh("input swipe 540 700 540 1700 400") or tap(ui(), hits[0]))
    y = wait_for("hf_file_"); time.sleep(1); shot("06_hf_result_files"); say("files:", ids(y, "hf_file_")[:12]); say("download buttons:", ids(y, "hf_add_")[:12])
    back(); time.sleep(1); shot("07_back_from_files")
# D. A starter chip: straight to the files.
x = ui()
chips = ids(x, "hf_starter_")
if not chips:
    tap(ui(), "tab_hf"); time.sleep(1.5); chips = ids(ui(), "hf_starter_")
say("starters:", chips)
if chips:
    tap(ui(), chips[0]); y = wait_for("hf_file_"); time.sleep(1); shot("08_hf_starter_files"); say("starter download buttons:", ids(y, "hf_add_")[:12]); back(); time.sleep(1)
# E. owner/name typed: straight to the files.
type_query("LiquidAI/LFM3-VL-2B-GGUF"); y = wait_for("hf_file_"); time.sleep(1); shot("09_hf_owner_name_files"); say("owner/name download buttons:", ids(y, "hf_add_")[:12])
# F. A file row tapped: Details with its Download.
f = ids(y, "hf_file_")
if f: tap(y, f[0]); time.sleep(2); shot("10_hf_file_details"); back()
open(os.path.join(out, "log.txt"), "w").write("\n".join(log))
print("done")
