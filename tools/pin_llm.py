#!/usr/bin/env python3
"""Pin the local language models (GGUF) to a commit and SHA-256: writes models/llm-pins.json.

  pin_llm.py pin             resolve each repository's main branch, download each file, record size and SHA-256
  pin_llm.py fetch OUT [id]  download what llm-pins.json pins into OUT and verify it

Standard library only. Runs on the build machine (CI), never on the phone.
"""
import hashlib, json, os, sys, urllib.request

MODELS = [
    # id, repository, file, license
    ("qwen2.5-1.5b-instruct-q4_k_m", "Qwen/Qwen2.5-1.5B-Instruct-GGUF", "qwen2.5-1.5b-instruct-q4_k_m.gguf", "Apache-2.0"),
    ("qwen2.5-0.5b-instruct-q4_k_m", "Qwen/Qwen2.5-0.5B-Instruct-GGUF", "qwen2.5-0.5b-instruct-q4_k_m.gguf", "Apache-2.0"),
    # Qwen3.5 4B: one model that describes pictures and writes answers. Qwen publishes no GGUF of it;
    # these are Unsloth's conversions of the official weights. The mmproj file is its image part.
    ("qwen3.5-4b-q4_k_m", "unsloth/Qwen3.5-4B-GGUF", "Qwen3.5-4B-Q4_K_M.gguf", "Apache-2.0"),
    ("qwen3.5-4b-mmproj-f16", "unsloth/Qwen3.5-4B-GGUF", "mmproj-F16.gguf", "Apache-2.0"),
]
PINS = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "models", "llm-pins.json")


def get(url):
    return urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "local-second-brain-ci"}), timeout=600)


def download(url, dest):
    os.makedirs(os.path.dirname(os.path.abspath(dest)), exist_ok=True)
    h = hashlib.sha256(); n = 0
    with get(url) as r, open(dest + ".part", "wb") as f:
        for b in iter(lambda: r.read(1 << 20), b""):
            f.write(b); h.update(b); n += len(b)
    os.replace(dest + ".part", dest)
    return h.hexdigest(), n


def main():
    mode = sys.argv[1]
    if mode == "pin":
        # Models already pinned keep their pin; only new ones are resolved and downloaded.
        old = {m["id"]: m for m in json.load(open(PINS))["models"]} if os.path.exists(PINS) else {}
        out = []
        for mid, repo, name, lic in MODELS:
            if mid in old:
                out.append(old[mid]); continue
            with get(f"https://huggingface.co/api/models/{repo}/revision/main") as r:
                rev = json.load(r)["sha"]
            with get(f"https://huggingface.co/api/models/{repo}/tree/{rev}") as r:
                listed = {e["path"]: e for e in json.load(r)}
            lfs = listed[name].get("lfs") or {}
            url = f"https://huggingface.co/{repo}/resolve/{rev}/{name}"
            digest, size = download(url, f"/tmp/llm/{name}")
            if lfs.get("oid") and lfs["oid"] != digest:
                sys.exit(f"{name}: downloaded SHA-256 {digest} differs from the repository's {lfs['oid']}")
            out.append({"id": mid, "repo": repo, "revision": rev, "file": name, "url": url, "sha256": digest, "bytes": size, "license": lic})
            print(mid, rev, size, digest, flush=True)
            os.remove(f"/tmp/llm/{name}")
        with open(PINS, "w") as f:
            json.dump({"models": out}, f, indent=2); f.write("\n")
    else:
        dest_dir = sys.argv[2]; want = sys.argv[3] if len(sys.argv) > 3 else None
        for m in json.load(open(PINS))["models"]:
            if want and m["id"] != want:
                continue
            dest = os.path.join(dest_dir, m["file"])
            digest, size = download(m["url"], dest)
            if digest != m["sha256"] or size != m["bytes"]:
                sys.exit(f"checksum mismatch for {m['file']}")
            print("ok", m["file"], size)


if __name__ == "__main__":
    main()
