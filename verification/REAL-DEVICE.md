# Real-device results

## v0.5.1

Tested by the tester on his phone (which phone was not named), by hand, on 2027-01-02. Hardware results, not emulator results.

With the test build of commit f2252e1 (80,864,714 bytes, SHA-256 d8e57063a4ea1ad9c7a8820d105ac2e9ec38c679605281edc9168c0f924ec77f), installed over v0.5.0:
PASS, steps 1 and 2: the update installs, DT-OCR-1.0 downloads under Tables and formulas, and Tables and formulas in Chat reads a handwritten equation. The tester's words: "Works perfect like a charm. This is what I needed to get handwritten equation properly interpreted." How long the reading took is not recorded.

NOT TESTED on hardware in v0.5.1: a table, a PDF, Stop while reading, and Off removing DT-OCR (checked on the emulator only, V67). The emulator's test pages are printed; handwriting was tried on the phone only.

## v0.5.0

Tested by the tester on his OnePlus 8 (his words: "Actually, I'm using my OnePlus 8. I didn't do it on S26"), by hand, on 2027-01-01. Hardware results, not emulator results. NOT TESTED on the Galaxy S26.

With the test build of commit c46834a (80,412,083 bytes, SHA-256 46202e51fae609ce9f3f7e8bea0fa96131bd31316fce8d6a0292b42e6e3ce9aa), installed over v0.4.1:
PASS, step 1: the update installs, and Setup, Voice, Listening lists TinyASR English under Whisper small with "Download, 39 MB". The tester's words: "Yes it works".
PASS, step 2: TinyASR English downloads and writes down English said into the mic, used here in Chat. The tester's words: "Tinyasr is loaded and working. But only in English". His screenshot shows one word heard wrong once: "handy" where the next try, "hindi", came out right. Whether he also tried the mic in Ask is not recorded.

## v0.4.1

Tested by the tester on a Samsung Galaxy S26, by hand, on 2026-12-27. Hardware results, not emulator results.

With the test build of commit c4c1c0c (78,235,120 bytes, SHA-256 065f3520af6f940e5c2c635b830728e2f9ea8b64a599dbf348ab238ecbc896d0), installed over v0.4.0:
PASS, Context size: changed in the drop-down, and Chat still answers. The tester's words: "Yes I got ctx to change. Chat still works". Which size and model he used is not recorded.
PASS, Longest answer for cloud models: with Kimi K3, 8,192 picked and a long Chat answer asked for. His reply: "Yes, it works". The answer's length is not recorded.

NOT TESTED on hardware yet in v0.4.1: your own number in either setting, the won't-fit message (checked on the emulator only, V63 and V64).

## v0.4.0

Tested by the tester on a Samsung Galaxy S26, by hand, on 2026-12-26 and 2026-12-27. Hardware results, not emulator results.

With the test build of commit 45b612e (78,162,868 bytes, SHA-256 b6d7f94b542df517708c5a9ec9bdfd1fcc9c53205702232410d02e5a502c251f), installed over v0.3.3:
PASS, the install and the WeMM download. The tester's words: "I am installed apk", "Downloading the webmm", then "I got webmm dpwnliad and working."
WeMM search by kind, the tester's words: pictures "Work very well on image"; PDF "Pdf so so"; audio "Audio little"; video "Video very slow". How long a video took and which searches were tried are not recorded.
PASS, tentative (his later words, not a full check): audio, "I think audio works."; video, "And video too . It found some thing in the video". How long a video took is still not recorded.
FAIL, then fixed and checked on the emulator only: with WeMM picked, the Pictures filter found nothing for "a lone tree on a hill at sunset" and "on-device AI test" (his test picture); his Models row then said "1.57 GB · 0 pictures, 3 videos, 4 audio". His curl of /picture-search at 00:06 UTC on Dec 27: picked clip, failed_by {}, the last WeMM pass at 23:15 UTC had 10 of 10 pictures, 3 of 3 videos and 4 of 4 sound files with none failed. So WeMM did not fail on his pictures; they lost their WeMM vectors after that pass (indexed again), and search still used WeMM. Fixed: search stays with CLIP until WeMM's index covers what is indexed. Also fixed: "on-device AI test" with the Pictures filter left out his picture because its printed words named the request (the rose fix); a picture is now found by the words printed on it, in order. With CLIP and the All filter he got the right answer (his words: "I switched to clip that works better").
FAIL, then fixed and checked on the emulator only: Folders, In the index showed tiles for files, documents and pictures only (21 files, 4 documents, 10 pictures; 4 audio and 3 videos had no tile).
How he will use it, his words: "I will only use it for images that where it seemed better that thd other".
FAIL, cloud answers in Chat: with Kimi K3 in the cloud, longer questions ("Tell me about the chemi agents, the agents swarm.") gave an empty answer with "129.4 tokens/s, 4 s". Short ones (a joke, a story) worked. His local LFM3 2B answered fine. Cause: the 512-token answer length was spent on the model's thinking (the same in v0.3.3). Fixed in the next build and checked with a stand-in server only.
Cloud models was where it was in v0.3.3 (Models, the three dots, Cloud models).

