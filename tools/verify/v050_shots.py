#!/usr/bin/env python3
"""v0.5.0 on the emulator, before the full suite: TinyASR English at the mic and Spoken words in search, as drawn on Dec 30.
Screenshots and v050_result.json go to OUTDIR. v050_shots.py APK OUTDIR"""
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
        # The emulator's own launcher can stop answering ("Quickstep isn't responding", run 52155319210): Wait closes it.
        m = re.search(r'text="Wait"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x) if "isn't responding" in x else None
        if m:
            x1, y1, x2, y2 = map(int, m.groups()); sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}"); say("closed a system 'isn't responding' box"); time.sleep(2); continue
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




def text_of(xml, rid):
    m = re.search(r'text="([^"]*)"[^>]*resource-id="' + re.escape(rid) + '"', xml)
    return m.group(1) if m else None


def type_into(rid, text):
    x = ui(); m = re.search(r'resource-id="' + re.escape(rid) + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
    if not m: say("no field", rid); return
    x1, y1, x2, y2 = map(int, m.groups()); sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}"); time.sleep(0.8)
    sh("input text " + text.replace(" ", "%s")); time.sleep(0.8)
    if "mInputShown=true" in (sh("dumpsys input_method") or ""): sh("input keyevent 4"); time.sleep(1)


def open_setup():
    start_app()
    for _ in range(10):
        if tap(ui(), "tab_setup"): break
        time.sleep(2)
    time.sleep(1.5)


def seek_voice(rid):
    x = ui()
    for _ in range(6):
        if f'resource-id="{rid}"' in x: return x
        if 'resource-id="folded_voice"' in x: tap(x, "folded_voice"); x = ui(); continue
        sh("input swipe 540 1560 540 960 400"); time.sleep(1); x = ui()
    for _ in range(10):
        if f'resource-id="{rid}"' in x: return x
        if 'resource-id="folded_voice"' in x: tap(x, "folded_voice"); x = ui(); continue
        sh("input swipe 540 1560 540 960 400"); time.sleep(1); x = ui()
    return x


def minute(loc):
    try:
        parts = [int(p) for p in str(loc).replace("said at ", "").split(":")]
        return parts[-2] * 60 + parts[-1] + (parts[0] * 3600 if len(parts) == 3 else 0)
    except Exception: return -1


def said(q, name):
    _, rr = api("POST", "/search", {"query": q, "limit": 5}, timeout=300)
    for h in (rr.get("results") or []) if isinstance(rr, dict) else []:
        if h["file"]["name"] == name:
            ev_ = [e for e in h.get("evidence", []) if str(e.get("locator") or "").startswith("said at ")]
            return ev_[0]["locator"] if ev_ else "found, no spoken passage"
    return None


