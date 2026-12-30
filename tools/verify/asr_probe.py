#!/usr/bin/env python3
"""v0.5.0 step 1: TinyASR (Telegram's speech-to-text, English pack) next to Whisper small on the emulator. A check only:
nothing goes into the app.
  1. TinyASR's C library is built for Android (x86_64 for the emulator, arm64 for phones) with a small test program
     (tools/asr-probe/tinyasr_cli.c), which runs on the emulator from /data/local/tmp.
  2. Whisper small runs inside the app as it does today (Setup, Voice), through the REST API's /voice/listen.
  3. Both write down the same recordings of people reading aloud (LibriSpeech test-clean, 2 per speaker, 40 speakers),
     and one long recording of about 10 minutes, as a whole audio file or a video's sound would be.
  Results: OUTDIR/asr_results.json and OUTDIR/ASR.md.
asr_probe.py APK OUTDIR"""
import glob, hashlib, json, os, re, shutil, subprocess, sys, tarfile, time, urllib.request, urllib.error

apk, out = sys.argv[1:3]
os.makedirs(out, exist_ok=True)
PKG = "io.github.jalam1001.localsecondbrain"
API = "http://127.0.0.1:8080"
W = "/tmp/asr"; os.makedirs(W, exist_ok=True)
REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
TASR = "https://github.com/dkaraush/tinyasr.git"
TASR_SHA = "c2e03f26442ab2e4b9e14c3919a85eede2f86d84"
RAW = f"https://raw.githubusercontent.com/dkaraush/tinyasr/{TASR_SHA}/models"
PINS = {  # file: (bytes, sha256), read on Dec 30 from the commit above
    "en-ru-uk.tzf.gz": (33400935, "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53"),
    "silero_vad.onnx.gz": (1936861, "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13"),
}
LIBRI = ["https://us.openslr.org/resources/12/test-clean.tar.gz", "https://www.openslr.org/resources/12/test-clean.tar.gz"]
res = {"tinyasr_commit": TASR_SHA, "errors": [], "notes": []}
log = []


def say(*a):
    s = " ".join(str(x) for x in a); print(s, flush=True); log.append(s)


def run(*c, cwd=None, env=None, check=True, timeout=3600):
    say("$", " ".join(c)[:300])
    r = subprocess.run(list(c), cwd=cwd, env=env, capture_output=True, text=True, timeout=timeout)
    if r.returncode != 0:
        say(r.stdout[-2000:], r.stderr[-3000:])
        if check: raise RuntimeError(f"failed: {c[0]} ({r.returncode})")
    return r.stdout


def adb(*a, timeout=3600):
    r = subprocess.run(["adb", *a], capture_output=True, timeout=timeout)
    return r.stdout.decode(errors="replace") + r.stderr.decode(errors="replace")


def sh(c, timeout=3600): return adb("shell", c, timeout=timeout)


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


def save():
    json.dump(res, open(f"{out}/asr_results.json", "w"), indent=1, ensure_ascii=False)
    open(f"{out}/asr_log.txt", "w").write("\n".join(log))


# ---------------------------------------------------------------- scoring
ONES = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".split()
TENS = "_ _ twenty thirty forty fifty sixty seventy eighty ninety".split()
ORD = {"one": "first", "two": "second", "three": "third", "five": "fifth", "eight": "eighth", "nine": "ninth", "twelve": "twelfth"}


