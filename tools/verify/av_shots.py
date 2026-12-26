#!/usr/bin/env python3
"""Phone screenshots and checks of audio and video inside WeMM (v0.4.0), for the tester to compare with the four drawings
he approved on Dec 26: the Picture search menu, the first-pick panel, indexing videos after the pictures, and the done row.
A fresh install with the search models, 6 pictures, 3 videos and 5 sound files (made on the computer before the emulator
starts, in /tmp/media). It also checks that each spoken clip and video is found first for what it holds, and records the time
per picture, video and sound file on this emulator.
av_shots.py APK OUTDIR"""
import json, os, re, subprocess, sys, time, urllib.request, urllib.error

apk, out = sys.argv[1:3]
os.makedirs(out, exist_ok=True)
# ---- helpers, as in search_shots.py ----
PKG = "io.github.jalam1001.localsecondbrain"
API = "http://127.0.0.1:8080"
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


# ----
MEDIA = "/tmp/media"
CLIPS = {"Music/AV/": ["speech_weather.wav", "speech_cake.wav", "speech_football.wav", "speech_doctor.wav", "tones.wav"],
         "Movies/AV/": ["video_redball.mkv", "video_birthday.webm", "video_10s.mp4"]}   # MKV and WebM give no frame count (run 51950544947)
QUERIES = {"weather forecast with rain and storms": "speech_weather.wav", "how to bake a chocolate cake": "speech_cake.wav",
           "a football match and a goal": "speech_football.wav", "a dentist appointment on Monday": "speech_doctor.wav",
           "a red ball moving on green grass": "video_redball.mkv", "happy birthday": "video_birthday.webm"}
result = {}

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
sh("mkdir -p /sdcard/AVTest/Pictures /sdcard/AVTest/Music/AV /sdcard/AVTest/Movies/AV")
pages = ["android.settings.SETTINGS", "android.settings.WIFI_SETTINGS", "android.settings.DISPLAY_SETTINGS"]
for i in range(6):
    sh(f"am start -a {pages[i % len(pages)]}"); time.sleep(1.2)
    sh(f"screencap -p /sdcard/AVTest/Pictures/IMG_2024010{i}_120000.png")
for d, names in CLIPS.items():
    for n in names: say("push", n, adb("push", f"{MEDIA}/{n}", f"/sdcard/AVTest/{d}{n}").strip()[-60:])
start_app()
say("root", api("POST", "/roots", {"path": "/storage/emulated/0/AVTest"}))
say("index", api("POST", "/index"))
end = time.time() + 1200
while time.time() < end:
    _, pr = api("GET", "/index/progress")
    if isinstance(pr, dict) and not pr.get("running") and pr.get("phase") in ("done", "idle", "cancelled"): break
    time.sleep(5)
st = api("GET", "/stats")[1]; say("indexed", st); result["stats"] = st

# 1. The Picture search menu with WeMM's new line.
open_models(); time.sleep(1); x = seek_id("storage_help"); tap(x, "picture_menu"); time.sleep(1.5); shot("av_01_picture_menu")
x = ui(); result["menu_line"] = "also listens to audio and looks through videos" in x and "1.57 GB download" in x
# 2. The first-pick panel.
tap(x, "picture_item_wemm"); time.sleep(2.5); shot("av_02_use_wemm_panel")
x = ui(); result["panel"] = all(t in x for t in ("audio and videos again", "1.57 GB, once", "To index", "Audio and video", "First 60 s of sound; 16 pictures across each video"))
tap(x, "wemm_sheet_go"); time.sleep(6)
p = wait(lambda p: not p.get("download", {}).get("running"), 2400); say("download", p.get("download")); result["download"] = p.get("download")
# 3. Indexing videos, after the pictures.
p = wait(lambda p: p.get("pass", {}).get("kind") == "video" or (p.get("wemm_indexed") and not p.get("pass", {}).get("running")), 3600)
say("pass", p.get("pass"))
open_soft(); time.sleep(1); seek_id("wemm_time_left"); shot("av_03_indexing_videos")
x = ui(); result["indexing_row"] = "Indexing videos" in x and "Pictures done" in x and "audio next" in x
p = wait(lambda p: not p.get("pass", {}).get("running") and p.get("wemm_indexed"), 7200); say("done", p.get("pass")); result["pass"] = p.get("pass")
# 4. Done.
open_soft(); time.sleep(1); seek_id("picture_help"); shot("av_04_wemm_done")
x = ui(); result["done_row"] = "videos" in x and "audio" in x and "From audio and video, WeMM uses the first 60 s of sound" in x
# Search: each clip first among the sound files and videos for what it holds.
ranks = {}
for q, want in QUERIES.items():
    _, r = api("POST", "/search", {"query": q, "categories": ["audio", "video"], "limit": 10})
    names = [h["file"]["name"] for h in (r.get("results") or [])] if isinstance(r, dict) else []
    ranks[q] = {"want": want, "top": names[:3], "first": bool(names) and names[0] == want}
    say("search", q, names[:3])
result["ranks"] = ranks
pp = result.get("pass") or {}
result["all_indexed"] = pp.get("failed") == 0 and (pp.get("indexed") or {}) == (pp.get("totals") or {})
result["last_search"] = pictures_state().get("last_search")
json.dump(result, open(os.path.join(out, "av_result.json"), "w"), indent=1)
open(os.path.join(out, "log.txt"), "w").write("\n".join(log))
print("done")
