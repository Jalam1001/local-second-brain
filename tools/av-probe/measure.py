"""Runs WeMM's native runner on each clip: time, peak memory, and whether the right clip comes first for a question."""
import json, os, re, subprocess, sys, time
runner, mdir, media, out, label = sys.argv[1:6]
os.makedirs(out, exist_ok=True)
clips = json.load(open(f"{media}/clips.json"))
log = open(f"{out}/measure-{label}.log", "w")
def req_for(name, kind, path=None, text=None):
    if kind == "text": return {"name": name, "prompt": f"<|im_start|>user\n{text}<|im_end|><embedding>", "mrl_dimensions": [1024], "contiguous_embeddings": True}
    if kind == "audio": return {"name": name, "prompt": "<|im_start|>user<__audio__><|im_end|><embedding>", "audio": path, "mrl_dimensions": [1024], "contiguous_embeddings": True}
    return {"name": name, "prompt": "<|im_start|>user<|vision_start|><__media__><|vision_end|><|im_end|><embedding>", "video": path,
            "use_audio_in_video": True, "mrl_dimensions": [1024], "contiguous_embeddings": True}
def run(req, tag):
    rp, op = f"/tmp/req_{tag}.json", f"/tmp/out_{tag}.json"
    json.dump(req, open(rp, "w"))
    if os.path.exists(op): os.remove(op)
    cmd = ["/usr/bin/time", "-v", runner, "--model", f"{mdir}/language-Q4_K_M.gguf", "--mmproj", f"{mdir}/mmproj.gguf",
           "--audio-gguf", f"{mdir}/audio.gguf", "--input", rp, "--output", op]
    t0 = time.time(); p = subprocess.run(cmd, capture_output=True, text=True); wall = time.time() - t0
    rss = re.search(r"Maximum resident set size \(kbytes\): (\d+)", p.stderr)
    log.write(f"=== {tag} rc={p.returncode} wall={wall:.1f}s\n{p.stderr[-4000:]}\n{p.stdout[-2000:]}\n"); log.flush()
    vec = None
    if os.path.exists(op):
        try:
            d = json.load(open(op))
            txt = json.dumps(d)
            nums = None
            def find(o):
                if isinstance(o, list) and len(o) >= 64 and all(isinstance(x, (int, float)) for x in o[:64]): return o
                if isinstance(o, dict):
                    for v in o.values():
                        r = find(v)
                        if r: return r
                if isinstance(o, list):
                    for v in o:
                        r = find(v)
                        if r: return r
            nums = find(d)
            if nums: vec = nums[:1024]
            if tag.startswith("first"): open(f"{out}/output-sample-{label}.json", "w").write(txt[:3000])
        except Exception as e: log.write(f"parse error {e}\n")
    return {"rc": p.returncode, "seconds": round(wall, 2), "peak_mb": round(int(rss.group(1)) / 1024) if rss else None, "dims": len(vec) if vec else 0}, vec
res = {"timing": {}, "check": {}}
vecs = {}
order = ["speech_weather", "speech_cake", "speech_football", "speech_doctor", "tones", "video_redball", "video_birthday",
         "speech_10s", "speech_30s", "speech_60s", "speech_120s", "speech_300s", "video_10s", "video_30s", "video_60s", "video_120s", "video_300s"]
first = True
for name in order:
    kind = "video" if name.startswith("video") else "audio"
    r, v = run(req_for(name, kind, clips[name]), ("first_" if first else "") + name); first = False
    res["timing"][name] = r; print(name, r, flush=True)
    if v: vecs[name] = v
    json.dump(res, open(f"{out}/av-{label}.json", "w"), indent=1)
queries = {"weather forecast with rain and storms": "speech_weather", "how to bake a chocolate cake": "speech_cake",
           "a football match and a goal": "speech_football", "a dentist appointment on Monday": "speech_doctor",
           "musical tones, beeps": "tones", "a red ball moving on green grass": "video_redball", "happy birthday": "video_birthday"}
import math
def cos(a, b):
    na = math.sqrt(sum(x*x for x in a)); nb = math.sqrt(sum(x*x for x in b))
    return sum(x*y for x, y in zip(a, b)) / (na * nb) if na and nb else 0
pool = [k for k in queries.values() if k in vecs]
for i, (q, want) in enumerate(queries.items()):
    r, v = run(req_for(f"q{i}", "text", text=q), f"q{i}")
    if not v or want not in vecs: res["check"][q] = {"error": "no vector"}; continue
    ranked = sorted(pool, key=lambda k: -cos(v, vecs[k]))
    res["check"][q] = {"want": want, "rank": ranked.index(want) + 1, "top": ranked[0], "scores": {k: round(cos(v, vecs[k]), 3) for k in ranked}, "query_seconds": r["seconds"]}
    print(q, res["check"][q], flush=True)
json.dump(res, open(f"{out}/av-{label}.json", "w"), indent=1)
