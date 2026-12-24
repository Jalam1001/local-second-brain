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


def tab(name):
    for _ in range(6):
        if tap(ui(), f"tab_{name}"): return True
        time.sleep(2)
    return False


def tour(tag, apk, models_card):
    """A fresh install, as a new person meets it: Folders without and with file access, the models page, Chat, Translate."""
    adb("uninstall", PKG)
    print(adb("install", "-g", apk))
    sh(f"am start -W -n {PKG}/io.github.jalam1001.lsb.app.MainActivity"); time.sleep(6)
    tab("folders"); time.sleep(2); top(); shot(f"{tag}_folders_no_access")
    sh(f"appops set {PKG} MANAGE_EXTERNAL_STORAGE allow")
    sh(f"am force-stop {PKG}"); sh(f"am start -W -n {PKG}/io.github.jalam1001.lsb.app.MainActivity"); time.sleep(6)
    tab("folders"); time.sleep(2); top(); shot(f"{tag}_folders_access")
    swipe(); shot(f"{tag}_folders_access_2")
    tab("setup"); time.sleep(2)
    for card in models_card: open_card(card)
    top(); shot(f"{tag}_setup_1")
    for i in range(2, 6): swipe(); shot(f"{tag}_setup_{i}")
    x = ui()
    if tap(x, "llm_menu"): time.sleep(1); shot(f"{tag}_setup_list")
    tab("chat"); time.sleep(2); shot(f"{tag}_chat_empty")
    if tap(ui(), "mode_translate"):
        time.sleep(1.5); shot(f"{tag}_translate")
        x = ui()
        if tap(x, "tr_model"): time.sleep(1.5); shot(f"{tag}_translate_menu"); sh("input keyevent 4")


tour("before", old, ("answer", "advice", "hf"))
tour("after", new, ("answer",))
print("done")
