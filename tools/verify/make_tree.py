#!/usr/bin/env python3
"""A test picture like the tester's (Dec 26): a lone tree on a grassy hill at sunset with mountains, and printed words
("On-Device AI Test" and the lines under it). make_tree.py OUT.png"""
import sys
from PIL import Image, ImageDraw, ImageFont
W, H = 1080, 1440
im = Image.new("RGB", (W, H)); d = ImageDraw.Draw(im)
for y in range(H):   # sunset sky, orange to purple
    t = y / (H * 0.62)
    d.line([(0, y), (W, y)], fill=(int(250 - 90 * t), int(150 - 100 * t), int(80 + 60 * t)))
d.ellipse([620, 560, 820, 760], fill=(255, 205, 90))                                     # the sun, low
d.polygon([(0, 820), (220, 560), (430, 800), (640, 520), (900, 790), (1080, 600), (1080, 900), (0, 900)], fill=(92, 70, 110))   # mountains
d.ellipse([-300, 760, 1380, 1700], fill=(70, 120, 50))                                    # the grassy hill
d.rectangle([520, 640, 556, 860], fill=(55, 35, 25))                                      # the trunk
for box in ([380, 470, 700, 720], [430, 410, 650, 610], [350, 560, 560, 760], [520, 560, 730, 760]):
    d.ellipse(box, fill=(35, 80, 35))                                                     # the crown
big = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", 64)
small = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf", 40)
d.text((70, 60), "On-Device AI Test", fill="white", font=big)
for i, line in enumerate(["Image \u2192 Text (OCR)", "Text \u2192 Summary", "Image \u2192 Description"]):
    d.text((70, 160 + i * 56), line, fill="white", font=small)
d.text((70, 1220), "Sample Image", fill="white", font=big)
d.text((70, 1310), "This is a test for on-device AI.", fill="white", font=small)
im.save(sys.argv[1])
