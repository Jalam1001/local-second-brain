#!/usr/bin/env python3
"""Renders verification/report.json as verification/REPORT.md.  render_report.py REPORT_JSON OUT_MD [ATTRIBUTION_MD]"""
import json, sys

r = json.load(open(sys.argv[1]))
env, m, res = r["environment"], r["metrics"], r["results"]
dev = env.get("device", {})
kind = "Android emulator" if env.get("is_emulator") else "physical device"
lines = [
    "# Local Second Brain v0.1.0 verification report", "",
    f"Generated {r['generated_at']} by tools/verify/verify.py in GitHub Actions. Every result below comes from an actual run; nothing is assumed.", "",
    "## Environment", "",
    f"Test device: {kind}, model {dev.get('ro.product.model')}, Android {dev.get('ro.build.version.release')} (API {dev.get('ro.build.version.sdk')}), ABI {dev.get('ro.product.cpu.abi')}, {env.get('device_cpus')} CPU cores, {env.get('device_memory')}.",
    f"Host: {env.get('host')}, Python {env.get('python')}.",
    "",
    "Emulator results show that the app works; speed and memory figures are emulator figures and will differ on phones and tablets." if env.get("is_emulator") else "",
    "",
    "## Summary", "",
    f"{sum(x['status'] == 'PASS' for x in res)} PASS, {sum(x['status'] == 'FAIL' for x in res)} FAIL, {sum(x['status'] == 'NOT TESTED' for x in res)} NOT TESTED.", "",
    "## Measurements", "",
]
def mb(v): return f"{v / 1e6:.1f} MB" if isinstance(v, (int, float)) else "n/a"
lines += [
    f"APK size: {mb(m.get('apk_bytes'))}. Model files: {mb(m.get('model_bytes'))}, installed in {m.get('model_install_seconds')} s.",
    f"Indexing: {m.get('index_files')} files in {m.get('index_seconds')} s ({m.get('files_per_minute')} files per minute), peak app memory (PSS) {m.get('peak_pss_mb')} MB.",
    f"Database: {mb(m.get('database_bytes'))}, {m.get('chunks')} chunks, vectors {m.get('vectors')}.",
    f"Retrieval quality: top-1 correct {m.get('top1_correct')}, mean precision@5 {m.get('mean_precision_at_5')}, mean recall@10 {m.get('mean_recall_at_10')}.",
    f"Held-out queries (written after calibration, not used to tune it): top-1 correct {m.get('heldout_top1_correct')}, mean precision@5 {m.get('heldout_mean_precision_at_5')}, mean recall@10 {m.get('heldout_mean_recall_at_10')}.",
    f"Query latency (engine): median {m.get('query_ms_median')} ms, p95 {m.get('query_ms_p95')} ms; including HTTP: median {m.get('query_wall_ms_median')} ms.",
    "", "## Tests", "",
]
for x in res:
    lines += [f"### {x['id']} {x['status']}: {x['objective']}", "", f"Expected: {x['expected']}", "", f"Actual: {x['actual']}", ""]
    if x.get("evidence"):
        lines += ["Evidence: " + ", ".join(f"[{e}]({e})" for e in x["evidence"]), ""]
lines += ["## Per-query results", ""]
for qid, q in (m.get("queries") or {}).items():
    lines += [f"{qid}: top-1 relevant {q['top1_relevant']}, P@5 {q['precision_at_5']}, R@10 {q['recall_at_10']}. Top results: {', '.join(t or '?' for t in q['top'][:5])}.", ""]
open(sys.argv[2], "w").write("\n".join(lines) + "\n")
