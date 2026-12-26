#!/usr/bin/env python3
"""Phone screenshots of the built search choices (v0.4.0), for the tester to compare with the seven drawings he approved on
Dec 26: the Models page with Picture search and Search storage, the picture menu, the first-pick panel, indexing with WeMM
with the time left, done, the storage menu and Remove. A fresh install with the search models and a folder of 24 pictures.
search_shots.py APK OUTDIR"""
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



def seek_id(rid, tries=10):
    w, h = 1080, 2400
    for _ in range(tries):
        x = ui()
        if f'resource-id="{rid}"' in x: return x
        sh(f"input swipe {w // 2} {int(h * 0.65)} {w // 2} {int(h * 0.40)} 400"); time.sleep(1)
    return ui()


def open_soft():
    """The Models page without restarting the app (a restart would stop WeMM's download or its indexing)."""
    sh("input keyevent KEYCODE_WAKEUP"); sh("wm dismiss-keyguard")
    x = ui()
    if 'resource-id="models_page_home"' in x: return
    for _ in range(4):
        if 'resource-id="models_page_' not in x: break
        back(); x = ui()
    for _ in range(10):
        if tap(ui(), "tab_setup"): break
        time.sleep(2)
    time.sleep(1.5); tap(ui(), "setup_models"); time.sleep(1.5)
    for _ in range(6): sh("input swipe 540 900 540 2000 300")


def pictures_state(): return api("GET", "/picture-search")[1]


def wait(cond, seconds):
    end = time.time() + seconds; p = {}
    while time.time() < end:
        p = pictures_state()
        if isinstance(p, dict) and cond(p): return p
        time.sleep(5)
    return p


for c in ("svc power stayon true", "settings put system screen_off_timeout 1800000", "input keyevent KEYCODE_WAKEUP", "wm dismiss-keyguard"):
    sh(c)
say(adb("install", "-r", "-g", apk).strip())
sh(f"appops set {PKG} MANAGE_EXTERNAL_STORAGE allow")
start_app()
say("search models", api("POST", "/models/download"))
end = time.time() + 900
while time.time() < end:
    _, m = api("GET", "/models")
    if isinstance(m, dict) and not m.get("install", {}).get("running"): break
    time.sleep(5)
# 24 pictures: screenshots of the emulator's own screens (settings pages, the app), copied into a folder.
sh("mkdir -p /sdcard/Pictures/LSBShots")
pages = ["android.settings.SETTINGS", "android.settings.WIFI_SETTINGS", "android.settings.DISPLAY_SETTINGS", "android.settings.SOUND_SETTINGS",
         "android.settings.DATE_SETTINGS", "android.settings.LOCALE_SETTINGS"]
for i in range(24):
    sh(f"am start -a {pages[i % len(pages)]}"); time.sleep(1.2)
    sh(f"screencap -p /sdcard/Pictures/LSBShots/IMG_2024010{i % 9}_1{i:05d}.png")
start_app()
say("root", api("POST", "/roots", {"path": "/storage/emulated/0/Pictures/LSBShots"}))
say("index", api("POST", "/index"))
end = time.time() + 1200
while time.time() < end:
    _, pr = api("GET", "/index/progress")
    if isinstance(pr, dict) and not pr.get("running") and pr.get("phase") in ("done", "idle", "cancelled"): break
    time.sleep(5)
say("indexed", api("GET", "/stats")[1])

# 1. The Models page, scrolled to Search models.
open_models(); time.sleep(1); x = seek_id("storage_help"); shot("01_models_search_choices")
# 2. The Picture search menu.
tap(x, "picture_menu"); time.sleep(1.5); shot("02_picture_menu")
# 3. The first pick of WeMM: the panel.
tap(ui(), "picture_item_wemm"); time.sleep(2.5); shot("03_use_wemm_panel")
tap(ui(), "wemm_sheet_go"); time.sleep(6)
x = seek_id("wemm_row"); shot("04a_downloading")
p = wait(lambda p: not p.get("download", {}).get("running"), 1800); say("download", p.get("download"))
p = wait(lambda p: p.get("pass", {}).get("running") and p["pass"].get("done", 0) >= 2, 900); say("pass", p.get("pass"))
open_soft(); time.sleep(1); seek_id("wemm_row"); shot("04_indexing")
p = wait(lambda p: p.get("pass", {}).get("ms_left") is not None or not p.get("pass", {}).get("running"), 3600); say("pass", p.get("pass"))
open_soft(); time.sleep(1); seek_id("wemm_time_left"); shot("04b_indexing_time_left")
p = wait(lambda p: not p.get("pass", {}).get("running") and p.get("wemm_indexed"), 3600); say("done", p.get("pass"), p.get("active"))
# 5. Done: WeMM in use.
open_soft(); time.sleep(1); x = seek_id("storage_menu"); shot("05_wemm_in_use")
say("search", api("POST", "/search", {"query": "settings screen with wifi", "categories": ["image"]})[1].get("count"), pictures_state().get("last_search"))
# 6. The Search storage menu, then sqlite-vector chosen.
tap(x, "storage_menu"); time.sleep(1.5); shot("06_storage_menu")
tap(ui(), "storage_item_sqlite_vector"); time.sleep(2)
p = wait(lambda p: not p["sqlite_vector"].get("running") and p["sqlite_vector"].get("ready_spaces"), 600); say("storage", p.get("sqlite_vector"))
say("search", api("POST", "/search", {"query": "settings screen with wifi", "categories": ["image"]})[1].get("count"), pictures_state().get("last_search"))
open_soft(); time.sleep(1); seek_id("storage_help"); shot("06b_sqlite_vector_chosen")
# 7. Remove WeMM asks first.
x = seek_id("wemm_more"); tap(x, "wemm_more"); time.sleep(1); tap(ui(), "wemm_remove"); time.sleep(1.5); shot("07_remove_wemm")
tap(ui(), "wemm_remove_confirm"); time.sleep(5)
open_soft(); time.sleep(1); seek_id("storage_help"); shot("08_after_remove")
say("after remove", {k: pictures_state().get(k) for k in ("picked", "active", "wemm_files_ready", "storage")})
open(os.path.join(out, "log.txt"), "w").write("\n".join(log))
print("done")
