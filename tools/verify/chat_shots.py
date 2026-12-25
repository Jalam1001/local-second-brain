#!/usr/bin/env python3
"""Phone screenshots and checks of the two chat changes the tester approved on Dec 25: Translate under a chat answer, and the
ideas under the message bar. At a 1.15 font size like his S26. chat_shots.py APK OUTDIR"""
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


for c in ("svc power stayon true", "settings put system screen_off_timeout 1800000", "input keyevent KEYCODE_WAKEUP", "wm dismiss-keyguard",
          "settings put system font_scale 1.15"):
    sh(c)
say(adb("install", "-r", "-g", apk).strip())
sh(f"appops set {PKG} MANAGE_EXTERNAL_STORAGE allow")
start_app()
say("search models", api("POST", "/models/download"))
time.sleep(5)
for _ in range(360):
    _, m = api("GET", "/models")
    if isinstance(m, dict) and not (m.get("install") or {}).get("running"): break
    time.sleep(5)
for mid in ("qwen2.5-0.5b-instruct-q4_k_m", "hy-mt2-1.8b-q4_k_m"):
    say("download", mid, api("POST", "/llm/download", {"model": mid}))
    say("end", (wait_install() or {}).get("install"))

# 1. The empty chat: the ideas sit under the message bar.
api("POST", "/chat/reset"); open_chat(); x = ui(); shot("01_chat_empty_ideas_under_bar")
bi, bc = bounds(x, "chat_ideas"), bounds(x, "chat_input")
check("ideas_under_bar", bi and bc and bi[1] >= bc[3] - 4, f"ideas {bi} bar {bc}")
check("ideas_listed", len(re.findall(r'resource-id="chat_idea_\d+"', x)) >= 2)
tap(x, "chat_idea_0"); time.sleep(1); x = ui(); shot("02_idea_tapped_fills_message")
check("idea_fills_message", "What is in this picture?" in x)
# 2. An answer, then Translate under it.
st, a = api("POST", "/chat", {"message": "In one sentence, what is a greenhouse used for?", "new": True, "max_tokens": 80}, timeout=900)
say("chat", st, (a or {}).get("reply") if isinstance(a, dict) else a)
open_chat(False); time.sleep(2); x = ui(); shot("03_answer_with_translate_icon")
check("translate_icon", 'resource-id="chat_translate_0"' in x)
check("no_ideas_after_answer", 'resource-id="chat_ideas"' not in x)
tap(x, "chat_translate_0"); time.sleep(1.5); x = ui(); shot("04_translate_languages")
check("language_menu", 'resource-id="chat_tr_lang_es"' in x)
tap(x, "chat_tr_lang_es"); time.sleep(3); shot("05_translating")
end = time.time() + 600
while time.time() < end:
    x = ui()
    if 'resource-id="chat_tr_text_0"' in x and 'resource-id="chat_tr_progress_0"' not in x: break
    time.sleep(3)
time.sleep(1); x = ui(); shot("06_translation_under_answer")
check("translation_shown", 'resource-id="chat_tr_text_0"' in x and 'resource-id="chat_tr_label_0"' in x)
check("answer_kept", 'resource-id="chat_reply_0"' in x)
check("translation_below_answer", (bounds(x, "chat_tr_0") or (0, 0, 0, 0))[1] > (bounds(x, "chat_reply_0") or (0, 9999, 0, 0))[1])
check("translation_icons", all(f'resource-id="chat_tr_{k}_0"' in x for k in ("copy", "speak", "share")))
lab = re.search(r'text="(Translation[^"]*)"', x); say("label:", lab.group(1) if lab else None)
check("label_says_spanish", bool(lab and "Spanish" in lab.group(1)))
st, t = api("POST", "/chat/translate", {"to": "fr"}, timeout=900); say("api translate", st, t)
check("api_translate", st == 200 and isinstance(t, dict) and t.get("answer_kept") and t.get("text"))
open_chat(False); time.sleep(2); x = ui()
check("translation_kept_after_reopen", 'resource-id="chat_tr_text_0"' in x)
tap(x, "chat_translate_0"); time.sleep(1.5); x = ui(); shot("07_last_used_on_top")
check("last_used_on_top", bool(re.search(r'last used', x)))
back()
# 3. After OCR: the follow-up ideas under the bar.
# The picture to read is a screenshot of the phone's own screen, which has text on it.
sh("mkdir -p /sdcard/Pictures"); sh("screencap -p /sdcard/Pictures/screen.png")
st, r = api("POST", "/chat/read", {"path": "/storage/emulated/0/Pictures/screen.png", "new": True}, timeout=600); say("ocr", st, str(r)[:200])
open_chat(False); time.sleep(2); x = ui(); shot("08_after_ocr_ideas_under_bar")
bi, bc = bounds(x, "chat_ideas"), bounds(x, "chat_input")
check("ocr_ideas_under_bar", bi and bc and bi[1] >= bc[3] - 4 and "Summarise this text" in x, f"ideas {bi} bar {bc}")
say("SUMMARY", sum(results.values()), "of", len(results), "pass")
open(os.path.join(out, "log.txt"), "w").write("\n".join(log))
print("done")
