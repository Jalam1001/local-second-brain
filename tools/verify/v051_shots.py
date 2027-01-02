#!/usr/bin/env python3
"""v0.5.1 on the emulator, before the full suite: Tables and formulas (DT-OCR-1.0 beside PP-OCRv5), as drawn on Jan 2.
Runs check V67 of verify.py as it stands there, after installing the APK and the search models (PP-OCRv5 among them).
Results: OUTDIR/v051_result.json, screenshots in OUTDIR/screenshots. v051_shots.py APK OUTDIR"""
import importlib.util, json, os, sys, textwrap, time

apk, out = sys.argv[1:3]
here = os.path.dirname(os.path.abspath(__file__))
sys.argv = [os.path.join(here, "verify.py"), apk, "-", "-", out]
spec = importlib.util.spec_from_file_location("verify", os.path.join(here, "verify.py"))
v = importlib.util.module_from_spec(spec); spec.loader.exec_module(v)
src = open(os.path.join(here, "verify.py")).read()
a = src.index("    def v67():"); b = src.index('    check("V67"', a)
body = textwrap.dedent(src[a:b])
try:
    v.log(v.adb("install", "-r", "-g", apk, check=False)[-200:])
    v.sh(f"appops set {v.PKG} MANAGE_EXTERNAL_STORAGE allow", check=False)
    v.wake(); v.launch(); v.wait_api(120)
    v.api("POST", "/models/download")
    t0 = time.time()
    while time.time() - t0 < 1800:
        _, m = v.api("GET", "/models")
        if isinstance(m, dict) and not (m.get("install") or {}).get("running"): break
        time.sleep(5)
    ns = vars(v); exec(body, ns)
    v.check("V67", "Tables and formulas with DT-OCR-1.0", "works as drawn", ns["v67"])
finally:
    json.dump({"results": v.results, "metrics": v.metrics}, open(os.path.join(out, "v051_result.json"), "w"), indent=1, ensure_ascii=False)
    open(os.path.join(out, "v051_log.txt"), "w").write("\n".join(v.log_lines))
    import shutil, glob
    for f in glob.glob(os.path.join(out, "screenshots", "*")): shutil.copy(f, out)   # the ui-shots branch keeps the top folder only
    for r in v.results: print(r["status"], r["id"], r["actual"][:3000])
