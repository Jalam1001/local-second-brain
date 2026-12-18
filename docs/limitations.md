# Known limitations in v0.1.0

No OCR: text that exists only as pixels (scanned PDFs, screenshots of code, photos of whiteboards) is not read. Such pictures are still found by their visual content.

No speech recognition: audio and video are searched by tags and by sidecar transcript or subtitle files, not by what is said.

The written answer comes from a small local model (Qwen2.5 1.5B, or 0.5B). It answers only from the few files retrieved for the question (at most six), so it cannot count or survey your whole collection, and if retrieval misses a file the answer misses it too. Small models can still misread a passage or overstate it; every claim carries a [n] citation so you can check the quoted passage underneath. The 1.5B model does not always write those numbers itself; then the app adds them by matching words and says so under the answer. Writing an answer takes noticeably longer than searching; on phones it is expected to take tens of seconds, and the emulator figures in the verification report are not phone figures. The model download is about 1.1 GB.

Word forms: the small text model can treat different forms of a word as different topics. "Which apps do I have for scientific calculations?" finds nothing in the test collection, because the calculator packages say "calculator", while "calculator apps" finds both. Rephrasing with the noun usually helps.

English first: all-MiniLM-L6-v2 and CLIP ViT-B/32 work best with English queries and content.

Follow-up questions are limited to asking where the previous results are stored; narrowing or comparing earlier results needs a new question.

Old Office formats (.doc, .xls, .ppt), RTF, XLSX, PPTX, EPUB and password-protected PDFs are not extracted in this version. They are listed as unsupported, not silently skipped.

Exact vector search scans every vector. That is fast at personal scale (tens of thousands of chunks) but would need an approximate index for millions.

Storage access uses "All files access" on paths under shared storage. Files on SD cards or USB drives work only where Android exposes them as a normal path. Cloud-only files (Drive, OneDrive) are not indexed.

Thresholds that decide what counts as relevant were tuned on raw scores from the synthetic test collection in tools/dataset (tools/verify/calibrate.py). The verification report also scores held-out questions that were not used for tuning, but real collections may still need adjusting. Topic-only questions ("what do I have about X") match a picture only when CLIP is quite sure, so some loosely related pictures are left out on purpose.

APK files are searched by what the package itself contains (label, package name, description if the app ships one, permissions). Store descriptions are not inside APKs, so an app whose label is short or abbreviated, such as "ArityCalc", can be missed; the icon is not analysed.

Speed and memory figures in the verification report were measured on an Android emulator in GitHub Actions. They show the app works; real numbers on the Galaxy Tab A9, OnePlus 8 Pro and Galaxy S26 still need to be measured on those devices.
