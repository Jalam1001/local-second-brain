"""Runs WeMM's native runner (wemm-native-embed) on each clip: time, peak memory, tokens, and whether the right
clip comes first for a spoken or written question. One process per clip, with a short text case first, so the
clip's own time is the gap between the two cases (model loading is left out) and the peak memory is the clip's."""
import json, math, os, re, subprocess, sys, time, shutil
runner, mdir, media, out, label = sys.argv[1:6]
os.makedirs(out, exist_ok=True)
clips = json.load(open(f"{media}/clips.json"))
log = open(f"{out}/measure-{label}.log", "w")
cfg = {}
def walk(o):
    if isinstance(o, dict):
        for k, v in o.items():
            if k.endswith("_token_id") and isinstance(v, int): cfg.setdefault(k, v)
            walk(v)
for f in ("config.json", "preprocessor_config.json", "tokenizer_config.json"):
    if os.path.exists(f"{mdir}/{f}"):
        try: walk(json.load(open(f"{mdir}/{f}")))
        except Exception as e: log.write(f"{f}: {e}\n")
cfg.setdefault("audio_token_id", 248076); cfg.setdefault("video_token_id", 248057); cfg.setdefault("embedding_token_id", 248077)
log.write(f"token ids {cfg}\n")
LIMIT = int(os.environ.get("CASE_LIMIT", "1500"))
TEXT = os.environ.get("TEXT_WRAP", "<|im_start|>user\n{}<|im_end|><embedding>")
def case(name, kind, path=None, text=None, sound=True):
    if kind == "text": return {"name": name, "prompt": TEXT.format(text)}
    if kind == "audio": return {"name": name, "prompt": "<|im_start|>user<__audio__><|im_end|><embedding>", "audio": path}
    return {"name": name, "prompt": "<|im_start|>user<|vision_start|><__media__><|vision_end|><|im_end|><embedding>", "video": path, "use_audio_in_video": sound}
def run(cases, tag):
    d = f"/tmp/av_{tag}_{time.time_ns()}"; os.makedirs(d)
    req = dict(cfg); req.update({"threads": 4, "context": 8192, "batch": 512, "mrl_dimensions": [1024], "cases": cases})
    json.dump(req, open(f"{d}/req.json", "w"))
    cmd = ["/usr/bin/time", "-v", runner, "--model", f"{mdir}/language-Q4_K_M.gguf", "--mmproj", f"{mdir}/mmproj.gguf",
           "--input", f"{d}/req.json", "--output", f"{d}/out.json", "--audio-gguf", f"{mdir}/audio.gguf"]
    t0 = time.time(); stamps = {}
    # stderr goes to a file: the runner writes a lot there, and a full pipe nobody reads stops it for good
    errf = open(f"{d}/err.txt", "w")
    p = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=errf, text=True)
    import threading
    killer = threading.Timer(LIMIT, p.kill); killer.start()
    for line in p.stdout:
        m = re.match(r"NATIVE_CASE (\S+) (\d+)", line)
        if m:
            stamps[m.group(1)] = (time.time() - t0, int(m.group(2)))
            print(f"  {tag}: {m.group(1)} at {stamps[m.group(1)][0]:.1f}s, {m.group(2)} tokens", flush=True)
    p.wait(); killer.cancel(); wall = time.time() - t0; errf.close()
    err = open(f"{d}/err.txt", errors="replace").read()
    if wall >= LIMIT - 1: err += f"\nSTOPPED after {LIMIT}s\n"
    rss = re.search(r"Maximum resident set size \(kbytes\): (\d+)", err)
    log.write(f"=== {tag} rc={p.returncode} wall={wall:.1f}s stamps={stamps}\n{err[-3000:]}\n"); log.flush()
    vecs = {}
    if os.path.exists(f"{d}/out.json"):
        o = json.load(open(f"{d}/out.json"))
        for k, v in o.items(): vecs[k] = v["vectors"].get("1024") or v["vectors"].get("full")
    shutil.rmtree(d, ignore_errors=True)
    return p.returncode, wall, (int(rss.group(1)) // 1024 if rss else None), stamps, vecs
res = {"token_ids": cfg, "text_wrap": TEXT, "timing": {}, "check": {}}
vecs = {}
order = ["speech_weather", "speech_cake", "speech_football", "speech_doctor", "tones", "video_redball", "video_birthday",
         "speech_10s", "speech_30s", "speech_60s", "speech_120s", "speech_300s", "video_10s", "video_30s", "video_60s", "video_120s", "video_300s"]
# Silent videos and picture-only runs: the clip's frames without its sound
SILENT = {"video_redball", "video_birthday"}
for s_ in (10, 30, 60, 120, 300): clips[f"frames_{s_}s"] = clips[f"video_{s_}s"]
order += [f"frames_{s_}s" for s_ in (10, 30, 60, 120, 300)]
ONLY = [x for x in os.environ.get("ONLY", "").split(",") if x]
if ONLY: order = [n for n in order if n in ONLY]
for name in order:
    kind = "audio" if name.startswith(("speech", "tones")) else "video"
    sound = not (name in SILENT or name.startswith("frames"))
    rc, wall, peak, st, v = run([case("warm", "text", text="hello"), case(name, kind, clips[name], sound=sound)], name)
    r = {"rc": rc, "process_seconds": round(wall, 1), "peak_mb": peak, "stopped": wall >= LIMIT - 1}
    if "warm" in st and name in st:
        r["clip_seconds"] = round(st[name][0] - st["warm"][0], 1); r["tokens"] = st[name][1]; r["load_seconds"] = round(st["warm"][0], 1)
    res["timing"][name] = r; print(name, r, flush=True)
    if v.get(name): vecs[name] = v[name]
    json.dump(res, open(f"{out}/av-{label}.json", "w"), indent=1)
queries = {"weather forecast with rain and storms": "speech_weather", "how to bake a chocolate cake": "speech_cake",
           "a football match and a goal": "speech_football", "a dentist appointment on Monday": "speech_doctor",
           "musical tones, beeps": "tones", "a red ball moving on green grass": "video_redball", "happy birthday": "video_birthday"}
def cos(a, b):
    na = math.sqrt(sum(x*x for x in a)); nb = math.sqrt(sum(x*x for x in b))
    return sum(x*y for x, y in zip(a, b)) / (na * nb) if na and nb else 0
rc, wall, peak, st, qv = run([case(f"q{i}", "text", text=q) for i, q in enumerate(queries)], "queries")
pool = [k for k in vecs]
for i, (q, want) in enumerate(queries.items()):
    v = qv.get(f"q{i}")
    if not v or want not in vecs: res["check"][q] = {"error": "no vector"}; continue
    ranked = sorted(pool, key=lambda k: -cos(v, vecs[k]))
    res["check"][q] = {"want": want, "rank": ranked.index(want) + 1, "top": ranked[0], "scores": {k: round(cos(v, vecs[k]), 3) for k in ranked}}
    print(q, res["check"][q], flush=True)
res["query_process_seconds"] = round(wall, 1)
json.dump(res, open(f"{out}/av-{label}.json", "w"), indent=1)
