# Known limitations in v0.1.1

Text in pictures (OCR, new in v0.1.1): PP-OCRv5 mobile reads printed text in screenshots, photos of papers and scanned PDF pages. It reads straight and slightly tilted lines; curved pages, strong shadows, glare, handwriting and very small print are read poorly or not at all. Only the first 50 scanned pages of a PDF are read. Equations are read as plain characters, so formulas lose their structure. The recogniser covers English, Chinese and Japanese characters; other scripts were not tested.

Picture descriptions (new in v0.1.1) need Qwen3.5 4B with its image part, a 3.4 GB download that needs about 4 GB of free memory. It is meant for phones with 12 GB of memory; on 8 GB devices use Qwen2.5 1.5B, which answers from text and existing descriptions but cannot describe new pictures. Describing is slow: each picture takes tens of seconds on a phone (not measured yet on the target phones), so a large photo library takes hours and is best left running while the phone charges. A description can be wrong or miss details; it says only what the model saw, and the app labels it as a generated description. Audio and video are not described.

Speech in recordings (from 0.5.0): with Spoken words on, TinyASR English writes down what is said in English in audio files and videos; recordings in other languages are left out. It makes mistakes, about 5 words in 100 on clear test recordings and more on noisy ones or a robotic voice (on the emulator it missed one sentence read by a robotic test voice). It has no switch for other languages in 0.5.0. With Spoken words Off, audio and video are searched by tags and by sidecar transcript or subtitle files.

The written answer comes from a local model (Qwen3.5 4B, or the lighter Qwen2.5 1.5B or 0.5B). It answers only from the few files retrieved for the question (at most six), so it cannot count or survey your whole collection, and if retrieval misses a file the answer misses it too. Small models can still misread a passage or overstate it; every claim carries a [n] citation so you can check the quoted passage underneath. The 1.5B model does not always write those numbers itself; then the app adds them by matching words and says so under the answer. Writing an answer takes noticeably longer than searching; on phones it is expected to take tens of seconds, and the emulator figures in the verification report are not phone figures. The model download is about 3.4 GB for Qwen3.5 4B and 1.1 GB for Qwen2.5 1.5B.

Word forms: the small text model can treat different forms of a word as different topics. "Which apps do I have for scientific calculations?" finds nothing in the test collection, because the calculator packages say "calculator", while "calculator apps" finds both. Rephrasing with the noun usually helps.

English first: all-MiniLM-L6-v2 and CLIP ViT-B/32 work best with English queries and content.

Follow-up questions are limited to asking where the previous results are stored; narrowing or comparing earlier results needs a new question.

Old Office formats (.doc, .xls, .ppt), RTF, XLSX, PPTX, EPUB and password-protected PDFs are not extracted in this version. They are listed as unsupported, not silently skipped.

Exact vector search scans every vector. That is fast at personal scale (tens of thousands of chunks) but would need an approximate index for millions.

Storage access uses "All files access" on paths under shared storage. Files on SD cards or USB drives work only where Android exposes them as a normal path. Cloud-only files (Drive, OneDrive) are not indexed.

Thresholds that decide what counts as relevant were tuned on raw scores from the synthetic test collection in tools/dataset (tools/verify/calibrate.py). The verification report also scores held-out questions that were not used for tuning, but real collections may still need adjusting. Topic-only questions ("what do I have about X") match a picture only when CLIP is quite sure, so some loosely related pictures are left out on purpose.

APK files are searched by what the package itself contains (label, package name, description if the app ships one, permissions). Store descriptions are not inside APKs, so an app whose label is short or abbreviated, such as "ArityCalc", can be missed; the icon is not analysed.

Speed and memory figures in the verification report were measured on an Android emulator in GitHub Actions. They show the app works; real numbers on the Galaxy Tab A9, OnePlus 8 Pro and Galaxy S26 still need to be measured on those devices.

Tables and formulas (from 0.5.1): DT-OCR-1.0 reads English and Chinese only, and it is slow on a phone's processor: on the emulator a full page took 4 to 6 minutes and a two-page PDF about 7 minutes, and a phone may differ. It reads only when you pick Tables and formulas under OCR in Chat; search indexing and Translate keep using PP-OCRv5, because reading a large collection with DT-OCR would take days. It was tested on the app's own test pages (printed tables and formulas) on the emulator, and on one handwritten equation on the tester's phone, which it read right; it was not tested on handwritten tables or on photos of complex forms. While it reads, it holds about 1.6 GB of memory, and the answer model and WeMM give their memory back first.
