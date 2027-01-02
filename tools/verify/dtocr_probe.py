#!/usr/bin/env python3
"""DT-OCR-1.0 check (Jan 1, 2027, after v0.5.0): a check only, nothing goes into the app.
  1. DT-OCR-1.0 (inclusionAI/DT-OCR-1.0, a Qwen3.5 0.8B fine-tune) is turned into GGUF files with the llama.cpp
     version the app uses (F16, Q8_0 and Q4_K_M, with the picture part in F16), to see whether the app's engine
     can load it at all.
  2. A small test program on the app's own native core (tools/ocr-probe/ocr_probe.cpp) reads each part of five
     test pages (tools/ocr-probe/make_pages.py: plain text, a phone photo of it, two tables, five formulas and a
     mixed page) with DT-OCR's own prompts, first on this machine and then on the emulator (x86_64, 4 cores).
  3. The app's PP-OCRv5 reads the same parts and pages inside the app on the emulator (POST /chat/read).
  4. PP-DocLayoutV4, the layout model DT-OCR needs for whole pages, runs on this machine's processor with PaddleX,
     and is tried as an ONNX file (tools/ocr-probe/layout_run.py).
  Results: OUTDIR/dtocr_results.json and OUTDIR/DTOCR.md.
dtocr_probe.py APK OUTDIR"""
import glob, html.parser, json, os, re, shutil, subprocess, sys, time, urllib.request, urllib.error

apk, out = sys.argv[1:3]
out = os.path.abspath(out); os.makedirs(out, exist_ok=True)
PKG = "io.github.jalam1001.localsecondbrain"
API = "http://127.0.0.1:8080"
W = "/tmp/dt"; os.makedirs(W, exist_ok=True)
REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
HF_REPO = "inclusionAI/DT-OCR-1.0"
DT_SRC = "https://github.com/ant-research/DT-OCR.git"
DT_SHA = "07f2197df55cb0bea549953ce59ea688d00a9973"  # read on Jan 1, 2027
LAYOUT_TAR = "https://paddle-model-ecology.bj.bcebos.com/paddlex/official_inference_model/paddle3.0.0/PP-DocLayoutV4_infer.tar"
WEIGHTS = ["chat_template.jinja", "config.json", "generation_config.json", "model.safetensors", "processor_config.json", "tokenizer.json", "tokenizer_config.json"]
LLAMA = "/tmp/llama.cpp"
# DTOCR_SOURCE=bartowski (tools/verify/dtocr_pin.py, v0.5.1): skip the conversion and check the ready-made GGUF files the
# app downloads, pinned to one commit with their SHA-256, instead of our own conversion.
SOURCE = os.environ.get("DTOCR_SOURCE", "")
PIN_REPO = "bartowski/DT-OCR-1.0-GGUF"
PIN_FILES = {"dtocr-q8_0.gguf": "DT-OCR-1.0-Q8_0.gguf", "mmproj-f16.gguf": "mmproj-DT-OCR-1.0-f16.gguf"}
res = {"hf_repo": HF_REPO, "dtocr_source_commit": DT_SHA, "errors": [], "notes": []}
log = []


def say(*a):
    s = " ".join(str(x) for x in a); print(s, flush=True); log.append(s)


def run(*c, cwd=None, env=None, check=True, timeout=7200):
    say("$", " ".join(str(x) for x in c)[:300])
    r = subprocess.run([str(x) for x in c], cwd=cwd, env=env, capture_output=True, text=True, timeout=timeout)
    if r.returncode != 0:
        say(r.stdout[-2000:], r.stderr[-3000:])
        if check: raise RuntimeError(f"failed: {c[0]} ({r.returncode})")
    return r.stdout


def adb(*a, timeout=7200):
    r = subprocess.run(["adb", *a], capture_output=True, timeout=timeout)
    return r.stdout.decode(errors="replace") + r.stderr.decode(errors="replace")


def sh(c, timeout=7200): return adb("shell", c, timeout=timeout)


def api(method, path, body=None, timeout=600):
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


def getjson(url):
    with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "lsb-check"}), timeout=120) as r: return json.loads(r.read().decode())


def save():
    json.dump(res, open(f"{out}/dtocr_results.json", "w"), indent=1, ensure_ascii=False)
    open(f"{out}/dtocr_log.txt", "w").write("\n".join(log))


def lines_json(text):
    return [json.loads(l) for l in text.splitlines() if l.startswith("{")]


