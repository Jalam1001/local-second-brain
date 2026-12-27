#!/usr/bin/env python3
"""The tester's Galaxy S26 findings of Dec 26 on v0.4.0, reproduced on the emulator:
  1. Folders, In the index: the tiles showed files, documents and pictures only, so they did not add up (audio and video
     were missing). The tiles now count every kind; this checks that they add up to the files.
  2. Folders showed "Describing pictures: 0 of 10" while WeMM was there: is describing moving or stuck? The count is
     recorded every 30 s.
  3. Ask with the Pictures filter found nothing for a picture of a lone tree on a hill at sunset with printed words
     ("On-Device AI Test", ...), for "a lone tree on a hill at sunset" and for "on-device AI test". A picture like it is
     made here and both searches are run with CLIP before and after it is described, then with WeMM, with what each
     result matched by.
s26_shots.py APK OUTDIR"""
import hashlib, http.server, json, os, re, subprocess, sys, threading, time, urllib.request, urllib.error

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



MEDIA = "/tmp/media"
result = {"progress": []}
QS = ["a lone tree on a hill at sunset", "on-device AI test"]
TREE = "IMG_20241226_180000.png"


def search_all(tag):
    out = {}
    for q in QS:
        st, r = api("POST", "/search", {"query": q, "categories": ["image"], "limit": 10}, timeout=600)
        hits = (r.get("results") or []) if isinstance(r, dict) else []
        out[q] = {"status": st, "names": [(h.get("file") or {}).get("name") for h in hits][:5],
                  "evidence": [[(h.get("file") or {}).get("name"), round(h.get("score") or 0, 3), [(e.get("matched_by"), e.get("similarity"), (e.get("chunk") or {}).get("locator")) for e in h.get("evidence", [])][:4]] for h in hits[:3]],
                  "found": any((h.get("file") or {}).get("name") == TREE for h in hits[:3])}
        say("search", tag, repr(q), out[q]["names"])
    out["picture_model"] = (api("GET", "/picture-search")[1] or {}).get("last_search")
    result["search_" + tag] = out
    return out


def note_progress(tag):
    _, pr = api("GET", "/index/progress")
    if isinstance(pr, dict):
        x = {k: pr.get(k) for k in ("running", "phase", "to_describe", "described", "describe_failed", "last_describe_ms", "current")}
        x["t"] = round(time.time() - T0); x["tag"] = tag
        ps = (api("GET", "/picture-search")[1] or {})
        x["wemm"] = {"download": (ps.get("download") or {}).get("running"), "pass": (ps.get("pass") or {}).get("running"), "done": (ps.get("pass") or {}).get("done")}
        result["progress"].append(x); say("progress", x)
        return pr
    return {}


T0 = time.time()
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
say("answer model", api("POST", "/llm/download", {"model": "lfm3-vl-2b-q4_k_m"}))
l = wait_install(2400); say("installed", (l or {}).get("install"))
say("select", api("POST", "/llm/select", {"model": "lfm3-vl-2b-q4_k_m"})[0])

sh("mkdir -p /sdcard/S26Test/Pictures /sdcard/S26Test/Music /sdcard/S26Test/Movies /sdcard/S26Test/Documents")
adb("push", f"{MEDIA}/{TREE}", f"/sdcard/S26Test/Pictures/{TREE}")
pages = ["android.settings.SETTINGS", "android.settings.WIFI_SETTINGS", "android.settings.DISPLAY_SETTINGS"]
for i in range(3):
    sh(f"am start -a {pages[i]}"); time.sleep(1.2); sh(f"screencap -p /sdcard/S26Test/Pictures/IMG_2024030{i}_120000.png")
adb("push", f"{MEDIA}/speech_weather.wav", "/sdcard/S26Test/Music/speech_weather.wav")
adb("push", f"{MEDIA}/video_redball.mp4", "/sdcard/S26Test/Movies/video_redball.mp4")
sh("echo 'Notes on the greenhouse heater repair, paid in March.' > /sdcard/S26Test/Documents/notes.txt")
start_app()
say("root", api("POST", "/roots", {"path": "/storage/emulated/0/S26Test"}))
say("index", api("POST", "/index")[0])
# 2. Describing: is the count moving? Recorded every 30 s while the run goes on (at most 50 minutes).
end = time.time() + 3000; searched_early = False
while time.time() < end:
    pr = note_progress("index")
    if pr.get("phase") == "describing" and not searched_early:
        search_all("clip_before_description"); searched_early = True
    if isinstance(pr, dict) and not pr.get("running"): break
    time.sleep(30)
if not searched_early: search_all("clip_before_description")
st = api("GET", "/stats")[1]; result["stats"] = st; say("stats", st)
# 1. The tiles.
start_app()
for _ in range(10):
    if tap(ui(), "tab_folders"): break
    time.sleep(2)
x = seek_id("stats_details"); shot("s26_01_in_the_index")
tiles = {}
for label in ("files", "documents", "pictures", "audio", "videos", "apps", "other"):
    m = re.search(r'text="(\d+)"[^>]*/>\s*<node[^>]*text="' + label + '"', x) or re.search(r'resource-id="stat_' + label + r'".*?text="(\d+)"', x, re.S)
    if m: tiles[label] = int(m.group(1))
result["tiles"] = tiles
parts = sum(v for k, v in tiles.items() if k != "files")
result["tiles_add_up"] = bool(tiles) and tiles.get("files") == parts == (st or {}).get("files") and "audio" in tiles and "videos" in tiles
words = {k: re.search(r'resource-id="stat_' + k + r'".*?text="\\d+".*?text="([^"]+)"', x, re.S) for k in tiles}
result["tile_words"] = {k: m.group(1) for k, m in words.items() if m}
sing = {"files": "file", "documents": "document", "pictures": "picture", "videos": "video", "apps": "app"}
result["tiles_singular"] = len(result["tile_words"]) == len(tiles) and all(w == (sing.get(k, k) if tiles[k] == 1 else k) for k, w in result["tile_words"].items())
tap(x, "stats_details"); time.sleep(1); shot("s26_02_in_the_index_details")
# 3. After the descriptions: CLIP.
search_all("clip_after_description")
# Then WeMM: downloaded, the pass over pictures, the video and the sound file.
say("wemm", api("POST", "/picture-search", {"model": "wemm"})[0])
end = time.time() + 3600
while time.time() < end:
    note_progress("wemm")
    p = pictures_state()
    if isinstance(p, dict) and p.get("wemm_indexed") and not (p.get("pass") or {}).get("running") and p.get("active") == "wemm": break
    time.sleep(30)
result["wemm_state"] = {k: pictures_state().get(k) for k in ("active", "picked", "wemm_indexed", "pass")}
search_all("wemm")
for k in ("clip_before_description", "clip_after_description", "wemm"):
    s = result.get("search_" + k, {})
    result["found_" + k] = {q: s.get(q, {}).get("found") for q in QS}
desc = [p for p in result["progress"] if p.get("phase") == "describing"]
result["describing_moved"] = len({p.get("described") for p in desc}) > 1 or any((p.get("described") or 0) > 0 for p in result["progress"])
json.dump(result, open(os.path.join(out, "s26_result.json"), "w"), indent=1)
open(os.path.join(out, "log.txt"), "w").write("\n".join(log))
print("done")
