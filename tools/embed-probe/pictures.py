"""v0.4.0 step 2: WeMM-Embedding-Omni 0.9B as an optional picture-search model, next to CLIP ViT-B/32.

Pictures only (the tester, Dec 26: "we get an alternative to what we have as CLIP. That's it").
Embeds every picture of the verification dataset with both models, asks the picture questions the
emulator suite asks, and scores the rankings the same way for both. Nothing in the app changes.

  pictures.py DATASET QUERIES SCORES_JSON CLIP_DIR WEMM_URL OUT_JSON
"""
import base64, io, json, math, os, resource, sys, time, urllib.request
import numpy as np
from PIL import Image, ImageDraw, ImageFont

DATASET, QUERIES, SCORES, CLIP_DIR, URL, OUT = sys.argv[1:7]
try:
    import pillow_heif; pillow_heif.register_heif_opener()
except Exception:
    pass

def rgb(p):
    im = Image.open(p) if isinstance(p, str) else p
    im.seek(0); return im.convert("RGB")

# ---------------------------------------------------------------- CLIP, as the app runs it (int8 ONNX, same files)
import onnxruntime as ort
from transformers import CLIPTokenizer, CLIPImageProcessor
so = ort.SessionOptions(); so.intra_op_num_threads = 4
tv = ort.InferenceSession(os.path.join(CLIP_DIR, "text_model.onnx"), so)
vv = ort.InferenceSession(os.path.join(CLIP_DIR, "vision_model.onnx"), so)
tok = CLIPTokenizer(os.path.join(CLIP_DIR, "vocab.json"), os.path.join(CLIP_DIR, "merges.txt"))
proc = CLIPImageProcessor(size={"shortest_edge": 224}, crop_size={"height": 224, "width": 224}, do_center_crop=True,
                          image_mean=[0.48145466, 0.4578275, 0.40821073], image_std=[0.26862954, 0.26130258, 0.27577711], resample=3)
T = {"clip_image_ms": [], "clip_text_ms": [], "wemm_image_ms": [], "wemm_text_ms": []}

def unit(v):
    v = np.asarray(v, dtype=np.float32); return v / (np.linalg.norm(v) or 1.0)

def pick(outs, sess, key):
    names = [o.name for o in sess.get_outputs()]
    for n, o in zip(names, outs):
        if key in n: return o
    return outs[0]

def clip_text(texts):
    t0 = time.time()
    enc = tok(texts, padding="max_length", max_length=77, truncation=True, return_tensors="np")
    feed = {}
    for i in tv.get_inputs():
        feed[i.name] = enc["attention_mask"].astype(np.int64) if "mask" in i.name else enc["input_ids"].astype(np.int64)
    out = pick(tv.run(None, feed), tv, "text_embeds")
    T["clip_text_ms"].append((time.time() - t0) * 1000)
    return [unit(x) for x in out]

def clip_query(subject, phrase):
    a, b = clip_text([phrase, subject])  # the app averages the visual phrase and the bare subject
    return unit((a + b) / 2)

def clip_image(im):
    t0 = time.time()
    px = proc(images=rgb(im), return_tensors="np")["pixel_values"].astype(np.float32)
    out = pick(vv.run(None, {vv.get_inputs()[0].name: px}), vv, "image_embeds")
    T["clip_image_ms"].append((time.time() - t0) * 1000)
    return unit(out[0])

