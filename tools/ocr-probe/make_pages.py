#!/usr/bin/env python3
"""Test pages for the DT-OCR-1.0 check (Jan 1, 2027), with the exact text of every part.
make_pages.py OUTDIR
Writes at 200 dots per inch, A4 width (1654 px):
  page_text.png      a heading and three paragraphs of plain text
  page_photo.jpg     the same page as a phone photo: turned 1.2 degrees, blurred, uneven light, noise, JPEG
  page_lowres.jpg    that photo at half the size (about 100 dots per inch), JPEG quality 45
  page_table.png     a ruled invoice table and a table without lines
  page_formula.png   five formulas
  page_mixed.png     heading, paragraph, table, formula and paragraph on one page
Also crops/ (each part alone, as a layout model would cut it, PPM and PNG) and truth.json:
  {"pages": {name: {"file", "regions": [ids]}}, "regions": [{"id", "page", "task", "box", "truth"}]}
  truth is the text for text, a list of rows of cells for tables, and LaTeX for formulas."""
import io, json, os, sys
import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageFont
import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt

out = sys.argv[1]
os.makedirs(f"{out}/crops", exist_ok=True)
W, H = 1654, 2339
M = 140  # page margin
FD = "/usr/share/fonts/truetype/dejavu/"
serif = ImageFont.truetype(FD + "DejaVuSerif.ttf", 30)
serif_b = ImageFont.truetype(FD + "DejaVuSerif-Bold.ttf", 44)
sans = ImageFont.truetype(FD + "DejaVuSans.ttf", 28)
sans_b = ImageFont.truetype(FD + "DejaVuSans-Bold.ttf", 28)
regions, pages = [], {}

PARAS = [
    "The small greenhouse behind the library was built in 1987 from recycled window frames. It holds about forty "
    "tomato plants in summer and a row of citrus trees that are moved inside before the first frost. Volunteers "
    "water the beds every morning at seven and write the soil temperature in a notebook kept by the door.",
    "In March the heater failed twice. The repair cost 245.80 dollars, and the club agreed to replace the old "
    "thermostat with a digital one that sends a warning when the air drops below 8 degrees Celsius. The new unit "
    "was fitted on 15 March and has worked without trouble since then.",
    "Next year the club plans to add a rain barrel, a second bench for seedlings and a shade cloth for July. "
    "Anyone who wants to help can sign the sheet at the front desk or write to the garden committee.",
]


def wrap(d, text, font, width):
    lines, cur = [], ""
    for w in text.split():
        t = (cur + " " + w).strip()
        if d.textlength(t, font=font) <= width: cur = t
        else: lines.append(cur); cur = w
    if cur: lines.append(cur)
    return lines


def text_block(d, x, y, text, font, width, gap=1.45):
    """Draws wrapped text; returns the box and the bottom."""
    lines = wrap(d, text, font, width)
    lh = int(font.size * gap)
    for i, ln in enumerate(lines): d.text((x, y + i * lh), ln, fill="black", font=font)
    return [x, y, x + width, y + len(lines) * lh], y + len(lines) * lh


def add(page, task, box, truth, pad=12):
    rid = f"{page}_{len([r for r in regions if r['page'] == page]) + 1}_{task}"
    regions.append({"id": rid, "page": page, "task": task, "box": [box[0] - pad, box[1] - pad, box[2] + pad, box[3] + pad], "truth": truth})
    return rid