# ---------------------------------------------------------------- 1. model files and GGUF
def prepare():
    py = f"{W}/conv/bin/python"
    run(sys.executable, "-m", "venv", f"{W}/conv")
    if SOURCE != "bartowski":
        run(py, "-m", "pip", "install", "-q", "--index-url", "https://download.pytorch.org/whl/cpu", "torch==2.10.0")
        run(py, "-m", "pip", "install", "-q", "transformers==5.2.0", "safetensors", "sentencepiece", "numpy", "pillow", "matplotlib", "huggingface_hub", "protobuf")
    else:
        run(py, "-m", "pip", "install", "-q", "numpy", "pillow", "matplotlib")
    # DT-OCR's source at a fixed commit: prompts, OTSL table converter, licence files
    src = f"{W}/dtocr-src"
    run("git", "init", "-q", src); run("git", "-C", src, "fetch", "-q", "--depth", "1", DT_SRC, DT_SHA); run("git", "-C", src, "checkout", "-q", "FETCH_HEAD")
    res["dtocr_prompts"] = open(f"{src}/src/dtocr/recognition/prompts.py").read()
    res["dtocr_license_first_line"] = open(f"{src}/LICENSE").read().strip().splitlines()[0]
    if SOURCE == "bartowski": return prepare_pinned(py)
    # The weights at the commit Hugging Face serves today, recorded
    info = getjson(f"https://huggingface.co/api/models/{HF_REPO}?blobs=true")
    sha = info.get("sha"); res["hf_sha"] = sha
    res["hf_card"] = {k: info.get(k) for k in ("license", "pipeline_tag", "library_name", "tags", "lastModified", "downloads")}
    res["hf_card"]["license"] = (info.get("cardData") or {}).get("license")
    res["hf_files"] = {s["rfilename"]: s.get("size") for s in info.get("siblings", [])}
    try:
        found = getjson("https://huggingface.co/api/models?search=DT-OCR&limit=50")
        res["hf_search_dtocr"] = [m["id"] for m in found]
    except Exception as e: res["errors"].append(f"hf search: {e}")
    wd = f"{W}/weights"; os.makedirs(wd, exist_ok=True)
    for f in WEIGHTS:
        run("curl", "-sSfL", "--retry", "3", "-o", f"{wd}/{f}", f"https://huggingface.co/{HF_REPO}/resolve/{sha}/{f}")
    cfg = json.load(open(f"{wd}/config.json"))
    res["config"] = {"architectures": cfg.get("architectures"), "model_type": cfg.get("model_type"), "dtype": cfg.get("torch_dtype") or cfg.get("dtype"),
                     "text": {k: (cfg.get("text_config") or {}).get(k) for k in ("num_hidden_layers", "hidden_size", "vocab_size", "model_type", "layer_types")},
                     "vision": {k: (cfg.get("vision_config") or {}).get(k) for k in ("depth", "hidden_size", "patch_size", "spatial_merge_size", "model_type")}}
    res["processor_config"] = json.load(open(f"{wd}/processor_config.json"))
    res["safetensors_bytes"] = os.path.getsize(f"{wd}/model.safetensors")
    save()
    llama_checkout()
    convert_and_quantize(py, wd)
    build_and_pages(py)


def prepare_pinned(py):
    """The files the app will download: the repository's current commit, each file's size and SHA-256 (from Hugging
    Face's own LFS record), downloaded and checked."""
    info = getjson(f"https://huggingface.co/api/models/{PIN_REPO}?blobs=true")
    sha = info["sha"]
    sib = {x["rfilename"]: x for x in info.get("siblings", [])}
    res["pin"] = {"repo": PIN_REPO, "commit": sha, "license": (info.get("cardData") or {}).get("license"),
                  "base_model": (info.get("cardData") or {}).get("base_model"), "files": {}}
    g = f"{W}/gguf"; os.makedirs(g, exist_ok=True)
    import hashlib
    for local, name in PIN_FILES.items():
        x = sib[name]; size = (x.get("lfs") or {}).get("size") or x.get("size"); want = (x.get("lfs") or {}).get("sha256")
        url = f"https://huggingface.co/{PIN_REPO}/resolve/{sha}/{name}"
        run("curl", "-sSfL", "--retry", "3", "-o", f"{g}/{local}", url)
        h = hashlib.sha256()
        with open(f"{g}/{local}", "rb") as f:
            for b in iter(lambda: f.read(1 << 20), b""): h.update(b)
        got = h.hexdigest(); n = os.path.getsize(f"{g}/{local}")
        res["pin"]["files"][name] = {"url": url, "bytes": n, "sha256": got, "hf_sha256": want, "hf_bytes": size, "match": got == want and n == size}
        if got != want or n != size: raise RuntimeError(f"{name}: size or SHA-256 differs from Hugging Face's record")
    res["gguf_bytes"] = {os.path.basename(f): os.path.getsize(f) for f in glob.glob(f"{g}/*.gguf")}
    save()
    llama_checkout()
    build_and_pages(py)


