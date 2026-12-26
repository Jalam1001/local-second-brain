"""v0.4.0 build check of the app's own sound and video code (lsb_av.cpp, through embed-probe) against Tencent's own
runner (wemm-native-embed at WeMM's pinned llama.cpp, with the tester's 16-frame cap), on the same clips: how close the
vectors are, whether the right clip comes first for a written question on each side, and the time and tokens.
usage: av_check.py probe runner model_dir clips.json out.json"""
import json, math, os, subprocess, sys, time
probe, runner, mdir, clips_json, out = sys.argv[1:6]
clips = json.load(open(clips_json))
QUERIES = {"weather forecast with rain and storms": "speech_weather", "how to bake a chocolate cake": "speech_cake",
           "a football match and a goal": "speech_football", "a dentist appointment on Monday": "speech_doctor",
           "musical tones, beeps": "tones", "a red ball moving on green grass": "video_redball", "happy birthday": "video_birthday"}
AUDIO = ["speech_weather", "speech_cake", "speech_football", "speech_doctor", "tones", "speech_10s", "speech_30s", "speech_60s", "speech_300s"]
VIDEO = ["video_redball", "video_birthday", "video_10s", "video_60s", "video_300s"]
POOL = ["speech_weather", "speech_cake", "speech_football", "speech_doctor", "tones", "video_redball", "video_birthday"]
M, P, A = f"{mdir}/language-Q4_K_M.gguf", f"{mdir}/mmproj.gguf", f"{mdir}/audio.gguf"

def unit(v):
    n = math.sqrt(sum(x * x for x in v)); return [x / n for x in v]
def cos(a, b): return sum(x * y for x, y in zip(a, b))

# The app's code
args = [probe, M, P, "256", f"audio-gguf={A}"] + [f"text:{q}" for q in QUERIES] + [f"audio:{clips[k]}" for k in AUDIO] + [f"video:{clips[k]}" for k in VIDEO]
t0 = time.time()
r = subprocess.run(args, capture_output=True, text=True)
app = {}
for line in r.stdout.splitlines():
    try: d = json.loads(line)
    except Exception: continue
    app[d["input"]] = d
app_info = {"rc": r.returncode, "seconds": round(time.time() - t0, 1), "stderr_tail": r.stderr[-1500:]}

# Tencent's runner
cfg = {"image_token_id": 248056, "embedding_token_id": 248077, "video_token_id": 248057, "audio_token_id": 248076,
       "vision_end_token_id": 248054, "threads": 4, "context": 8192, "batch": 512, "mrl_dimensions": [1024]}
cases = [{"name": f"q{i}", "prompt": f"<|im_start|>user\n{q}<|im_end|><embedding>"} for i, q in enumerate(QUERIES)]
cases += [{"name": k, "prompt": "<|im_start|>user<__audio__><|im_end|><embedding>", "audio": clips[k]} for k in AUDIO if k != "speech_300s"]
cases += [{"name": k, "prompt": "<|im_start|>user<|vision_start|><__media__><|vision_end|><|im_end|><embedding>", "video": clips[k], "use_audio_in_video": False} for k in VIDEO]
cfg["cases"] = cases
os.makedirs("/tmp/avc", exist_ok=True); json.dump(cfg, open("/tmp/avc/req.json", "w"))
t0 = time.time()
r2 = subprocess.run([runner, "--model", M, "--mmproj", P, "--input", "/tmp/avc/req.json", "--output", "/tmp/avc/out.json", "--audio-gguf", A],
                    capture_output=True, text=True)
ten = {}
if os.path.exists("/tmp/avc/out.json"):
    for k, v in json.load(open("/tmp/avc/out.json")).items(): ten[k] = {"vec": v["vectors"].get("1024") or v["vectors"]["full"], "tokens": len(v["token_ids"])}
ten_info = {"rc": r2.returncode, "seconds": round(time.time() - t0, 1), "stderr_tail": r2.stderr[-1500:]}

res = {"app": app_info, "tencent": ten_info, "items": {}, "queries": {}, "check": {}}
def appvec(key):
    d = app.get(key); return unit(d["vec"]) if d and "vec" in d else None
for k in AUDIO + VIDEO:
    key = ("audio:" if k in AUDIO else "video:") + clips[k]
    a = appvec(key); t = ten.get(k)
    d = app.get(key, {})
    res["items"][k] = {"app_ms": d.get("ms"), "app_tokens": d.get("tokens"), "app_media_tokens": d.get("image_tokens"), "app_seconds": d.get("seconds"),
                       "app_error": d.get("error"), "tencent_tokens": t and t["tokens"],
                       "cosine": round(cos(a, unit(t["vec"])), 5) if a and t else None}
for i, q in enumerate(QUERIES):
    a = appvec(f"text:{q}"); t = ten.get(f"q{i}")
    res["queries"][q] = {"cosine": round(cos(a, unit(t["vec"])), 5) if a and t else None}
def ranks(qv, iv):
    out = {}
    for q, want in QUERIES.items():
        if not qv.get(q) or not all(iv.get(k) for k in POOL): out[q] = None; continue
        order = sorted(POOL, key=lambda k: -cos(qv[q], iv[k]))
        out[q] = {"want": want, "rank": order.index(want) + 1, "top": order[0]}
    return out
aq = {q: appvec(f"text:{q}") for q in QUERIES}
ai = {k: appvec(("audio:" if k in AUDIO else "video:") + clips[k]) for k in POOL}
tq = {q: ten.get(f"q{i}") and unit(ten[f"q{i}"]["vec"]) for i, q in enumerate(QUERIES)}
ti = {k: ten.get(k) and unit(ten[k]["vec"]) for k in POOL}
res["check"] = {"app": ranks(aq, ai), "tencent": ranks(tq, ti)}
json.dump(res, open(out, "w"), indent=1)
for k, v in res["items"].items(): print(k, v)
for k, v in res["queries"].items(): print(k, v)
for side in ("app", "tencent"):
    print(side, {q: (v and v["rank"]) for q, v in res["check"][side].items()})
print(app_info["rc"], ten_info["rc"])