With the second test build (commit 7452044, 78,167,672 bytes, SHA-256 bb1ad381d8dc2875fba8658c308b04c1d41fede49a049c5a646e187461976268), on 2026-12-27:
PASS, WeMM indexing and search of all three kinds, one example each. The tester's words: "All three image, audio, video index with webmm, one example each passed". Which searches were tried and how long indexing took are not recorded.
PASS, the empty cloud answer fix: in Chat with Kimi K3, his agents swarm question now shows an answer. The tester's words: "Answer shows".
PASS, the Folders tiles: the Index card shows 21 files, 4 documents, 10 pictures, 4 audio and 3 videos, so the tiles add up (his screenshot at 13:05 UTC; his word: "Yes.").

NOT TESTED on hardware in v0.4.0: "on-device AI test" with the Pictures filter on the second build (fixed and checked on the emulator only, V40); switching back to CLIP and Remove; sqlite-vector storage; the rest of the regression steps; OnePlus 8 Pro, Galaxy Tab A9.

The emulator report above (62 of 62) is from commit a3b8c1d. The second test build, commit 7452044, adds only the tile wording ("1 document" for one of a kind); the emulator check of the tester's findings passed on it (run 52034258636: tiles add up and read in the singular, the tree picture found with CLIP and WeMM), and the full suite was not run again on it.

## v0.3.3

Tested by the tester on a Samsung Galaxy S26, by hand, on 2026-12-25. Hardware results, not emulator results.

With the first v0.3.3 test build of commit bfbf5e4 (75,604,873 bytes, SHA-256 71d83b9f…), installed over v0.3.2:
PASS, Setup opens the new Models page, and its drop-down shows the model in use. The tester's words: "Yes, it shows".
PASS, switching the model in use from the drop-down, and Remove. The tester removed two Hugging Face models himself. His words: "Yes, it did." and "I removed them", and on downloads "it seems like finally the download is working too".
FAIL, then fixed: the second line of a model row was cut off at his font size ("Reads pictures · Hu…"). Fixed in the next build and checked on the emulator only.

With the test build of commit d5f3a6a (75,669,073 bytes, SHA-256 d6b9df1c188628855efca62d033fb0389c7db93913c180fcc452b7cc54ea1ec2), installed over the first one:
PASS, Chat and the model settings. The tester's words: "Tested the chatbot, tested the settings on model, and they work." Which Chat parts were tried one by one (Translate under an answer, the ideas under the message bar) is not recorded.
PASS, the REST API from Termux with the first build: curl to /status, /stats and /search answered. In a browser it failed only because the address had no http://; this build shows the whole address with Copy and Open in browser, checked on the emulator only (V58).

NOT TESTED on hardware in v0.3.3: Folders (the tester: "I didn't test the folder checkup, but I think that was all right before"; unchanged since v0.3.2); cloud answer models (put on hold by the tester: "hang on to the cloud model for now"; checked on the emulator against a stand-in server, V53); the REST API page in a browser on this build; OnePlus 8 Pro, Galaxy Tab A9.

## v0.3.2

Tested by the tester on a OnePlus 8 Pro (12 GB), by hand, on 2026-12-23 and 2026-12-24. Hardware results, not emulator results.

With the first voice test build (75,086,557 bytes, SHA-256 a045eb3fa2e7dbc446a3b7f366ef6d74c3bf70c2208063579c1d9d2e773588ba), installed over v0.3.1:
PASS, the Voice (optional) card is in Setup after the update. The tester's words: "Yes, it's there".
PASS, Supertonic 3 downloads and Try speaks. The tester's words: "It worked".
PASS, Android's own voice and Whisper small. The tester's words: "I did the basic sound test with Google voice and whispr".

With the cleaned-up test build of commit 39b5d7e (75,131,665 bytes, SHA-256 7f73cd2f71551899779558f7028700fe71b1309f70c4fcd5f4011f8e6cbf53d9), installed over the first one:
PASS, every Setup card shows as one line, and a tap opens the Voice card. The tester's words: "Yes, both work".

NOT TESTED on hardware: the microphone and the speaker in Translate and Ask, the speaker under a chat answer, Kokoro, Pocket TTS, the Compare voices card and Remove (all checked on the emulator, V50 to V52); Galaxy Tab A9, Galaxy S26.

## v0.3.1

Tested by the tester on a OnePlus 8 Pro (12 GB), by hand, on 2026-12-22. Hardware results, not emulator results.

PASS, OCR in the chat, with the test build of commit 8df23a1 (90,593,022 bytes, SHA-256 a5d579803d6cbaafd22bccad01907918db4fc74c7a26a2b5408ad4d1a34001f0): a busy poster picture attached through Android's file picker and read with the button then called Read text; the whole text came back in reading order with a few small misreads ("possibities", "fronteed", "AIl", "smalle.chips"). The tester's words: "I tested ocr image to text. That works." A follow-up question about the read text on the phone is not recorded.

PASS, the icons under each answer and the button renamed OCR, with the test build of commit cade14d (90,628,202 bytes, SHA-256 c0dcf59a4854bf97bcfb8db129b8f958e8d575d89197d71e7a3a452982ffe7f5): the tester's words: "I think we good. Can we go for release". Which icons were tried one by one is not recorded; all of them are checked on the emulator (V49).

NOT TESTED on hardware: Galaxy Tab A9, Galaxy S26.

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