def llama_checkout():
    # llama.cpp at the app's pinned commit
    cm = open(f"{REPO}/app/android/src/main/cpp/CMakeLists.txt").read()
    tag = re.search(r'set\(LLAMA_CPP_TAG "(.*)"\)', cm).group(1); commit = re.search(r'set\(LLAMA_CPP_COMMIT "(.*)"\)', cm).group(1)
    if not os.path.exists(f"{LLAMA}/.git"): run("git", "clone", "-q", "--depth", "1", "--branch", tag, "https://github.com/ggml-org/llama.cpp.git", LLAMA)
    head = run("git", "-C", LLAMA, "rev-parse", "HEAD").strip()
    if head != commit: raise RuntimeError(f"llama.cpp {head} is not the app's {commit}")
    res["llama_cpp"] = {"tag": tag, "commit": commit}


def convert_and_quantize(py, wd):
    run(py, "-m", "pip", "install", "-q", f"{LLAMA}/gguf-py")
    g = f"{W}/gguf"; os.makedirs(g, exist_ok=True)
    conv = {}
    for name, args in [("text_f16", ["--outtype", "f16", "--outfile", f"{g}/dtocr-f16.gguf"]),
                       ("vision_f16", ["--mmproj", "--outtype", "f16", "--outfile", f"{g}/mmproj-dtocr-f16.gguf"])]:
        t0 = time.time()
        r = subprocess.run([py, f"{LLAMA}/convert_hf_to_gguf.py", wd, *args], capture_output=True, text=True, timeout=3600)
        conv[name] = {"code": r.returncode, "seconds": round(time.time() - t0), "tail": (r.stdout + r.stderr)[-1200:]}
        say(name, r.returncode, (r.stdout + r.stderr)[-600:])
    res["convert"] = conv; save()
    mm = sorted(glob.glob(f"{g}/*mmproj*.gguf"))
    if conv["text_f16"]["code"] != 0 or not mm: raise RuntimeError("conversion to GGUF failed")
    os.replace(mm[0], f"{g}/mmproj-f16.gguf")
    # quantize with the same llama.cpp
    run("cmake", "-S", LLAMA, "-B", f"{W}/lq", "-DCMAKE_BUILD_TYPE=Release", "-DLLAMA_BUILD_TESTS=OFF", "-DLLAMA_BUILD_EXAMPLES=OFF", "-DLLAMA_BUILD_SERVER=OFF", "-DLLAMA_OPENSSL=OFF")
    run("cmake", "--build", f"{W}/lq", "-j4", "--target", "llama-quantize")
    qbin = next(p for p in glob.glob(f"{W}/lq/**/llama-quantize", recursive=True) if os.access(p, os.X_OK))
    for q in ("Q8_0", "Q4_K_M"):
        run(qbin, f"{g}/dtocr-f16.gguf", f"{g}/dtocr-{q.lower()}.gguf", q)
    res["gguf_bytes"] = {os.path.basename(f): os.path.getsize(f) for f in glob.glob(f"{g}/*.gguf")}


def build_and_pages(py):
    # the test program, for this machine and for the emulator
    run("cmake", "-S", f"{REPO}/tools/vlm-probe", "-B", f"{W}/hb", f"-DLLAMA_SRC={LLAMA}", "-DCMAKE_BUILD_TYPE=Release", "-DGGML_NATIVE=ON")
    run("cmake", "--build", f"{W}/hb", "-j4", "--target", "ocr-probe")
    ndk = os.environ.get("ANDROID_NDK_LATEST_HOME") or os.environ.get("ANDROID_NDK_HOME") or sorted(glob.glob(os.environ.get("ANDROID_HOME", "/usr/local/lib/android/sdk") + "/ndk/*"))[-1]
    res["ndk"] = os.path.basename(ndk)
    res["android_program_bytes"] = {}
    for abi in ("x86_64", "arm64-v8a"):  # the same ggml settings as the app's CMakeLists.txt
        b = f"{W}/ab-{abi}"
        extra = ["-DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod+fp16"] if abi == "arm64-v8a" else []
        try:
            run("cmake", "-S", f"{REPO}/tools/vlm-probe", "-B", b, f"-DLLAMA_SRC={LLAMA}", "-DCMAKE_BUILD_TYPE=Release", "-DGGML_NATIVE=OFF", *extra,
                f"-DCMAKE_TOOLCHAIN_FILE={ndk}/build/cmake/android.toolchain.cmake", f"-DANDROID_ABI={abi}", "-DANDROID_PLATFORM=android-28")
            run("cmake", "--build", b, "-j4", "--target", "ocr-probe")
            res["android_program_bytes"][abi] = os.path.getsize(f"{b}/ocr-probe")
        except Exception as e:
            if abi == "x86_64": raise
            res["errors"].append(f"arm64 build: {e}")
    # test pages
    run(py, f"{REPO}/tools/ocr-probe/make_pages.py", f"{W}/pages")
    shutil.copytree(f"{W}/pages", f"{out}/pages", dirs_exist_ok=True)
    save()


