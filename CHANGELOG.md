# Changelog

## 0.5.1 (2027-01-02)

Tables and formulas with DT-OCR-1.0, a second reader beside PP-OCRv5 (the tester, Jan 1: "Yes" to checking it; his OK on the drawings, Jan 2: "Build it"). DT-OCR-1.0 is inclusionAI's (Ant Group) page reader, 0.85 billion parameters, Apache 2.0, English and Chinese. It runs on the phone in the app's own llama.cpp, from pinned files (bartowski's Q8_0 model, 812 MB, and its picture part, 205 MB, each checked against its SHA-256). PP-OCRv5 stays as it was, and search indexing and Translate keep using it.

In Models. A new Tables and formulas drop-down under Spoken words, Off by default. Pick DT-OCR-1.0 and the app first says what it downloads (1.0 GB), the memory it takes while reading (about 1.6 GB), how fast it is and its languages, and asks; the download shows its progress with Stop. Picking Off asks, then deletes it.

In Chat. With DT-OCR on the phone, OCR on an attached picture or PDF asks which reader: Words (PP-OCRv5, under a second, as before) or Tables and formulas (DT-OCR-1.0). DT-OCR shows a table as a table, number columns aligned, and a formula as math (KaTeX 0.19.8, MIT, inside the app; nothing is loaded from the network), with the text around them; the label says how many tables and formulas it found. Copy gives the text with tables and formulas in Markdown, and a question after it is about that text. A PDF is read page by page, each page marked. It is slow: on the emulator a full page took 4 to 6 minutes, a table alone about 40 s and a formula about 10 s, so the reading bubble shows the time so far and Stop, which ends the reading within seconds and keeps what was read. On the test pages, DT-OCR kept every table's rows, columns and cells, and wrote each formula as LaTeX; PP-OCRv5 reads the same cells as lines of words and cannot write formulas (tools/ocr-probe/results/DTOCR.md).

REST API: POST /chat/read takes "reader": "tables" and gives tables, formulas and stopped_before_end; GET /tables-formulas; POST /tables-formulas/pick {"choice": "dtocr"} or {"choice": "off"}, /cancel and /stop (docs/api.md). New unit tests (TablesFormulasTest) and emulator check V67.

Tested: 120 unit tests and all 67 emulator checks passed (V67 is new), and so did the update check from v0.5.0 (5 of 5). On the emulator, a full page with a table and a formula took 3.3 to 5.9 minutes, the two-page PDF 6.3 to 10.9 minutes, and Stop ended a reading in 8 to 10 seconds; the app used 1.73 GB of memory at its peak while reading. On the tester's phone, the update installed, DT-OCR-1.0 downloaded and it read a handwritten equation right (his words: "Works perfect like a charm"); tables, PDFs and Stop were tested on the emulator only.

## 0.5.0 (2027-01-01)

TinyASR English, a second speech-to-text model (the tester, Dec 30: "Can we try this as an additional option"; his choice "Both uses"; his OK on the drawings: "Good go ahead finish it"). TinyASR is Telegram's speech-to-text (github.com/dkaraush/tinyasr, Apache 2.0, the Dec 29 version). Whisper small stays as it was. TinyASR is downloaded (39 MB: the English model, 33 MB, the Silero voice detector and a 4 MB language check) only when you pick it. On the emulator's 80 LibriSpeech recordings, TinyASR got 5 words in 100 wrong against Whisper small's 3, and took 2.4 s for each minute of speech against 25.7 s; it used about 130 MB of memory against Whisper's 1.2 GB.

At the mic. Setup, Voice, Listening lists both. Pick TinyASR English and download it, and the mic in Ask and Chat uses it; the mic row names the one listening. TinyASR hears English only: with Whisper small on the phone too, a recording that the language check hears in another language goes to Whisper small. Pick Whisper small to use it for everything.

Spoken words in search. A new Spoken words drop-down on the Models page, Off by default. Pick TinyASR English and the app asks first, with the download, the memory, the number of recordings and how long they play, then writes down what's said in your audio files and the sound of your videos, the whole recording, in the background, with Stop and Continue and the time left. Search then finds the words, with the minute they were said: Ask shows "Said at 1:02" and a Play from 1:02 button, which opens a small player at that minute with the words around it. Before writing a recording down, the language check listens to its first 90 seconds; a recording in another language is left out and counted, and so is one with no speech. New recordings are written down when they are indexed. Off leaves the words out of search but keeps them, so turning it on again writes nothing again; Remove deletes TinyASR and the words. Nothing is uploaded.

REST API: POST /voice/listen takes "listener" and says which one wrote the words ("by"); POST /voice/select takes tinyasr-en; GET /spoken-words; POST /spoken-words/pick, /stop, /continue and /remove (docs/api.md). New unit tests (SpokenWordsTest) and emulator checks V65 and V66.

Tested: 114 unit tests and all 66 emulator checks passed (V65 and V66 are new), and so did the update check from v0.4.1. On the tester's OnePlus 8, the update installed and TinyASR English at the mic wrote down English. Spoken words in search was tested on the emulator only, not yet on a phone. The Galaxy S26 was not tested with this version.

## 0.4.1 (2026-12-28)

Context size for the model in use (the tester, Dec 26: "is there any way you could increase that number… Or better, if you give me a choice… I could assign my own number"; his OK on the drawings, Dec 27: "build both"). On the Models page, under Model in use, a Context size drop-down: 4,096 tokens (the default, as before), 8,192, 16,384, 24,576 or 32,768, or your own number from 2,048 to 32,768. Each size shows the memory it takes with the model in use and whether it fits the phone. The memory at 4,096 is the Models page's own figure; the extra for a larger size is what a larger cache took with the same model on a GitHub server (tools/ctx-probe, Dec 26). A size larger than the memory free right now is refused with a plain message, and the model stays at its size. The model loads again at the new size on its next answer; the translator stays at 4,096. A larger context lets Chat read a longer message, a longer document and more of the conversation; Ask gives the passages from your files the room the answer leaves (2,600 tokens at 4,096, as before).

Longest answer for cloud models (the tester, Dec 26, on Kimi K3's short answers). On the Cloud models page, under the model, a Longest answer drop-down: 2,048 tokens, 4,096 (the default, as in 0.4.0), 8,192 or 16,384, or your own number from 1,000 to 32,000. It is the most tokens the model may write for one answer, its thinking included. A model whose list gives its context is asked for no more than fits in it, and a model that refuses the number is asked again within 4,096.

REST API: POST /llm/settings {"context_tokens": 8192}; GET /llm gives context_tokens and the memory at each size. POST /cloud/settings {"answer_tokens": 8192}; GET /cloud gives answer_tokens. POST /chat gives prompt_tokens. New unit tests (SettingsV041Test) and emulator checks V63 and V64.

## 0.4.0 (2026-12-27)

A choice of picture search model (the tester, Dec 26: "It's not a replacement, it's an option"; his OK on the drawings: "Yes, build it"). The Models page has a Picture search drop-down: CLIP, built in, stays the default; WeMM-Embedding-Omni 0.9B (Tencent, Apache 2.0) is optional and is downloaded (1.57 GB) only when you pick it, after the app says its size and asks. WeMM then indexes your pictures in the background, with Stop and Continue and the time left; until its index covers what is indexed, search keeps using CLIP. Both indexes are kept, so switching back to CLIP indexes nothing again, and Remove deletes WeMM and its index. On the emulator's 33 test pictures, the right picture came first 27 times with CLIP and 30 times with WeMM; WeMM indexes much more slowly (on the emulator about 81 s a picture, CLIP under 1 s).

Audio and video inside WeMM (the tester, Dec 26: "Can we add audio video to but limit the size so the execution time is reasonable"; his limits: "Use these limits"). With WeMM picked, a sound file is searched by its first 60 seconds of sound, and a video by 16 pictures taken across the whole video plus its first 60 seconds of sound. Android's own decoders read the files (MP4, MKV, WebM, MP3, M4A, WAV, OGG and others); nothing is uploaded. On the emulator a video took about 4 minutes and a sound file about 1 minute. With CLIP, audio and video are found as before, by their tags and subtitle files.

A choice of search storage. A Search storage drop-down: Standard, built in, stays the default; sqlite-vector (sqliteai, Apache 2.0) is optional, for large collections. On the emulator, searching 100,000 vectors took 163 ms with Standard (plus loading) and 56 ms with sqlite-vector (7 ms compressed); at 1,000,000, Standard ran out of memory and sqlite-vector took 534 ms (72 ms compressed).

The rose fix (the tester, Dec 20 and Dec 26: "Add the rose fix"). A picture search no longer shows a picture only because a word printed on it names what you asked for, such as a page that says "rose" in a search for a rose. A picture is still found by a phrase printed on it, read in the same order (a screenshot that says "On-Device AI Test" for "on-device AI test").

Fixed after the tester's first test of this version on his Galaxy S26 (Dec 26), each with a check that fails without the fix:
- Empty answers in Chat from a cloud model that thinks before it answers (Kimi K3): its thinking used up the 512 tokens. Cloud answers now get room for 4,096 tokens, and an answer that is only thinking goes to the phone's model with a note.
- The Folders tiles left out audio and video. Each kind of file has its tile, they add up to the file count, and one of a kind reads "1 document".
- WeMM searches found nothing after pictures were indexed again: search now stays with CLIP until WeMM has caught up.
- "on-device AI test" with the Pictures filter left out the picture with those words (the first rose fix); fixed as above.

REST API: GET and POST /picture-search, POST /picture-search/stop, /continue, /cancel and /remove, and POST /search-storage (docs/api.md). New emulator checks V59 to V62.

## 0.3.3 (2026-12-25)

Cloud answer models with your own API key (asked for by the tester on Dec 24, moved ahead of 0.4.0). Setup has a Cloud models (optional) card, folded to one line like the others. Pick NVIDIA (build.nvidia.com) or OpenRouter, create a key on the provider's site, paste it in the box (which hides what you type) and press Save key. The app then reads the provider's model list into a drop-down: OpenRouter's free models first, with the paid ones and their price behind All; NVIDIA's catalog models, free with a key. The NVIDIA card names a few free models to look for: Kimi K3.1 Pro, MiniMax M3.1 Flash, GLM 5.3 Flash, Qwen4 35B and Nemotron 3 Ultra (from NVIDIA's model list on Dec 24). Check key sends a two-word question to the chosen model.

With cloud answers turned on, the answers in Ask and Chat are written by the chosen cloud model, so the question, the passages search found and the chat messages are sent to that provider. Each such answer has a cloud badge naming the provider and model ("Cloud · NVIDIA · minimax-m3.1-flash"). Pictures, translation, OCR, voice and indexing stay on the phone. When the cloud cannot answer (no internet, the key refused, the free limit reached, a server error), the phone's answer model writes the answer and a line under it says why. Answers on the phone stay the default: cloud answers are off until you turn them on.

The key is encrypted with AES-256-GCM under a key that Android Keystore makes and keeps in the phone's secure hardware (the security chip where the phone has one), as the tester chose. Only the encrypted bytes are stored, in the app's no-backup folder, so the key is in no backup or device transfer. It is never shown again after saving, never written to a log, and no REST route takes it or returns it; Remove key deletes it.

Free use as the providers or their users describe it (Dec 24): NVIDIA's catalog, about 40 requests a minute, meant for trying and development; OpenRouter's free models, 20 requests a minute and 50 a day, or 1,000 a day once 10 credits were bought. The model lists were read by a new workflow (cloud-probe) on a GitHub server.

REST API: GET /cloud; POST /cloud/settings, /cloud/models and /cloud/check (docs/api.md). Answers from /chat and /query say "cloud": true or false, and give "fallback_note" when the phone wrote the answer instead. A new check, V53, runs the whole flow on the emulator against a stand-in server: no real provider or key is used in the tests.

The Models pages, rebuilt from the tester's menu map and ten drawings (Dec 24 and 25: "The ones who are on the phone should be in one listing", "what model is in use, what model are in the library ... what level of quantization ... And then what could be added"). Setup has one Models row that says what is in use; it opens the Models page. At the top, a drop-down shows the model in use and lists every answer model on the phone below it, so switching is one tap. Under it, On this phone lists each model with its full name and quantization (such as "LFM3-VL 2B Q4_K_M"), its size, whether it reads pictures, and a tick on the one in use; each row's menu has Use, Details and Remove, and Remove asks first. The total space used is shown beside the heading. The search models sit in their own row with Download, a progress bar and Stop. The page's own menu holds Answer with a model, Describe pictures, Import a model file, Where files are kept and Cloud models. The Add a model button at the bottom opens a page with two tabs: Suggested, which names the best pick, a more accurate and a faster model for this phone and then the rest, with the translators under their own heading, and Hugging Face, with search and starter chips. Details opens as a panel from the bottom with the memory a model needs, whether it fits this phone and what its quantization means. Nothing over 4 GB is suggested.

Fixed: the Hugging Face LFM3-VL 2B Q4_K_M file never showed as installed (the tester, Dec 24: "why that Q4 KM, it says download, and when you try download, nothing shows up"). It is the same file as the built-in LFM3-VL 2B with a different picture part, so the app saved it under no model; later taps said done in two seconds and about 1.5 GB was left in the models folder. A Hugging Face file that matches a built-in model now downloads as that model and shows as on the phone, with Use or a tick in the file list. Files that no model uses, such as those 1.5 GB, show as their own row, "Files no model uses", with Remove after asking (REST: POST /llm/leftovers/remove).

Fixed before release: the app lacked the permission to see whether the phone is online, so the cloud check of the connection failed (GET /cloud answered with an error, and a cloud answer without the test server would have failed); the permission is added (it needs no prompt). A model that is downloading stays in view on Suggested with its bar and Stop, also when it was started from the longer list.

Translate under a chat answer (the tester, Dec 25: "just one interface and translate just becomes an option"; his OK on the drawing: "Perfect. That's exactly what I want"). A Translate icon in the row under each answer opens the translator's 11 languages, the last one used on top. The translation shows below the answer, which stays, marked with its language and translator ("Translation · Spanish · Hy-MT2 1.8B"), with a bar and Stop while it is written, then its own Copy, Read aloud in that language, and Share. The phone holds one model at a time, so the translator takes the answer model's place for a few seconds and the answer model is loaded again for the next question. REST: POST /chat/translate. The chat ideas now sit in one row under the message bar (his drawing OK: "Yes, build it"), on an empty chat and after OCR. New check V57.

The REST API in a browser (the tester, Dec 25: his browser, given 127.0.0.1:8080 without http://, tried https and showed nothing, and GET / listed only part of the addresses). A browser that opens http://127.0.0.1:8080 now gets a readable page: that it is running, the version, whether a token is needed, files indexed and the answer model, one line on what it is for with three examples (Termux, a script, Tasker), and every address in nine groups with a plain line each and curl examples to copy. Programs still get JSON, which now lists every address. Setup's REST API card shows the whole address with Copy and Open in browser. A new unit test fails when the code answers an address the list does not have; V58 checks the page, the JSON and the card.

A row on the Models pages shows its whole second line (size, pictures, Hugging Face): on the tester's S26 at a larger font it was cut to "Reads pictures · Hu…".

Changed: a newly downloaded answer model no longer becomes the model in use by itself (the tester, Dec 25: "No, I'll pick myself"); it does only when no answer model was in use. This replaces the 0.1.1 behaviour. Folders is as in 0.3.2; it comes next. New check V56 covers every part of the drawings on the emulator; V52, V54, V55 and the update check U80 now go through the new pages.

## 0.3.2 (2026-12-24)

Voice in and out (asked for by the tester on Dec 22). Answers can be read aloud with the speaker icon under each answer in the chat, and the microphone beside the message box writes down what you say into the box, so you can check it before sending. Everything runs on the phone through sherpa-onnx 2.0.4; the voices and Whisper are downloaded only when you choose them.

Three voices, compared side by side as the tester chose, with Android's own voice as the fallback (it takes over when a downloaded voice cannot speak the language or fails): Supertonic 3 (Supertone, 145 MB, English, Spanish, Hindi, Arabic, French, Portuguese, Russian, Japanese, German, Korean), Kokoro (176 MB, English and Chinese) and Pocket TTS (Kyutai, 200 MB, English). Whisper small (375 MB) listens in all 11 translator languages, or works the language out itself. Measured on a GitHub server, not a phone (tools/voice-probe/results/RESULTS.md): Supertonic 3 made speech about 12 times faster than it plays, Pocket TTS about 5 times, Kokoro about 1.5 times; Whisper small heard each voice's English back with 5 to 12 percent of characters wrong; Supertonic's Hindi and Whisper small's Hindi are both weak.

Setup has a Voice (optional) card: one drop-down lists the voices and Whisper with their size, languages and whether they are on the phone; pick one, then Download, Use, Try or Remove (the tester asked for "remove option too"). The Compare tab reads one sentence with every downloaded voice and shows how long each took, with Play.

REST API: GET /voice; POST /voice/download, /voice/remove, /voice/select, /voice/speak and /voice/listen (docs/api.md).

After the tester's first phone test of the voices (Dec 23: "The gui is cluttered. Need clean up, and use if drop down menus", and "Chat has audio option and other options. Is it possible to add same option to other translate and file"): every Setup card folds to one line that says where it stands, such as "Supertonic 3 reads, Whisper listens", and opens with a tap; a card starts open only when it needs something done (the search models before they are downloaded). The Voice card lost its introduction and its inner box. Translate has a microphone in its text box (Whisper listens for the From language, or works it out on Detect) and a speaker, Copy and Share under the translation, which is read in the target language. The Ask tab has a microphone in its search box and the same three icons under the answer. A new check, V52, covers these.

The APK stores its native libraries compressed (75 MB instead of 147 MB with the voice library); Android unpacks them once at install. A rare first-run fault is fixed: when two parts of the app created the shared model folder at the same moment, one model file could be saved in app storage and the text reader (PP-OCRv5) showed as not installed until the next start.

## 0.3.1 (2026-12-22)

OCR in the chat (asked for by the tester on Dec 21): attach a picture or a PDF in the Chat tab and tap OCR (the button was first called Read text; renamed at the tester's request on Dec 22). The text is read on the phone, by PP-OCRv5 for pictures and scanned pages and from the document's own text otherwise, and shown as a message marked as text read on the phone, not written by a model, with how many lines and how long it took. A question after it is about that text: the answer model gets the text as the document, cut to fit. REST API: POST /chat/read {"path": ...}.

Type with contrast (the tester asked for "some regular, some smaller to make screen more expressive"): reading text is 16 sp, secondary lines 14 sp, captions and labels 11 to 12.5 sp, titles 16 to 22 sp in SemiBold, close to Material 3's own scale; tab names are 12 sp on every phone.

Small icons under each answer in the chat, as in other chat apps (asked for by the tester on Dec 22): Copy, Retry (the last answer is written again for the same question and attachment, or the text is read again, and takes the old one's place), Share (Android's share sheet), and More, with Copy the question, Edit the question (the last question goes back into the message box with its attachment) and Delete. The speed and time of the answer moved to the end of that row in small type. REST API: POST /chat/retry.

Fewer details on screen (the tester: "You can hide some details in a drop down menu"): a card's long explanation shows two lines and opens with More; the index's detailed counts open with Details.

## 0.3.0 (2026-12-21)

A new look, interface only (nothing the app does has changed): a Second Brain mark (two halves of a brain joined by three points) on an indigo-to-violet tile, used for the launcher icon, the title bar and the chat; an indigo and teal palette in light and dark; the Inter typeface; outlined icons in the tab bar. The Chat tab is now a conversation: your messages on the right, the model's replies on the left with light formatting (bold, lists, code), and the message box with the paper clip and send button kept at the bottom. Chat and Translate are a two-part switch, and each reply has a copy button. Before a question, the Ask tab shows what is ready (files indexed, the answer model, offline) and every function as a tile (Chat, Translate, Folders, Compare, Models), so new functions get a tile rather than another tab.

Layout follows long-standing small-screen practice: on a tablet or an unfolded phone (600 dp wide or more, Android's window size classes) the tabs move to a rail on the left and screens keep a readable width (760 dp) in the middle; details most people do not need every time wait behind a tap (a result's relevance and how it matched, how an answer was made, the REST API settings, New chat in a menu). The Hugging Face card starts with a row of popular models that fit this phone, for people starting out. A new check, V47, opens every tab at a small phone size (360 dp) and a tablet size (800 dp). Its first run found the app name and the Compare tab name cut off at 360 dp; on phones under 400 dp wide the "On this phone" badge now shows only its lock, tab names are a little smaller and the language fields show the English name only (the list still shows each language's own name). The keyboard no longer opens by itself when the app starts (seen at the small phone size, where it covered the tiles).

Chat tab: talk to the answer model directly, without searching your folders, and attach a picture or a PDF to ask about it. A picture goes to a model that reads pictures; a document is read as indexing reads it (scanned pages included) and the passages closest to the question are given to the model with their page numbers. Earlier messages are kept while they fit. Nothing is added to the index.

Translator, beside the chat: typed text, or the text read from an attached picture or PDF, between English, Spanish, Chinese, Hindi, Arabic, French, Portuguese, Russian, Japanese, German and Korean (the 11 the tester chose), with the source language detected or chosen; Arabic is shown right to left; long text is translated in pieces. Two translation models are in the library: Hy-MT2 1.8B (Tencent), the default the tester chose after the comparison, and TranslateGemma 4B (Google); Qwen3.5 4B is the alternative. Compared with Qwen3.5 4B and Qwen2.5 1.5B on 210 translations each (NTREX-128 news sentences, both directions, chrF++, tools/translate-probe/results/RESULTS.md): Hy-MT2 1.8B 44.5 from English and 53.4 into English, Qwen3.5 4B 43.4 and 57.1, TranslateGemma 4B 42.6 and 52.8, Qwen2.5 1.5B 31.8 and 46.9; Hy-MT2 was twice as fast as Qwen3.5 4B with half the memory.

Models from Hugging Face: search Hugging Face from Setup (GGUF files only, sending only the search words), see each file's size, whether it fits this phone and its quantization in plain words, and add one by search or by repository name. It is downloaded from the repository's current commit, checked against Hugging Face's SHA-256 and listed under "From Hugging Face" with Remove. Five popular models from other makers, each checked with the app's llama.cpp first, are listed under "Popular on Hugging Face": Llama 3.2 3B, Phi-4-mini, SmolLM3 3B, Granite 4.2 3B and Ministral 3 3B (reads pictures).

Recommended for this phone: Setup reads the phone's memory, free storage and chip, explains how large a model it can run and what quantizations mean, and offers one best pick with a faster and a more accurate alternative, each with a Download button.

The Compare tab can also translate one sentence into the 10 other translator languages with each chosen model, so the translation models can be compared on a phone.

REST API: POST /chat, /chat/reset, /translate, /translate/model, /hf/search, /hf/files and /hf/add; GET /advice (docs/api.md).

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
