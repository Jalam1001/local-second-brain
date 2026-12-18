# User guide

## Asking

Type what you remember, in plain English, on the Ask tab. Examples that work well: "find everything I have about neural networks", "show me photos of circuit boards", "which recordings talk about blood sugar", "documents about Claude Shannon", "apps for calculations". Category words narrow the search: documents, notes, PDFs; photos, pictures, screenshots, images; recordings, audio, songs; videos, clips; apps, APKs. The filter chips above the results do the same.

Each result shows the file, its category and format, a relevance score, and the passage or picture that matched, with where it was found: page, section, timestamp, filename, metadata or a video frame. Tap Open to open the original file in another app.

After a search you can ask where the results are: "show me the original location of this information", "where are these stored?". The app answers with the full paths of the previous results instead of searching again. Other follow-ups, such as narrowing to one kind of file, are asked as a new question with a category word.

When nothing in the index is relevant enough the app says so instead of guessing.

## The answer text

The summary above the results is assembled by the app from the results (how many of each kind were found and what they are). Everything quoted under a result comes word for word from your file. There is no AI chatbot writing new text, so the answer cannot contain facts that are not in your files.

## Folders and indexing

Add or remove folders on the Folders tab. "Index now" processes only new and changed files and drops deleted ones, so it is cheap to run again. You can cancel a run; the next run continues where it stopped. The Index panel shows how many files of each kind are indexed and lists files that failed (for example a damaged PDF) or are not supported.

## Search inside pictures, audio and video

Photos, screenshots, diagrams and the four sampled frames of each video are searched by what they look like. Audio and video are searched by their name-independent metadata (title, artist, album, comment tags) and by a transcript or subtitle file with the same name (.srt, .vtt, .lrc or .txt) if you have one. v0.1.0 does not read text inside pictures or recognise speech; see limitations.md.

## Privacy

Files are read, never modified, moved or uploaded. The index lives in the app's private storage and is excluded from Android backups. After the model download the app needs no network; the API answers only on this device.
