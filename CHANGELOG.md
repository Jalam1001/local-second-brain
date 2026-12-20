# Changelog

## 0.2.1 (2026-12-20)

Folder mode for every folder: a request about every file in "the folders" or "all my folders" lists every indexed file of every listed folder, grouped by folder. Wording that says how to describe ("a one line description of each file", "all files in each format", "images too") no longer turns the request into a search; on the v0.2.0 release this request was answered with one file.

On the Folders tab the index count tiles are as wide as their words, so "documents" no longer breaks in the middle.

Phone test (OnePlus 8 Pro, by the tester): the same request, "do a one line description of each file in the folders . images too", now works on the phone.

Passed all 40 emulator checks (the request listed 49 of 49 indexed files in two folders) and the update checks from the v0.2.0 release and from the last test build, 5 of 5 each.

## 0.2.0 (2026-12-20)

Replaces 0.1.1, which was never released; everything listed under 0.1.1 is part of 0.2.0.

Model library. Answer models from four makers, grouped by maker in Setup: Qwen (Qwen3.5 4B with picture reading, Qwen2.5 1.5B and 0.5B), Liquid AI (LFM3-VL 2B with picture reading, LFM3 1.7B), OpenBMB (MiniCPM-V 4.6 with picture reading, MiniCPM5 2B) and Google (Gemma 4 E2B with picture reading). Every file is pinned to a commit and a SHA-256 checksum and was checked with the app's llama.cpp before it was added. The model list opens in place, below its field, and marks each model In use, Available (on the phone) or Download from source, with its size; Remove frees its space, and the screen shows how much the models use.

Models are kept. With All files access, downloaded models are stored in the LocalSecondBrain folder on the phone, so an update or a reinstall finds them instead of downloading again. Each kept file is checked against its checksum once before it is used. Models that 0.1.0 or earlier test builds stored in app storage are moved there. The folder is not indexed.

Compare tab. Runs the same questions and pictures through the models you choose and records time, tokens per second and memory for each answer and description, on the phone. You can rate each answer Good, So-so or Wrong; every run is kept in LocalSecondBrain/bench.

Removing a folder now takes its files, passages and vectors out of the index, and files under no listed folder are dropped at start-up and around every indexing run, which also cleans indexes made by 0.1.x, where a removed folder's files stayed and came up in answers. Requests about the files themselves, such as "describe each file in the folder", ask what to look for instead of searching for the words "describe" and "folder". On the Folders tab the common-folder buttons wrap with every name on one line, and the tabs scroll when large system text makes their names too wide.

A Stop button appears next to Ask while pictures are being described or the answer is being written; it stops the answer, also while the model is still reading a long set of passages, and the search results stay on screen. Tokens per second are shown under each written answer. Thinking that some models write before the answer is left out.

Folder mode: a question about every file, or about a named folder ("describe each file in second_brain", "list all pictures in Holidays"), lists every indexed file of that folder with a line on each, taken from what the index already holds: the picture description, text read in the picture, or the start of a document with its title and page count. Pictures without a description yet are described in the app five at a time, and Stop ends that. When several folders are listed and the question names none, the app asks which one.

A new look: a calm blue and grey palette in light and dark mode, a title bar, the four tabs at the bottom with icons, each part of a screen in its own card, and the common folders as chips. Features and text sizes are unchanged. Stop now takes effect within seconds also while the model is still reading a long prompt.

Pictures by what they show: a question about photos, pictures or images ("photos of a rose"), or any question with the Pictures filter (formerly Images), matches pictures by their look and the description the app wrote, not by words read in them or their file name. A photo of a page that mentions a rose, or a picture named rose, no longer comes up for "photos of a rose". Questions about screenshots, posters, scans, slides or receipts still use the text read in them. A plain question ("rose") still finds every file that mentions it.

Each release now carries its test dataset as a zip (test-dataset-TAG.zip, with manifest.json, ATTRIBUTION.md for the photos and APKs, and the test questions), the same files the emulator verification used, so the searches can be run again on a phone.

Every build gets a higher version number, so a newer APK installs as an update over an older one.

