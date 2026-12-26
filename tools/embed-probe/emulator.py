"""v0.4.0 step 2 on the emulator. WeMM picture search speed and memory (llama-server built for
Android), today's app indexing pictures with CLIP for reference, and vector search at large counts:
today's search (Bench on ART) against sqlite-vector.  emulator.py WORKDIR OUT_JSON
WORKDIR has: llama-server, wemm/{language-Q4_K_M.gguf,mmproj.gguf}, app.apk, pics/, vec/, sqlite3, vector.so, bench.dex"""
import base64, io, json, os, re, statistics, subprocess, sys, time, urllib.request
W, OUT = sys.argv[1:3]
T = "/data/local/tmp/lsb"; PKG = "io.github.jalam1001.localsecondbrain"; res = {"errors": []}

def adb(*a, timeout=1800, check=True):
    r = subprocess.run(["adb", *a], capture_output=True, text=True, timeout=timeout)
    if check and r.returncode: raise RuntimeError(f"adb {a[:3]}: {r.stderr[:300]}")
    return r.stdout
def sh(c, timeout=1800, check=False): return adb("shell", c, timeout=timeout, check=check)
def save(): json.dump(res, open(OUT, "w"), indent=1)
def http(url, body=None, timeout=1800):
    req = urllib.request.Request(url, json.dumps(body).encode() if body is not None else None, {"Content-Type": "application/json"}, method="POST" if body is not None else "GET")
    with urllib.request.urlopen(req, timeout=timeout) as r: return json.load(r)

res["device"] = {k: sh(f"getprop {k}").strip() for k in ("ro.product.model", "ro.build.version.release", "ro.product.cpu.abi", "dalvik.vm.heapsize", "dalvik.vm.heapgrowthlimit")}
res["device"]["memory"] = sh("head -1 /proc/meminfo").strip(); res["device"]["cpus"] = sh("nproc").strip()
sh(f"rm -rf {T}; mkdir -p {T}")

# ---------------------------------------------------------------- 1. WeMM in llama-server on the emulator
def wemm(budget, n_pics):
    sh("pkill -f llama-server")
    cmd = (f"cd {T} && ./llama-server -m wemm/language-Q4_K_M.gguf --mmproj wemm/mmproj.gguf --embedding --pooling last --embd-normalize -1 "
           f"--image-min-tokens 64 --image-max-tokens {budget} -t 4 -c 4096 -ub 2048 -b 2048 --host 127.0.0.1 --port 8090 > {T}/server_{budget}.log 2>&1 &")
    t0 = time.time(); subprocess.Popen(["adb", "shell", cmd]); adb("forward", "tcp:8091", "tcp:8090")
    up = False
    while time.time() - t0 < 900:
        try:
            if http("http://127.0.0.1:8091/health").get("status") == "ok": up = True; break
        except Exception: pass
        time.sleep(2)
    load = round(time.time() - t0, 1)
    if not up:
        res["errors"].append(f"llama-server did not start (budget {budget}): " + sh(f"tail -20 {T}/server_{budget}.log")); return None
    marker = http("http://127.0.0.1:8091/props").get("media_marker") or "<__media__>"
    pid = sh("pidof llama-server").strip().split()[0]
    q = []
    for t in ["photo of a red rose", "Show me all photographs of electronic equipment", "Show me photos of my cat", "Find pictures of food", "Show me photos of mountains"]:
        t1 = time.time(); http("http://127.0.0.1:8091/v1/embeddings", {"input": f"<|im_start|>user\n{t}<|im_end|>", "embd_normalize": -1}); q.append((time.time() - t1) * 1000)
    p = []
    for f in sorted(os.listdir(os.path.join(W, "pics_png")))[:n_pics]:
        b64 = base64.b64encode(open(os.path.join(W, "pics_png", f), "rb").read()).decode()
        t1 = time.time()
        http("http://127.0.0.1:8091/v1/embeddings", {"input": {"prompt_string": f"<|im_start|>user\n{marker}<|im_end|>", "multimodal_data": [b64]}, "embd_normalize": -1}, timeout=3600)
        p.append(round(time.time() - t1, 1)); print("wemm picture", budget, f, p[-1], flush=True)
    status = sh(f"cat /proc/{pid}/status")
    hwm = re.search(r"VmHWM:\s+(\d+)", status); rss = re.search(r"VmRSS:\s+(\d+)", status)
    sh("pkill -f llama-server")
    return {"max_image_tokens": budget, "load_seconds": load, "question_ms": [round(x) for x in q], "question_ms_median": round(statistics.median(q)),
            "picture_seconds": p, "picture_seconds_median": statistics.median(p) if p else None,
            "peak_memory_mb": round(int(hwm.group(1)) / 1024) if hwm else None, "memory_after_mb": round(int(rss.group(1)) / 1024) if rss else None}
try:
    adb("push", os.path.join(W, "llama-server"), f"{T}/llama-server"); sh(f"chmod 755 {T}/llama-server")
    sh(f"mkdir -p {T}/wemm"); adb("push", os.path.join(W, "wemm") + "/.", f"{T}/wemm/")
    res["wemm"] = [wemm(256, 6), wemm(1024, 3)]
except Exception as e:
    res["errors"].append(f"wemm: {e}")
save()

