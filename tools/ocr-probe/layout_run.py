#!/usr/bin/env python3
"""DT-OCR check (Jan 1, 2027): runs PP-DocLayoutV4, the layout model DT-OCR's own pipeline uses, on the test pages
with PaddleX on this machine's processor, the way DT-OCR's layout/detector.py sets it up for a processor (2 threads,
no MKL-DNN, threshold 0.25), then tries to turn it into an ONNX file, the format the app's text reader uses.
layout_run.py MODEL_DIR PAGES_DIR OUT.json  (run in its own Python environment with paddlepaddle 3.3.0 and paddlex 3.8.0)"""
import glob, json, os, subprocess, sys, time

model_dir, pages_dir, out = sys.argv[1:4]
os.environ["PADDLE_PDX_DISABLE_MODEL_SOURCE_CHECK"] = "True"
res = {"pages": {}, "errors": []}
try:
    import paddle, paddlex
    res["paddle"] = paddle.__version__; res["paddlex"] = paddlex.__version__
    t0 = time.time()
    model = paddlex.create_model(model_name="PP-DocLayoutV4", model_dir=model_dir, device="cpu", threshold=0.25, cpu_threads=2, enable_mkldnn=False)
    res["load_s"] = round(time.time() - t0, 2)
    for p in sorted(glob.glob(f"{pages_dir}/page_*.png") + glob.glob(f"{pages_dir}/page_*.jpg")):
        t0 = time.time()
        r = next(iter(model.predict([p], batch_size=1, threshold=0.25, layout_shape_mode="auto")))
        s = time.time() - t0
        boxes = [{"label": b["label"], "score": round(float(b["score"]), 3), "box": [round(float(v)) for v in b["coordinate"][:4]]} for b in r["boxes"]]
        res["pages"][os.path.basename(p).split(".")[0]] = {"seconds": round(s, 2), "boxes": boxes}
        print(os.path.basename(p), round(s, 2), "s", [(b["label"], b["score"]) for b in boxes], flush=True)
except Exception as e:
    import traceback; res["errors"].append(traceback.format_exc()); print(traceback.format_exc())
# ONNX: can the layout model be carried in the app's ONNX Runtime?
try:
    onnx = os.path.join(os.path.dirname(out), "pp_doclayoutv4.onnx")
    r = subprocess.run(["paddle2onnx", "--model_dir", model_dir, "--model_filename", "inference.json", "--params_filename", "inference.pdiparams",
                        "--save_file", onnx, "--opset_version", "17"], capture_output=True, text=True, timeout=1800)
    res["onnx_convert"] = {"code": r.returncode, "tail": (r.stdout + r.stderr)[-1500:]}
    if r.returncode == 0 and os.path.exists(onnx):
        res["onnx_bytes"] = os.path.getsize(onnx)
        import onnxruntime as ort
        s = ort.InferenceSession(onnx, providers=["CPUExecutionProvider"])
        res["onnx_inputs"] = [(i.name, i.shape, i.type) for i in s.get_inputs()]
        res["onnx_outputs"] = [(o.name, o.shape, o.type) for o in s.get_outputs()]
        res["onnx_loads"] = True
except Exception as e:
    import traceback; res["errors"].append("onnx: " + traceback.format_exc())
res["model_files"] = {os.path.basename(f): os.path.getsize(f) for f in glob.glob(f"{model_dir}/*")}
json.dump(res, open(out, "w"), indent=1)