def words_for(n):
    if n < 20: return ONES[n]
    if n < 100: return TENS[n // 10] + ("" if n % 10 == 0 else " " + ONES[n % 10])
    if n < 1000: return ONES[n // 100] + " hundred" + ("" if n % 100 == 0 else " " + words_for(n % 100))
    if n < 1000000: return words_for(n // 1000) + " thousand" + ("" if n % 1000 == 0 else " " + words_for(n % 1000))
    return str(n)


def num(m):
    n, suf = int(m.group(1)), (m.group(2) or "").lower()
    if 1100 <= n <= 1999 and not suf and n % 100:  # years are read as "eighteen forty"
        w = words_for(n // 100) + " " + words_for(n % 100)
    else:
        w = words_for(n)
    if suf:
        last = w.split()[-1]
        o = ORD.get(last) or (last[:-1] + "ieth" if last.endswith("y") else last + "th")
        w = " ".join(w.split()[:-1] + [o])
    return " " + w + " "


SPELL = {"mr": "mister", "mrs": "missus", "dr": "doctor", "st": "saint", "ok": "okay"}


def norm(t):
    t = t.lower().replace("’", "'").replace("-", " ").replace("—", " ")
    t = re.sub(r"(\d),(\d)", r"\1\2", t)
    t = re.sub(r"(\d+)(st|nd|rd|th)?\b", num, t)
    t = re.sub(r"[^a-z0-9' ]+", " ", t)
    ws = [SPELL.get(w.strip("'"), w.strip("'")) for w in t.split()]
    return [w for w in ws if w]


def edits(a, b):
    prev = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        cur = [i] + [0] * len(b)
        for j, y in enumerate(b, 1):
            cur[j] = min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (x != y))
        prev = cur
    return prev[-1]


def wer(pairs):
    e = sum(edits(norm(r), norm(h)) for r, h in pairs); n = sum(len(norm(r)) for r, _ in pairs)
    return round(e / max(n, 1), 4), e, n


# ---------------------------------------------------------------- 1. TinyASR for Android
def fetch(url, dst, size=None, sha=None):
    if not os.path.exists(dst):
        say("download", url); urllib.request.urlretrieve(url, dst)
    if size is not None:
        b = open(dst, "rb").read()
        ok = len(b) == size and hashlib.sha256(b).hexdigest() == sha
        if not ok: raise RuntimeError(f"{dst}: size or SHA-256 differs from the pin")
    return dst


def build():
    src = f"{W}/tinyasr"
    if not os.path.exists(f"{src}/Cargo.toml"):
        os.makedirs(src, exist_ok=True)
        run("git", "init", "-q", cwd=src); run("git", "remote", "add", "origin", TASR, cwd=src)
        run("git", "config", "core.sparseCheckout", "true", cwd=src)
        open(f"{src}/.git/info/sparse-checkout", "w").write("/Cargo.toml\n/Cargo.lock\n/LICENSE\n/README.md\n/src/\n/include/\n")
        run("git", "fetch", "-q", "--depth", "1", "--filter=blob:limit=4m", "origin", TASR_SHA, cwd=src)
        run("git", "checkout", "-q", "FETCH_HEAD", cwd=src)
    res["license_file_first_line"] = open(f"{src}/LICENSE").read().strip().splitlines()[0].strip()
    res["cargo_license"] = re.search(r'license\s*=\s*"([^"]+)"', open(f"{src}/Cargo.toml").read()).group(1)
    ndk = os.environ.get("ANDROID_NDK_LATEST_HOME") or os.environ.get("ANDROID_NDK_HOME") or sorted(glob.glob(os.environ.get("ANDROID_HOME", "/usr/local/lib/android/sdk") + "/ndk/*"))[-1]
    tc = f"{ndk}/toolchains/llvm/prebuilt/linux-x86_64/bin"
    res["ndk"] = os.path.basename(ndk)
    run("rustup", "target", "add", "x86_64-linux-android", "aarch64-linux-android")
    res["rustc"] = run("rustc", "--version").strip()
    sizes = {}
    for target, cc in [("x86_64-linux-android", "x86_64-linux-android26-clang"), ("aarch64-linux-android", "aarch64-linux-android26-clang")]:
        env = dict(os.environ, **{f"CARGO_TARGET_{target.upper().replace('-', '_')}_LINKER": f"{tc}/{cc}"})
        t0 = time.time()
        run("cargo", "build", "-q", "--release", "--features", "c-api", "--target", target, cwd=src, env=env)
        lib = f"{src}/target/{target}/release/libtinyasr.a"
        exe = f"{W}/tinyasr_cli-{target}"
        run(f"{tc}/{cc}", "-O2", "-I", f"{src}/include", f"{REPO}/tools/asr-probe/tinyasr_cli.c", lib, "-lm", "-ldl", "-o", exe)
        run(f"{tc}/llvm-strip", exe)
        sizes[target] = {"build_s": round(time.time() - t0, 1), "static_lib_bytes": os.path.getsize(lib), "stripped_program_bytes": os.path.getsize(exe)}
    res["build"] = sizes
    m = f"{W}/models"; os.makedirs(m, exist_ok=True)
    for f, (size, sha) in PINS.items():
        fetch(f"{RAW}/{f}", f"{m}/{f}", size, sha)
        run("sh", "-c", f"gunzip -c {m}/{f} > {m}/{f[:-3]}")
    res["model_files"] = {f[:-3]: {"download_bytes": PINS[f][0], "unpacked_bytes": os.path.getsize(f"{m}/{f[:-3]}")} for f in PINS}


# ---------------------------------------------------------------- 2. test recordings
def recordings():
    tgz = f"{W}/test-clean.tar.gz"
    for u in LIBRI:
        try: fetch(u, tgz); break
        except Exception as e: say("download failed", u, e); res["errors"].append(f"{u}: {e}")
    with tarfile.open(tgz) as t: t.extractall(W)
    root = f"{W}/LibriSpeech/test-clean"
    refs = {}
    for tr in glob.glob(f"{root}/*/*/*.trans.txt"):
        for line in open(tr):
            k, txt = line.strip().split(" ", 1); refs[k] = txt
    def dur(p): return float(run("ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", p).strip())
    pick = []
    for spk in sorted(os.listdir(root), key=int):
        n = 0
        for flac in sorted(glob.glob(f"{root}/{spk}/*/*.flac")):
            d = dur(flac)
            if 4 <= d <= 20:
                pick.append((os.path.basename(flac)[:-5], flac, d)); n += 1
            if n == 2: break
    os.makedirs(f"{W}/rec", exist_ok=True)
    items = []
    for k, flac, d in pick:
        run("ffmpeg", "-y", "-loglevel", "error", "-i", flac, "-ar", "16000", "-ac", "1", "-f", "f32le", f"{W}/rec/{k}.f32")
        run("ffmpeg", "-y", "-loglevel", "error", "-i", flac, "-ar", "16000", "-ac", "1", "-c:a", "pcm_s16le", f"{W}/rec/{k}.wav")
        items.append({"id": k, "seconds": round(d, 2), "ref": refs[k]})
    # The long recording: one reader's chapter, utterances in order, up to about 10 minutes.
    chapters = {}
    for flac in glob.glob(f"{root}/*/*/*.flac"):
        chapters.setdefault(os.path.dirname(flac), []).append(flac)
    best = max(chapters, key=lambda c: len(chapters[c]))
    lst, total, ref = [], 0.0, []
    for flac in sorted(chapters[best]):
        d = dur(flac)
        if total + d > 620: break
        lst.append(flac); total += d; ref.append(refs[os.path.basename(flac)[:-5]])
    open(f"{W}/long.txt", "w").write("".join(f"file '{p}'\n" for p in lst))
    run("ffmpeg", "-y", "-loglevel", "error", "-f", "concat", "-safe", "0", "-i", f"{W}/long.txt", "-ar", "16000", "-ac", "1", "-c:a", "pcm_s16le", f"{W}/rec/long.wav")
    run("ffmpeg", "-y", "-loglevel", "error", "-i", f"{W}/rec/long.wav", "-f", "f32le", f"{W}/rec/long.f32")
    res["set"] = {"name": "LibriSpeech test-clean (people reading books aloud, CC BY 4.0)", "recordings": len(items),
                  "speakers": len({i["id"].split("-")[0] for i in items}), "seconds": round(sum(i["seconds"] for i in items), 1),
                  "long": {"chapter": best.split("test-clean/")[1], "utterances": len(lst), "seconds": round(total, 1), "ref_words": len(norm(" ".join(ref)))}}
    return items, " ".join(ref)


# ---------------------------------------------------------------- 3. on the emulator
def tinyasr_on_emulator(items):
    d = "/data/local/tmp/asr"
    sh(f"rm -rf {d}; mkdir -p {d}/rec")
    adb("push", f"{W}/tinyasr_cli-x86_64-linux-android", f"{d}/cli"); sh(f"chmod 755 {d}/cli")
    adb("push", f"{W}/models/en-ru-uk.tzf", f"{d}/en.tzf"); adb("push", f"{W}/models/silero_vad.onnx", f"{d}/vad.onnx")
    for i in items: adb("push", f"{W}/rec/{i['id']}.f32", f"{d}/rec/")
    adb("push", f"{W}/rec/long.f32", f"{d}/rec/")
    res["emulator"] = {"abis": sh("getprop ro.product.cpu.abilist").strip(), "cpus": sh("nproc").strip(),
                       "cpu": sh("grep -m1 'model name' /proc/cpuinfo").strip(), "ram_kb": sh("grep MemTotal /proc/meminfo").strip()}
    t = {"short": {}, "long": {}}
    files = " ".join(f"{d}/rec/{i['id']}.f32" for i in items)
    lines = [json.loads(l) for l in sh(f"cd {d} && ./cli en.tzf vad.onnx en 4 {files}", timeout=3600).splitlines() if l.startswith("{")]
    t["short"] = {"rows": [l for l in lines if not l.get("summary")], "summary": next((l for l in lines if l.get("summary")), None)}
    for th in (1, 2, 4):
        lines = [json.loads(l) for l in sh(f"cd {d} && ./cli en.tzf vad.onnx en {th} {d}/rec/long.f32", timeout=3600).splitlines() if l.startswith("{")]
        t["long"][str(th)] = {"row": next((l for l in lines if not l.get("summary")), None), "summary": next((l for l in lines if l.get("summary")), None)}
        say("TinyASR long file, threads", th, t["long"][str(th)]["summary"])
    res["tinyasr"] = t; save()


def start_app():
    sh(f"am force-stop {PKG}"); sh(f"am start -W -n {PKG}/io.github.jalam1001.lsb.app.MainActivity"); time.sleep(6)
    adb("forward", "tcp:8080", "tcp:8080")
    for _ in range(60):
        if api("GET", "/status")[0] == 200: break
        time.sleep(2)


def whisper_on_emulator(items):
    say(adb("install", "-r", "-g", apk).strip()[-200:])
    sh(f"appops set {PKG} MANAGE_EXTERNAL_STORAGE allow")
    start_app()
    st = api("GET", "/status")[1]
    root = (st.get("storage_roots") or ["/storage/emulated/0"])[0] if isinstance(st, dict) else "/storage/emulated/0"
    res["app_version"] = st.get("version") if isinstance(st, dict) else None
    c, r = api("POST", "/voice/download", {"id": "whisper-small"}); say("whisper download", c, r)
    t0 = time.time()
    while time.time() - t0 < 3600:
        _, v = api("GET", "/voice")
        if isinstance(v, dict) and v.get("listener_ready"): break
        if isinstance(v, dict) and (v.get("install") or {}).get("error") and not (v.get("install") or {}).get("running"):
            res["errors"].append(f"whisper download: {v['install']['error']}"); break
        time.sleep(10)
    res["whisper_download_s"] = round(time.time() - t0)
    d = f"{root}/Download/asr"
    sh(f"rm -rf {d}; mkdir -p {d}")
    for i in items: adb("push", f"{W}/rec/{i['id']}.wav", f"{d}/")
    adb("push", f"{W}/rec/long.wav", f"{d}/")
    rows = []
    for i in items:
        c, h = api("POST", "/voice/listen", {"path": f"{d}/{i['id']}.wav", "lang": "en"}, timeout=900)
        rows.append({"id": i["id"], "code": c, "text": h.get("text") if isinstance(h, dict) else str(h), "ms": h.get("ms") if isinstance(h, dict) else None,
                     "audio_s": h.get("audio_s") if isinstance(h, dict) else None})
        if c != 200: say("whisper", i["id"], c, h)
    mem = sh(f"dumpsys meminfo {PKG} | grep -E 'TOTAL PSS|TOTAL RSS|TOTAL:'").strip()
    c, h = api("POST", "/voice/listen", {"path": f"{d}/long.wav", "lang": "en"}, timeout=3600)
    long_row = {"code": c, "text": h.get("text") if isinstance(h, dict) else str(h), "ms": h.get("ms") if isinstance(h, dict) else None,
                "audio_s": h.get("audio_s") if isinstance(h, dict) else None}
    res["whisper"] = {"short": rows, "long": long_row, "app_memory_after_short": mem,
                      "threads_note": "the app uses 2 to 4 threads for Whisper (all 4 cores here), as TinyASR does in this test"}
    save()


# ---------------------------------------------------------------- 4. report
def report(items, long_ref):
    ref = {i["id"]: i["ref"] for i in items}
    t = res.get("tinyasr", {}); w = res.get("whisper", {})
    trows = {r["file"][:-4]: r for r in (t.get("short") or {}).get("rows", [])}
    wrows = {r["id"]: r for r in w.get("short", []) if r.get("code") == 200}
    both = [k for k in ref if k in trows and k in wrows]
    s = {"compared": len(both)}
    s["tinyasr_wer"] = wer([(ref[k], trows[k]["text"]) for k in both])
    s["whisper_wer"] = wer([(ref[k], wrows[k]["text"]) for k in both])
    ta = sum(trows[k]["audio_s"] for k in both); tr = sum(trows[k]["run_s"] for k in both)
    wr = sum((wrows[k]["ms"] or 0) / 1000 for k in both)
    s["audio_s"] = round(ta, 1)
    s["tinyasr_s"] = round(tr, 1); s["whisper_s"] = round(wr, 1)
    s["tinyasr_s_per_audio_min"] = round(tr / ta * 60, 2) if ta else None
    s["whisper_s_per_audio_min"] = round(wr / ta * 60, 2) if ta else None
    lt = ((t.get("long") or {}).get("4") or {}).get("row")
    lw = w.get("long") or {}
    s["long"] = {"seconds": res["set"]["long"]["seconds"], "ref_words": len(norm(long_ref))}
    if lt:
        s["long"]["tinyasr_wer"] = wer([(long_ref, lt["text"])]); s["long"]["tinyasr_words"] = len(norm(lt["text"])); s["long"]["tinyasr_s"] = lt["run_s"]
    if lw.get("code") == 200:
        s["long"]["whisper_words"] = len(norm(lw["text"])); s["long"]["whisper_s"] = (lw["ms"] or 0) / 1000
        s["long"]["whisper_wer"] = wer([(long_ref, lw["text"])])
    else:
        s["long"]["whisper_error"] = lw
    s["examples"] = [{"ref": ref[k], "tinyasr": trows[k]["text"], "whisper": wrows[k]["text"]} for k in both[:6]]
    res["score"] = s; save()
    L = ["# TinyASR next to Whisper small (v0.5.0 step 1, emulator)", "",
         f"Emulator: {res.get('emulator')}", f"TinyASR commit {TASR_SHA}, LICENSE: {res.get('license_file_first_line')}, Cargo: {res.get('cargo_license')}",
         f"Build: {json.dumps(res.get('build'))}", f"Model files: {json.dumps(res.get('model_files'))}",
         f"Set: {json.dumps(res.get('set'))}", "", "## Short recordings", json.dumps({k: v for k, v in s.items() if k not in ('examples', 'long')}, indent=1),
         "", "## Long recording", json.dumps(s["long"], indent=1), "",
         "## TinyASR memory and speed on the long recording, by threads"]
    for th, v in (t.get("long") or {}).items(): L.append(f"- threads {th}: {json.dumps(v.get('summary'))}")
    L += ["", f"Whisper (app) memory after the short set: {w.get('app_memory_after_short')}", "", "## Examples"]
    for e in s["examples"]: L += [f"- ref: {e['ref']}", f"  tinyasr: {e['tinyasr']}", f"  whisper: {e['whisper']}"]
    L += ["", "## Errors", *res["errors"]]
    open(f"{out}/ASR.md", "w").write("\n".join(L) + "\n")
    say("\n".join(L))


try:
    run("sh", "-c", "command -v ffmpeg || (sudo apt-get update -qq && sudo apt-get install -y -qq ffmpeg > /dev/null)")
    build(); save()
    items, long_ref = recordings(); save()
    tinyasr_on_emulator(items)
    try: whisper_on_emulator(items)
    except Exception as e: res["errors"].append(f"whisper: {e!r}"); save()
    report(items, long_ref)
except Exception as e:
    import traceback; res["errors"].append(traceback.format_exc()); say(traceback.format_exc())
finally:
    save()