def probe(binary, model, mmproj, items, env_extra=None, prefix=None, timeout=7200):
    args = [x for t, p in items for x in (t, p)]
    env = {**os.environ, "THREADS": "4", "CTX": "8192", "MAX_TOKENS": "2048", **(env_extra or {})}
    if prefix is None:
        r = subprocess.run([binary, model, mmproj, *args], capture_output=True, text=True, env=env, timeout=timeout)
        if r.returncode != 0: say("probe failed", r.returncode, r.stderr[-2000:])
        return lines_json(r.stdout)
    envs = " ".join(f"{k}={v}" for k, v in {"THREADS": "4", "CTX": "8192", "MAX_TOKENS": "2048", **(env_extra or {})}.items())
    o = sh(f"cd {prefix} && {envs} ./ocr-probe {model} {mmproj} {' '.join(args)} 2>/dev/null", timeout=timeout)
    return lines_json(o)


def host_runs():
    t = json.load(open(f"{W}/pages/truth.json"))
    g = f"{W}/gguf"; b = f"{W}/hb/ocr-probe"
    items = [(r["task"], f"{W}/pages/crops/{r['id']}.ppm") for r in t["regions"]]
    host = {}
    for q in (("q8_0",) if SOURCE == "bartowski" else ("q8_0", "q4_k_m", "f16")):
        t0 = time.time()
        host[q] = probe(b, f"{g}/dtocr-{q}.gguf", f"{g}/mmproj-f16.gguf", items)
        say("host", q, round(time.time() - t0), "s,", sum(1 for x in host[q] if x.get("ok")), "ok")
        res["host"] = host; save()
    pages = [("text", f"{W}/pages/{n}.ppm") for n in ("page_text", "page_mixed")]
    host["whole_pages_q8_0"] = probe(b, f"{g}/dtocr-q8_0.gguf", f"{g}/mmproj-f16.gguf", pages, {"CTX": "16384", "MAX_TOKENS": "3000"})
    res["host"] = host
    res["host_cpu"] = run("sh", "-c", "grep -m1 'model name' /proc/cpuinfo; nproc").strip()
    save()


def layout():
    py = f"{W}/pdx/bin/python"
    # PaddlePaddle 3.3.0 has no wheel for this runner's Python on PyPI: a Python 3.12 environment made with uv,
    # with Paddle's own CPU package index, as DT-OCR's install.sh uses Paddle's index.
    run(f"{W}/conv/bin/python", "-m", "pip", "install", "-q", "uv")
    uv = f"{W}/conv/bin/uv"
    run(uv, "venv", "-q", "--python", "3.12", f"{W}/pdx")
    run(uv, "pip", "install", "-q", "--python", py, "paddlepaddle==3.3.0", "--index-url", "https://www.paddlepaddle.org.cn/packages/stable/cpu/",
        "--extra-index-url", "https://pypi.org/simple", "--index-strategy", "unsafe-best-match")
    run(uv, "pip", "install", "-q", "--python", py, "paddlex[ocr]==3.8.0", "paddle2onnx", "onnxruntime")
    ld = f"{W}/layout"; os.makedirs(ld, exist_ok=True)
    run("curl", "-sSfL", "--retry", "3", "-o", f"{W}/layout.tar", LAYOUT_TAR)
    res["layout_tar_bytes"] = os.path.getsize(f"{W}/layout.tar")
    run("tar", "-xf", f"{W}/layout.tar", "-C", ld)
    md = os.path.dirname(glob.glob(f"{ld}/**/inference.yml", recursive=True)[0])
    env = dict(os.environ, OMP_NUM_THREADS="2", CUDA_VISIBLE_DEVICES="")
    r = subprocess.run([py, f"{REPO}/tools/ocr-probe/layout_run.py", md, f"{W}/pages", f"{W}/layout.json"], capture_output=True, text=True, env=env, timeout=3600)
    say("layout", r.returncode, r.stdout[-3000:], r.stderr[-2000:])
    res["layout"] = json.load(open(f"{W}/layout.json")) if os.path.exists(f"{W}/layout.json") else {"error": r.stderr[-2000:]}
    save()


