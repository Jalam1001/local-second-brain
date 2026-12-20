#!/usr/bin/env python3
"""Pin the local language models (GGUF) to a commit and SHA-256: writes models/llm-pins.json.

  pin_llm.py pin [id ...]    resolve each repository's main branch, download each file, record size and SHA-256
                             (only the given ids; a name with * is matched against the repository's files,
                             alternatives separated by |, first match wins)
  pin_llm.py fetch OUT [id]  download what llm-pins.json pins into OUT and verify it

Standard library only. Runs on the build machine (CI), never on the phone.
"""
import fnmatch, hashlib, json, os, sys, urllib.request

MODELS = [
    # id, repository, file, license
    ("qwen2.5-1.5b-instruct-q4_k_m", "Qwen/Qwen2.5-1.5B-Instruct-GGUF", "qwen2.5-1.5b-instruct-q4_k_m.gguf", "Apache-2.0"),
    ("qwen2.5-0.5b-instruct-q4_k_m", "Qwen/Qwen2.5-0.5B-Instruct-GGUF", "qwen2.5-0.5b-instruct-q4_k_m.gguf", "Apache-2.0"),
    # Qwen3.5 4B: one model that describes pictures and writes answers. Qwen publishes no GGUF of it;
    # these are Unsloth's conversions of the official weights. The mmproj file is its image part.
    ("qwen3.5-4b-q4_k_m", "unsloth/Qwen3.5-4B-GGUF", "Qwen3.5-4B-Q4_K_M.gguf", "Apache-2.0"),
    ("qwen3.5-4b-mmproj-f16", "unsloth/Qwen3.5-4B-GGUF", "mmproj-F16.gguf", "Apache-2.0"),
    # The model library (phone test of v0.1.1): Liquid AI, OpenBMB and Google Gemma 4, files under 4 GB.
    # Probed and left out (tools/vlm-probe/results/latest.json): LFM2.5-VL 1.6B and 3B (weak descriptions),
    # MiniCPM-V 4 (very slow picture reading), Gemma 4 E4B (5 GB file).
    ("lfm3-vl-2b-q4_k_m", "LiquidAI/LFM3-VL-2B-GGUF", "*Q4_K_M.gguf", "LFM Open License v1.0"),
    ("lfm3-vl-2b-mmproj", "LiquidAI/LFM3-VL-2B-GGUF", "mmproj*F16.gguf|mmproj*Q8_0.gguf|mmproj*.gguf", "LFM Open License v1.0"),
    ("lfm3-1.7b-q4_k_m", "LiquidAI/LFM3-1.7B-GGUF", "*Q4_K_M.gguf", "LFM Open License v1.0"),
    ("minicpm-v-4.6-q4_k_m", "openbmb/MiniCPM-V-4.6-gguf", "*Q4_K_M.gguf", "Apache-2.0"),
    ("minicpm-v-4.6-mmproj", "openbmb/MiniCPM-V-4.6-gguf", "mmproj*f16.gguf|mmproj*F16.gguf|mmproj*.gguf", "Apache-2.0"),
    ("minicpm5-2b-q4_k_m", "openbmb/MiniCPM5-2B-GGUF", "*Q4_K_M.gguf", "Apache-2.0"),
    ("gemma-4-e2b-q4_k_m", "unsloth/gemma-4-E2B-it-GGUF", "*Q4_K_M.gguf", "Gemma Terms of Use"),
    ("gemma-4-e2b-mmproj", "unsloth/gemma-4-E2B-it-GGUF", "mmproj-F16.gguf|mmproj*F16.gguf|mmproj*.gguf", "Gemma Terms of Use"),
    # Translation models compared for the v0.3.0 translator (tools/translate-probe). Google's own TranslateGemma
    # repository needs a sign-in to accept its licence, so the most downloaded GGUF conversion is used.
    ("hy-mt2-1.8b-q4_k_m", "tencent/Hy-MT2-1.8B-GGUF", "Hy-MT2-1.8B-Q4_K_M.gguf", "Apache-2.0"),
    ("translategemma-4b-q4_k_m", "mradermacher/translategemma-4b-it-GGUF", "translategemma-4b-it.Q4_K_M.gguf", "Gemma Terms of Use"),
    # Popular models from other makers, pre-listed under "Popular on Hugging Face" in v0.3.0 (most downloaded GGUF
    # of each, Dec 20, tools/hf-probe); each probed with the app's llama.cpp before it is listed.
    ("llama-3.2-3b-q4_k_m", "bartowski/Llama-3.2-3B-Instruct-GGUF", "Llama-3.2-3B-Instruct-Q4_K_M.gguf", "Llama 3.2 Community License"),
    ("phi-4-mini-q4_k_m", "unsloth/Phi-4-mini-instruct-GGUF", "Phi-4-mini-instruct-Q4_K_M.gguf", "MIT"),
    ("smollm3-3b-q4_k_m", "ggml-org/SmolLM3-3B-GGUF", "SmolLM3-Q4_K_M.gguf", "Apache-2.0"),
    ("granite-4.2-3b-q4_k_m", "ibm-granite/granite-4.2-3b-GGUF", "granite-4.2-3b-Q4_K_M.gguf", "Apache-2.0"),
    ("ministral-3-3b-q4_k_m", "unsloth/Ministral-3-3B-Instruct-2512-GGUF", "Ministral-3-3B-Instruct-2512-Q4_K_M.gguf", "Apache-2.0"),
    ("ministral-3-3b-mmproj", "unsloth/Ministral-3-3B-Instruct-2512-GGUF", "mmproj-F16.gguf", "Apache-2.0"),
]