result = {}
try:
    for c in ("svc power stayon true", "settings put system screen_off_timeout 1800000", "input keyevent KEYCODE_WAKEUP", "wm dismiss-keyguard"):
        sh(c)
    say(adb("install", "-r", "-g", apk).strip())
    sh(f"appops set {PKG} MANAGE_EXTERNAL_STORAGE allow"); sh(f"pm grant {PKG} android.permission.RECORD_AUDIO")
    start_app()
    say("search models", api("POST", "/models/download"))
    for _ in range(400):
        _, m = api("GET", "/models")
        if isinstance(m, dict) and not (m.get("install") or {}).get("running") and (m.get("text_model") or {}).get("installed"): break
        time.sleep(5)
    # Test media made on the server: a talk after a minute of quiet, a video with speech, a Spanish note, a voice memo.
    d = "/tmp/spoken"; os.makedirs(d, exist_ok=True)
    talk = ("Welcome back to the garden club. This week we planted three rows of beans by the shed. "
            "Before we finish, a reminder: the greenhouse tomatoes need watering every Thursday morning, and the compost goes on the north bed.")
    def host(*c): r = subprocess.run(list(c), capture_output=True, timeout=600); say(" ".join(c[:3]), r.returncode, r.stderr[-200:])
    host("espeak-ng", "-v", "en-us", "-s", "150", "-w", f"{d}/a.wav", talk)
    host("ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", "anullsrc=r=22050:cl=mono", "-t", "60", f"{d}/quiet.wav")
    open(f"{d}/l.txt", "w").write(f"file '{d}/quiet.wav'\nfile '{d}/a.wav'\n")
    host("ffmpeg", "-y", "-loglevel", "error", "-f", "concat", "-safe", "0", "-i", f"{d}/l.txt", "-c:a", "aac", "-b:a", "64k", f"{d}/garden_club.m4a")
    host("espeak-ng", "-v", "en-us", "-s", "150", "-w", f"{d}/v.wav", "The quarterly budget meeting moves to the fourth floor conference room next Wednesday.")
    host("ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", "color=c=navy:s=640x360:d=8", "-i", f"{d}/v.wav", "-shortest",
         "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", f"{d}/VID_budget.mp4")
    wav = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "voice-probe", "results", "wav")
    host("ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", "color=c=teal:s=640x360:d=8", "-i", f"{wav}/pocket-en.wav", "-shortest",
         "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", f"{d}/VID_library.mp4")
    import shutil; shutil.copy(f"{wav}/supertonic-es.wav", f"{d}/nota_es.wav")
    host("espeak-ng", "-v", "en-us", "-s", "150", "-w", f"{d}/rec_0005.wav", "Remember to buy groceries and call the plumber on Tuesday.")
    root = "/storage/emulated/0/LSBSpoken"
    sh(f"mkdir -p {root}")
    for n in ("garden_club.m4a", "VID_budget.mp4", "VID_library.mp4", "nota_es.wav", "rec_0005.wav"): adb("push", f"{d}/{n}", f"{root}/{n}")
    say("root", api("POST", "/roots", {"path": root, "label": "Spoken test"}))
    api("POST", "/index")
    for _ in range(600):
        _, p = api("GET", "/index/progress")
        if isinstance(p, dict) and not p.get("running") and p.get("finished_at"): break
        time.sleep(3)

    # 1. Setup, Voice: Listening lists both; TinyASR downloads and is the mic's listener.
    _, v0 = api("GET", "/voice")
    result["listeners"] = [x["id"] for x in v0.get("listeners", [])]
    open_setup()
    x = seek_voice("voice_menu"); tap(x, "voice_menu"); x = ui(); shot("v050_01_listening_menu")
    result["menu_lists_both"] = 'resource-id="voice_item_whisper-small"' in x and 'resource-id="voice_item_tinyasr-en"' in x and "Download, 39 MB" in x
    tap(x, "voice_item_tinyasr-en"); x = ui(); shot("v050_02_tinyasr_picked")
    result["picked_shows_download"] = 'resource-id="voice_download_tinyasr-en"' in x and "Telegram's speech-to-text" in x
    t0 = time.time(); tap(x, "voice_download_tinyasr-en")
    while time.time() - t0 < 1200:
        time.sleep(4); _, v = api("GET", "/voice")
        if any(l["id"] == "tinyasr-en" and l["installed"] for l in v.get("listeners", [])) and not v["install"]["running"]: break
        if not v["install"]["running"] and v["install"].get("error"): say("download error", v["install"]); break
    result["download_s"] = round(time.time() - t0)
    _, v1 = api("GET", "/voice"); result["mic_listener"] = v1.get("listener")
    x = seek_voice("voice_state_tinyasr-en"); shot("v050_03_tinyasr_in_use")
    result["in_use_shown"] = "In use for the mic" in x
    result["listen_note"] = text_of(x, "voice_listen_note")
    # 2. The mic and the REST API: TinyASR writes English.
    for n in ("rec_0005.wav", "nota_es.wav"):
        for lang in ("", "en"):
            c, h = api("POST", "/voice/listen", {"path": f"{root}/{n}", "lang": lang}, timeout=600)
            result[f"listen {n} {lang or 'auto'}"] = {"code": c, "by": h.get("by") if isinstance(h, dict) else None, "ms": h.get("ms") if isinstance(h, dict) else None,
                                                      "text": h.get("text") if isinstance(h, dict) else str(h)[:200]}
    start_app()
    x = ui()
    if 'resource-id="ask_mic"' not in x: tap(x, "tab_ask"); x = ui()
    tap(x, "ask_mic"); time.sleep(2.5); x = ui(); shot("v050_04_mic_row")
    result["mic_row_listener"] = text_of(x, "ask_mic_listener")
    tap(x, "ask_mic_cancel")

    # 3. Models, Spoken words.
    open_models()
    x = seek_id("spoken_menu"); shot("v050_05_spoken_off")
    result["spoken_help"] = text_of(x, "spoken_help")
    tap(x, "spoken_menu"); x = ui(); shot("v050_06_spoken_menu")
    result["spoken_items"] = 'resource-id="spoken_item_off"' in x and 'resource-id="spoken_item_tinyasr"' in x
    tap(x, "spoken_item_tinyasr"); time.sleep(1); x = ui(); shot("v050_07_spoken_sheet")
    result["sheet"] = "Write down spoken words?" in x and "The whole recording" in x
    tap(x, "spoken_sheet_go"); time.sleep(3)
    t0 = time.time(); seen = False; sw = {}
    while time.time() - t0 < 3600:
        _, sw = api("GET", "/spoken-words")
        if isinstance(sw, dict) and (sw.get("pass") or {}).get("running") and not seen:
            x = seek_id("spoken_row"); 
            if "Writing down" in x: seen = True; shot("v050_08_spoken_progress")
        if isinstance(sw, dict) and sw.get("on") and not (sw.get("pass") or {}).get("running") and sw.get("to_do") == 0: break
        time.sleep(3)
    result["pass_s"] = round(time.time() - t0); result["spoken"] = sw; result["progress_seen"] = seen
    x = seek_id("spoken_row"); shot("v050_09_spoken_done")
    result["done_row"] = re.findall(r'text="([^"]*of speech[^"]*)"', x)
    result["spoken_note"] = text_of(x, "spoken_note")
    result["garden"] = said("when do the greenhouse tomatoes need watering", "garden_club.m4a")
    result["budget"] = said("which floor is the quarterly budget meeting on", "VID_budget.mp4")
    result["plumber"] = said("call the plumber on Tuesday", "rec_0005.wav")
    result["library"] = said("when does the library open tomorrow", "VID_library.mp4")
    result["spanish"] = said("biblioteca", "nota_es.wav")
    # 4. Ask: Said at and Play from, then the player.
    start_app(); x = ui()
    if 'resource-id="query"' not in x: tap(x, "tab_ask")
    tap(ui(), "filter_audio"); time.sleep(1)
    type_into("query", "greenhouse tomatoes watering"); tap(ui(), "ask"); time.sleep(10)
    x = ui()
    for _ in range(6):
        if re.search(r'resource-id="play_from_\d+"', x): break
        sh("input swipe 540 1700 540 900 400"); time.sleep(1); x = ui()
    shot("v050_10_ask_said_at")
    result["said_at_texts"] = re.findall(r'text="(Said at [^"]{0,80})', x)
    pf = re.search(r'resource-id="(play_from_\d+)"', x)
    if pf: tap(x, pf.group(1))
    time.sleep(4); x = ui(); shot("v050_11_player")
    t1 = text_of(x, "spoken_player_time"); time.sleep(3); x2 = ui(); t2 = text_of(x2, "spoken_player_time")
    result["player"] = {"open": 'resource-id="spoken_player"' in x, "words": text_of(x, "spoken_player_words"), "times": [t1, t2]}
    tap(x2, "spoken_player_close"); time.sleep(1.5)
    # 5. Off hides, on again at once, then Remove.
    api("POST", "/spoken-words/pick", {"choice": "off"}); result["off_hides"] = said("when do the greenhouse tomatoes need watering", "garden_club.m4a")
    _, s3 = api("POST", "/spoken-words/pick", {"choice": "tinyasr"}); result["on_again"] = {"to_do": s3.get("to_do"), "garden": said("when do the greenhouse tomatoes need watering", "garden_club.m4a")}
    open_models(); x = seek_id("spoken_more"); tap(x, "spoken_more"); tap(ui(), "spoken_remove"); x = ui(); shot("v050_12_remove_dialog")
    result["remove_dialog"] = "Remove TinyASR English?" in x
    tap(x, "spoken_remove_confirm"); time.sleep(6)
    _, s4 = api("GET", "/spoken-words"); _, v4 = api("GET", "/voice")
    result["after_remove"] = {"picked": s4.get("picked"), "files_ready": s4.get("files_ready"), "written": s4.get("written"), "listener": v4.get("listener"),
                              "garden": said("when do the greenhouse tomatoes need watering", "garden_club.m4a")}
except Exception as e:
    import traceback; result["error"] = traceback.format_exc(); say(result["error"])
finally:
    result["alive"] = sh(f"pidof {PKG}").strip() != ""
    open(os.path.join(out, "logcat.txt"), "w").write(adb("logcat", "-d", "-s", "lsb-asr:*", "AndroidRuntime:E", "LSB:*"))
    json.dump(result, open(os.path.join(out, "v050_result.json"), "w"), indent=1)
    open(os.path.join(out, "v050_log.txt"), "w").write("\n".join(log))
    say(json.dumps(result, indent=1))
