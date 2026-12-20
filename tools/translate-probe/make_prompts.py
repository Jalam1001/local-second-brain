#!/usr/bin/env python3
"""Writes one prompt file per test sentence and direction for a translation model.

  make_prompts.py KIND DATA_DIR OUT_DIR [GGUF]

KIND is general (Qwen, the app's own prompt), hy (Hy-MT2's documented prompt) or translategemma
(the prompt that TranslateGemma's own chat template writes, rendered from the GGUF file).
DATA_DIR holds NTREX-128 files (newstest2019-src.eng.txt and newstest2019-ref.LANG.txt).
Writes OUT_DIR/NNN.txt and OUT_DIR/items.json (direction, source, reference).
"""
import json, os, sys

LANGS = [  # code, English name, NTREX file code(s), Hy-MT2 Chinese name
    ("en", "English", ["eng"], "英语"),
    ("es", "Spanish", ["spa"], "西班牙语"),
    ("zh", "Chinese", ["zho-CN", "zho"], "中文"),
    ("hi", "Hindi", ["hin"], "印地语"),
    ("ar", "Arabic", ["arb", "ara"], "阿拉伯语"),
    ("fr", "French", ["fra"], "法语"),
    ("pt", "Portuguese", ["por", "por-BR", "por-PT"], "葡萄牙语"),
    ("ru", "Russian", ["rus"], "俄语"),
    ("ja", "Japanese", ["jpn"], "日语"),
    ("de", "German", ["deu"], "德语"),
    ("ko", "Korean", ["kor"], "韩语"),
]
NAME = {c: n for c, n, _, _ in LANGS}
CN = {c: z for c, _, _, z in LANGS}
PICK = [0, 200, 400, 600, 800, 1000, 1200, 1400, 1600, 1800]  # spread over the 1997 lines
# Our own check sentence: every translation must name the day (expected words in score.py).
DAY = "The meeting is on Friday at three in the afternoon."

GENERAL_SYSTEM = "You are a translator. Translate the user's text faithfully, keeping its meaning and tone. Write only the translation."


def general(src, tgt, text):
    return f"Translate this text from {NAME[src]} to {NAME[tgt]}. Write only the {NAME[tgt]} translation.\n\n{text}"


def hy(src, tgt, text):
    # Model page: Chinese prompt when Chinese is involved, English prompt otherwise; full language names.
    if src == "zh" or tgt == "zh":
        return f"将以下文本翻译为{CN[tgt]}，注意只需要输出翻译后的结果，不要额外解释：\n\n{text}"
    return f"Translate the following text into {NAME[tgt]}. Note that you should only output the translated result without any additional explanation:\n\n{text}"


def gemma_renderer(gguf_path):
    from gguf import GGUFReader
    import jinja2
    r = GGUFReader(gguf_path)
    f = r.fields["tokenizer.chat_template"]
    tmpl = bytes(f.parts[f.data[0]]).decode("utf-8")
    env = jinja2.Environment(trim_blocks=True, lstrip_blocks=True)
    env.globals["raise_exception"] = lambda m: (_ for _ in ()).throw(ValueError(m))
    t = env.from_string(tmpl)

    def render(src, tgt, text):
        out = t.render(messages=[{"role": "user", "content": [{"type": "text", "source_lang_code": src, "target_lang_code": tgt, "text": text}]}],
                       add_generation_prompt=True, bos_token="<bos>")
        # The app's llama.cpp wraps the user turn in Gemma's markers itself, so only the turn's text is kept.
        a = out.index("<start_of_turn>user\n") + len("<start_of_turn>user\n")
        b = out.index("<end_of_turn>", a)
        return out[a:b]
    return render, tmpl


def ntrex(data, codes):
    for c in codes:
        for name in (f"newstest2019-ref.{c}.txt", f"newstest2019-src.{c}.txt"):
            p = os.path.join(data, name)
            if os.path.exists(p):
                return [l.rstrip("\n") for l in open(p, encoding="utf-8")]
    raise SystemExit(f"no NTREX file for {codes}")


def main():
    kind, data, out = sys.argv[1], sys.argv[2], sys.argv[3]
    os.makedirs(out, exist_ok=True)
    lines = {c: ntrex(data, codes) for c, _, codes, _ in LANGS}
    fmt = {"general": general, "hy": hy}.get(kind)
    meta = {}
    if kind == "translategemma":
        fmt, tmpl = gemma_renderer(sys.argv[4])
        meta["template"] = tmpl[:4000]
    items = []
    for c, *_ in LANGS[1:]:
        for i in PICK:
            items.append({"dir": f"en-{c}", "src": "en", "tgt": c, "line": i, "source": lines["en"][i], "reference": lines[c][i]})
        for i in PICK:
            items.append({"dir": f"{c}-en", "src": c, "tgt": "en", "line": i, "source": lines[c][i], "reference": lines["en"][i]})
        items.append({"dir": f"day-{c}", "src": "en", "tgt": c, "line": -1, "source": DAY, "reference": ""})
    for n, it in enumerate(items):
        it["file"] = f"{n:04d}.txt"
        it["prompt"] = fmt(it["src"], it["tgt"], it["source"])
        open(os.path.join(out, it["file"]), "w", encoding="utf-8").write(it["prompt"])
    json.dump({"kind": kind, "system": GENERAL_SYSTEM if kind == "general" else "", "items": items, **meta}, open(os.path.join(out, "items.json"), "w"), ensure_ascii=False, indent=1)
    print(kind, len(items), "prompts; first:", items[0]["prompt"][:400])


if __name__ == "__main__":
    main()
