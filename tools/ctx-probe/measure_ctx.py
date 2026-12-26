#!/usr/bin/env python3
"""How much memory each suggested phone answer model needs at larger context sizes (the tester's ask, Dec 26: a context size
setting, "if the model is running out of the context, you could bump it up"). Loads each model with the app's own native
code (tools/vlm-probe, lsb_core.cpp at the app's llama.cpp) at each size, and records llama.cpp's own memory lines (model,
KV cache, recurrent state, compute buffers) and the process's peak memory. For LFM3-VL 2B it also fills the context nearly
full once at each size, so the peak memory there is measured with a full cache, not only allocated.
measure_ctx.py PROBE MODELS.json OUT.json"""
import hashlib, json, os, re, subprocess, sys, time, urllib.request

probe, models_file, out_file = sys.argv[1:4]
SIZES = [4096, 8192, 16384, 24576, 32768]
FILL = {"lfm3-vl-2b-q4_k_m"}
WORK = "/tmp/ctxm"; os.makedirs(WORK, exist_ok=True)
res = {"sizes": SIZES, "models": {}}
try: res = json.load(open(out_file))
except Exception: pass


def run(model, ctx, fill):
    d = os.path.join(WORK, "ask"); os.makedirs(d, exist_ok=True)
    for f in os.listdir(d): os.remove(os.path.join(d, f))
    args = [probe, model, "-", "ask", "Say hi in one word."]
    if fill:
        # About 3.6 characters a token in this text; leave room for the template and the reply.
        words = ("The greenhouse heater was repaired on the fourth of March and the invoice was paid in full. " * 2000)
        open(os.path.join(d, "a.txt"), "w").write(words[: int((ctx - 400) * 3.6)])
        args = [probe, model, "-", "askdir", d]
    env = dict(os.environ, CTX=str(ctx), MAX_TOKENS="4", THREADS="4")
    t = time.time()
    p = subprocess.run(["/usr/bin/time", "-v", *args], capture_output=True, text=True, env=env, timeout=3600)
    err = p.stderr
    peak = re.search(r"Maximum resident set size \(kbytes\): (\d+)", err)
    lines = [l.strip() for l in err.splitlines() if re.search(r"(KV|kv_cache|memory_recurrent|RS buffer|compute buffer|model buffer|CPU_Mapped|n_ctx_train|n_ctx  |n_ctx_seq|failed|error)", l)]
    mib = lambda pat: sum(float(x) for x in re.findall(pat, err))
    out = {"ok": p.returncode == 0, "seconds": round(time.time() - t, 1), "peak_rss_mb": round(int(peak.group(1)) / 1024) if peak else None,
           "kv_mib": mib(r"llama_kv_cache[^\n]*?size =\s*([\d.]+) MiB"), "recurrent_mib": mib(r"llama_memory_recurrent[^\n]*?size =\s*([\d.]+) MiB"),
           "compute_mib": mib(r"compute buffer size =\s*([\d.]+) MiB"), "model_mib": mib(r"model buffer size =\s*([\d.]+) MiB"),
           "filled": fill, "log": lines[:40], "reply": [l for l in p.stdout.splitlines() if '"mode"' in l][-1:]}
    return out


for m in json.load(open(models_file)):
    if m["id"] in res["models"] and len(res["models"][m["id"]].get("runs", {})) == len(SIZES): continue
    path = os.path.join(WORK, m["file"])
    for i in range(4):
        try:
            subprocess.run(["curl", "-sSfL", "--retry", "4", "-o", path, m["url"]], check=True, timeout=1800); break
        except Exception as e: print("download", m["id"], e, flush=True); time.sleep(10)
    h = hashlib.sha256(open(path, "rb").read()).hexdigest() if os.path.exists(path) else None
    r = {"file_bytes": os.path.getsize(path) if os.path.exists(path) else 0, "sha_ok": h == m["sha256"], "mmproj_bytes": m["mmproj_bytes"], "runs": {}}
    if r["sha_ok"]:
        for ctx in SIZES:
            r["runs"][str(ctx)] = run(path, ctx, False)
            if m["id"] in FILL: r["runs"][str(ctx) + "_full"] = run(path, ctx, True)
            x = r["runs"][str(ctx)]
            print(m["id"], ctx, x["ok"], x["peak_rss_mb"], "MB peak; KV", x["kv_mib"], "recurrent", x["recurrent_mib"], "compute", x["compute_mib"], flush=True)
    res["models"][m["id"]] = r
    json.dump(res, open(out_file, "w"), indent=1)
    if os.path.exists(path): os.remove(path)
print("done")
