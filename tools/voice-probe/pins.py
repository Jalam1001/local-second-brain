#!/usr/bin/env python3
"""Second voice probe: single-file downloads for the app. For each model, the files the app needs are looked up on the
maker's Hugging Face mirror (size and SHA-256 from the Hub), downloaded, compared with the same file in the GitHub
release archive, and the voice is run again from those files alone. Also: Kokoro's Chinese with a Chinese voice, and
Supertonic's Hindi heard by a bigger Whisper (turbo) to tell whether the voice or the listener is at fault."""
import hashlib, json, os, sys, time, urllib.request, tarfile
import numpy as np, soundfile as sf, sherpa_onnx
sys.path.insert(0, os.path.dirname(__file__))
W = "/tmp/voice"; OUT = sys.argv[1]; os.makedirs(f"{W}/pins", exist_ok=True)
NEED = {
    "supertonic": ("csukuangfj/sherpa-onnx-supertonic-3-tts-int8-2026-05-11", "sherpa-onnx-supertonic-3-tts-int8-2026-05-11",
                   ["duration_predictor.int8.onnx", "text_encoder.int8.onnx", "vector_estimator.int8.onnx", "vocoder.int8.onnx", "tts.json", "unicode_indexer.bin", "voice.bin", "LICENSE"]),
    "kokoro": ("csukuangfj/kokoro-int8-multi-lang-v1_1", "kokoro-int8-multi-lang-v1_1",
               ["model.int8.onnx", "voices.bin", "tokens.txt", "lexicon-us-en.txt", "lexicon-zh.txt", "date-zh.fst", "number-zh.fst", "phone-zh.fst", "LICENSE"]),
    "pocket": ("csukuangfj/sherpa-onnx-pocket-tts-int8-2026-01-26", "sherpa-onnx-pocket-tts-int8-2026-01-26",
               ["lm_flow.int8.onnx", "lm_main.int8.onnx", "encoder.onnx", "decoder.int8.onnx", "text_conditioner.onnx", "vocab.json", "token_scores.json", "test_wavs/bria.wav", "LICENSE"]),
    "whisper": ("csukuangfj/sherpa-onnx-whisper-small", "sherpa-onnx-whisper-small", ["small-encoder.int8.onnx", "small-decoder.int8.onnx", "small-tokens.txt"]),
}
def sha(p):
    h = hashlib.sha256()
    with open(p, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""): h.update(b)
    return h.hexdigest()
out = {"models": {}, "checks": []}
for k, (repo, top, files) in NEED.items():
    m = {"repo": repo, "files": [], "problems": []}
    try:
        tree = json.load(urllib.request.urlopen(f"https://huggingface.co/api/models/{repo}/tree/main?recursive=true"))
        meta = {t["path"]: t for t in tree if t.get("type") == "file"}
        info = json.load(urllib.request.urlopen(f"https://huggingface.co/api/models/{repo}"))
        m["revision"] = info.get("sha")
    except Exception as e:
        m["problems"].append(f"hub: {e!r}"); meta = {}
    for f in files:
        row = {"path": f}
        t = meta.get(f)
        if not t: m["problems"].append(f"{f} not on the Hub"); m["files"].append(row); continue
        url = f"https://huggingface.co/{repo}/resolve/{m.get('revision') or 'main'}/{f}"
        dst = f"{W}/pins/{k}/{f}"; os.makedirs(os.path.dirname(dst), exist_ok=True)
        try:
            if not os.path.exists(dst): urllib.request.urlretrieve(url, dst)
            row.update(url=url, bytes=os.path.getsize(dst), sha256=sha(dst), hub_sha256=(t.get("lfs") or {}).get("oid"), hub_size=t.get("size"))
            arch = f"{W}/{top}/{f}"
            row["same_as_release_archive"] = os.path.exists(arch) and sha(arch) == row["sha256"]
            if not row["same_as_release_archive"]: m["problems"].append(f"{f} differs from the release archive")
        except Exception as e:
            m["problems"].append(f"{f}: {e!r}")
        m["files"].append(row)
    m["total_bytes"] = sum(r.get("bytes", 0) for r in m["files"])
    out["models"][k] = m; print(k, m["total_bytes"], m["problems"], flush=True)

P = f"{W}/pins"
def heard(rec, x, sr):
    s = rec.create_stream(); s.accept_waveform(sr, x); rec.decode_stream(s); return s.result.text.strip()