# ---------------------------------------------------------------- WeMM through llama-server
def post(body, timeout=1200):
    req = urllib.request.Request(URL + "/v1/embeddings", json.dumps(body).encode(), {"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=timeout) as r: return json.load(r)
def vec(r):
    d = r["data"][0]["embedding"] if isinstance(r, dict) else r[0]["embedding"]
    return d[-1] if d and isinstance(d[0], list) else d
with urllib.request.urlopen(URL + "/props", timeout=60) as r: PROPS = json.load(r)
MARK = PROPS.get("media_marker") or "<__media__>"
WRAP = "<|im_start|>user\n{}<|im_end|>"
def wemm_text(t):
    t0 = time.time(); v = vec(post({"input": WRAP.format(t), "embd_normalize": -1})); T["wemm_text_ms"].append((time.time() - t0) * 1000); return np.asarray(v, np.float32)
def wemm_image(im):
    b = io.BytesIO(); rgb(im).save(b, "PNG")
    t0 = time.time(); v = vec(post({"input": {"prompt_string": WRAP.format(MARK), "multimodal_data": [base64.b64encode(b.getvalue()).decode()]}, "embd_normalize": -1}))
    T["wemm_image_ms"].append((time.time() - t0) * 1000); return np.asarray(v, np.float32)

# ---------------------------------------------------------------- the pictures
manifest = json.load(open(os.path.join(DATASET, "manifest.json")))
pics = {}
for rel, info in manifest["files"].items():
    if info["category"] == "image" and not info.get("expect_status") and rel not in set(manifest.get("hidden", [])):
        pics[rel] = os.path.join(DATASET, "files", rel)
page = Image.new("RGB", (900, 620), "white"); dr = ImageDraw.Draw(page)
font = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf", 44)
for i, line in enumerate(["The Rose Garden", "A short poem about a rose", "growing by the river in June"]):
    dr.text((50, 70 + i * 120), line, fill="black", font=font)
ROSE_PAGE = "LSBRoseTest/IMG_20240610_120000.png"; pics[ROSE_PAGE] = page   # V40: a printed page about a rose, not a rose
ROSE = "DCIM/Camera/IMG_20240307_101500.jpg"

C, W = {}, {}
for k, p in pics.items():
    C[k] = clip_image(p); W[k] = wemm_image(p); print("embedded", k, flush=True)

scores = json.load(open(SCORES))
qfile = json.load(open(QUERIES))
asks = []   # (id, text, relevant pictures, acceptable, clip subject, clip phrase)
for q in qfile["queries"]:
    rel = [r for r in q.get("relevant", []) if r in pics]
    if not rel or (q.get("category") not in (None, "image")): continue
    if q.get("category") is None and len(rel) < len(q.get("relevant", [])): continue   # mixed questions are not picture questions
    s = scores.get(q["id"], {})
    asks.append((q["id"], q["text"], rel, [a for a in q.get("acceptable", []) if a in pics], s.get("subject", q["text"]), s.get("visual_phrase", "a photo of " + q["text"])))
for d in qfile.get("describe_search", []):
    asks.append((d["id"], d["text"], [d["file"]], [], d["text"], "a photo of " + d["text"]))
for i, (f, phrase) in enumerate(qfile.get("findability", [])):
    if f in pics: asks.append((f"F{i + 1:02d}", phrase, [f], [], phrase, phrase))
asks.append(("R1", "photo of a red rose", [ROSE], [], "red rose", "a photo of a red rose"))
asks.append(("R2", "rose", [ROSE], [], "rose", "a photo of a rose"))

def evaluate(model, dim=None):
    out = {}
    for qid, text, rel, acc, subj, phrase in asks:
        if model == "clip":
            qv = clip_query(subj, phrase); vecs = C
        else:
            qv = wemm_text(text); vecs = W
        cut = (lambda v: unit(v[:dim])) if dim else unit
        q = cut(qv)
        ranked = sorted(((float(np.dot(q, cut(v))), k) for k, v in vecs.items()), reverse=True)
        names = [k for _, k in ranked]
        wrong = [s for s, k in ranked if k not in rel and k not in acc]
        out[qid] = {"text": text, "relevant": rel, "top3": names[:3], "top1": names[0] in rel,
                    "recall": round(len([n for n in names[:len(rel)] if n in rel]) / len(rel), 3),
                    "clean": min(s for s, k in ranked if k in rel) > (max(wrong) if wrong else -9),
                    "rose_page_rank": names.index(ROSE_PAGE) + 1,
                    "best_minus_next": round(ranked[0][0] - ranked[1][0], 3)}
    v = list(out.values())
    summ = {"questions": len(v), "top1_correct": sum(x["top1"] for x in v), "relevant_above_every_wrong_picture": sum(x["clean"] for x in v),
            "mean_recall": round(sum(x["recall"] for x in v) / len(v), 3)}
    return {"summary": summ, "per_question": out}

res = {"clip": evaluate("clip"), "wemm_1024": evaluate("wemm"), "wemm_256": evaluate("wemm", 256)}
# Sanity: our CLIP runs the app's files; compare with the app's own scores from the emulator run.
agree = []
for qid, text, rel, acc, subj, phrase in asks:
    s = scores.get(qid)
    if not s: continue
    app = {f["location"].split("/LSBTest/")[-1]: f["visual"] for f in s.get("files", []) if f.get("visual") is not None}
    qv = clip_query(subj, phrase)
    mine = {k: float(np.dot(qv, C[k])) for k in app if k in C}
    if len(mine) > 3:
        agree.append(round(float(np.corrcoef([app[k] for k in mine], [mine[k] for k in mine])[0, 1]), 3))
med = lambda xs: round(sorted(xs)[len(xs) // 2]) if xs else None
out = {"pictures": len(pics), "questions": len(asks), "results": res,
       "clip_agreement_with_app_scores": {"pearson_per_question": agree},
       "native_speed_ms_median": {k: med(v) for k, v in T.items()}, "native_counts": {k: len(v) for k, v in T.items()},
       "host_cpus": os.cpu_count(), "python_peak_rss_mb": round(resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024)}
json.dump(out, open(OUT, "w"), indent=1)
print(json.dumps({k: v["summary"] for k, v in res.items()}, indent=1)); print(out["native_speed_ms_median"], agree)
for qid in [a[0] for a in asks]:
    print(qid, "CLIP", res["clip"]["per_question"][qid]["top1"], res["clip"]["per_question"][qid]["top3"][:2], "| WeMM", res["wemm_1024"]["per_question"][qid]["top1"], res["wemm_1024"]["per_question"][qid]["top3"][:2])
