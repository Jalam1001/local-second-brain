#!/usr/bin/env python3
"""Reference outputs from the Python stack (transformers tokenizers and image
processor + onnxruntime) for the exact model files the app uses. The JVM test
ModelParityTest checks that the app's own Kotlin tokenizers, preprocessing and
encoders produce the same numbers.

  reference.py MODELS_DIR OUT_DIR
"""
import json, os, sys
import numpy as np
import onnxruntime as ort
from PIL import Image
from transformers import BertTokenizer, CLIPImageProcessor, CLIPTokenizer

models, out = sys.argv[1], sys.argv[2]
os.makedirs(os.path.join(out, "images"), exist_ok=True)

TEXTS = [
    "Find everything I have about neural networks",
    "Backpropagation computes gradients layer by layer; ReLU, softmax & dropout!",
    "Carl Jung's archetypes and the collective unconscious (1959).",
    "Café naïve résumé — Ünïcödé text, 日本語 and emoji 🙂",
    "electronic circuit boards",
    "screenshots containing programming code",
    "",
    "a" * 3000,
]

def minilm(texts):
    tok = BertTokenizer(os.path.join(models, "minilm/vocab.txt"), do_lower_case=True)
    sess = ort.InferenceSession(os.path.join(models, "minilm/model.onnx"))
    ids, embs = [], []
    for t in texts:
        enc = tok(t, truncation=True, max_length=256, return_tensors="np")
        feeds = {}
        for i in sess.get_inputs():
            feeds[i.name] = enc[i.name].astype(np.int64) if i.name in enc else np.zeros_like(enc["input_ids"], dtype=np.int64)
        h = sess.run(None, feeds)[0]
        m = enc["attention_mask"][..., None].astype(np.float32)
        v = (h * m).sum(1) / np.maximum(m.sum(1), 1e-9)
        v = v[0] / np.linalg.norm(v[0])
        ids.append(enc["input_ids"][0].tolist()); embs.append(v.tolist())
    return ids, embs

def clip_text(texts):
    # With ftfy installed the slow CLIPTokenizer follows OpenAI's original cleaning and regex, which is what
    # the Kotlin tokenizer implements. Without ftfy it falls back to BERT's BasicTokenizer and splits CJK characters.
    import ftfy  # noqa: F401  (fail loudly if missing)
    tok = CLIPTokenizer(os.path.join(models, "clip/vocab.json"), os.path.join(models, "clip/merges.txt"))
    sess = ort.InferenceSession(os.path.join(models, "clip/text_model.onnx"))
    names = [i.name for i in sess.get_inputs()]
    outs = [o.name for o in sess.get_outputs()]
    ids, embs = [], []
    for t in texts:
        enc = tok(t, truncation=True, max_length=77, return_tensors="np")
        feeds = {n: enc[n].astype(np.int64) for n in names}
        res = dict(zip(outs, sess.run(None, feeds)))
        e = res.get("text_embeds", list(res.values())[0])[0]
        ids.append(enc["input_ids"][0].tolist()); embs.append((e / np.linalg.norm(e)).tolist())
    return ids, embs, names

def images():
    rng = np.random.default_rng(7)
    made = []
    x = np.linspace(0, 255, 400)
    grad = np.stack([np.tile(x, (300, 1)), np.tile(x[::-1], (300, 1)), np.full((300, 400), 90.0)], -1).astype(np.uint8)
    made.append(("gradient_400x300.png", grad))
    cb = (np.indices((257, 513)).sum(0) // 16 % 2 * 255).astype(np.uint8)
    made.append(("checker_513x257.png", np.stack([cb, 255 - cb, cb // 2], -1)))
    made.append(("noise_224x640.png", rng.integers(0, 256, (640, 224, 3), dtype=np.uint8)))
    made.append(("small_37x53.png", rng.integers(0, 256, (53, 37, 3), dtype=np.uint8)))
    paths = []
    for name, arr in made:
        p = os.path.join(out, "images", name)
        Image.fromarray(arr, "RGB").save(p)
        paths.append(p)
    return paths

def clip_images(paths):
    proc = CLIPImageProcessor(do_resize=True, size={"shortest_edge": 224}, resample=3, do_center_crop=True,
                              crop_size={"height": 224, "width": 224}, do_rescale=True, rescale_factor=1 / 255,
                              do_normalize=True, image_mean=[0.48145466, 0.4578275, 0.40821073],
                              image_std=[0.26862954, 0.26130258, 0.27577711], do_convert_rgb=True)
    sess = ort.InferenceSession(os.path.join(models, "clip/vision_model.onnx"))
    outs = [o.name for o in sess.get_outputs()]
    res_all = []
    for p in paths:
        pv = proc(images=Image.open(p), return_tensors="np")["pixel_values"].astype(np.float32)
        res = dict(zip(outs, sess.run(None, {sess.get_inputs()[0].name: pv})))
        e = res.get("image_embeds", list(res.values())[0])[0]
        res_all.append({"file": os.path.basename(p), "pixel_sum": float(pv.sum()), "pixel_abs_sum": float(np.abs(pv).sum()),
                        "pixel_sample": pv[0, :, 100, 90:110].tolist(), "embedding": (e / np.linalg.norm(e)).tolist()})
    return res_all

if __name__ == "__main__":
    mids, membs = minilm(TEXTS)
    cids, cembs, cnames = clip_text(TEXTS)
    imgs = clip_images(images())
    json.dump({"texts": TEXTS, "minilm_ids": mids, "minilm_embeddings": membs, "clip_ids": cids,
               "clip_text_embeddings": cembs, "clip_text_inputs": cnames, "images": imgs},
              open(os.path.join(out, "reference.json"), "w"))
    print("reference written:", len(TEXTS), "texts,", len(imgs), "images; clip text inputs", cnames)