Second phone round (OnePlus 8 Pro, measured by the tester, on Download/second_brain with 38 of the tester's own pictures and one book-length PDF): text in the pictures was read, Qwen3.5 4B wrote an answer in 273 s at 3.4 tokens per second and described pictures at about 40 to 54 s each; the stale index (80 files shown for 39), the missing Stop button and the "describe each file" request found there are fixed in this release. On the picture-only build the tester found relevance correct, switched to a 2B answer model for speed, and still saw rose results for files that contain the word rose (see Known issues).

Known issues. On the tester's phone, files that contain the word "rose" still came up in a rose search on the picture-only build; it is not recorded whether the question used a picture word or the Pictures filter, which is where words are left out (emulator check V40 passes). To be looked at after 0.2.0. Qwen3.5 4B is slow on a OnePlus 8 Pro (3.4 tokens per second); the 2B models are faster.

First phone results (OnePlus 8 Pro, measured by the tester; the picture had been described at indexing time by Qwen3.5 4B, and each model then wrote the answer from that description): for "find rose image describe it", each model found only the right rose and described it correctly. Qwen3.5 4B 74 s, LFM3-VL 2B 51.8 s at 9.8 tokens per second, MiniCPM-V 4.6 33.6 s at 12.9 tokens per second.

## 0.1.1 (never released; included in 0.2.0)

Reads text that exists only as pixels. PP-OCRv5 mobile (about 21 MB, ONNX) runs on the device and reads screenshots, photos of papers and receipts, posters, and PDF pages that have no text layer (scanned pages), up to 50 scanned pages per PDF. The text it reads is searchable, shown on the result card as "Text in the picture" or "page N (read from the page image)", and given to the answer model. Tilted text lines in photos are straightened before reading.

Describes pictures. With Qwen3.5 4B and its image part (3.4 GB download, Apache 2.0, suggested for phones with 12 GB of memory) the app writes a one or two sentence description of every picture after indexing. Descriptions are searchable by words, shown on result cards, and read by the answer model, so a question like "photo of rose. describe it" now gets a written answer. Describing can be switched off, and audio and video are not described. A picture whose bytes did not change keeps its description when it is indexed again (for example after its date changed).

Answers across mixed files. Qwen3.5 4B writes cited answers from documents, scanned pages, screenshots and photos together. Qwen2.5 1.5B and 0.5B stay available as lighter, faster answer models for 8 GB devices; they read the descriptions and text already in the index but cannot describe new pictures.

Relevance cutoff: results below 0.25 are not shown; only the best result may stay down to 0.15, marked as a weak match. Pictures among the first three results that have no description yet are described when they come up in a search (the button shows "Describing pictures..."), and the search then runs again with the descriptions. Downloading an answer model now switches to it.

Search fixes from the first phone test: vague requests such as "find a good image" ask what to look for instead of listing weak matches, weak matches are labelled, and the Images filter uses the picture thresholds.

Upgrading from 0.1.0 keeps the index. Pressing Download models fetches only the new text-reading files; the next indexing run then reads text in pictures and PDFs that were indexed before, once, and describes pictures that have no description yet.

## 0.1.0 (released 2026-12-19)

First release.

On-device indexing of chosen folders across five categories: documents (PDF, DOCX, TXT, Markdown, HTML, CSV, TSV, JSON, subtitles), images (JPEG, PNG, WebP, HEIC, GIF and others Android decodes), audio (MP3, M4A, AAC, OGG, FLAC, WAV with tags and sidecar transcripts), video (MP4, MKV, WebM, MOV with tags, four keyframes and sidecar subtitles) and APK packages (label, package name, description, version, permissions and components).

Hybrid search: all-MiniLM-L6-v2 text embeddings, CLIP ViT-B/32 image embeddings searched with words, and SQLite FTS4 BM25 keywords, combined per file with calibrated thresholds so unrelated questions return nothing.

Answers with evidence: every result quotes the matching passage or names the matching frame, with file location and page, section or timestamp. Follow-up "where is this stored?" questions.

Knowledge-base answers: every question gets a summary of what you have and where, and, with the optional local answer model (Qwen2.5 1.5B or 0.5B Instruct in llama.cpp, downloaded once with a SHA-256 check), a short written answer that cites the numbered results it used, says when your files do not answer the question, and runs fully offline.

Incremental, resumable, cancellable background indexing with per-file error reporting; files are only read.

Local REST API on 127.0.0.1:8080 with optional bearer token.

Search and answer models downloaded once from pinned revisions with SHA-256 checks, or imported from a folder; fully offline afterwards.

Large-text Compose interface with Ask, Folders and Setup tabs.

Known limitations: no OCR, no speech recognition, English-first models; see docs/limitations.md.
