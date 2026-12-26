#!/usr/bin/env python3
"""Chat answers on the emulator after the tester's Galaxy S26 test of v0.4.0 (Dec 26): his Chat answers came back empty with
"129.4 tokens/s, 4 s" and "115.8 tokens/s, 4 s". Checks, on this build:
  1. the phone's own answer model answers in Chat;
  2. it still answers while WeMM is indexing pictures and a video in the background;
  3. a cloud model that thinks before answering (a stand-in server on the runner, no real provider or key) answers his
     question in the Chat tab, and is given room to think; its request is recorded;
  4. a cloud model that only thinks gives no empty answer: the phone writes it and says why.
chat_shots.py APK OUTDIR"""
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
QUESTION = "Tell me about the chemi agents, the agents swarm."
result = {}
PORT = 18766
KEY = "sk-or-v1-verifyonly" + hashlib.sha256(str(time.time()).encode()).hexdigest()[:24]
seen = []


class Mock(http.server.BaseHTTPRequestHandler):
    """An OpenRouter stand-in. Its model thinks first (reasoning, which counts against max_tokens, 1,500 tokens of it),
    then answers. "think-only" in the question makes it think only."""
    def log_message(self, *a): pass

    def _json(self, code, obj):
        b = json.dumps(obj).encode(); self.send_response(code); self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(b))); self.end_headers(); self.wfile.write(b)

    def do_GET(self):
        if self.path.rstrip("/") != "/v1/models": return self._json(404, {"error": {"message": "no route"}})
        self._json(200, {"data": [{"id": "mock/thinker:free", "name": "Mock Thinker", "context_length": 32768, "pricing": {"prompt": "0", "completion": "0"},
                                   "architecture": {"input_modalities": ["text"], "output_modalities": ["text"]}}]})

    def do_POST(self):
        body = self.rfile.read(int(self.headers.get("Content-Length") or 0)).decode(errors="replace")
        if self.headers.get("Authorization") != "Bearer " + KEY: return self._json(401, {"error": {"message": "bad key"}})
        req = json.loads(body); mx = int(req.get("max_tokens") or 0)
        only = "think-only" in body
        seen.append({"max_tokens": mx, "think_only": only, "question": req["messages"][-1]["content"][-120:]})
        self.send_response(200); self.send_header("Content-Type", "text/event-stream"); self.end_headers()
        w = lambda o: (self.wfile.write(("data: " + json.dumps(o) + "\n\n").encode()), self.wfile.flush())
        for _ in range(5): w({"choices": [{"delta": {"content": None, "reasoning": "Thinking about it. "}}]}); time.sleep(0.05)
        if only or mx <= 1500:
            w({"choices": [{"delta": {}, "finish_reason": "length"}], "usage": {"prompt_tokens": 50, "completion_tokens": mx}})
        else:
            for piece in "Mock cloud answer: an agent swarm splits one task among many small agents that work together.".split(" "):
                w({"choices": [{"delta": {"content": piece + " "}}]}); time.sleep(0.05)
            w({"choices": [{"delta": {}, "finish_reason": "stop"}], "usage": {"prompt_tokens": 50, "completion_tokens": 1520}})
        self.wfile.write(b"data: [DONE]\n\n"); self.wfile.flush()


def chat(msg, mx=60, timeout=1800):
    t = time.time(); st, r = api("POST", "/chat", {"message": msg, "new": True, "max_tokens": mx}, timeout=timeout)
    r = r if isinstance(r, dict) else {"error": r}
    say("chat", repr(msg), st, round(time.time() - t), {k: r.get(k) for k in ("reply", "model", "note", "fallback_note", "tokens_per_s", "cloud")})
    return st, r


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
say("answer model", api("POST", "/llm/download", {"model": "qwen2.5-1.5b-instruct-q4_k_m"}))
l = wait_install(1800); say("installed", (l or {}).get("installed"))
say("select", api("POST", "/llm/select", {"model": "qwen2.5-1.5b-instruct-q4_k_m"}))

# 1. The phone's own model in Chat.
st, r = chat("In one sentence, what is a greenhouse used for?")
result["local_answers"] = st == 200 and len((r.get("reply") or "").strip()) > 5
result["local"] = r

# 2. The same while WeMM indexes in the background.
sh("mkdir -p /sdcard/ChatTest/Pictures /sdcard/ChatTest/Movies")
pages = ["android.settings.SETTINGS", "android.settings.WIFI_SETTINGS", "android.settings.DISPLAY_SETTINGS"]
for i in range(3):
    sh(f"am start -a {pages[i]}"); time.sleep(1.2); sh(f"screencap -p /sdcard/ChatTest/Pictures/IMG_2024020{i}_120000.png")
for n in ("video_redball.mp4", "video_birthday.mp4"):
    adb("push", f"{MEDIA}/{n}", f"/sdcard/ChatTest/Movies/{n}")
start_app()
say("root", api("POST", "/roots", {"path": "/storage/emulated/0/ChatTest"}))
say("index", api("POST", "/index")); time.sleep(5)
end = time.time() + 1200
while time.time() < end:
    _, pr = api("GET", "/index/progress")
    if isinstance(pr, dict) and not pr.get("running"): break
    time.sleep(5)
