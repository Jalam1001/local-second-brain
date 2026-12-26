"""Checks that a running llama-server gives WeMM embeddings for a text and a picture (1024 numbers each)."""
import base64, io, json, sys, urllib.request
from PIL import Image
U = sys.argv[1] if len(sys.argv) > 1 else "http://127.0.0.1:8090"
def post(b):
    r = urllib.request.Request(U + "/v1/embeddings", json.dumps(b).encode(), {"Content-Type": "application/json"})
    return json.load(urllib.request.urlopen(r, timeout=600))
m = json.load(urllib.request.urlopen(U + "/props")).get("media_marker") or "<__media__>"
t = post({"input": "<|im_start|>user\nA dog runs on the grass.<|im_end|>", "embd_normalize": -1})
b = io.BytesIO(); Image.new("RGB", (256, 256), "red").save(b, "PNG")
i = post({"input": {"prompt_string": "<|im_start|>user\n" + m + "<|im_end|>", "multimodal_data": [base64.b64encode(b.getvalue()).decode()]}, "embd_normalize": -1})
e = lambda r: (r["data"][0]["embedding"] if isinstance(r, dict) else r[0]["embedding"])
lt, li = len(e(t)), len(e(i)); print("text dims", lt, "picture dims", li)
sys.exit(0 if lt == 1024 and li == 1024 else 1)
