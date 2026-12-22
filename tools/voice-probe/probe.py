#!/usr/bin/env python3
"""Voice probe (v0.3.2): the three voices the tester chose (Supertonic 3, Kokoro, Pocket TTS) speak a test sentence in
each language they cover; Whisper small, the listening model, writes each recording back down, and the character error
rate between the sentence and what Whisper heard says how clear the voice is. Speed is measured with 2 CPU threads, as on
a phone. Model archives are pinned by size and SHA-256 for the app's downloads. Results: tools/voice-probe/results/.
Runs on a GitHub server (CPU), not on a phone."""
import hashlib, json, os, re, sys, time, unicodedata, urllib.request, tarfile, traceback
import numpy as np
import soundfile as sf
import sherpa_onnx

W = "/tmp/voice"; OUT = sys.argv[1] if len(sys.argv) > 1 else "tools/voice-probe/results"
os.makedirs(W, exist_ok=True); os.makedirs(OUT, exist_ok=True); os.makedirs(f"{OUT}/wav", exist_ok=True)
REL = "https://github.com/k2-fsa/sherpa-onnx/releases/download"
ARCH = {
    "supertonic": f"{REL}/tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2",
    "kokoro": f"{REL}/tts-models/kokoro-int8-multi-lang-v1_1.tar.bz2",
    "pocket": f"{REL}/tts-models/sherpa-onnx-pocket-tts-int8-2026-01-26.tar.bz2",
    "whisper": f"{REL}/asr-models/sherpa-onnx-whisper-small.tar.bz2",
}
LIBS = {
    "android_static_aar": f"{REL}/v{sherpa_onnx.__version__}/sherpa-onnx-static-link-onnxruntime-{sherpa_onnx.__version__}.aar",
    "android_static_tar": f"{REL}/v{sherpa_onnx.__version__}/sherpa-onnx-v{sherpa_onnx.__version__}-android-static-link-onnxruntime.tar.bz2",
}
SENT = {
    "en": "The library opens at nine tomorrow morning, and the meeting is on the second floor.",
    "es": "La biblioteca abre mañana a las nueve y la reunión es en el segundo piso.",
    "zh": "图书馆明天早上九点开门，会议在二楼举行。",
    "hi": "पुस्तकालय कल सुबह नौ बजे खुलता है और बैठक दूसरी मंज़िल पर है।",
    "ar": "تفتح المكتبة غدا في التاسعة صباحا والاجتماع في الطابق الثاني.",
    "fr": "La bibliothèque ouvre demain à neuf heures et la réunion a lieu au deuxième étage.",
    "pt": "A biblioteca abre amanhã às nove horas e a reunião é no segundo andar.",
    "ru": "Библиотека открывается завтра в девять утра, а встреча проходит на втором этаже.",
    "ja": "図書館は明日の朝九時に開き、会議は二階で行われます。",
    "de": "Die Bibliothek öffnet morgen um neun Uhr und das Treffen ist im zweiten Stock.",
    "ko": "도서관은 내일 아침 아홉 시에 열고 회의는 이층에서 열립니다.",
}
COVER = {"supertonic": ["en", "es", "hi", "ar", "fr", "pt", "ru", "ja", "de", "ko"], "kokoro": ["en", "zh"], "pocket": ["en"]}
res = {"sherpa_onnx": sherpa_onnx.__version__, "cpu": os.popen("lscpu | grep 'Model name'").read().strip(), "threads": 2,
       "archives": {}, "libs": {}, "tts": [], "stt": {}, "errors": []}

def fetch(url, dst, keep=True):
    if not os.path.exists(dst):
        urllib.request.urlretrieve(url, dst)
    h = hashlib.sha256()
    with open(dst, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""): h.update(b)
    return {"url": url, "bytes": os.path.getsize(dst), "sha256": h.hexdigest()}

for k, u in LIBS.items():
    try: res["libs"][k] = fetch(u, f"{W}/{os.path.basename(u)}")
    except Exception as e: res["libs"][k] = {"url": u, "error": repr(e)}