# ---------------------------------------------------------------- 2. today's app: CLIP on the same pictures
try:
    adb("install", "-r", "-g", os.path.join(W, "app.apk"), timeout=600)
    sh(f"appops set {PKG} MANAGE_EXTERNAL_STORAGE allow")
    sh("input keyevent 224"); sh(f"am start -W -n {PKG}/io.github.jalam1001.lsb.app.MainActivity"); adb("forward", "tcp:8080", "tcp:8080")
    A = "http://127.0.0.1:8080"
    for _ in range(60):
        try: http(A + "/status"); break
        except Exception: time.sleep(2)
    http(A + "/models/download", {})
    t0 = time.time()
    while time.time() - t0 < 1800:
        if not http(A + "/models")["install"].get("running"): break
        time.sleep(3)
    sh("rm -rf /sdcard/LSBPics; mkdir -p /sdcard/LSBPics"); adb("push", os.path.join(W, "pics") + "/.", "/sdcard/LSBPics/")
    http(A + "/roots", {"path": "/storage/emulated/0/LSBPics", "label": "Pictures only"})
    t0 = time.time(); http(A + "/index", {}); peak = 0
    while True:
        p = http(A + "/index/progress")
        m = re.search(r"TOTAL PSS:\s+(\d+)", sh(f"dumpsys meminfo {PKG}")); peak = max(peak, int(m.group(1)) // 1024 if m else 0)
        if not p.get("running") and p.get("finished_at"): break
        if time.time() - t0 > 3600: raise RuntimeError("indexing timed out")
        time.sleep(2)
    secs = time.time() - t0
    took = []
    for t in ["photo of a red rose", "Show me all photographs of electronic equipment", "Show me photos of my cat", "Find pictures of food", "Show me photos of mountains"]:
        r = http(A + "/search", {"query": t, "categories": ["image"]}); took.append(r.get("took_ms", 0))
    res["clip_app"] = {"pictures": p.get("processed") or p.get("scanned"), "index_seconds": round(secs, 1), "seconds_per_picture": round(secs / max(1, p.get("processed") or 1), 2),
                       "note": "indexing includes reading text in each picture (OCR) as well as CLIP", "search_ms": took, "search_ms_median": statistics.median(took), "peak_pss_mb": peak}
    sh(f"am force-stop {PKG}")
except Exception as e:
    res["errors"].append(f"app: {e}")
save()

# ---------------------------------------------------------------- 3. vector search at large counts
try:
    import numpy as np
    for f in ("sqlite3", "vector.so", "bench.dex"): adb("push", os.path.join(W, f), f"{T}/{f}")
    sh(f"chmod 755 {T}/sqlite3")
    V = os.path.join(W, "vec"); adb("push", os.path.join(V, "vectors.db"), f"{T}/vectors.db", timeout=3600)
    vm = "dalvikvm64" if sh("which dalvikvm64").strip() else "dalvikvm"
    res["vector_search"] = []
    for name in ["v512_10000", "v512_100000", "v512_1000000", "v1024_10000", "v1024_100000"]:
        d, n = map(int, name[1:].split("_")); row = {"vectors": n, "dimensions": d}
        adb("push", os.path.join(V, name + ".f32"), f"{T}/{name}.f32", timeout=3600)
        for heap in ("512m", "4g"):
            out = sh(f"cd {T} && {vm} -Xmx{heap} -cp bench.dex Bench {name}.f32 {n} {d}", timeout=3600)
            try: row[f"today_heap_{heap}"] = json.loads(out.strip().splitlines()[-1])
            except Exception: row[f"today_heap_{heap}"] = out[-300:]
        sh(f"rm {T}/{name}.f32")
        qv = np.load(os.path.join(V, name + "_q.npy")); qj = "[" + ",".join(f"{x:.6f}" for x in qv) + "]"
        script = [".timer on", f".load {T}/vector", f"SELECT vector_init('{name}', 'v', 'type=FLOAT32,dimension={d},distance=DOT,normalized=1');",
                  f"SELECT sum(length(v)) FROM {name};"]
        script += [f"SELECT rowid FROM vector_full_scan('{name}', 'v', vector_as_f32('{qj}'), 20) LIMIT 1;"] * 5
        script += [f"SELECT vector_quantize('{name}', 'v');", f"SELECT vector_quantize_preload('{name}', 'v');"]
        script += [f"SELECT rowid FROM vector_quantize_scan('{name}', 'v', vector_as_f32('{qj}'), 20) LIMIT 1;"] * 5
        open("/tmp/q.sql", "w").write("\n".join(script) + "\n"); adb("push", "/tmp/q.sql", f"{T}/q.sql")
        out = sh(f"cd {T} && ./sqlite3 vectors.db < q.sql 2>&1", timeout=3600)
        times = [float(x) for x in re.findall(r"Run Time: real ([\d.]+)", out)]
        lines = [l for l in out.splitlines() if not l.startswith("Run Time")]
        row["sqlite_raw"] = out[-1500:]
        if len(times) >= 14:
            row["sqlite_vector"] = {"read_all_blobs_ms": round(times[1] * 1000), "full_scan_ms_median": round(statistics.median(times[2:7]) * 1000),
                                    "quantize_once_ms": round(times[7] * 1000), "preload_ms": round(times[8] * 1000),
                                    "int8_scan_ms_median": round(statistics.median(times[9:14]) * 1000), "top_result_rowids": lines[-5:]}
        res["vector_search"].append(row); print(json.dumps(row)[:400], flush=True); save()
    sh(f"du -sh {T}/vectors.db"); res["vector_db"] = sh(f"ls -l {T}/vectors.db").strip()
except Exception as e:
    res["errors"].append(f"vectors: {e}")
save(); print(json.dumps(res, indent=1)[:4000])