def pipeline_on_host():
    """Whole pages the way DT-OCR's pipeline reads them: PP-DocLayoutV4's boxes, each part cut out and read by DT-OCR."""
    lay = (res.get("layout") or {}).get("pages") or {}
    if not lay: raise RuntimeError("no layout boxes")
    d = f"{W}/lcrops"; os.makedirs(d, exist_ok=True)
    job = {}
    for n in ("page_mixed", "page_photo", "page_lowres", "page_table", "page_formula"):
        if n not in lay: continue
        for i, b in enumerate(lay[n]["boxes"]):
            lab = b["label"]
            task = "table" if "table" in lab else "formula" if "formula" in lab else None if lab in ("image", "chart", "seal", "header_image", "footer_image") else "text"
            if task: job[f"{n}__{i}"] = {"page": n, "task": task, "box": b["box"], "label": lab}
    json.dump({"pages": {n: (res.get("pages_files") or {}).get(n) for n in lay}, "job": job}, open(f"{d}/job.json", "w"))
    cut = ("import json,sys; from PIL import Image; j=json.load(open(sys.argv[1]+'/job.json'))\n"
           "for k,v in j['job'].items():\n"
           " p=v['page']; im=Image.open(sys.argv[2]+'/'+p+('.jpg' if p in ('page_photo','page_lowres') else '.png')).convert('RGB')\n"
           " im.crop(v['box']).save(sys.argv[1]+'/'+k+'.ppm')\n")
    run(f"{W}/conv/bin/python", "-c", cut, d, f"{W}/pages")
    rows = probe(f"{W}/hb/ocr-probe", f"{W}/gguf/dtocr-q8_0.gguf", f"{W}/gguf/mmproj-f16.gguf", [(v["task"], f"{d}/{k}.ppm") for k, v in job.items()])
    for x in rows:
        if x.get("summary"): continue
        k = os.path.basename(x["image"])[:-4]
        job[k].update(reply=x["reply"], ms=x["total_ms"])
    res["pipeline_host"] = job; save()


# ---------------------------------------------------------------- 2. on the emulator
def start_app():
    sh(f"am force-stop {PKG}"); sh(f"am start -W -n {PKG}/io.github.jalam1001.lsb.app.MainActivity"); time.sleep(6)
    adb("forward", "tcp:8080", "tcp:8080")
    for _ in range(60):
        if api("GET", "/status")[0] == 200: break
        time.sleep(2)


def ppocr_on_emulator():
    say(adb("install", "-r", "-g", apk).strip()[-200:])
    sh(f"appops set {PKG} MANAGE_EXTERNAL_STORAGE allow")
    start_app()
    st = api("GET", "/status")[1]
    res["app_version"] = st.get("version") if isinstance(st, dict) else None
    c, _ = api("POST", "/models/download"); t0 = time.time()
    while time.time() - t0 < 2400:
        _, m = api("GET", "/models")
        if isinstance(m, dict) and not (m.get("install") or {}).get("running"): break
        time.sleep(5)
    res["app_models"] = {"ocr_installed": ((m or {}).get("ocr_model") or {}).get("installed") if isinstance(m, dict) else None, "seconds": round(time.time() - t0)}
    d = "/storage/emulated/0/Download/ocr"
    sh(f"rm -rf {d}; mkdir -p {d}/crops")
    t = json.load(open(f"{W}/pages/truth.json"))
    for r in t["regions"]: adb("push", f"{W}/pages/crops/{r['id']}.png", f"{d}/crops/")
    for n, p in t["pages"].items(): adb("push", f"{W}/pages/{p['file']}", f"{d}/")
    rows = {}
    for r in t["regions"]:
        c, h = api("POST", "/chat/read", {"path": f"{d}/crops/{r['id']}.png", "new": True})
        rows[r["id"]] = {"code": c, "text": h.get("text") if isinstance(h, dict) else str(h), "ms": h.get("ms") if isinstance(h, dict) else None, "by_ocr": h.get("by_ocr") if isinstance(h, dict) else None}
    pages = {}
    for n, p in t["pages"].items():
        c, h = api("POST", "/chat/read", {"path": f"{d}/{p['file']}", "new": True})
        pages[n] = {"code": c, "text": h.get("text") if isinstance(h, dict) else str(h), "ms": h.get("ms") if isinstance(h, dict) else None}
    res["ppocr"] = {"parts": rows, "pages": pages}
    sh(f"am force-stop {PKG}")  # free its memory before DT-OCR runs
    save()


def dtocr_on_emulator():
    dd = "/data/local/tmp/dt"
    sh(f"rm -rf {dd}; mkdir -p {dd}/crops")
    adb("push", f"{W}/ab-x86_64/ocr-probe", f"{dd}/"); sh(f"chmod 755 {dd}/ocr-probe")
    g = f"{W}/gguf"
    for f in ("dtocr-q8_0.gguf", "dtocr-q4_k_m.gguf", "mmproj-f16.gguf"):
        if os.path.exists(f"{g}/{f}"): adb("push", f"{g}/{f}", f"{dd}/")
    t = json.load(open(f"{W}/pages/truth.json"))
    for r in t["regions"]: adb("push", f"{W}/pages/crops/{r['id']}.ppm", f"{dd}/crops/")
    adb("push", f"{W}/pages/page_mixed.ppm", f"{dd}/")
    res["emulator"] = {"abis": sh("getprop ro.product.cpu.abilist").strip(), "cpus": sh("nproc").strip(),
                       "cpu": sh("grep -m1 'model name' /proc/cpuinfo").strip(), "ram": sh("grep MemTotal /proc/meminfo").strip()}
    items = [(r["task"], f"crops/{r['id']}.ppm") for r in t["regions"]]
    emu = {}
    for q in (("q8_0",) if SOURCE == "bartowski" else ("q8_0", "q4_k_m")):
        t0 = time.time()
        emu[q] = probe(None, f"dtocr-{q}.gguf", "mmproj-f16.gguf", items, prefix=dd)
        say("emulator", q, round(time.time() - t0), "s,", sum(1 for x in emu[q] if x.get("ok")), "ok")
        res["emu"] = emu; save()
    emu["whole_page_q8_0"] = probe(None, "dtocr-q8_0.gguf", "mmproj-f16.gguf", [("text", "page_mixed.ppm")], {"CTX": "16384", "MAX_TOKENS": "3000"}, prefix=dd)
    res["emu"] = emu; save()