dirs = {}
for k, u in ARCH.items():
    try:
        p = f"{W}/{os.path.basename(u)}"; res["archives"][k] = fetch(u, p)
        with tarfile.open(p) as t:
            names = t.getnames(); t.extractall(W)
        top = names[0].split("/")[0]; dirs[k] = f"{W}/{top}"
        res["archives"][k]["dir"] = top
        res["archives"][k]["files"] = sorted({n[len(top) + 1:] for n in names if n.count("/") == 1})
        res["archives"][k]["unpacked_bytes"] = sum(os.path.getsize(os.path.join(r, f)) for r, _, fs in os.walk(dirs[k]) for f in fs)
    except Exception as e:
        res["archives"][k] = {"url": u, "error": repr(e)}; res["errors"].append(f"{k}: {e!r}")

def first(d, *pats):
    for p in pats:
        for f in sorted(os.listdir(d)):
            if re.fullmatch(p, f): return f"{d}/{f}"
    return ""

def make_tts(k):
    d = dirs[k]
    if k == "supertonic":
        m = sherpa_onnx.OfflineTtsModelConfig(supertonic=sherpa_onnx.OfflineTtsSupertonicModelConfig(
            duration_predictor=first(d, r"duration_predictor.*\.onnx"), text_encoder=first(d, r"text_encoder.*\.onnx"),
            vector_estimator=first(d, r"vector_estimator.*\.onnx"), vocoder=first(d, r"vocoder.*\.onnx"),
            tts_json=f"{d}/tts.json", unicode_indexer=f"{d}/unicode_indexer.bin", voice_style=f"{d}/voice.bin"), num_threads=2)
    elif k == "kokoro":
        lex = ",".join(f"{d}/{f}" for f in sorted(os.listdir(d)) if f.startswith("lexicon") and f.endswith(".txt"))
        m = sherpa_onnx.OfflineTtsModelConfig(kokoro=sherpa_onnx.OfflineTtsKokoroModelConfig(
            model=first(d, r"model.*\.onnx"), voices=f"{d}/voices.bin", tokens=f"{d}/tokens.txt", lexicon=lex), num_threads=2)
        res["archives"][k]["lexicons"] = lex
    else:
        m = sherpa_onnx.OfflineTtsModelConfig(pocket=sherpa_onnx.OfflineTtsPocketModelConfig(
            lm_flow=first(d, r"lm_flow.*\.onnx"), lm_main=first(d, r"lm_main.*\.onnx"), encoder=first(d, r"encoder.*\.onnx"),
            decoder=first(d, r"decoder.*\.onnx"), text_conditioner=first(d, r"text_conditioner.*\.onnx"),
            vocab_json=f"{d}/vocab.json", token_scores_json=f"{d}/token_scores.json"), num_threads=2)
    rule = ",".join(f"{d}/{f}" for f in sorted(os.listdir(d)) if f.endswith(".fst")) if k == "kokoro" else ""
    return sherpa_onnx.OfflineTts(sherpa_onnx.OfflineTtsConfig(model=m, rule_fsts=rule, max_num_sentences=1))

def kokoro_sid(lang, n):
    # v1.1-zh voices: English ones first (af_maple, af_sol, bf_vale), Chinese ones after; the README lists them.
    rd = open(f"{dirs['kokoro']}/README.md", encoding="utf-8", errors="ignore").read() if os.path.exists(f"{dirs['kokoro']}/README.md") else ""
    names = re.findall(r"\b([abz][fm]_[0-9a-z]+)\b", rd)
    seen = []
    for x in names:
        if x not in seen: seen.append(x)
    res["archives"]["kokoro"]["voices_in_readme"] = seen[:12]
    for i, x in enumerate(seen[:n]):
        if (lang == "zh" and x.startswith("z")) or (lang == "en" and x[0] in "ab"): return i, x
    return (0, None)

def norm(s, lang):
    s = unicodedata.normalize("NFKC", s).lower()
    s = re.sub(r"[\W_]+", "" if lang in ("zh", "ja", "ko") else " ", s).strip()
    return s

def cer(ref, hyp):
    a, b = list(ref), list(hyp)
    d = list(range(len(b) + 1))
    for i in range(1, len(a) + 1):
        p, d[0] = d[0], i
        for j in range(1, len(b) + 1):
            p, d[j] = d[j], min(d[j] + 1, d[j - 1] + 1, p + (a[i - 1] != b[j - 1]))
    return d[len(b)] / max(1, len(a))