say("wemm", api("POST", "/picture-search", {"model": "wemm"})[0])
p = wait(lambda p: (p.get("pass") or {}).get("running") and (p.get("pass") or {}).get("done", 0) >= 1, 3600)
result["wemm_running_during_chat"] = bool((p.get("pass") or {}).get("running"))
st, r = chat("In one sentence, what is a greenhouse used for?")
p2 = pictures_state()
result["local_answers_while_wemm_indexes"] = st == 200 and len((r.get("reply") or "").strip()) > 5
result["while_wemm"] = {"reply": r.get("reply"), "note": r.get("note"), "pass_running_after": (p2.get("pass") or {}).get("running"), "pass": p2.get("pass")}

# 3. A cloud model that thinks first, with his question, in the Chat tab.
srv = http.server.ThreadingHTTPServer(("127.0.0.1", PORT), Mock)
threading.Thread(target=srv.serve_forever, daemon=True).start()
adb("reverse", f"tcp:{PORT}", f"tcp:{PORT}")
say("test address", api("POST", "/cloud/test-address", {"provider": "openrouter", "base": f"http://127.0.0.1:{PORT}/v1"}))
say("provider", api("POST", "/cloud/settings", {"provider": "openrouter"})[0])
open_soft()
x = ui(); tap(x, "models_more"); time.sleep(1); tap(ui(), "menu_cloud"); time.sleep(1.5)
x = seek_id("cloud_provider_openrouter"); tap(x, "cloud_provider_openrouter"); time.sleep(1)
x = seek_id("cloud_key_field")
m = re.search(r'resource-id="cloud_key_field"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
if m:
    x1, y1, x2, y2 = map(int, m.groups()); sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}"); time.sleep(1)
    sh(f"input text {KEY}"); time.sleep(1)
if "mInputShown=true" in (sh("dumpsys input_method") or ""): sh("input keyevent 4"); time.sleep(1)
tap(seek_id("cloud_key_save"), "cloud_key_save"); time.sleep(4)
for _ in range(20):
    _, c1 = api("GET", "/cloud")
    if isinstance(c1, dict) and next((q for q in c1.get("providers", []) if q["id"] == "openrouter"), {}).get("models_listed", 0) > 0: break
    time.sleep(1)
say("model", api("POST", "/cloud/settings", {"provider": "openrouter", "model": "mock/thinker:free"})[0])
say("enabled", api("POST", "/cloud/settings", {"enabled": True}))
api("POST", "/chat/reset")
# No restart here: the stand-in address is kept in memory only, so a restart would turn the cloud off.
sh("input keyevent KEYCODE_HOME"); time.sleep(1)
sh(f"am start -n {PKG}/io.github.jalam1001.lsb.app.MainActivity"); time.sleep(4)   # the same process, brought to the front
x = ui()
for _ in range(6):
    if tap(x, "tab_chat"): break
    back(); time.sleep(1); x = ui()
    if 'resource-id="tab_' not in x: sh(f"am start -n {PKG}/io.github.jalam1001.lsb.app.MainActivity"); time.sleep(3); x = ui()
tap(ui(), "mode_chat"); time.sleep(1)
x = ui(); m = re.search(r'resource-id="chat_input"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
if m:
    x1, y1, x2, y2 = map(int, m.groups()); sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}"); time.sleep(1)
    sh("input text '" + "%s".join(QUESTION.split()) + "'"); time.sleep(1)
if "mInputShown=true" in (sh("dumpsys input_method") or ""): sh("input keyevent 4"); time.sleep(1)
tap(seek_id("chat_send", 4), "chat_send")
end = time.time() + 300; x = ui()
while time.time() < end and "Mock cloud answer" not in x and 'resource-id="chat_note_0"' not in x: time.sleep(3); x = ui()
time.sleep(2); x = ui(); shot("chat_01_cloud_thinker_answer")
result["thinker_answer_shown"] = "Mock cloud answer" in x
st, r = chat(QUESTION, mx=512)
result["thinker_api"] = {k: r.get(k) for k in ("reply", "model", "note", "fallback_note", "cloud")}
result["thinker_api_answers"] = st == 200 and "agent swarm" in (r.get("reply") or "") and r.get("cloud") is True
result["thinker_requests"] = list(seen)
result["thinker_room_to_think"] = bool(seen) and seen[-1]["max_tokens"] > 1500

# 4. A cloud model that only thinks: the phone writes the answer and says why.
st, r = chat("think-only: In one sentence, what is a greenhouse used for?")
result["think_only"] = {k: r.get(k) for k in ("reply", "model", "note", "fallback_note", "cloud")}
result["think_only_falls_back"] = st == 200 and len((r.get("reply") or "").strip()) > 5 and r.get("cloud") is False and "only its thinking" in str(r.get("fallback_note"))
sh(f"am start -n {PKG}/io.github.jalam1001.lsb.app.MainActivity"); time.sleep(3)
tap(ui(), "tab_chat"); time.sleep(2); shot("chat_02_think_only_phone_answer")
result["cloud_state"] = api("GET", "/cloud")[1]
srv.shutdown()
api("POST", "/cloud/test-address", {"provider": "openrouter", "base": None})
api("POST", "/cloud/settings", {"enabled": False})
logs = adb("logcat", "-d")
result["key_not_logged"] = KEY not in logs
keys = ["local_answers", "local_answers_while_wemm_indexes", "thinker_answer_shown", "thinker_api_answers", "thinker_room_to_think", "think_only_falls_back", "key_not_logged"]
result["all_pass"] = all(result.get(k) for k in keys)
say("result", {k: result.get(k) for k in keys})
json.dump(result, open(os.path.join(out, "chat_result.json"), "w"), indent=1)
open(os.path.join(out, "log.txt"), "w").write("\n".join(log))
print("done")