small = lambda lang: sherpa_onnx.OfflineRecognizer.from_whisper(encoder=f"{P}/whisper/small-encoder.int8.onnx",
    decoder=f"{P}/whisper/small-decoder.int8.onnx", tokens=f"{P}/whisper/small-tokens.txt", language=lang, num_threads=2)
# Kokoro from the single files only (no espeak-ng-data, no dict folder), English and Chinese voices.
try:
    d = f"{P}/kokoro"
    tts = sherpa_onnx.OfflineTts(sherpa_onnx.OfflineTtsConfig(model=sherpa_onnx.OfflineTtsModelConfig(
        kokoro=sherpa_onnx.OfflineTtsKokoroModelConfig(model=f"{d}/model.int8.onnx", voices=f"{d}/voices.bin", tokens=f"{d}/tokens.txt",
            lexicon=f"{d}/lexicon-us-en.txt,{d}/lexicon-zh.txt"), num_threads=2),
        rule_fsts=f"{d}/date-zh.fst,{d}/number-zh.fst,{d}/phone-zh.fst"))
    out["kokoro_speakers"] = tts.num_speakers
    for lang, sid, text in [("en", 0, "The library opens at nine tomorrow morning."), ("zh", 3, "图书馆明天早上九点开门，会议在二楼举行。"), ("zh", 50, "图书馆明天早上九点开门，会议在二楼举行。")]:
        g = sherpa_onnx.GenerationConfig(); g.sid = sid
        t0 = time.time(); a = tts.generate(text, g); el = time.time() - t0
        x = np.array(a.samples, dtype=np.float32); dur = len(x) / a.sample_rate
        sf.write(f"{OUT}/wav/kokoro-files-{lang}-sid{sid}.wav", x, a.sample_rate, subtype="PCM_16")
        out["checks"].append({"what": f"kokoro single files {lang} sid {sid}", "audio_s": round(dur, 2), "rtf": round(el / dur, 3) if dur else None, "heard": heard(small(lang), x, a.sample_rate)})
except Exception as e:
    out["checks"].append({"what": "kokoro single files", "error": repr(e)})
# Supertonic Hindi heard by Whisper small and by Whisper turbo.
try:
    x, sr = sf.read(f"{OUT}/wav/supertonic-hi.wav", dtype="float32")
    out["checks"].append({"what": "supertonic hi, whisper small", "heard": heard(small("hi"), x, sr)})
    u = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-turbo.tar.bz2"
    p = f"{W}/turbo.tar.bz2"
    if not os.path.exists(p): urllib.request.urlretrieve(u, p)
    with tarfile.open(p) as t: names = t.getnames(); t.extractall(W)
    td = f"{W}/{names[0].split('/')[0]}"
    fs = os.listdir(td); pick = lambda s: f"{td}/" + sorted(f for f in fs if s in f and f.endswith(".onnx"))[0]
    tok = f"{td}/" + [f for f in fs if f.endswith("tokens.txt")][0]
    turbo = sherpa_onnx.OfflineRecognizer.from_whisper(encoder=pick("encoder.int8"), decoder=pick("decoder.int8"), tokens=tok, language="hi", num_threads=2)
    t0 = time.time(); h = heard(turbo, x, sr)
    out["checks"].append({"what": "supertonic hi, whisper turbo", "heard": h, "s": round(time.time() - t0, 2), "archive_bytes": os.path.getsize(p)})
    for lang in ("en", "ko", "ja"):
        y, sr2 = sf.read(f"{OUT}/wav/supertonic-{lang}.wav", dtype="float32")
        tt = sherpa_onnx.OfflineRecognizer.from_whisper(encoder=pick("encoder.int8"), decoder=pick("decoder.int8"), tokens=tok, language=lang, num_threads=2)
        out["checks"].append({"what": f"supertonic {lang}, whisper turbo", "heard": heard(tt, y, sr2)})
except Exception as e:
    out["checks"].append({"what": "turbo", "error": repr(e)})
# Whisper small speed on the 5.9 s English clip, and auto language detection.
try:
    x, sr = sf.read(f"{OUT}/wav/supertonic-en.wav", dtype="float32")
    t0 = time.time(); h = heard(small(""), x, sr)
    out["checks"].append({"what": "whisper small, language detected by itself, en clip", "heard": h, "s": round(time.time() - t0, 2)})
except Exception as e:
    out["checks"].append({"what": "whisper auto", "error": repr(e)})
json.dump(out, open(f"{OUT}/pins.json", "w"), ensure_ascii=False, indent=1)
print(json.dumps(out["checks"], ensure_ascii=False, indent=1))
