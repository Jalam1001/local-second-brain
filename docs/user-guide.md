# User guide

## Finding your way (from 0.3.0)

Five tabs: Ask, Chat, Folders, Compare and Setup. On a phone they are along the bottom; on a tablet or an unfolded phone (600 dp wide or more) they are down the left side and the screens stay a readable width in the middle. Before you ask anything, the Ask tab shows what is ready (files indexed, the answer model, offline) and a tile for each function; tap a tile to open it. Details that most people do not need every time wait behind a tap: "Details" on a search result shows its relevance and how it matched, a tap on the line under an answer shows how it was made, the menu (three dots) on the Chat tab holds New chat and Copy the whole chat, and each Setup card folds to one line until you tap it.

## Asking

Type what you remember, in plain English, on the Ask tab. Examples that work well: "find everything I have about neural networks", "show me photos of circuit boards", "which recordings talk about blood sugar", "documents about Claude Shannon", "apps for calculations". Category words narrow the search: documents, notes, PDFs; photos, pictures, screenshots, images; recordings, audio, songs; videos, clips; apps, APKs. The filter chips above the results do the same.

Each result shows the file, its category and format, its folder and the passage or picture that matched; "Details" adds its relevance score and how it matched, with where it was found: page, section, timestamp, filename, metadata or a video frame. Tap Open to open the original file in another app.

After a search you can ask where the results are: "show me the original location of this information", "where are these stored?". The app answers with the full paths of the previous results instead of searching again. Other follow-ups, such as narrowing to one kind of file, are asked as a new question with a category word.

When nothing in the index is relevant enough the app says so instead of guessing. When the closest results are only weak matches, it says that nothing clearly matches and labels them "weak match". Describe what is in the file or picture: words that only judge, like "a good image" or "some photos", give the search nothing to compare, so the app asks what the picture should show. Choosing the Images or Video filter counts as asking about how things look, just like writing "photos of".

A written answer can take a minute or more on a phone, longer for long documents. Stop, next to Ask, ends it at once; the search results and the summary of what was found stay.

## Pictures of something

To find pictures that show something, say so: "photos of a rose", "pictures of my cat", or tap Pictures and type "rose". Pictures then match by what they show (their look and the description written for them), so a photo of a page that mentions roses, or a file named rose, is left out. For screenshots, posters, scans, slides and receipts the text read in them still counts. A question without a picture word ("rose") finds every file that mentions it, documents included.

## Every file in a folder

Ask about every file, or about a folder by name, for example "describe each file in second_brain" or "list all pictures in Holidays". The app lists every indexed file of that folder with one line each: the picture description, text read in the picture, or the title, page count and opening text of a document. Pictures not described yet are described five at a time, and Stop ends that. If you index several folders and the question names none, the app asks which one you mean; ask about "the folders" or "all my folders" to list every file of every folder.

## The answer text

Two things appear above the results. First a summary the app writes itself from the results: what you have about the question and in which folders, for example "You have 3 files about "neural networks": 2 documents and 1 recording. In Documents: doc_0001.pdf and doc_0002.md." It shows straight away.

Then, if the answer model is installed (Setup tab, "Answer model"), the model reads the numbered results and writes a short answer while you watch, such as "You have notes on how neural networks learn [1] and a lecture recording that explains backpropagation [3]." [n] means result n in the list below, where you see the file, its location and the passage it used. If your files do not answer the question it says "I could not find this in your files." With Qwen3.5 4B the app also describes your pictures after indexing (a sentence or two each, shown on the result card as "Description"), and it reads text in screenshots, photos of papers and scanned PDF pages ("Text in the picture", or "read from the page image"). The answer model reads those too, so it can answer from a receipt photo or a scanned warranty. When a picture has no description or text yet, you get the summary and the pictures themselves. The model only sees the retrieved passages, runs entirely on the device and sends nothing anywhere. You can switch it off on the Setup tab and keep only the summary.

Everything quoted under a result comes word for word from your file.

## Folders and indexing

Add or remove folders on the Folders tab. "Index now" processes only new and changed files and drops deleted ones, so it is cheap to run again. You can cancel a run; the next run continues where it stopped. The Index panel shows how many files of each kind are indexed and lists files that failed (for example a damaged PDF) or are not supported.

Adding a folder: tap Download, Documents, DCIM or another common folder on the Folders tab, or Browse all folders to pick any folder on the phone or an SD card. Android's own folder picker is still there, but it refuses Download and the top of internal storage, so the app lists folders itself with its All files access. The LocalSecondBrain folder, where models and comparison results are kept, is never indexed.

## The Models page (from 0.3.3)

Open Setup, then Models. At the top, a drop-down shows the answer model in use; tap it and pick another model on the phone to switch. Under it, On this phone lists each model with its full name and quantization (such as LFM3-VL 2B Q4_K_M), its size, whether it reads pictures, and a tick on the one in use. Each row's menu has Use, Details and Remove; Remove asks first. The search models have their own row with Download, a progress bar and Stop. Files that no model uses, such as an unfinished download, show as "Files no model uses" with Remove.

