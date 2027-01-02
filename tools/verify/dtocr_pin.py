#!/usr/bin/env python3
"""v0.5.1: the DT-OCR check of Jan 1 again, with the ready-made GGUF files the app downloads (bartowski/DT-OCR-1.0-GGUF,
Q8_0 and the f16 picture part) in place of our own conversion: pins their commit, size and SHA-256, and reads the test
pages with them through the app's own native code, on this machine and on the emulator. dtocr_pin.py APK OUTDIR"""
import os, runpy, sys
os.environ["DTOCR_SOURCE"] = "bartowski"
runpy.run_path(os.path.join(os.path.dirname(os.path.abspath(__file__)), "dtocr_probe.py"), run_name="__main__")
