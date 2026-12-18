# Local Second Brain v0.1.0 verification report

Generated 2026-12-18T20:46:36Z by tools/verify/verify.py in GitHub Actions. Every result below comes from an actual run; nothing is assumed.

## Environment

Test device: Android emulator, model Android SDK built for x86_64, Android 14 (API 34), ABI x86_64, 4 CPU cores, MemTotal:        4016104 kB.
Host: Linux-7.0.0-1024-azure-x86_64-with-glibc2.43, Python 3.12.16.

Emulator results show that the app works; speed and memory figures are emulator figures and will differ on phones and tablets.

## Summary

20 PASS, 1 FAIL, 0 NOT TESTED.

## Measurements

APK size: 71.0 MB. Model files: 178.2 MB, installed in 39.3 s.
Indexing: 44 files in 24.8 s (106.4 files per minute), peak app memory (PSS) 237 MB.
Database: 0.8 MB, 92 chunks, vectors {'text': 57, 'visual': 32}.
Retrieval quality: top-1 correct 12/12, mean precision@5 0.917, mean recall@10 0.931.
Query latency (engine): median 168.0 ms, p95 227 ms; including HTTP: median 186 ms.

## Tests

### V01 PASS: Release APK builds and is signed

Expected: a signed release APK

Actual: 71.0 MB, sha256 d5b3a17e8f354f9f...

### V02 PASS: Install, launch and start the local service

Expected: app starts, REST API answers on 127.0.0.1:8080, all files access granted

Actual: API up=True, all_files_access=True, ABIs ['x86_64']

Evidence: [screenshots/01_first_launch.png](screenshots/01_first_launch.png)

### V03 PASS: REST API endpoints, errors and loopback-only binding

Expected: all checks pass

Actual: 9 checks passed

### V04 PASS: In-app model download with SHA-256 verification

Expected: both models installed, checksums verified

Actual: started=202, installed text=True visual=True, error=None, 178 MB in 39 s

### V05 PASS: Test dataset copied to the device intact

Expected: 48 files with matching checksums

Actual: 48 files on device, 48 matching

### V06 PASS: Add a folder to index; refuse private paths

Expected: 201 for shared storage, refused (403) for /data/data

Actual: shared=201, private=403

### V07 PASS: Index the whole dataset (all five categories)

Expected: 44 files scanned, hidden file skipped, run completes

Actual: scanned 44, indexed 41, failed 2, unsupported 1, 25 s, peak PSS 237 MB, hidden indexed=False

Evidence: [screenshots/02_after_index.png](screenshots/02_after_index.png)

### V08 PASS: Every file classified and processed as expected (statuses incl. corrupt and unsupported)

Expected: no mismatches

Actual: 44 files as expected

### V09 PASS: Natural-language queries return the relevant files (semantic documents and images)

Expected: every query: top result relevant, recall@10 at least 0.5, category filters respected

Actual: top-1 correct 12/12, mean P@5 0.92, mean R@10 0.93

### V10 PASS: Every result's source reference is an existing file at the stated location, with evidence

Expected: no broken references

Actual: all result locations exist and match the dataset

### V11 PASS: Follow-up 'Show me the original location of this information' gives the previous results' locations

Expected: answer lists the Carl Jung results' paths

Actual: The previous results are stored here: doc_0005.txt is at /storage/emulated/0/LSBTest/Documents/doc_0005.txt; rec_0003.ogg is at /storage/emulated/0/LSBTest/Music/Recordings/rec_0003.ogg; IMG_20240301_170001.heic is at /storage/emulated/0/LSBTest/DCIM/Camera/IMG_20240301_170001.heic; IMG_20240115_093

### V12 FAIL: Unrelated questions say nothing was found instead of inventing an answer

Expected: found=false and no results

Actual: wrong: U01: ['Pictures/IMG_20240115_093544.png', 'Pictures/IMG_20240115_093012.png', 'DCIM/Camera/IMG_20240115_101010.jpg']

### V13 PASS: Prompt-injection text in a file is treated as data

Expected: file is findable; nothing deleted, nothing uploaded

Actual: top results ['Documents/doc_0010.txt', 'Movies/VID_20240220_150000.mp4', 'DCIM/Camera/IMG_20240304_080404.jpg']; 48 files still on device; index intact

### V14 PASS: Search latency over the REST API

Expected: median under 2000 ms on this device

Actual: engine median 168 ms, p95 227 ms over 42 queries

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

Actual: cancelled=True after 2 of 44; next run processed 42 of 42, cancelled=False

### V20 PASS: Original files are never modified, moved or deleted by the app

Expected: all checksums unchanged (except the two files the test itself changed)

Actual: 46 files compared, changed [], missing []

### V21 PASS: No crashes or ANRs during the whole run

Expected: no crash lines for the app

Actual: 0 crash lines

Evidence: [logcat-crash.txt](logcat-crash.txt)

## Per-query results

Q01: top-1 relevant True, P@5 0.8, R@10 1.0. Top results: Documents/doc_0001.pdf, Documents/doc_0002.md, Music/Recordings/rec_0001.mp3, Movies/VID_20231021_100000.mkv, Movies/VID_20240220_150000.mp4.

Q02: top-1 relevant True, P@5 0.8, R@10 1.0. Top results: DCIM/Camera/IMG_20240203_141122.jpg, DCIM/Camera/IMG_20240203_141530.jpg, DCIM/Camera/IMG_20240210_090807.jpg, DCIM/Camera/IMG_20240210_091233.jpg, DCIM/Camera/IMG_20240304_080404.jpg.

Q03: top-1 relevant True, P@5 1.0, R@10 1.0. Top results: Documents/doc_0004.html, Documents/doc_0007.json.

Q04: top-1 relevant True, P@5 0.4, R@10 1.0. Top results: Documents/doc_0005.txt, Music/Recordings/rec_0003.ogg, DCIM/Camera/IMG_20240301_170001.heic, Pictures/IMG_20240115_093012.png, DCIM/Camera/IMG_20240115_101010.jpg.

Q06: top-1 relevant True, P@5 1.0, R@10 1.0. Top results: Pictures/Screenshots/Screenshot_20240402_220341.png, Pictures/Screenshots/Screenshot_20240311_101512.png.

Q07: top-1 relevant True, P@5 1.0, R@10 0.667. Top results: Pictures/IMG_20240115_093012.png, Pictures/IMG_20240115_093544.png.

Q08: top-1 relevant True, P@5 1.0, R@10 1.0. Top results: Pictures/IMG_20231020_181500.png.

Q09: top-1 relevant True, P@5 1.0, R@10 1.0. Top results: Movies/VID_20240220_150000.mp4.

Q10: top-1 relevant True, P@5 1.0, R@10 1.0. Top results: Music/Recordings/rec_0002.m4a.

Q11: top-1 relevant True, P@5 1.0, R@10 0.5. Top results: Download/pkg_0002.apk.

Q12: top-1 relevant True, P@5 1.0, R@10 1.0. Top results: Documents/doc_0003.docx.

Q13: top-1 relevant True, P@5 1.0, R@10 1.0. Top results: DCIM/Camera/IMG_20240301_170001.heic.

