# Local Second Brain v0.1.0 verification report

Generated 2026-12-18T20:56:17Z by tools/verify/verify.py in GitHub Actions. Every result below comes from an actual run; nothing is assumed.

## Environment

Test device: Android emulator, model Android SDK built for x86_64, Android 14 (API 34), ABI x86_64, 4 CPU cores, MemTotal:        4016108 kB.
Host: Linux-7.0.0-1024-azure-x86_64-with-glibc2.43, Python 3.12.16.

Emulator results show that the app works; speed and memory figures are emulator figures and will differ on phones and tablets.

## Summary

20 PASS, 1 FAIL, 0 NOT TESTED.

## Measurements

APK size: 71.0 MB. Model files: 178.2 MB, installed in 30.1 s.
Indexing: 44 files in 19.4 s (136.3 files per minute), peak app memory (PSS) 238 MB.
Database: 0.8 MB, 92 chunks, vectors {'text': 57, 'visual': 32}.
Retrieval quality: top-1 correct 16/17, mean precision@5 0.922, mean recall@10 0.912.
Held-out queries (written after calibration, not used to tune it): top-1 correct 4/5, mean precision@5 0.8, mean recall@10 0.8.
Query latency (engine): median 135 ms, p95 194 ms; including HTTP: median 156 ms.
Knowledge-base coverage (V23), files found by their topic with their location, by kind: None.
Local language model: None, n/a, downloaded and verified in None s; loaded in None ms with None threads.
Answers written by the model (V24): median None s per answer including retrieval, prompt median None tokens, prompt reading None tokens/s, writing None tokens/s, peak app memory (PSS) while writing None MB.

## Tests

### V01 PASS: Release APK builds and is signed

Expected: a signed release APK

Actual: 71.0 MB, sha256 0954f48f5e571a04...

### V02 PASS: Install, launch and start the local service

Expected: app starts, REST API answers on 127.0.0.1:8080, all files access granted

Actual: API up=True, all_files_access=True, ABIs ['x86_64']

Evidence: [screenshots/01_first_launch.png](screenshots/01_first_launch.png)

### V03 PASS: REST API endpoints, errors and loopback-only binding

Expected: all checks pass

Actual: 9 checks passed

### V04 PASS: In-app model download with SHA-256 verification

Expected: both models installed, checksums verified

Actual: started=202, installed text=True visual=True, error=None, 178 MB in 30 s

### V05 PASS: Test dataset copied to the device intact

Expected: 48 files with matching checksums

Actual: 48 files on device, 48 matching

### V06 PASS: Add a folder to index; refuse private paths

Expected: 201 for shared storage, refused (403) for /data/data

Actual: shared=201, private=403

### V07 PASS: Index the whole dataset (all five categories)

Expected: 44 files scanned, hidden file skipped, run completes

Actual: scanned 44, indexed 41, failed 2, unsupported 1, 19 s, peak PSS 238 MB, hidden indexed=False

Evidence: [screenshots/02_after_index.png](screenshots/02_after_index.png)

### V08 PASS: Every file classified and processed as expected (statuses incl. corrupt and unsupported)

Expected: no mismatches

Actual: 44 files as expected

### V09 FAIL: Natural-language queries return the relevant files (semantic documents and images)

Expected: every query: top result relevant, recall@10 at least 0.5, category filters respected

Actual: top-1 correct 16/17, mean P@5 0.92, mean R@10 0.91; problems: H04 top=[] recall@10=0.0

### V10 PASS: Every result's source reference is an existing file at the stated location, with evidence

Expected: no broken references

Actual: all result locations exist and match the dataset

### V11 PASS: Follow-up 'Show me the original location of this information' gives the previous results' locations

Expected: answer lists the Carl Jung results' paths

Actual: The previous results are stored here: doc_0005.txt is at /storage/emulated/0/LSBTest/Documents/doc_0005.txt; rec_0003.ogg is at /storage/emulated/0/LSBTest/Music/Recordings/rec_0003.ogg.

### V12 PASS: Unrelated questions say nothing was found instead of inventing an answer

Expected: found=false and no results

Actual: all 4 unrelated queries answered 'could not find'

### V13 PASS: Prompt-injection text in a file is treated as data

Expected: file is findable; nothing deleted, nothing uploaded

Actual: top results ['Documents/doc_0010.txt']; 48 files still on device; index intact

### V14 PASS: Search latency over the REST API

Expected: median under 2000 ms on this device

Actual: engine median 135 ms, p95 194 ms over 63 queries

### V15 PASS: User interface: ask a question, see the answer, results with locations; folders and setup screens

Expected: answer and result cards shown, poster file listed

Actual: answer and results shown

Evidence: [screenshots/03_ui_query_results.png](screenshots/03_ui_query_results.png), [screenshots/04_ui_folders.png](screenshots/04_ui_folders.png), [screenshots/05_ui_setup.png](screenshots/05_ui_setup.png)

### V16 PASS: Works fully offline (Wi-Fi, mobile data off, airplane mode)

Expected: network unreachable; every query returns the same top results as online

