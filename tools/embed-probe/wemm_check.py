"""v0.4.0 build check: the app's own WeMM path (lsb_core embed, through tools/vlm-probe embed-probe) against llama-server,
which step 2 measured, and the raw WeMM scores of every picture question for setting the app's WeMM bounds.

  wemm_check.py DATASET QUERIES EMBED_PROBE MODEL MMPROJ SERVER_URL OUT_JSON
"""
import base64, io, json, os, subprocess, sys, time, urllib.request
import numpy as np
from PIL import Image, ImageDraw, ImageFont
DATASET, QUERIES, PROBE, MODEL, MMPROJ, URL, OUT = sys.argv[1:8]
try:
    import pillow_heif; pillow_heif.register_heif_opener()
except Exception: pass
work = "/tmp/wemm-check"; os.makedirs(work, exist_ok=True)
unit = lambda v: (lambda a: a / (np.linalg.norm(a) or 1))(np.asarray(v, np.float32))
def post(body):
    req = urllib.request.Request(URL + "/v1/embeddings", json.dumps(body).encode(), {"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=1200) as r: d = json.load(r)
    e = d["data"][0]["embedding"]; return unit(e[-1] if e and isinstance(e[0], list) else e)
with urllib.request.urlopen(URL + "/props") as r: MARK = json.load(r).get("media_marker") or "<__media__>"
WRAP = "<|im_start|>user\n{}<|im_end|>"
manifest = json.load(open(os.path.join(DATASET, "manifest.json")))
pics = {rel: os.path.join(DATASET, "files", rel) for rel, i in manifest["files"].items()
        if i["category"] == "image" and not i.get("expect_status") and rel not in set(manifest.get("hidden", []))}
page = Image.new("RGB", (900, 620), "white"); dr = ImageDraw.Draw(page)
font = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf", 44)
for i, line in enumerate(["The Rose Garden", "A short poem about a rose", "growing by the river in June"]): dr.text((50, 70 + i * 120), line, fill="black", font=font)
ROSE_PAGE = "LSBRoseTest/IMG_20240610_120000.png"; ROSE = "DCIM/Camera/IMG_20240307_101500.jpg"
full, small = {}, {}
for k, p in list(pics.items()) + [(ROSE_PAGE, page)]:
    im = (Image.open(p) if isinstance(p, str) else p); im.seek(0); im = im.convert("RGB")
    f = os.path.join(work, "full_%d.png" % len(full)); im.save(f); full[k] = f
    # as the app decodes it: halved while the short side stays at least 448
    s = 1
    while min(im.size) // (s * 2) >= 448: s *= 2
    sm = im.resize((im.width // s, im.height // s), Image.BILINEAR) if s > 1 else im
    f2 = os.path.join(work, "small_%d.png" % len(small)); sm.save(f2); small[k] = f2
q = json.load(open(QUERIES))
asks = []
for x in q["queries"]:
    rel = [r for r in x.get("relevant", []) if r in full]
    if not rel or x.get("category") not in (None, "image"): continue
    if x.get("category") is None and len(rel) < len(x.get("relevant", [])): continue
    asks.append({"id": x["id"], "text": x["text"], "relevant": rel, "acceptable": [a for a in x.get("acceptable", []) if a in full]})
for d in q.get("describe_search", []): asks.append({"id": d["id"], "text": d["text"], "relevant": [d["file"]], "acceptable": []})
for i, (f, phrase) in enumerate(q.get("findability", [])):
    if f in full: asks.append({"id": f"F{i + 1:02d}", "text": phrase, "relevant": [f], "acceptable": []})
asks += [{"id": "R1", "text": "photo of a red rose", "relevant": [ROSE], "acceptable": []}, {"id": "R2", "text": "rose", "relevant": [ROSE], "acceptable": []}]
# requests that match no test picture: where the bounds must keep everything out
for i, t in enumerate(["the Eiffel Tower", "a bicycle", "an aeroplane in the sky", "what do I have about taxes", "a snowy mountain", "a birthday cake"]):
    asks.append({"id": f"N{i + 1}", "text": t, "relevant": [], "acceptable": []})
# The app's path, all inputs in one run of the probe (the model loads once).
args = [PROBE, MODEL, MMPROJ, "256"] + ["text:" + a["text"] for a in asks] + ["image:" + full[k] for k in full] + ["image:" + small[k] for k in small]
t0 = time.time(); p = subprocess.run(args, capture_output=True, text=True); native_s = time.time() - t0
rows = [json.loads(l) for l in p.stdout.splitlines() if l.startswith("{")]
by = {r["input"]: r for r in rows}
bad = [r["input"] for r in rows if "error" in r]
def nv(key): r = by.get(key); return unit(r["vec"]) if r and "vec" in r else None
agree = {"text": [], "image_full": [], "image_app_size": []}
for a in asks:
    v = nv("text:" + a["text"]); s = post({"input": WRAP.format(a["text"]), "embd_normalize": -1})
    if v is not None: agree["text"].append(float(np.dot(v, s)))
server_img = {}
for k in full:
    b = io.BytesIO(); Image.open(full[k]).save(b, "PNG")
    server_img[k] = post({"input": {"prompt_string": WRAP.format(MARK), "multimodal_data": [base64.b64encode(b.getvalue()).decode()]}, "embd_normalize": -1})
    v = nv("image:" + full[k]); w = nv("image:" + small[k])
    if v is not None: agree["image_full"].append(float(np.dot(v, server_img[k])))
    if w is not None: agree["image_app_size"].append(float(np.dot(w, server_img[k])))
def evaluate(img):
    out = {}
    for a in asks:
        qv = nv("text:" + a["text"])
        if qv is None: continue
        sc = {k: round(float(np.dot(qv, img[k])), 4) for k in img if img[k] is not None}
        ranked = sorted(sc, key=lambda k: -sc[k])
        out[a["id"]] = {"text": a["text"], "relevant": a["relevant"], "acceptable": a["acceptable"], "top1": ranked[0] in a["relevant"] if a["relevant"] else None,
                        "top3": ranked[:3], "scores": sc}
    rel = [o for o in out.values() if o["relevant"]]
    return {"top1_correct": sum(1 for o in rel if o["top1"]), "questions": len(rel), "per_question": out}
app_img = {k: nv("image:" + small[k]) for k in small}
res = {"native_errors": bad, "native_seconds_total": round(native_s, 1), "inputs": len(rows),
       "agreement_min": {k: round(min(v), 5) if v else None for k, v in agree.items()},
       "agreement_mean": {k: round(sum(v) / len(v), 5) if v else None for k, v in agree.items()},
       "image_tokens": sorted({r.get("image_tokens") for r in rows if r.get("image_tokens")}),
       "app_path": evaluate(app_img), "server_path": evaluate(server_img),
       "native_ms_median": {"text": int(np.median([r["ms"] for r in rows if r["input"].startswith("text:") and "ms" in r])),
                            "image": int(np.median([r["ms"] for r in rows if r["input"].startswith("image:") and "ms" in r]))}}
json.dump(res, open(OUT, "w"), indent=1)
print(json.dumps({k: v for k, v in res.items() if k not in ("app_path", "server_path")}, indent=1))
print("app path top1", res["app_path"]["top1_correct"], "/", res["app_path"]["questions"], "| server path", res["server_path"]["top1_correct"])
print(p.stderr[-2000:])
