#!/usr/bin/env python3
"""Renders verification/report.json as verification/REPORT.md.  render_report.py REPORT_JSON OUT_MD [ATTRIBUTION_MD]"""
import json, sys

r = json.load(open(sys.argv[1]))
env, m, res = r["environment"], r["metrics"], r["results"]
dev = env.get("device", {})
kind = "Android emulator" if env.get("is_emulator") else "physical device"
lines = [
    f"# Local Second Brain {r.get('app_version') or env.get('app_version') or ''} verification report".replace("  ", " "), "",
    f"Generated {r['generated_at']} by tools/verify/verify.py in GitHub Actions. Every result below comes from an actual run; nothing is assumed.", "",
    "## Environment", "",
    f"Test device: {kind}, model {dev.get('ro.product.model')}, Android {dev.get('ro.build.version.release')} (API {dev.get('ro.build.version.sdk')}), ABI {dev.get('ro.product.cpu.abi')}, {env.get('device_cpus')} CPU cores, {env.get('device_memory')}.",
    f"Host: {env.get('host')}, Python {env.get('python')}.",
    "",
    "Emulator results show that the app works; speed and memory figures are emulator figures and will differ on phones and tablets." if env.get("is_emulator") else "",
    (f"System \"isn't responding\" dialogs closed during the run (other apps, not Second Brain): {', '.join(env['system_dialogs'])}. They come from the emulator's two CPU cores being busy while the answer model writes." if env.get("system_dialogs") else ""),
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
    f"Knowledge-base coverage (V23), files found by their topic with their location, by kind: {m.get('findability_by_category')}.",
    f"Local language model: {m.get('llm_model')}, {mb(m.get('llm_bytes'))}, downloaded and verified in {m.get('llm_install_seconds')} s; loaded in {m.get('llm_load_ms')} ms with {m.get('llm_threads')} threads.",
    f"Pictures described while indexing (V30): {m.get('described')} of {m.get('describe_total')} ({m.get('describe_failed')} failed), {m.get('describe_seconds_per_picture')} s per picture, {m.get('describe_seconds_total')} s in total (not counted in the indexing speed above).",
    f"Answers written by the model (V24): median {m.get('llm_answer_seconds_median')} s per answer including retrieval, prompt median {m.get('llm_prompt_tokens_median')} tokens, prompt reading {m.get('llm_prefill_tokens_per_s_median')} tokens/s, writing {m.get('llm_output_tokens_per_s_median')} tokens/s, peak app memory (PSS) while writing {m.get('llm_peak_pss_mb')} MB.",
    "", "## Tests", "",
]
for x in res:
    lines += [f"### {x['id']} {x['status']}: {x['objective']}", "", f"Expected: {x['expected']}", "", f"Actual: {x['actual']}", ""]
    if x.get("evidence"):
        lines += ["Evidence: " + ", ".join(f"[{e}]({e})" for e in x["evidence"]), ""]
if m.get("ocr"):
    lines += ["## Text read from pictures and scanned pages (V29)", ""]
    for x in m["ocr"]:
        lines += [f"{x['id']} \"{x['query']}\": first result {x['top']}; {x['ocr_passages']} OCR passages; read: \"{x['text']}\"" + (f"; missing {x['missing']}" if x['missing'] else ""), ""]
if m.get("descriptions"):
    lines += ["## Picture descriptions written on the device (V30)", "", "Each description exactly as the model wrote it.", ""]
    for x in m["descriptions"]:
        lines += [f"{x['file']}: \"{x['description']}\" (expected one of {', '.join(x['expected_any'])}; matched {', '.join(x['matched']) or 'none'})", ""]
    for x in m.get("describe_searches") or []:
        lines += [f"{x['id']} \"{x['query']}\" (Images filter): first result {x['top']}", ""]
if m.get("mixed"):
    lines += ["## Answers across mixed file types (V31)", ""]
    for x in m["mixed"]:
        if x.get("first_worded"): lines += [f"{x['id']}: {x['first_worded']}.", ""]
        lines += [f"{x['id']} \"{x['question']}\" ({x.get('seconds')} s, {x.get('prompt_tokens')} prompt tokens, {x.get('output_tokens')} answer tokens)", "",
                  "> " + (x.get("answer") or "").replace("\n", "\n> "), "", f"Cited: {', '.join(c or '?' for c in x.get('cited') or []) or 'none'}.", ""]
if m.get("light_model"):
    lm = m["light_model"]
    lines += ["## Lighter answer model (V32)", "", f"{lm['model']} answered R01 in {lm['seconds']} s, citing {', '.join(c or '?' for c in lm.get('cited') or []) or 'nothing'}:", "",
              "> " + (lm.get("answer") or "").replace("\n", "\n> "), ""]
