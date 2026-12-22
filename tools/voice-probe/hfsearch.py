#!/usr/bin/env python3
"""Finds the Hugging Face mirrors of the Supertonic 3 and Pocket TTS files sherpa-onnx uses, and pins them."""
import hashlib, json, os, sys, urllib.request, urllib.parse
OUT = sys.argv[1]; W = "/tmp/voice"
def get(u): return json.load(urllib.request.urlopen(u))
def sha(p):
    h = hashlib.sha256()
    with open(p, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""): h.update(b)
    return h.hexdigest()
out = {"search": {}, "pins": {}}
for q in ["supertonic", "pocket-tts", "pocket_tts"]:
    hits = []
    for author in ["csukuangfj", "csukuangfj2", "k2-fsa", None]:
        u = "https://huggingface.co/api/models?search=" + urllib.parse.quote(q) + (f"&author={author}" if author else "") + "&limit=50"
        try: hits += [m["id"] for m in get(u)]
        except Exception as e: hits.append(f"error {author}: {e!r}")
    out["search"][q] = sorted(set(hits))
print(json.dumps(out["search"], indent=1))
want = {"supertonic": ("sherpa-onnx-supertonic-3-tts-int8-2026-05-11", ["duration_predictor.int8.onnx", "text_encoder.int8.onnx", "vector_estimator.int8.onnx", "vocoder.int8.onnx", "tts.json", "unicode_indexer.bin", "voice.bin", "LICENSE"]),
        "pocket": ("sherpa-onnx-pocket-tts-int8-2026-01-26", ["lm_flow.int8.onnx", "lm_main.int8.onnx", "encoder.onnx", "decoder.int8.onnx", "text_conditioner.onnx", "vocab.json", "token_scores.json", "test_wavs/bria.wav", "LICENSE"])}
for k, (top, files) in want.items():
    arch = {f: sha(f"{W}/{top}/{f}") for f in files if os.path.exists(f"{W}/{top}/{f}")}
    cands = [r for q in out["search"] for r in out["search"][q] if not r.startswith("error") and (("supertonic" in r.lower()) if k == "supertonic" else ("pocket" in r.lower()))]
    for repo in cands:
        try:
            tree = {t["path"]: t for t in get(f"https://huggingface.co/api/models/{repo}/tree/main?recursive=true") if t.get("type") == "file"}
            rev = get(f"https://huggingface.co/api/models/{repo}")["sha"]
        except Exception as e:
            continue
        rows, ok = [], True
        for f in files:
            t = tree.get(f)
            oid = (t or {}).get("lfs", {}).get("oid") if t else None
            if t is None: ok = False; rows.append({"path": f, "missing": True}); continue
            if oid is None:
                dst = f"{W}/hf-{k}-{f.replace('/', '_')}"
                urllib.request.urlretrieve(f"https://huggingface.co/{repo}/resolve/{rev}/{f}", dst); oid = sha(dst)
            rows.append({"path": f, "bytes": t.get("size"), "sha256": oid, "same_as_release_archive": arch.get(f) == oid})
            if arch.get(f) != oid: ok = False
        out["pins"].setdefault(k, []).append({"repo": repo, "revision": rev, "all_match": ok, "files": rows})
        print(k, repo, ok, flush=True)
json.dump(out, open(f"{OUT}/hf-mirrors.json", "w"), indent=1)
