"""Copies the dataset's pictures for the emulator: originals for the app, PNG copies for llama-server."""
import json, os, shutil, sys
from PIL import Image
import pillow_heif; pillow_heif.register_heif_opener()
d, w = os.path.expanduser(sys.argv[1]), sys.argv[2]
m = json.load(open(d + "/manifest.json"))
for rel, info in m["files"].items():
    if info["category"] == "image" and not info.get("expect_status") and rel not in set(m.get("hidden", [])):
        src = os.path.join(d, "files", rel); n = rel.replace("/", "_")
        shutil.copy(src, os.path.join(w, "pics", n))
        im = Image.open(src); im.seek(0); im.convert("RGB").save(os.path.join(w, "pics_png", os.path.splitext(n)[0] + ".png"))
print(len(os.listdir(os.path.join(w, "pics"))), "pictures")
