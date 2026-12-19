#!/usr/bin/env python3
"""Download the v0.1 model files into a directory and verify or record their pins.

  fetch_models.py pin   OUT_DIR   resolve 'main' to a commit, download, write models/pins.json
  fetch_models.py fetch OUT_DIR   download exactly what models/pins.json pins and verify SHA-256

Only the standard library is used. Runs in CI (the build machine), never on the phone.
"""
import hashlib, json, os, sys, urllib.request

REPOS = {
    "minilm": "Xenova/all-MiniLM-L6-v2",
    "clip": "Xenova/clip-vit-base-patch32",
    # PP-OCRv5 mobile (PaddleOCR, Apache-2.0): finds text lines, then reads them.
    "ocrdet": "PaddlePaddle/PP-OCRv5_mobile_det_onnx",
    "ocrrec": "PaddlePaddle/PP-OCRv5_mobile_rec_onnx",
}
FILES = [
    # (local path, repo key, file in repo)
    ("minilm/model.onnx", "minilm", "onnx/model_quantized.onnx"),
    ("minilm/vocab.txt", "minilm", "vocab.txt"),
    ("clip/text_model.onnx", "clip", "onnx/text_model_quantized.onnx"),
    ("clip/vision_model.onnx", "clip", "onnx/vision_model_quantized.onnx"),
    ("clip/vocab.json", "clip", "vocab.json"),
    ("clip/merges.txt", "clip", "merges.txt"),
    ("ocr/det.onnx", "ocrdet", "inference.onnx"),
    ("ocr/rec.onnx", "ocrrec", "inference.onnx"),
    ("ocr/rec.yml", "ocrrec", "inference.yml"),
]
PINS = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "models", "pins.json")


def get(url):
    req = urllib.request.Request(url, headers={"User-Agent": "local-second-brain-ci"})
    return urllib.request.urlopen(req, timeout=600)


def download(url, dest):
    os.makedirs(os.path.dirname(dest), exist_ok=True)
    h = hashlib.sha256(); n = 0
    with get(url) as r, open(dest + ".part", "wb") as f:
        while True:
            b = r.read(1 << 20)
            if not b:
                break
            f.write(b); h.update(b); n += len(b)
    os.replace(dest + ".part", dest)
    return h.hexdigest(), n


def sha(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def main():
    mode, out = sys.argv[1], sys.argv[2]
    if mode == "pin":
        # Files already pinned keep their pin; only new files are resolved and downloaded.
        old = json.load(open(PINS)) if os.path.exists(PINS) else {"repos": {}, "files": []}
        kept = {e["path"]: e for e in old["files"]}
        revs = {k: old["repos"][repo] for k, repo in REPOS.items() if repo in old["repos"]}
        for k, repo in REPOS.items():
            if k in revs:
                continue
            with get(f"https://huggingface.co/api/models/{repo}/revision/main") as r:
                revs[k] = json.load(r)["sha"]
        files = []
        for path, k, name in FILES:
            if path in kept:
                files.append(kept[path]); continue
            url = f"https://huggingface.co/{REPOS[k]}/resolve/{revs[k]}/{name}"
            digest, size = download(url, os.path.join(out, path))
            files.append({"path": path, "repo": REPOS[k], "revision": revs[k], "file": name, "url": url, "sha256": digest, "bytes": size})
            print(path, size, digest)
        os.makedirs(os.path.dirname(PINS), exist_ok=True)
        with open(PINS, "w") as f:
            json.dump({"repos": {REPOS[k]: revs[k] for k in REPOS}, "files": files}, f, indent=2)
            f.write("\n")
    else:
        pins = json.load(open(PINS))
        for e in pins["files"]:
            dest = os.path.join(out, e["path"])
            if os.path.exists(dest) and sha(dest) == e["sha256"]:
                print("cached", e["path"]); continue
            digest, size = download(e["url"], dest)
            if digest != e["sha256"] or size != e["bytes"]:
                sys.exit(f"checksum mismatch for {e['path']}: {digest} {size}")
            print("ok", e["path"], size)


if __name__ == "__main__":
    main()