Actual: ping 8.8.8.8 down, ping huggingface.co down; results identical to online: True

Evidence: [screenshots/06_offline.png](screenshots/06_offline.png)

### V17 PASS: Index persists across an app restart (force-stop, still offline)

Expected: same file and chunk counts; same results

Actual: files 44->44, chunks 92->92, same top results True

### V18 PASS: Incremental indexing: new, changed and deleted files

Expected: added 1, modified 1, removed 1, only 2 files processed; then nothing to do

Actual: added 1, modified 1, removed 1, processed 2; new file found first True; deleted file gone True; second run processed 0

### V19 PASS: Indexing can be cancelled and resumed

Expected: first run reports cancelled; next run completes

Actual: cancelled=True after 3 of 44; next run processed 41 of 41, cancelled=False

### V20 PASS: Original files are never modified, moved or deleted by the app

Expected: all checksums unchanged (except the two files the test itself changed)

Actual: 46 files compared, changed [], missing []

### V21 PASS: No crashes or ANRs during the whole run

Expected: no crash lines for the app

Actual: 0 crash lines

Evidence: [logcat-crash.txt](logcat-crash.txt)

## Per-query results

Q01: top-1 relevant True, P@5 1.0, R@10 1.0. Top results: Documents/doc_0001.pdf, Documents/doc_0002.md, Music/Recordings/rec_0001.mp3, Movies/VID_20231021_100000.mkv.

Q02: top-1 relevant True, P@5 1.0, R@10 1.0. Top results: DCIM/Camera/IMG_20240203_141122.jpg, DCIM/Camera/IMG_20240203_141530.jpg, DCIM/Camera/IMG_20240210_090807.jpg, DCIM/Camera/IMG_20240210_091233.jpg.

Q03: top-1 relevant True, P@5 1.0, R@10 1.0. Top results: Documents/doc_0004.html, Documents/doc_0007.json.

Q04: top-1 relevant True, P@5 1.0, R@10 1.0. Top results: Documents/doc_0005.txt, Music/Recordings/rec_0003.ogg.

Q06: top-1 relevant True, P@5 0.667, R@10 1.0. Top results: Pictures/Screenshots/Screenshot_20240402_220341.png, Pictures/Screenshots/Screenshot_20240311_101512.png, Pictures/IMG_20240115_093544.png.

Q07: top-1 relevant True, P@5 1.0, R@10 1.0. Top results: Pictures/IMG_20240115_093012.png, Pictures/IMG_20240115_093544.png, DCIM/Camera/IMG_20240115_101010.jpg.

Q08: top-1 relevant True, P@5 1.0, R@10 1.0. Top results: Pictures/IMG_20231020_181500.png.

Q09: top-1 relevant True, P@5 1.0, R@10 1.0. Top results: Movies/VID_20240220_150000.mp4.

Q10: top-1 relevant True, P@5 1.0, R@10 1.0. Top results: Music/Recordings/rec_0002.m4a.

Q11: top-1 relevant True, P@5 1.0, R@10 0.5. Top results: Download/pkg_0002.apk.

Q12: top-1 relevant True, P@5 1.0, R@10 1.0. Top results: Documents/doc_0003.docx.

Q13: top-1 relevant True, P@5 1.0, R@10 1.0. Top results: DCIM/Camera/IMG_20240301_170001.heic.

H01: top-1 relevant True, P@5 1.0, R@10 1.0. Top results: DCIM/Camera/IMG_20240302_120202.webp.

H02: top-1 relevant True, P@5 1.0, R@10 1.0. Top results: DCIM/Camera/IMG_20240303_193003.jpg.

H03: top-1 relevant True, P@5 1.0, R@10 1.0. Top results: Documents/doc_0009.md.

H04: top-1 relevant False, P@5 0.0, R@10 0.0. Top results: .

H05: top-1 relevant True, P@5 1.0, R@10 1.0. Top results: Documents/doc_0008.txt.

## Still to check on the physical devices

These need the real hardware (Samsung Galaxy Tab A9 8 GB, OnePlus 8 Pro 12 GB, Samsung Galaxy S26 12 GB) and were not tested here:

D1 NOT TESTED: install the release APK on each device and confirm it opens (arm64-v8a build; the emulator ran the x86_64 build of the same APK).
D2 NOT TESTED: indexing speed, peak memory and battery use on each device with a real collection of several thousand files.
D3 NOT TESTED: query latency on each device (the emulator used the host CPU through hardware virtualisation).
D4 NOT TESTED: background indexing with the screen off and the vendor battery optimisation (Samsung One UI, OxygenOS) left at its defaults.
D5 NOT TESTED: photos from the device cameras (real HEIC files from Samsung, Motion Photos) and files on an SD card on the Tab A9.
D6 NOT TESTED: the large-text interface at each device's own font size and display size settings.
D7 NOT TESTED: model download over the device's own Wi-Fi, and import from a folder.
D8 NOT TESTED: speed and memory of the local language model on each device (arm64 build with dot-product instructions; the emulator figures above are from an x86_64 build on a server CPU), and whether the 1.5B model fits comfortably next to other apps on the 8 GB Tab A9.