# ---------------------------------------------------------------- 3. scoring
def lev(a, b):
    if len(a) < len(b): a, b = b, a
    prev = list(range(len(b) + 1))
    for i, ca in enumerate(a, 1):
        cur = [i]
        for j, cb in enumerate(b, 1):
            cur.append(min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (ca != cb)))
        prev = cur
    return prev[-1]


def ntext(s):
    s = (s or "").replace("\u2019", "'").replace("\u2018", "'").replace("\u201c", '"').replace("\u201d", '"').replace("\u2013", "-").replace("\u2014", "-")
    s = re.sub(r"<[^>]+>", " ", s)
    s = re.sub(r"(^|\n)\s*#+\s*", r"\1", s).replace("**", "")
    return re.sub(r"\s+", " ", s).strip()


def cer(pred, truth):
    p, t = ntext(pred), ntext(truth)
    return round(lev(p, t) / max(1, len(t)), 4)


def nlatex(s):
    s = (s or "").strip()
    s = re.sub(r"^\$\$|\$\$$|^\$|\$$|^\\\[|\\\]$|^\\\(|\\\)$", "", s.strip()).strip()
    for a, b in [(r"\rightarrow", r"\to"), (r"\dfrac", r"\frac"), (r"\tfrac", r"\frac"), (r"\displaystyle", ""), (r"\left", ""), (r"\right", ""), (r"\mid", "|"),
                 (r"\,", ""), (r"\;", ""), (r"\!", ""), (r"\quad", ""), ("\\ ", ""), (r"\mathrm{d}", "d"), (r"\operatorname*{lim}", r"\lim")]:
        s = s.replace(a, b)
    s = re.sub(r"[\s{}]", "", s)
    return s.replace(r"\operatorname*lim", r"\lim").replace(r"\operatornamelim", r"\lim").replace(r"^\prime", "'")


class Cells(html.parser.HTMLParser):
    def __init__(self):
        super().__init__(); self.rows, self.cell = [], None
    def handle_starttag(self, tag, a):
        if tag == "tr": self.rows.append([])
        elif tag in ("td", "th"): self.cell = [""]; self.span = int(dict(a).get("colspan") or 1)
    def handle_endtag(self, tag):
        if tag in ("td", "th") and self.cell is not None:
            if not self.rows: self.rows.append([])
            self.rows[-1].append(self.cell[0].strip()); self.rows[-1].extend([""] * (self.span - 1)); self.cell = None
    def handle_data(self, d):
        if self.cell is not None: self.cell[0] += d


def otsl_rows(reply):
    sys.path.insert(0, f"{W}/dtocr-src/src")
    try:
        from dtocr.postprocess.otsl import convert_otsl_to_html
        h = convert_otsl_to_html(reply)
    except Exception as e:
        return None, f"otsl: {e}"
    p = Cells(); p.feed(h)
    return p.rows, h


def cells_found(truth_rows, lines):
    """Share of the table's filled cells read right, row by row: each row of the truth is matched to the line (or grid
    row) that holds its first cell, and a cell counts when it stands there as whole words (letter case ignored)."""
    lines = [ntext(l) for l in lines]
    tot = good = 0
    for row in truth_rows:
        line = next((l for l in lines if re.search(r"(?<!\S)" + re.escape(ntext(row[0])) + r"(?!\S)", l, re.I)), "")
        for c in row:
            if not c: continue
            tot += 1
            if re.search(r"(?<!\S)" + re.escape(ntext(c)) + r"(?!\S)", line, re.I): good += 1
    return round(good / max(1, tot), 3)


