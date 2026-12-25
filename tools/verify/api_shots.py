#!/usr/bin/env python3
"""Screenshots and checks of the REST API page a browser gets (v0.3.3, the tester's OK of Dec 25) and the Setup card with the
whole address, Copy and Open in browser. The page is fetched from the app as a browser would and drawn by Chrome. api_shots.py APK OUTDIR"""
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


def bounds(x, rid):
    m = re.search(r'resource-id="' + re.escape(rid) + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
    return tuple(map(int, m.groups())) if m else None


def no_system_dialog():
    """The emulator's own launcher (Quickstep) can stop answering on a slow runner, and Android then covers the screen with
    a "isn't responding" box (run 51817023416); Wait closes it. It is never this app's box."""
    for _ in range(3):
        x = ui()
        if "aerr_wait" not in x and "isn't responding" not in x: return
        m = re.search(r'resource-id="android:id/aerr_wait"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
        if m:
            x1, y1, x2, y2 = map(int, m.groups()); sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}")
        else: sh("input keyevent 4")
        say("closed a system 'not responding' box"); time.sleep(2)


def open_chat(restart=True):
    no_system_dialog()
    # The chat lives in the app's memory, so after an answer the app is not restarted: the tabs are switched instead.
    if restart: start_app()
    else:
        tap(ui(), "tab_ask"); time.sleep(1.5)
    for _ in range(10):
        if tap(ui(), "tab_chat"): break
        time.sleep(2)
    x = ui()
    if 'resource-id="mode_chat"' in x: tap(x, "mode_chat")
    time.sleep(1.5)


results = {}
def check(name, ok, detail=""):
    results[name] = bool(ok); say(("PASS " if ok else "FAIL ") + name, detail)



def fetch(path, accept):
    req = urllib.request.Request(API + path, headers={"Accept": accept})
    with urllib.request.urlopen(req, timeout=30) as r: return r.status, r.headers.get("Content-Type"), r.read().decode()


for c in ("svc power stayon true", "settings put system screen_off_timeout 1800000", "input keyevent KEYCODE_WAKEUP", "wm dismiss-keyguard",
          "settings put system font_scale 1.15"):
    sh(c)
say(adb("install", "-r", "-g", apk).strip())
sh(f"appops set {PKG} MANAGE_EXTERNAL_STORAGE allow")
start_app()
st, ct, html = fetch("/", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
check("browser_gets_page", st == 200 and ct.startswith("text/html") and "Local Second Brain is running" in html, ct)
check("page_has_examples", "Termux" in html and "Tasker" in html)
st2, ct2, js = fetch("/", "*/*")
j = json.loads(js)
check("program_gets_json", ct2.startswith("application/json") and len(j.get("endpoints", [])) >= 50, f"{len(j.get('endpoints', []))} addresses")
check("json_lists_chat_translate", "POST /chat/translate" in j["endpoints"] and "GET /voice" in j["endpoints"] and "GET /cloud" in j["endpoints"])
open(os.path.join(out, "api_page.html"), "w").write(html)
# Drawn by Chrome at the phone's width, as the tester's browser would show it.
for name, h in (("01_api_page_top", 2340), ("02_api_page_full", 12000)):
    subprocess.run(["google-chrome", "--headless=new", "--no-sandbox", "--hide-scrollbars", "--force-device-scale-factor=2.625", f"--window-size=412,{h // 2.625:.0f}",
                    f"--screenshot={os.path.join(out, name + '.png')}", "file://" + os.path.join(out, "api_page.html")], capture_output=True, timeout=120)
# Setup's card: the whole address, Copy, Open in browser.
for _ in range(10):
    if tap(ui(), "tab_setup"): break
    time.sleep(2)
time.sleep(1.5)
for _ in range(6):
    x = ui()
    if 'resource-id="folded_api"' in x or 'resource-id="api_address"' in x: break
    sh("input swipe 540 1700 540 800 400"); time.sleep(1)
if 'resource-id="folded_api"' in x: tap(x, "folded_api"); time.sleep(1.5)
sh("input swipe 540 1700 540 1000 400"); time.sleep(1)
x = ui(); shot("03_setup_api_card")
check("setup_full_address", 'text="http://127.0.0.1:8080"' in x)
check("setup_copy_and_open", 'resource-id="api_copy"' in x and 'resource-id="api_open"' in x)
tap(x, "api_open"); time.sleep(4); shot("04_open_in_browser"); say("after open:", sh("dumpsys activity activities | grep -m1 topResumedActivity").strip())
say("SUMMARY", sum(results.values()), "of", len(results), "pass")
open(os.path.join(out, "log.txt"), "w").write("\n".join(log))
print("done")
