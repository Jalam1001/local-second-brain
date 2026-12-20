#!/usr/bin/env python3
"""Scores the translation probe: chrF++ against NTREX-128 references, whether each reply is in the
right script, whether the check sentence names Friday, speed and memory. Writes results/latest.json
and results/RESULTS.md.

  score.py IN_DIR OUT_DIR      IN_DIR holds items-MODEL.json, probe-MODEL.jsonl and stderr-tail-MODEL.txt
"""
import glob, json, os, re, statistics, sys, time
import unicodedata

import sacrebleu

DAY = {"es": ["viernes"], "zh": ["星期五", "周五", "礼拜五", "週五"], "hi": ["शुक्रवार"], "ar": ["الجمعة", "جمعة"], "fr": ["vendredi"],
       "pt": ["sexta"], "ru": ["пятниц"], "ja": ["金曜"], "de": ["freitag"], "ko": ["금요일"]}
SCRIPT = {"zh": "CJK", "ja": "JA", "ko": "HANGUL", "ru": "CYRILLIC", "ar": "ARABIC", "hi": "DEVANAGARI"}
NAMES = {"en": "English", "es": "Spanish", "zh": "Chinese", "hi": "Hindi", "ar": "Arabic", "fr": "French", "pt": "Portuguese",
         "ru": "Russian", "ja": "Japanese", "de": "German", "ko": "Korean"}


def script_share(text, lang):
    letters = [ch for ch in text if ch.isalpha()]
    if not letters:
        return 0.0
    def ok(ch):
        n = unicodedata.name(ch, "")
        if lang in ("en", "es", "fr", "pt", "de"):
            return "LATIN" in n
        if lang == "ja":
            return "HIRAGANA" in n or "KATAKANA" in n or "CJK" in n
        if lang == "zh":
            return "CJK" in n
        return SCRIPT[lang] in n
    return sum(ok(c) for c in letters) / len(letters)


def clean(reply):
    r = re.sub(r"(?s)<think>.*?</think>", "", reply).strip()
    return r.strip().strip('"').strip()


