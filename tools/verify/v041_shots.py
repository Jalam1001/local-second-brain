#!/usr/bin/env python3
"""v0.4.1 on the emulator: Context size for the model in use and Longest answer for cloud models, as drawn on Dec 26.
  1. Context size: the default with its memory, the list, 8,192 picked and a message over 4,096 tokens read whole,
     your own number, and a size larger than the free memory refused with the drawn message.
  2. Longest answer: the default, the list, 8,192 picked and sent as max_tokens to a stand-in server (no real provider
     or key), your own number.
v041_shots.py APK OUTDIR"""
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


def pictures_state(): return api("GET", "/picture-search")[1]


def wait(cond, seconds):
    end = time.time() + seconds; p = {}
    while time.time() < end:
        p = pictures_state()
        if isinstance(p, dict) and cond(p): return p
        time.sleep(5)
    return p




result = {}
PORT = 18767
KEY = "sk-or-v1-verifyonly" + hashlib.sha256(str(time.time()).encode()).hexdigest()[:24]
seen = []


class Mock(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass

    def _json(self, code, obj):
        b = json.dumps(obj).encode(); self.send_response(code); self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(b))); self.end_headers(); self.wfile.write(b)

    def do_GET(self):
        if self.path.rstrip("/") != "/v1/models": return self._json(404, {"error": {"message": "no route"}})
        self._json(200, {"data": [{"id": "mock/model:free", "name": "Mock Model", "context_length": 65536, "pricing": {"prompt": "0", "completion": "0"},
                                   "architecture": {"input_modalities": ["text"], "output_modalities": ["text"]}}]})

    def do_POST(self):
        body = self.rfile.read(int(self.headers.get("Content-Length") or 0)).decode(errors="replace")
        if self.headers.get("Authorization") != "Bearer " + KEY: return self._json(401, {"error": {"message": "bad key"}})
        req = json.loads(body); seen.append(int(req.get("max_tokens") or 0))
        self.send_response(200); self.send_header("Content-Type", "text/event-stream"); self.end_headers()
        for piece in "Mock cloud answer: four.".split(" "):
            self.wfile.write(("data: " + json.dumps({"choices": [{"delta": {"content": piece + " "}}]}) + "\n\n").encode()); self.wfile.flush()
        self.wfile.write(b"data: [DONE]\n\n"); self.wfile.flush()


def text_of(xml, rid):
    m = re.search(r'text="([^"]*)"[^>]*resource-id="' + re.escape(rid) + '"', xml)
    return m.group(1) if m else None


def type_into(rid, text):
    x = ui(); m = re.search(r'resource-id="' + re.escape(rid) + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
    if not m: say("no field", rid); return
    x1, y1, x2, y2 = map(int, m.groups()); sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}"); time.sleep(0.8)
    sh("input keyevent KEYCODE_MOVE_END"); [sh("input keyevent KEYCODE_DEL") for _ in range(6)]
    sh(f"input text {text}"); time.sleep(0.8)
    if "mInputShown=true" in (sh("dumpsys input_method") or ""): sh("input keyevent 4"); time.sleep(1)


for c in ("svc power stayon true", "settings put system screen_off_timeout 1800000", "input keyevent KEYCODE_WAKEUP", "wm dismiss-keyguard"):
    sh(c)
say(adb("install", "-r", "-g", apk).strip())
sh(f"appops set {PKG} MANAGE_EXTERNAL_STORAGE allow")
start_app()
say("answer model", api("POST", "/llm/download", {"model": "qwen2.5-1.5b-instruct-q4_k_m"}))
l = wait_install(1800); say("installed", [m["id"] for m in (l or {}).get("models", []) if m.get("installed")])
say("select", api("POST", "/llm/select", {"model": "qwen2.5-1.5b-instruct-q4_k_m"})[0])

# 1. Context size.
_, l0 = api("GET", "/llm")
result["context_api_default"] = l0.get("context_tokens") == 4096
result["context_memory"] = l0.get("context_memory")
open_models()
x = seek_id("context_menu"); shot("v041_01_context_size_default")
result["context_field"] = {"value": "4,096 tokens" in x, "help": "How much the model can read at once" in x,
                           "sub": re.findall(r"Default · [\d.]+ (?:GB|MB) with this model · [A-Za-z ]+", x)}
tap(x, "context_menu"); time.sleep(1.2); x = ui(); shot("v041_02_context_size_list")
result["context_list"] = all(f'resource-id="context_item_{n}"' in x for n in (4096, 8192, 16384, 24576, 32768, "own"))
tap(x, "context_item_8192"); time.sleep(1.5); x = seek_id("context_menu"); shot("v041_03_context_size_8192")
result["context_picked"] = api("GET", "/llm")[1].get("context_tokens") == 8192 and "8,192 tokens" in x
filler = " ".join(f"Line {i}: the greenhouse log notes the temperature and the humidity for this hour." for i in range(1, 300))
t = time.time(); st, r = api("POST", "/chat", {"message": filler + " In one word, what does this log keep track of?", "new": True, "max_tokens": 40}, timeout=2400)
r = r if isinstance(r, dict) else {"error": r}
result["long_message"] = {"status": st, "seconds": round(time.time() - t), "prompt_tokens": r.get("prompt_tokens"), "reply": (r.get("reply") or "")[:100], "note": r.get("note"),
                          "loaded_ctx": (api("GET", "/llm")[1].get("loaded") or {}).get("context_tokens")}