Add a model, at the bottom, has two tabs. Suggested names the best pick for this phone, a more accurate and a faster one, then the rest, with the translators under their own heading. Hugging Face searches for models the app can run. A model you download waits on the phone until you pick it in the drop-down; it becomes the model in use by itself only when no answer model was in use. Downloaded models are kept in the LocalSecondBrain folder and survive updates and reinstalls. Nothing over 4 GB is suggested.

The Compare tab gives the models you tick the same questions and pictures, and shows for each answer and description the time, tokens per second and memory used. Turn on the translation switch to also translate one sentence into the 10 other translator languages with each model (translation models only translate). Rate each answer Good, So-so or Wrong; runs and ratings are kept in LocalSecondBrain/bench, so you can compare phones too.

## Chat (from 0.3.0)

The Chat tab talks to the answer model directly; your folders are not searched. Tap the paper clip beside the message box to attach a picture or a PDF and ask about it. A picture goes to the answer model's picture reader, so the answer model must be one with picture reading (Qwen3.5 4B, LFM3-VL 2B, MiniCPM-V 4.6, Gemma 4 E2B or Ministral 3 3B). A PDF, or a text file, is read the way indexing reads it, text in scanned pages included, and the passages closest to your question are given to the model with their page numbers. After attaching, OCR shows the words in the picture or PDF as a message (read on the phone by the text reader, PP-OCRv5, for pictures and scanned pages); ask about that text next, for example "Summarise this text". Earlier messages of the chat are kept while they fit; "New chat", in the menu (three dots), starts over. Under each answer are small icons: Copy, Retry (writes the last answer again, or reads the text again), Share, Translate, Read aloud, and More, with Copy the question, Edit the question (last answer) and Delete. Translate (from 0.3.3) opens the 11 languages, the last one used on top; the translation appears below the answer, which stays, marked with its language and translator, with its own Copy, Read aloud in that language and Share. Pick another language to translate the same answer again. The phone holds one model at a time, so the translator takes the answer model's place for a few seconds. Ideas to start with sit in a row under the message bar (from 0.3.3) on an empty chat and after OCR; tap one to send it. Attached files are copied into the app's cache for a day and are not added to the index.

## Translate (from 0.3.0)

The Translate tab, beside Chat, translates between English, Spanish, Chinese, Hindi, Arabic, French, Portuguese, Russian, Japanese, German and Korean. Leave "From" on Detect, or pick the language; pick "To"; type or paste the text, or attach a picture or PDF and its text is read first so you can check it; then tap Translate. Arabic is shown right to left. Long text is translated in pieces. The translator uses Hy-MT2 1.8B (Tencent) unless you choose another model, and offers to download it (1.1 GB) the first time; any model on the phone can translate, Qwen3.5 4B being the alternative. TranslateGemma 4B (Google) is also in Setup under Translation. How they compared with Qwen on the 11 languages is in tools/translate-probe/results/RESULTS.md.

## Models from Hugging Face (from 0.3.0)

On the Models page, tap Add a model, then the Hugging Face tab. Starter chips name popular models that fit this phone; the search finds models this app can run (GGUF files). Your search words are sent to Hugging Face, only when you search. Open a result to see its files with their size, whether each fits this phone, and its quantization in plain words, then Download. The file is checked against the SHA-256 that Hugging Face gives for it, and the picture part (mmproj) comes with it when the repository has one. A file that matches a built-in model downloads as that model. Repositories that need a sign-in, files split into parts and architectures this app's llama.cpp does not know are shown but cannot be added.

## Cloud models (from 0.3.3, optional)

On the Models page menu, open Cloud models. Pick NVIDIA (build.nvidia.com, free models with a key) or OpenRouter, make a key on the provider's site, paste it and tap Save key. Pick a model from the list and tap Check key, then turn cloud answers on. The key is encrypted with Android Keystore, kept out of backups, never shown again and never sent to the REST API; Remove key deletes it. With cloud answers on, the question, the passages found and the chat messages go to that provider, and each such answer has a cloud badge. Pictures, translation, OCR, voice and indexing stay on the phone. With no internet or a refused key, the phone writes the answer and says why. Cloud answers are off until you turn them on.

## The REST API (from 0.3.3)

Other apps on the phone, such as Termux, Tasker or your own scripts, can search and ask through a small web address that answers only on this phone. Turn it on in Setup, on the REST API card. The card shows the whole address, http://127.0.0.1:8080, with Copy and Open in browser. In a browser, type the http:// part too, or the browser tries https and shows nothing. The page lists every address in plain words, grouped, with curl examples to copy, for example: curl -s http://127.0.0.1:8080/status. Programs that ask for JSON get JSON. If you set an access token, programs send it as Authorization: Bearer and your token. Details are in api.md.