if m.get("bench"):
    b = m["bench"]
    lines += ["## Test bench (V35)", "", f"Run {b.get('report')} took {b.get('seconds')} s (LFM3-VL 2B download {b.get('download_seconds')} s).", ""]
    for x in b.get("summary") or []:
        lines += [f"{x.get('model')}: loaded {x.get('loaded')}, {x.get('answers')} of {x.get('answers_asked')} answered, median {x.get('answer_ms_median')} ms, "
                  f"{x.get('output_tokens_per_s_median')} tokens/s, {x.get('descriptions')} pictures at {x.get('describe_ms_median')} ms, peak {x.get('peak_memory_mb')} MB.", ""]
    for x in b.get("answers") or []:
        lines += [f"{x['model']} answer ({x['ms']} ms, {x['tps']} tokens/s):", "", "> " + (x.get("text") or "").replace("\n", "\n> "), ""]
    for x in b.get("descriptions") or []:
        lines += [f"{x['model']} description ({x['ms']} ms):", "", "> " + (x.get("text") or ""), ""]
lines += ["## Per-query results", ""]
for qid, q in (m.get("queries") or {}).items():
    lines += [f"{qid}: top-1 relevant {q['top1_relevant']}, P@5 {q['precision_at_5']}, R@10 {q['recall_at_10']}. Top results: {', '.join(t or '?' for t in q['top'][:5])}.", ""]
if m.get("rag"):
    lines += ["## Answers written by the local language model", "", "Each answer is shown exactly as the model wrote it. [n] refers to result n of the same query; the cited files are listed after it.", ""]
    for x in m["rag"]:
        if x.get("first_worded"): lines += [f"{x['id']} was reworded after an earlier run. First wording: {x['first_worded']}.", ""]
        lines += [f"{x['id']} \"{x['question']}\" ({x.get('seconds')} s, {x.get('prompt_tokens')} prompt tokens, {x.get('output_tokens')} answer tokens)", "",
                  "> " + (x.get("answer") or "").replace("\n", "\n> "), "", f"Cited: {', '.join(c or '?' for c in x.get('cited') or []) or 'none'}" + ("" if x.get("cited_by_model") or not x.get("citations_added_by_app") else " (numbers added by the app, the model wrote none)") + ".", ""]
    for x in m.get("rag_not_found") or []:
        lines += [f"{x['id']} not found: {x.get('answer')}", ""]
if m.get("findability"):
    lines += ["## Every file and where it was found (V23)", ""]
    for row in m["findability"]:
        lines += [f"{row['file']}: \"{row['query']}\" -> " + (f"rank {row['rank']}, at {row['location']}" if row["rank"] else "NOT FOUND in the top 10"), ""]
if m.get("known_limits"):
    lines += ["## Known limitations seen in this run (not pass/fail checks)", ""]
    for k in m["known_limits"]:
        lines += [f"{k['id']} \"{k['text']}\": found {k.get('found') or 'nothing'}. {k['note']}", ""]
lines += ["## Still to check on the physical devices", "",
    "These need the real hardware (Samsung Galaxy Tab A9 8 GB, OnePlus 8 Pro 12 GB, Samsung Galaxy S26 12 GB) and were not tested here:", "",
    "D1 NOT TESTED: install the release APK on each device and confirm it opens (arm64-v8a build; the emulator ran the x86_64 build of the same APK).",
    "D2 NOT TESTED: indexing speed, peak memory and battery use on each device with a real collection of several thousand files.",
    "D3 NOT TESTED: query latency on each device (the emulator used the host CPU through hardware virtualisation).",
    "D4 NOT TESTED: background indexing with the screen off and the vendor battery optimisation (Samsung One UI, OxygenOS) left at its defaults.",
    "D5 NOT TESTED: photos from the device cameras (real HEIC files from Samsung, Motion Photos) and files on an SD card on the Tab A9.",
    "D6 NOT TESTED: the large-text interface at each device's own font size and display size settings.",
    "D7 NOT TESTED: model download over the device's own Wi-Fi, and import from a folder.",
    "D8 NOT TESTED: speed and memory of the local language models on each device (arm64 build with dot-product instructions; the emulator figures above are from an x86_64 build on a server CPU without AVX2), and whether the 1.5B model fits comfortably next to other apps on the 8 GB Tab A9.",
    "D9 NOT TESTED: Qwen3.5 4B on the 12 GB phones: time to describe one photo, time per answer, peak memory, heat and battery use while describing a large photo library, and whether Android stops the app in the background while it describes.",
    "D10 NOT TESTED: text reading (OCR) on real camera photos of paper (curved pages, shadows, glare), real phone screenshots in other languages, and real scanned PDFs from a scanner app.", ""]
open(sys.argv[2], "w").write("\n".join(lines) + "\n")