asr = None
if "whisper" in dirs:
    d = dirs["whisper"]
    try:
        def recog(lang):
            return sherpa_onnx.OfflineRecognizer.from_whisper(encoder=first(d, r".*encoder\.int8\.onnx", r".*encoder\.onnx"),
                decoder=first(d, r".*decoder\.int8\.onnx", r".*decoder\.onnx"), tokens=first(d, r".*tokens\.txt"),
                language=lang, task="transcribe", num_threads=2)
        asr = recog
    except Exception as e: res["errors"].append(f"whisper: {e!r}")

def listen(samples, sr, lang):
    r = asr(lang); s = r.create_stream(); t0 = time.time()
    s.accept_waveform(sr, samples); r.decode_stream(s)
    return s.result.text.strip(), time.time() - t0

for k, langs in COVER.items():
    if k not in dirs: continue
    try:
        t0 = time.time(); tts = make_tts(k); load = time.time() - t0
    except Exception as e:
        res["errors"].append(f"{k} load: {traceback.format_exc()[-400:]}"); continue
    ref_audio = None
    if k == "pocket":
        rw = first(dirs[k] + "/test_wavs", r".*\.wav") if os.path.isdir(dirs[k] + "/test_wavs") else ""
        if rw:
            ref_audio, ref_sr = sf.read(rw, dtype="float32")
            if ref_audio.ndim > 1: ref_audio = ref_audio[:, 0]
            res["archives"][k]["reference_voice"] = os.path.basename(rw)
    for lang in langs:
        row = {"engine": k, "lang": lang, "load_s": round(load, 2)}
        try:
            g = sherpa_onnx.GenerationConfig()
            if k == "supertonic": g.sid = 0; g.num_steps = 5; g.extra = {"lang": lang}
            if k == "kokoro": g.sid, row["voice"] = kokoro_sid(lang, tts.num_speakers)
            if k == "pocket" and ref_audio is not None: g.reference_audio = ref_audio; g.reference_sample_rate = ref_sr
            t0 = time.time(); a = tts.generate(SENT[lang], g); el = time.time() - t0
            x = np.array(a.samples, dtype=np.float32); dur = len(x) / a.sample_rate
            row.update(sample_rate=a.sample_rate, audio_s=round(dur, 2), gen_s=round(el, 2), rtf=round(el / dur, 3) if dur else None,
                       peak=round(float(np.abs(x).max()) if len(x) else 0, 3))
            sf.write(f"{OUT}/wav/{k}-{lang}.wav", x, a.sample_rate, subtype="PCM_16")
            if asr and dur > 0:
                heard, ts = listen(x, a.sample_rate, lang)
                row.update(heard=heard, whisper_s=round(ts, 2), cer=round(cer(norm(SENT[lang], lang), norm(heard, lang)), 3))
        except Exception as e:
            row["error"] = traceback.format_exc()[-400:]
        res["tts"].append(row); print(json.dumps(row, ensure_ascii=False), flush=True)
    del tts

json.dump(res, open(f"{OUT}/results.json", "w"), ensure_ascii=False, indent=1)
L = ["# Voice probe", "", f"sherpa-onnx {res['sherpa_onnx']}; {res['cpu']}; 2 threads. A GitHub server's CPU, not a phone.", "",
     "Each voice speaks the test sentence; Whisper small writes it back down; CER is the character error rate between the two (lower is clearer).", "",
     "| Voice | Language | Audio s | Made in s | RTF | Whisper CER | Whisper heard |", "|---|---|---|---|---|---|---|"]
for r in res["tts"]:
    L.append(f"| {r['engine']} | {r['lang']} | {r.get('audio_s','')} | {r.get('gen_s','')} | {r.get('rtf','')} | {r.get('cer', r.get('error','')[:60].replace('|',' ').replace(chr(10),' '))} | {r.get('heard','')[:70].replace('|',' ')} |")
L += ["", "## Downloads", ""] + [f"- {k}: {v.get('bytes')} bytes, sha256 {v.get('sha256')}, unpacked {v.get('unpacked_bytes')} bytes, {v.get('error','')}" for k, v in res["archives"].items()]
L += [f"- {k}: {v.get('bytes')} bytes, sha256 {v.get('sha256')} {v.get('error','')}" for k, v in res["libs"].items()]
if res["errors"]: L += ["", "## Errors", ""] + [f"- {e[:300]}" for e in res["errors"]]
open(f"{OUT}/RESULTS.md", "w").write("\n".join(L) + "\n")
print("\n".join(L))