def resolve(name, listed):
    """The repository file for [name]: exact, or the first match of a | separated list of patterns (model files skip mmproj)."""
    if "*" not in name:
        return name
    files = sorted(p for p in listed if p.lower().endswith(".gguf") and "/" not in p)
    for pat in name.split("|"):
        hits = [p for p in files if fnmatch.fnmatch(p.lower(), pat.lower()) and (pat.lower().startswith("mmproj") or not p.lower().startswith("mmproj"))]
        if hits:
            return hits[0]
    raise KeyError(f"no file matches {name}: {files}")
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
        only = set(sys.argv[2:])
        out = []
        for mid, repo, name, lic in MODELS:
            if mid in old:
                out.append(old[mid]); continue
            if only and mid not in only:
                continue
            with get(f"https://huggingface.co/api/models/{repo}/revision/main") as r:
                rev = json.load(r)["sha"]
            with get(f"https://huggingface.co/api/models/{repo}/tree/{rev}") as r:
                listed = {e["path"]: e for e in json.load(r)}
            name = resolve(name, listed)
            lfs = listed[name].get("lfs") or {}
            url = f"https://huggingface.co/{repo}/resolve/{rev}/{name}"
            digest, size = download(url, f"/tmp/llm/{name}")
            if lfs.get("oid") and lfs["oid"] != digest:
                sys.exit(f"{name}: downloaded SHA-256 {digest} differs from the repository's {lfs['oid']}")
            out.append({"id": mid, "repo": repo, "revision": rev, "file": name, "url": url, "sha256": digest, "bytes": size, "license": lic})
            print(mid, rev, size, digest, flush=True)
            keep = os.environ.get("PIN_KEEP")
            if keep:
                os.makedirs(keep, exist_ok=True); os.replace(f"/tmp/llm/{name}", os.path.join(keep, name))
            else:
                os.remove(f"/tmp/llm/{name}")
        with open(PINS, "w") as f:
            json.dump({"models": out}, f, indent=2); f.write("\n")
    else:
        dest_dir = sys.argv[2]; want = set(sys.argv[3:])
        for m in json.load(open(PINS))["models"]:
            if want and m["id"] not in want:
                continue
            dest = os.path.join(dest_dir, m["file"])
            digest, size = download(m["url"], dest)
            if digest != m["sha256"] or size != m["bytes"]:
                sys.exit(f"checksum mismatch for {m['file']}")
            print("ok", m["file"], size)


if __name__ == "__main__":
    main()