def table(d, x, y, rows, ruled, widths, font, head_font, rh=58):
    top = y
    for ri, row in enumerate(rows):
        cx = x
        for ci, cell in enumerate(row):
            f = head_font if ri == 0 else font
            tw = d.textlength(cell, font=f)
            tx = cx + 14 if ci == 0 else cx + widths[ci] - 14 - tw  # first column left, numbers right
            d.text((tx, y + (rh - f.size) // 2 - 2), cell, fill="black", font=f)
            cx += widths[ci]
        y += rh
    if ruled:
        for i in range(len(rows) + 1): d.line([(x, top + i * rh), (x + sum(widths), top + i * rh)], fill="black", width=2)
        cx = x
        for wdt in [0] + widths:
            cx += wdt; d.line([(cx, top), (cx, y)], fill="black", width=2)
    else:
        d.line([(x, top + rh), (x + sum(widths), top + rh)], fill="black", width=2)
    return [x, top, x + sum(widths), y], y


def formula_img(tex, size=30):
    fig = plt.figure(figsize=(0.01, 0.01), dpi=200)
    fig.text(0, 0, "$" + tex.replace(r"\frac", r"\dfrac") + "$", fontsize=size * 72 / 200 * 1.0 * 1.15, math_fontfamily="cm")
    buf = io.BytesIO()
    fig.savefig(buf, dpi=200, bbox_inches="tight", pad_inches=0.02, facecolor="white")
    plt.close(fig)
    return Image.open(io.BytesIO(buf.getvalue())).convert("RGB")


def new_page():
    img = Image.new("RGB", (W, H), "white")
    return img, ImageDraw.Draw(img)


def save_page(name, img, ids, ext="png"):
    fn = f"{name}.{ext}"
    if ext == "jpg": img.save(f"{out}/{fn}", quality=55)
    else: img.save(f"{out}/{fn}")
    pages[name] = {"file": fn, "regions": ids}


# 1. plain text
img, d = new_page()
ids = []
d.text((M, M), "Greenhouse Notes", fill="black", font=serif_b)
ids.append(add("page_text", "text", [M, M, M + int(d.textlength("Greenhouse Notes", font=serif_b)), M + 52], "Greenhouse Notes"))
y = M + 110
for p in PARAS:
    box, y = text_block(d, M, y, p, serif, W - 2 * M)
    ids.append(add("page_text", "text", box, p)); y += 40
save_page("page_text", img, ids)
text_page = img

# 2. the same page as a phone photo (the crops of the photo use the same boxes, slightly larger)
ph = text_page.rotate(1.2, resample=Image.BICUBIC, expand=False, fillcolor=(235, 232, 225))
a = np.asarray(ph).astype(np.float32)
yy, xx = np.mgrid[0:H, 0:W]
light = 0.80 + 0.22 * (xx / W) * (1 - 0.35 * yy / H)  # darker at the left and bottom
a = a * light[..., None] * np.array([1.0, 0.97, 0.90])
a += np.random.default_rng(7).normal(0, 7, a.shape)
ph = Image.fromarray(np.clip(a, 0, 255).astype(np.uint8)).filter(ImageFilter.GaussianBlur(1.3))
ids = []
for r in [r for r in regions if r["page"] == "page_text"]:
    b = r["box"]
    ids.append(add("page_photo", "text", [b[0], b[1] - 14, b[2], b[3] + 14], r["truth"]))
save_page("page_photo", ph, ids, "jpg")

# 2b. the photo at half the size, as a quick or distant phone picture (about 100 dots per inch)
lo = ph.resize((W // 2, H // 2), Image.LANCZOS)
ids = []
for r in [r for r in regions if r["page"] == "page_photo"]:
    b = r["box"]
    regions.append({"id": f"page_lowres_{len(ids) + 1}_text", "page": "page_lowres", "task": "text", "box": [v // 2 for v in b], "truth": r["truth"]})
    ids.append(regions[-1]["id"])
lo.save(f"{out}/page_lowres.jpg", quality=45)
pages["page_lowres"] = {"file": "page_lowres.jpg", "regions": ids}

# 3. tables
img, d = new_page()
ids = []
d.text((M, M), "Invoice 2024-117", fill="black", font=serif_b)
inv = [["Item", "Qty", "Unit price", "Total"],
       ["Heater repair", "1", "245.80", "245.80"],
       ["Digital thermostat", "1", "89.99", "89.99"],
       ["Tomato seedlings", "40", "1.25", "50.00"],
       ["Shade cloth, 3 m", "2", "18.40", "36.80"],
       ["Rain barrel", "1", "64.00", "64.00"],
       ["Total due", "", "", "486.59"]]
box, y = table(d, M, M + 110, inv, True, [560, 180, 300, 300], sans, sans_b)
ids.append(add("page_table", "table", box, inv))
d.text((M, y + 90), "Watering schedule", fill="black", font=serif_b)
sched = [["Day", "Time", "Volunteer"],
         ["Monday", "7:00", "Rosa"],
         ["Wednesday", "7:30", "Imran"],
         ["Friday", "7:00", "Dana"],
         ["Sunday", "9:15", "Lee"]]
box, y = table(d, M, y + 200, sched, False, [400, 260, 400], sans, sans_b)
ids.append(add("page_table", "table", box, sched))
save_page("page_table", img, ids)

# 4. formulas
FORMULAS = [
    r"x = \frac{-b \pm \sqrt{b^2 - 4ac}}{2a}",
    r"\int_{-\infty}^{\infty} e^{-x^2}\,dx = \sqrt{\pi}",
    r"\sum_{n=1}^{\infty} \frac{1}{n^2} = \frac{\pi^2}{6}",
    r"P(A \mid B) = \frac{P(B \mid A)\,P(A)}{P(B)}",
    r"f'(x) = \lim_{h \to 0} \frac{f(x+h) - f(x)}{h}",
]
img, d = new_page()
ids = []
d.text((M, M), "Five formulas", fill="black", font=serif_b)
y = M + 140
for tex in FORMULAS:
    fi = formula_img(tex, 42)
    x = (W - fi.width) // 2
    img.paste(fi, (x, y))
    ids.append(add("page_formula", "formula", [x, y, x + fi.width, y + fi.height], tex))
    y += fi.height + 120
save_page("page_formula", img, ids)

# 5. a mixed page
img, d = new_page()
ids = []
d.text((M, M), "Club report for March", fill="black", font=serif_b)
ids.append(add("page_mixed", "text", [M, M, M + int(d.textlength("Club report for March", font=serif_b)), M + 52], "Club report for March"))
box, y = text_block(d, M, M + 110, PARAS[1], serif, W - 2 * M)
ids.append(add("page_mixed", "text", box, PARAS[1]))
small = [["Cost", "Amount", "Paid"], ["Heater repair", "245.80", "Yes"], ["Thermostat", "89.99", "Yes"], ["Seedlings", "50.00", "No"]]
box, y = table(d, M, y + 60, small, True, [520, 300, 240], sans, sans_b)
ids.append(add("page_mixed", "table", box, small))
fi = formula_img(r"\bar{t} = \frac{1}{n}\sum_{i=1}^{n} t_i", 42)
x = (W - fi.width) // 2
img.paste(fi, (x, y + 70))
ids.append(add("page_mixed", "formula", [x, y + 70, x + fi.width, y + 70 + fi.height], r"\bar{t} = \frac{1}{n}\sum_{i=1}^{n} t_i"))
box, y = text_block(d, M, y + 70 + fi.height + 70, PARAS[2], serif, W - 2 * M)
ids.append(add("page_mixed", "text", box, PARAS[2]))
save_page("page_mixed", img, ids)

# crops
for r in regions:
    src = Image.open(f"{out}/{pages[r['page']]['file']}").convert("RGB")
    b = [max(0, r["box"][0]), max(0, r["box"][1]), min(W, r["box"][2]), min(H, r["box"][3])]
    c = src.crop(b)
    c.save(f"{out}/crops/{r['id']}.png"); c.save(f"{out}/crops/{r['id']}.ppm")
for name, p in pages.items():
    Image.open(f"{out}/{p['file']}").convert("RGB").save(f"{out}/{name}.ppm")
json.dump({"pages": pages, "regions": regions}, open(f"{out}/truth.json", "w"), indent=1)
print(len(pages), "pages,", len(regions), "parts")