def score_one(r, reply, reader):
    if r["task"] == "text":
        return {"cer": cer(reply, r["truth"])}
    if r["task"] == "table":
        s = {"cells_found": cells_found(r["truth"], reply.splitlines())}
        if reader == "dtocr":
            rows, h = otsl_rows(reply)
            if rows is None: s["structure"] = h
            else:
                tot = sum(len(x) for x in r["truth"]); good = 0
                for i, tr in enumerate(r["truth"]):
                    for j, c in enumerate(tr):
                        if i < len(rows) and j < len(rows[i]) and ntext(rows[i][j]) == ntext(c): good += 1
                s["cells_in_place"] = round(good / tot, 3); s["grid"] = [len(rows), max((len(x) for x in rows), default=0)]
                s["truth_grid"] = [len(r["truth"]), len(r["truth"][0])]
                s["cells_found"] = cells_found(r["truth"], [" ".join(x) for x in rows])
        else:
            s["cells_in_place"] = None  # PP-OCRv5 gives lines of text, no table structure
        return s
    if r["task"] == "formula":
        if reader == "dtocr":
            a, b = nlatex(reply), nlatex(r["truth"])
            return {"exact": a == b, "cer": round(lev(a, b) / max(1, len(b)), 4)}
        return {"exact": False, "note": "PP-OCRv5 writes plain characters, not LaTeX"}
    return {}


def summarize(rows, regions, reader):
    by = {}
    for r in regions:
        x = rows.get(r["id"])
        if x is None: continue
        s = score_one(r, x["reply"], reader)
        kind = "photo" if r["page"] == "page_photo" else "lowres" if r["page"] == "page_lowres" else r["task"]
        by.setdefault(kind, []).append({"id": r["id"], **s, "ms": x.get("ms")})
    out_ = {}
    for k, v in by.items():
        o = {"parts": len(v), "ms_each": round(sum((i["ms"] or 0) for i in v) / len(v))}
        if k in ("text", "photo", "lowres"):
            o["cer"] = round(sum(i["cer"] for i in v) / len(v), 4)
        if k == "table":
            o["cells_found"] = round(sum(i["cells_found"] for i in v) / len(v), 3)
            if reader == "dtocr": o["cells_in_place"] = round(sum((i.get("cells_in_place") or 0) for i in v) / len(v), 3)
        if k == "formula" and reader == "dtocr":
            o["exact"] = sum(1 for i in v if i["exact"]); o["cer"] = round(sum(i["cer"] for i in v) / len(v), 4)
        out_[k] = o
    return out_, by