result["long_message_read"] = st == 200 and int(r.get("prompt_tokens") or 0) > 4096 and len((r.get("reply") or "").strip()) > 0
say("long message", result["long_message"])
x = seek_id("context_menu"); tap(x, "context_menu"); time.sleep(1.2); tap(ui(), "context_item_own"); time.sleep(1.2)
type_into("context_own_field", "12000"); shot("v041_04_context_size_own")
tap(ui(), "context_own_save"); time.sleep(1.5)
result["context_own"] = api("GET", "/llm")[1].get("context_tokens") == 12000
api("POST", "/llm/settings", {"test_free_bytes": 1_000_000_000})
x = seek_id("context_menu"); tap(x, "context_menu"); time.sleep(1.2); tap(ui(), "context_item_32768"); time.sleep(1.5)
x = ui(); shot("v041_05_context_size_wont_fit")
result["wont_fit"] = {"title": "32,768 tokens won't fit now" in x, "text": text_of(x, "context_too_large_text")}
tap(x, "context_too_large_ok"); time.sleep(1)
result["context_stayed"] = api("GET", "/llm")[1].get("context_tokens") == 12000
api("POST", "/llm/settings", {"test_free_bytes": 0}); api("POST", "/llm/settings", {"context_tokens": 4096})

# 2. Longest answer, with a stand-in server.
srv = http.server.ThreadingHTTPServer(("127.0.0.1", PORT), Mock)
threading.Thread(target=srv.serve_forever, daemon=True).start()
adb("reverse", f"tcp:{PORT}", f"tcp:{PORT}")
say("test address", api("POST", "/cloud/test-address", {"provider": "openrouter", "base": f"http://127.0.0.1:{PORT}/v1"}))
say("provider", api("POST", "/cloud/settings", {"provider": "openrouter"})[0])
x = ui()
for _ in range(4):
    if 'resource-id="models_page_home"' in x: break
    back(); x = ui()
tap(x, "models_more"); time.sleep(1); tap(ui(), "menu_cloud"); time.sleep(1.5)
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
say("model", api("POST", "/cloud/settings", {"provider": "openrouter", "model": "mock/model:free"})[0])
say("enabled", api("POST", "/cloud/settings", {"enabled": True})[0])
# The page reads the chosen model when it opens: open it again.
back(); time.sleep(1); x = ui(); tap(x, "models_more"); time.sleep(1); tap(ui(), "menu_cloud"); time.sleep(1.5)
x = seek_id("answer_length_help"); shot("v041_06_longest_answer_default")
result["answer_default"] = text_of(x, "answer_length_chosen") == "4,096 tokens" and "About 3,000 words · Default" in x and api("GET", "/cloud")[1].get("answer_tokens") == 4096
tap(x, "answer_length_menu"); time.sleep(1.2); x = seek_id("answer_item_own", 4); shot("v041_07_longest_answer_list")
result["answer_list"] = all(f'resource-id="answer_item_{n}"' in x for n in (2048, 4096, 8192, 16384, "own"))
tap(x, "answer_item_8192"); time.sleep(1.2)
result["answer_picked"] = api("GET", "/cloud")[1].get("answer_tokens") == 8192
st, r = api("POST", "/chat", {"message": "What is two plus two?", "new": True}, timeout=300)
result["answer_sent"] = {"status": st, "cloud": (r or {}).get("cloud") if isinstance(r, dict) else None, "max_tokens": seen[-1] if seen else None}
result["answer_sent_ok"] = st == 200 and bool(seen) and seen[-1] == 8192
x = seek_id("answer_length_menu"); tap(x, "answer_length_menu"); time.sleep(1.2); tap(seek_id("answer_item_own", 4), "answer_item_own"); time.sleep(1.2)
type_into("answer_own_field", "6000"); shot("v041_08_longest_answer_own")
tap(ui(), "answer_own_save"); time.sleep(1.2)
x = seek_id("answer_length_help"); shot("v041_09_longest_answer_6000")
result["answer_own"] = api("GET", "/cloud")[1].get("answer_tokens") == 6000 and text_of(x, "answer_length_chosen") == "6,000 tokens"
api("POST", "/cloud/settings", {"answer_tokens": 4096})
srv.shutdown()
api("POST", "/cloud/test-address", {"provider": "openrouter", "base": None}); api("POST", "/cloud/settings", {"enabled": False})
result["key_not_logged"] = KEY not in adb("logcat", "-d")
keys = ["context_api_default", "context_list", "context_picked", "long_message_read", "context_own", "context_stayed", "answer_default", "answer_list", "answer_picked", "answer_sent_ok", "answer_own", "key_not_logged"]
result["wont_fit_ok"] = result["wont_fit"]["title"] and "free right now" in str(result["wont_fit"]["text"])
keys.append("wont_fit_ok")
result["all_pass"] = all(result.get(k) for k in keys)
say("result", {k: result.get(k) for k in keys})
json.dump(result, open(os.path.join(out, "v041_result.json"), "w"), indent=1)
open(os.path.join(out, "log.txt"), "w").write("\n".join(log))
print("done")