## Picture search model and search storage (from 0.4.0)

On the Models page, under Search models, the Picture search drop-down picks the model that searches pictures. CLIP is built in and is the default. WeMM-Embedding-Omni 0.9B is optional: pick it, read its size (1.57 GB) and tap Download. It then indexes your pictures, videos and sound files in the background; the row shows how many are done and the time left, with Stop and Continue. Until it has caught up, searches use CLIP. With WeMM, a sound file is searched by its first 60 seconds of sound, and a video by 16 pictures across it and its first 60 seconds of sound. Both indexes are kept: switch back to CLIP at any time and nothing is indexed again. The row's menu has Remove, which deletes WeMM and its index.

The Search storage drop-down picks where vectors are searched: Standard, built in, or sqlite-vector, which is faster for very large collections.

## Context size and Longest answer (from 0.4.1)

On the Models page, under Model in use, Context size sets how many tokens the model on the phone reads at once: your question, the passages from your files or the conversation, and its answer. 4,096 is the default; 8,192, 16,384, 24,576 and 32,768 are in the list, and Your own number takes any size from 2,048 to 32,768. Each size shows the memory it takes with the model in use and whether it fits the phone. A larger size lets Chat read a longer message or document, but takes more memory and makes the model read longer before it answers. If a size needs more memory than is free right now, the app says so and keeps the size you had. The translator always reads 4,096.

On the Cloud models page, under the model, Longest answer sets the most tokens a cloud model may write for one answer, its thinking included: 2,048, 4,096 (the default), 8,192 or 16,384, or your own number from 1,000 to 32,000. If a thinking model such as Kimi K3 stops short, pick a longer one.

## TinyASR and Spoken words (from 0.5.0)

In Setup, Voice, the Listening group lists Whisper small and TinyASR English, Telegram's speech-to-text (Apache 2.0). TinyASR is a 39 MB download, about 10 times faster than Whisper small and a little less exact: on our test recordings it got 5 words in 100 wrong, against Whisper's 3. Once downloaded it is what the mic in Ask and Chat uses, and the mic row says which one is listening. TinyASR hears English only; with Whisper small on the phone too, the mic hands speech in another language to Whisper small. Pick Whisper small in the same list to use it for everything.

On the Models page, under Search models, the Spoken words drop-down is Off until you pick TinyASR English. The app first says what it will download, the memory it takes, how many recordings there are and how long they play, and asks. It then writes down what is said in your audio files and the sound of your videos, the whole recording, in the background, with Stop, Continue and the time left. Before writing a recording down it listens to its first 90 seconds, and a recording in another language, or with no speech, is left out and counted. New recordings are written down when they are indexed. Search then finds the words: a result shows "Said at 1:02" with the words, and Play from 1:02 opens a small player at that minute with the words around it. Off leaves the words out of search but keeps them; Remove, in the row's menu, deletes TinyASR and the words.

## Tables and formulas (from 0.5.1)

On the Models page, under Search models, the Tables and formulas drop-down is Off until you pick DT-OCR-1.0 (inclusionAI, Apache 2.0). The app first says what it downloads (1.0 GB), the memory it takes while reading, how fast it is and that it reads English and Chinese, and asks. Once it is on the phone, tapping OCR in Chat on an attached picture or PDF asks which reader to use: Words (PP-OCRv5, under a second, as before) or Tables and formulas (DT-OCR-1.0). DT-OCR shows a table as a table and a formula as math, and Copy gives the text with the table and formula in Markdown; a question after it is about that text. A PDF is read page by page, each page marked. It is slow: on the emulator about 40 s a table, 10 s a formula and 4 to 6 minutes a full page, so the reading bubble shows the time so far and Stop, which ends the reading within seconds and keeps what was read. Search and Translate keep using PP-OCRv5. Picking Off asks, then deletes DT-OCR.

## Search inside pictures, audio and video

Photos, screenshots, diagrams and the four sampled frames of each video are searched by what they look like. Audio and video are searched by their name-independent metadata (title, artist, album, comment tags) and by a transcript or subtitle file with the same name (.srt, .vtt, .lrc or .txt) if you have one. Text inside pictures and scanned pages is read on the device (from 0.1.1). From 0.4.0, with WeMM picked as the picture search model, the sound of audio files and the pictures and sound of videos are searched too, as above. From 0.5.0, with Spoken words on, what is said in English is written down and searched too, as above.

## Privacy

Files are read, never modified, moved or uploaded. The index lives in the app's private storage and is excluded from Android backups. After the model downloads the app needs no network, including for written answers, chat and translation; searching Hugging Face sends your search words to Hugging Face; cloud answers, when you turn them on, send the question and the passages found to the provider you chose; the API answers only on this device.