def main():
    src, out = sys.argv[1], sys.argv[2]
    os.makedirs(out, exist_ok=True)
    results = {}
    for items_path in sorted(glob.glob(os.path.join(src, "items-*.json"))):
        model = re.sub(r"^items-|\.json$", "", os.path.basename(items_path))
        meta = json.load(open(items_path))
        probe = os.path.join(src, f"probe-{model}.jsonl")
        lines = [json.loads(l) for l in open(probe, encoding="utf-8", errors="replace") if l.strip().startswith("{")] if os.path.exists(probe) else []
        by_file = {os.path.basename(l["mode"]): l for l in lines if l.get("mode", "").endswith(".txt")}
        prompt = next((l["reply"] for l in lines if l.get("mode") == "prompt"), None)
        tail_p = os.path.join(src, f"stderr-tail-{model}.txt")
        tail = open(tail_p, errors="replace").read() if os.path.exists(tail_p) else ""
        rss = re.search(r"Maximum resident set size \(kbytes\): (\d+)", tail)
        dirs, day, tps, rows = {}, {}, [], []
        for it in meta["items"]:
            l = by_file.get(it["file"])
            reply = clean(l["reply"]) if l and l.get("ok") else None
            if l and l.get("ok") and l.get("generate_ms", 0) > 0 and l.get("output_tokens", 0) > 2:
                tps.append(l["output_tokens"] * 1000.0 / l["generate_ms"])
            row = {"dir": it["dir"], "line": it["line"], "source": it["source"], "reference": it["reference"], "reply": reply,
                   "output_tokens": l.get("output_tokens") if l else None, "generate_ms": l.get("generate_ms") if l else None,
                   "prefill_ms": l.get("prefill_ms") if l else None}
            if it["dir"].startswith("day-"):
                row["names_friday"] = bool(reply) and any(w in reply.lower() for w in DAY[it["tgt"]])
                row["right_script"] = bool(reply) and script_share(reply, it["tgt"]) >= 0.6
                day[it["tgt"]] = row
            else:
                dirs.setdefault(it["dir"], []).append(row)
                row["right_script"] = bool(reply) and script_share(reply, it["tgt"]) >= 0.6
            rows.append(row)
        per_dir = {}
        for d, rs in dirs.items():
            hyp = [r["reply"] or "" for r in rs]
            ref = [r["reference"] for r in rs]
            tgt = d.split("-")[1]
            chrf = sacrebleu.corpus_chrf(hyp, [ref], word_order=2).score
            per_dir[d] = {"chrf": round(chrf, 1), "answered": sum(r["reply"] is not None for r in rs), "of": len(rs),
                          "right_script": sum(r["right_script"] for r in rs), "target": tgt}
        en_x = [v["chrf"] for k, v in per_dir.items() if k.startswith("en-")]
        x_en = [v["chrf"] for k, v in per_dir.items() if k.endswith("-en")]
        results[model] = {
            "scored_at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
            "loaded": bool(lines) and any(l.get("ok") for l in lines if l.get("mode", "").endswith(".txt")),
            "answered": sum(1 for r in rows if r["reply"] is not None), "of": len(rows),
            "chrf_en_to_x": round(statistics.mean(en_x), 1) if en_x else None,
            "chrf_x_to_en": round(statistics.mean(x_en), 1) if x_en else None,
            "per_direction": per_dir,
            "friday_named": sum(1 for v in day.values() if v["names_friday"]), "friday_of": len(day),
            "tokens_per_s_median": round(statistics.median(tps), 1) if tps else None,
            "peak_rss_mb": int(rss.group(1)) // 1024 if rss else None,
            "elapsed": (re.search(r"Elapsed \(wall clock\) time \(h:mm:ss or m:ss\): (\S+)", tail) or [None, None])[1],
            "file_bytes": meta.get("file_bytes"), "file": meta.get("file"), "repo": meta.get("repo"), "kind": meta.get("kind"),
            "system": meta.get("system"), "first_prompt": prompt, "day": day, "rows": rows,
            "log_tail": tail[-1500:] if not lines else "",
        }
    json.dump(results, open(os.path.join(out, "latest.json"), "w"), ensure_ascii=False, indent=1)

    md = ["# Translation model comparison (v0.3.0)", "",
          "Run in GitHub Actions on a 4-core x86 machine with the app's own native core (tools/vlm-probe, llama.cpp as pinned in the app), "
          "greedy decoding, 4 threads. Speed and memory are figures for that machine, not for a phone.",
          "", "Test sentences: 10 sentences from NTREX-128 (news, CC BY-SA 4.0, Microsoft) in each direction, English to each language and back, "
          "scored with chrF++ (sacrebleu; 0 to 100, higher is closer to the human translation), plus one check sentence of our own "
          "(\"The meeting is on Friday at three in the afternoon.\") that must name Friday in the target language.", ""]
    order = sorted(results, key=lambda m: -(results[m]["chrf_en_to_x"] or 0))
    md.append("| | " + " | ".join(order) + " |")
    md.append("|---|" + "---|" * len(order))
    def row(label, f):
        md.append(f"| {label} | " + " | ".join(str(f(results[m])) for m in order) + " |")
    row("Loads and translates", lambda r: "yes" if r["loaded"] else "NO")
    row("Replies", lambda r: f'{r["answered"]} of {r["of"]}')
    row("chrF++ English to others", lambda r: r["chrf_en_to_x"])
    row("chrF++ others to English", lambda r: r["chrf_x_to_en"])
    row("Check sentence names Friday", lambda r: f'{r["friday_named"]} of {r["friday_of"]}')
    row("Tokens per second (CI CPU)", lambda r: r["tokens_per_s_median"])
    row("Peak memory MB (CI)", lambda r: r["peak_rss_mb"])
    row("File GB", lambda r: round(r["file_bytes"] / 1e9, 2) if r.get("file_bytes") else "")
    md += ["", "chrF++ by direction:", "", "| direction | " + " | ".join(order) + " |", "|---|" + "---|" * len(order)]
    for c in ["es", "zh", "hi", "ar", "fr", "pt", "ru", "ja", "de", "ko"]:
        for d in (f"en-{c}", f"{c}-en"):
            md.append(f"| {d} | " + " | ".join(str(results[m]["per_direction"].get(d, {}).get("chrf", "")) for m in order) + " |")
    md += ["", "Check sentence replies:", ""]
    for m in order:
        md.append(f"{m}:")
        for c, v in results[m]["day"].items():
            md.append(f"- {NAMES[c]}: {v['reply']} ({'names Friday' if v['names_friday'] else 'NO Friday'})")
        md.append("")
    open(os.path.join(out, "RESULTS.md"), "w").write("\n".join(md) + "\n")
    print("\n".join(md[:30]))


if __name__ == "__main__":
    main()
