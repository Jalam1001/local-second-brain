#!/usr/bin/env python3
"""Renders docs/*.md and verification/REPORT.md into a small static site.  build_site.py DOCS VERIFICATION OUT"""
import os, re, shutil, sys
import markdown

docs, ver, out = sys.argv[1:4]
os.makedirs(out, exist_ok=True)
pages = [("index", "Home"), ("user-guide", "User guide"), ("installation", "Installation"), ("api", "REST API"),
         ("architecture", "Architecture"), ("model-selection", "Models"), ("research", "Research"),
         ("verification", "Verification report"), ("benchmarks", "Benchmarks"), ("limitations", "Limitations"),
         ("roadmap", "Roadmap"), ("PRD", "PRD")]
CSS = """body{font:19px/1.6 system-ui,sans-serif;max-width:52rem;margin:0 auto;padding:1rem;color:#1b1b1b;background:#fff}
nav{display:flex;flex-wrap:wrap;gap:.4rem 1rem;padding:.6rem 0 1rem;border-bottom:1px solid #ddd;margin-bottom:1rem}
nav a{text-decoration:none}a{color:#0b57d0}code,pre{font-size:16px;background:#f3f3f3;border-radius:4px}
pre{padding:.7rem;overflow-x:auto}h1{font-size:1.8rem}img{max-width:100%}
.install{margin:1.4rem 0}.btn{display:inline-block;background:#3f51b5;color:#fff;padding:.8rem 1.3rem;border-radius:12px;font-weight:600;text-decoration:none}
.btn:hover{background:#303f9f}
@media(prefers-color-scheme:dark){body{background:#121212;color:#e6e6e6}code,pre{background:#222}a{color:#8ab4f8}.btn{background:#7986cb;color:#0d0d1a}nav{border-color:#333}}"""

def src(name):
    if name == "verification":
        return os.path.join(ver, "REPORT.md")
    return os.path.join(docs, name + ".md")

nav = "".join(f'<a href="{n}.html">{t}</a>' for n, t in pages if os.path.exists(src(n)))
for name, title in pages:
    path = src(name)
    if not os.path.exists(path):
        continue
    text = open(path, encoding="utf-8").read()
    text = re.sub(r"\(([\w-]+)\.md\)", r"(\1.html)", text)
    text = text.replace("](../verification/)", "](verification.html)").replace("(PRD.md)", "(PRD.html)")
    body = markdown.markdown(text, extensions=["fenced_code", "tables"])
    with open(os.path.join(out, name + ".html"), "w", encoding="utf-8") as f:
        f.write(f'<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">'
                f'<title>{title} - Local Second Brain</title><style>{CSS}</style><nav>{nav}</nav><main>{body}</main></html>')
# Evidence files linked from the report (screenshots, logs, report.json) sit next to verification.html.
if os.path.isdir(ver):
    for item in os.listdir(ver):
        s, d = os.path.join(ver, item), os.path.join(out, item)
        if os.path.isdir(s):
            shutil.copytree(s, d, dirs_exist_ok=True)
        elif not item.endswith(".md"):
            shutil.copy2(s, d)
# The landing page (docs/site/index.html, with its pictures) takes the place of the rendered index.md.
landing = os.path.join(docs, "site")
if os.path.isdir(landing):
    shutil.copytree(landing, out, dirs_exist_ok=True)
print("site:", sorted(os.listdir(out)))
