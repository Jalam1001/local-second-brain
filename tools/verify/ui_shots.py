#!/usr/bin/env python3
"""Screenshots of Setup's model page, for the tester to compare: the released build first, then this build installed
over it. Nothing is downloaded. ui_shots.py OLD.apk NEW.apk OUTDIR"""
import os, re, subprocess, sys, time

PKG = "io.github.jalam1001.lsb"
old, new, out = sys.argv[1:4]
os.makedirs(out, exist_ok=True)


def adb(*a, binary=False):
    r = subprocess.run(["adb", *a], capture_output=True, timeout=600)
    return r.stdout if binary else r.stdout.decode(errors="replace")


def sh(c):
    return adb("shell", c)


def ui():
    for _ in range(5):
        sh("rm -f /sdcard/ui.xml"); sh("uiautomator dump /sdcard/ui.xml")
        x = adb("exec-out", "cat", "/sdcard/ui.xml")
        if "<hierarchy" in x: return x
        time.sleep(2)
    return ""


def tap(xml, rid):
    m = re.search(r'resource-id="' + re.escape(rid) + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
    if not m: return False
    x1, y1, x2, y2 = map(int, m.groups()); sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}"); time.sleep(1.5); return True


def shot(name):
    open(os.path.join(out, name + ".png"), "wb").write(adb("exec-out", "screencap", "-p", binary=True)); print("shot", name, flush=True)


def swipe(n=1):
    for _ in range(n): sh("input swipe 540 1700 540 900 500"); time.sleep(1.2)


def top():
    for _ in range(8): sh("input swipe 540 700 540 1900 300")
    time.sleep(1)


def start(apk):
    print(adb("install", "-r", "-g", apk))
    sh(f"appops set {PKG} MANAGE_EXTERNAL_STORAGE allow")
    sh(f"am force-stop {PKG}"); sh(f"am start -W -n {PKG}/io.github.jalam1001.lsb.app.MainActivity"); time.sleep(6)
    for _ in range(10):
        if tap(ui(), "tab_setup"): break
        time.sleep(2)
    time.sleep(2)


def open_card(card):
    """Finds a folded Setup card and opens it."""
    top()
    for _ in range(10):
        x = ui()
        if tap(x, f"folded_{card}"): return True
        if f'resource-id="unfolded_{card}"' in x: return True
        swipe()
    return False


for c in ("svc power stayon true", "settings put system screen_off_timeout 1800000", "input keyevent KEYCODE_WAKEUP", "wm dismiss-keyguard"):
    sh(c)
# Before: v0.3.2, the answer model, the recommendation and Hugging Face as three cards.
start(old)
for card in ("answer", "advice", "hf"): open_card(card)
top(); shot("before_1")
for i in range(2, 7): swipe(); shot(f"before_{i}")
# After: this build, installed over it, the one Answer models card.
start(new)
open_card("answer"); time.sleep(1)
x = ui()
m = re.search(r'resource-id="fold_answer"[^>]*bounds="\[\d+,(\d+)\]', x)
if m and int(m.group(1)) > 400: sh(f"input swipe 540 {int(m.group(1))} 540 300 600"); time.sleep(1.2)
shot("after_1")
x = ui()
if not tap(x, "llm_menu"):
    swipe(); tap(ui(), "llm_menu")
for i in range(2, 9): shot(f"after_{i}"); swipe()
print("done")
