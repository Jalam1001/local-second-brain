# User guide

## Asking

Type what you remember, in plain English, on the Ask tab. Examples that work well: "find everything I have about neural networks", "show me photos of circuit boards", "which recordings talk about blood sugar", "documents about Claude Shannon", "apps for calculations". Category words narrow the search: documents, notes, PDFs; photos, pictures, screenshots, images; recordings, audio, songs; videos, clips; apps, APKs. The filter chips above the results do the same.

Each result shows the file, its category and format, a relevance score, and the passage or picture that matched, with where it was found: page, section, timestamp, filename, metadata or a video frame. Tap Open to open the original file in another app.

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

## Answer models and the Compare tab

Setup lists every answer model by maker (Qwen, Liquid AI, OpenBMB, Google), marked In use, Available (on the phone) or Download from source. Tap an available model to use it; Remove frees its space. Downloaded models are kept in the LocalSecondBrain folder and survive updates and reinstalls.

The Compare tab gives the models you tick the same questions and pictures, and shows for each answer and description the time, tokens per second and memory used. Rate each answer Good, So-so or Wrong; runs and ratings are kept in LocalSecondBrain/bench, so you can compare phones too.

## Search inside pictures, audio and video

Photos, screenshots, diagrams and the four sampled frames of each video are searched by what they look like. Audio and video are searched by their name-independent metadata (title, artist, album, comment tags) and by a transcript or subtitle file with the same name (.srt, .vtt, .lrc or .txt) if you have one. Text inside pictures and scanned pages is read on the device (from 0.1.1). Speech is not recognised yet; see limitations.md.

## Privacy

Files are read, never modified, moved or uploaded. The index lives in the app's private storage and is excluded from Android backups. After the model downloads the app needs no network, including for written answers; the API answers only on this device.
