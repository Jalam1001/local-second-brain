# Real-device results

## v0.3.0

Tested by the tester on a OnePlus 8 Pro (12 GB), by hand, on 2026-12-21, with the v0.3.0 test build (90,027,622 bytes, SHA-256 9f444e60...857a2). Hardware result, not an emulator result.

PASS: the tester's words: "I tested it. Everything checked out. It's all in there." Chat, the translator with Hy-MT2 1.8B, Hugging Face search and the phone recommendation were in the build; which of them were tried one by one is not recorded.

PASS, the new look (interface only, the same build otherwise), tested by the tester on the same OnePlus 8 Pro on 2026-12-21 with the test build of commit 9a7f2b8 (90,576,150 bytes, SHA-256 601273144bdcb796b14d5c6aa00745890661668ffc1d737ee0e612f56abf01e0): the tester's words: "I tested it. It works." Which screens were tried one by one is not recorded. The tablet layout (side rail) was checked only on the emulator at 800 dp (V47).

NOT TESTED on hardware: Galaxy Tab A9, Galaxy S26.

## v0.2.1

Measured by the tester on a OnePlus 8 Pro (12 GB), by hand, on 2026-12-20. Hardware result, not an emulator result.

PASS: "do a one line description of each file in the folders . images too", which the v0.2.0 release answered with one file, works on the phone with the v0.2.1 test build ("It works").

NOT TESTED on hardware: Galaxy Tab A9, Galaxy S26.

## v0.2.0

Measured by the tester on a OnePlus 8 Pro (12 GB), by hand, on 2026-12-19 and 2026-12-20. These are hardware results, not emulator results.

PASS: rose test, "find rose image describe it". Each model found only the right rose and described it correctly (the picture had been described at indexing time by Qwen3.5 4B). Qwen3.5 4B 74 s; LFM3-VL 2B 51.8 s at 9.8 tokens per second; MiniCPM-V 4.6 33.6 s at 12.9 tokens per second.

PASS: Qwen3.5 4B writes answers on the phone ("Success. Little slow but works."): 273 s at 3.4 tokens per second for an answer over a book-length PDF; describing pictures about 40 to 54 s each.

PASS: the Download folder can be added (Download/second_brain, 38 pictures and one PDF), and text in the pictures was read.

FAIL, fixed in v0.2.0 and checked on the emulator: a removed folder's files stayed in the index (80 files shown for 39) (V38, U0xc); no way to stop a long answer (V37); "describe every file" searched for the words instead of listing the folder (V39).

PASS with a known issue: picture-only search. The tester found relevance correct. Files containing the word "rose" still came up in a rose search; whether the question used a picture word or the Pictures filter is not recorded. Emulator check V40 passes. Queued for after v0.2.0.

NOT TESTED on hardware: Galaxy Tab A9, Galaxy S26; the update path from v0.1.0 (checked on the emulator only, U02, 5 of 5).