def report():
    t = json.load(open(f"{W}/pages/truth.json")); regions = t["regions"]
    id_of = {f"crops/{r['id']}.ppm": r["id"] for r in regions} | {f"{W}/pages/crops/{r['id']}.ppm": r["id"] for r in regions}
    sc = {}
    for where in ("host", "emu"):
        for q, lst in (res.get(where) or {}).items():
            if q.startswith("whole"): continue
            rows = {id_of[x["image"]]: {"reply": x["reply"], "ms": x["total_ms"]} for x in lst if not x.get("summary") and x.get("image") in id_of}
            summ, detail = summarize(rows, regions, "dtocr")
            sc[f"dtocr_{where}_{q}"] = {"summary": summ, "detail": detail, "process": next((x for x in lst if x.get("summary")), None)}
    pp = (res.get("ppocr") or {}).get("parts") or {}
    if pp:
        rows = {k: {"reply": v["text"] or "", "ms": v["ms"]} for k, v in pp.items() if v.get("code") == 200}
        summ, detail = summarize(rows, regions, "ppocr")
        sc["ppocr_emu"] = {"summary": summ, "detail": detail}
    # whole pages
    truth_text = {n: " ".join(r["truth"] if isinstance(r["truth"], str) else " ".join(" ".join(x) for x in r["truth"]) for r in regions if r["page"] == n) for n in t["pages"]}
    wp = {}
    for n, v in ((res.get("ppocr") or {}).get("pages") or {}).items():
        if v.get("code") == 200 and n in ("page_text", "page_photo", "page_lowres"): wp[f"ppocr_emu_{n}"] = {"cer": cer(v["text"], truth_text[n]), "ms": v["ms"]}
    for where, key in (("host", "whole_pages_q8_0"), ("emu", "whole_page_q8_0")):
        for x in (res.get(where) or {}).get(key, []):
            if x.get("summary"): continue
            n = os.path.basename(x["image"]).split(".")[0]
            if n in ("page_text",): wp[f"dtocr_{where}_{n}"] = {"cer": cer(x["reply"], truth_text[n]), "ms": x["total_ms"], "image_tokens": x["image_tokens"]}
            else: wp[f"dtocr_{where}_{n}"] = {"ms": x["total_ms"], "image_tokens": x["image_tokens"], "words": len(x["reply"].split()), "start": x["reply"][:400]}
    sc["whole_pages"] = wp
    # layout boxes against the real parts
    lay = (res.get("layout") or {}).get("pages") or {}
    lm = {}
    def iou(a, b):
        ix = max(0, min(a[2], b[2]) - max(a[0], b[0])); iy = max(0, min(a[3], b[3]) - max(a[1], b[1])); i = ix * iy
        return i / ((a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - i + 1e-9)
    kind = lambda lab: "table" if "table" in lab else "formula" if "formula" in lab else "text"
    for n, v in lay.items():
        parts = [r for r in regions if r["page"] == n]
        hit = 0
        for r in parts:
            best = max(v["boxes"], key=lambda b: iou(b["box"], r["box"]), default=None)
            if best and iou(best["box"], r["box"]) >= 0.5 and kind(best["label"]) == r["task"]: hit += 1
        lm[n] = {"parts": len(parts), "found_right_kind": hit, "seconds": v["seconds"], "boxes": len(v["boxes"])}
    sc["layout_match"] = lm
    # the whole pipeline: each real part, read from the layout box that covers it
    pj = res.get("pipeline_host") or {}
    pl = {}
    for n in {v["page"] for v in pj.values()}:
        rows_ = []
        for r in [r for r in regions if r["page"] == n]:
            cand = [v for v in pj.values() if v["page"] == n and "reply" in v]
            best = max(cand, key=lambda v: iou(v["box"], r["box"]), default=None)
            if not best or iou(best["box"], r["box"]) < 0.3:
                rows_.append({"id": r["id"], "found": False}); continue
            rows_.append({"id": r["id"], "found": True, "read_as": best["task"], **(score_one(r, best["reply"], "dtocr") if best["task"] == r["task"] else {"wrong_kind": True}), "ms": best["ms"]})
        pl[n] = {"parts": rows_, "ms_all": sum(v.get("ms") or 0 for v in pj.values() if v["page"] == n), "boxes_read": sum(1 for v in pj.values() if v["page"] == n)}
    sc["pipeline_host"] = pl
    res["score"] = sc; save()
    L = ["# DT-OCR-1.0 check against PP-OCRv5 (Jan 1, 2027)", "", f"Files: {json.dumps(res.get('pin')) if res.get('pin') else 'our own conversion'}", f"Emulator: {res.get('emulator')}", f"This machine: {res.get('host_cpu')}",
         f"Weights: {HF_REPO} at {res.get('hf_sha')}, {res.get('safetensors_bytes')} bytes; card licence {(res.get('hf_card') or {}).get('license')}; code licence: {res.get('dtocr_license_first_line')}",
         f"Config: {json.dumps(res.get('config'))}", f"llama.cpp: {res.get('llama_cpp')}", f"Conversion: {json.dumps({k: v['code'] for k, v in (res.get('convert') or {}).items()})}",
         f"GGUF files: {json.dumps(res.get('gguf_bytes'))}", f"Test program: {json.dumps(res.get('android_program_bytes'))}",
         f"Layout model: tar {res.get('layout_tar_bytes')} bytes, files {json.dumps((res.get('layout') or {}).get('model_files'))}, ONNX {(res.get('layout') or {}).get('onnx_bytes')} bytes, loads {(res.get('layout') or {}).get('onnx_loads')}",
         f"Other DT-OCR repositories on Hugging Face: {res.get('hf_search_dtocr')}", "", "## Scores (cer = character error rate, lower is better)"]
    for k, v in sc.items():
        if isinstance(v, dict) and "summary" in v: L += [f"### {k}", json.dumps(v["summary"], indent=1), f"process: {json.dumps(v.get('process'))}"]
    L += ["### whole pages", json.dumps(sc.get("whole_pages"), indent=1), "### layout model against the real parts", json.dumps(sc.get("layout_match"), indent=1),
          "### layout then DT-OCR, this machine, Q8_0", json.dumps(sc.get("pipeline_host"), indent=1), "", "## What each wrote (emulator Q8_0 and PP-OCRv5)"]
    emu = {id_of.get(x.get("image")): x for x in (res.get("emu") or {}).get("q8_0", []) if not x.get("summary")}
    for r in regions:
        L += [f"- {r['id']} truth: {json.dumps(r['truth'])[:300]}", f"  dtocr: {json.dumps((emu.get(r['id']) or {}).get('reply', ''))[:400]}",
              f"  ppocr: {json.dumps((pp.get(r['id']) or {}).get('text', ''))[:400]}"]
    L += ["", "## Errors", *res["errors"]]
    open(f"{out}/DTOCR.md", "w").write("\n".join(L) + "\n")
    say("\n".join(L))


steps = [("prepare", prepare), ("host", host_runs), ("layout", layout), ("pipeline", pipeline_on_host), ("ppocr", ppocr_on_emulator), ("dtocr_emulator", dtocr_on_emulator)]
if SOURCE == "bartowski": steps = [x for x in steps if x[0] not in ("layout", "pipeline")]
try:
    for name, f in steps:
        t0 = time.time()
        try: f()
        except Exception as e:
            import traceback; res["errors"].append(f"{name}: " + traceback.format_exc()); say(traceback.format_exc())
            if name == "prepare": break
        res.setdefault("step_seconds", {})[name] = round(time.time() - t0); save()
    report()
except Exception as e:
    import traceback; res["errors"].append(traceback.format_exc()); say(traceback.format_exc())
finally:
    save()
