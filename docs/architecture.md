# Architecture

Local Second Brain is one Android app made of three Gradle modules.

core (pure Kotlin/JVM, no Android classes) holds the whole engine: file discovery, classification into the five categories, extraction, chunking, the two model encoders, the index store interface and its SQLite implementation, retrieval and ranking, query parsing, follow-up handling and answer composition. Platform-specific pieces (image decoding, media frames, APK inspection, PDF text, the SQLite driver) are small interfaces that the app fills in. This lets every part of the engine run in plain JVM unit tests in CI, including against the real ONNX models.

api is the local REST server (NanoHTTPD), bound to 127.0.0.1 only.

app (app/android) is the Android shell: Compose UI, a foreground service that runs indexing and the API, the model managers, the llama.cpp bridge (src/main/cpp), and the Android implementations of the platform interfaces. The retrieval-augmented generation logic (prompt, source numbering, citation checks) is in core/rag and is unit-tested on the JVM with a scripted model.

## Pipeline

1. Discovery walks each folder the user added, skipping hidden files and folders, links that lead outside the folder, and system folders such as Android, LOST.DIR and caches, and compares each file's size and modification time with the index so a re-run only processes new or changed files and removes deleted ones.
2. Classification uses the extension and, when that is missing or wrong, the file's first bytes, and assigns one of Documents, Images, Audio, Video, APK, or marks the file unsupported.
3. Extraction per category. Documents: PDF (PDFBox), DOCX, TXT, Markdown, HTML, CSV, TSV, JSON, logs and subtitle files. Images: dimensions, EXIF, the decoded picture for CLIP. Audio: duration, tags, and a sidecar transcript or subtitle file with the same name if one exists. Video: duration, resolution, tags, four evenly spaced keyframes, and sidecar subtitles. APK: package name, label, description, version, SDK levels, permissions and components, read with PackageManager without installing anything, plus a short passage of the app and screen names split into words with common short forms spelled out (an app labelled "Arity" whose main screen is "Calculator" is found as a calculator). Animated GIFs record their frame count so they can be found as animations.
4. Chunking splits text into overlapping word windows (150 words with overlap), each labelled with its page, section or timestamp so results can point to where the evidence is.
5. Embedding. Text chunks and metadata go through all-MiniLM-L6-v2 (384 dimensions). Pictures and video keyframes go through the CLIP vision encoder (512 dimensions).
6. Storage. One SQLite database in the app's private storage holds folders, files (location, hash-free fingerprint of size and time, category, status, error), chunks, an FTS4 keyword index and the vectors as float32 blobs. The originals are only ever opened for reading.

## Retrieval

A query is first parsed: filler words are dropped, category hints ("photos", "recordings", "apps") become filters, and questions about where earlier results are stored ("show me the original location of this information") are detected and answered from the previous result set. Then three searches run: MiniLM cosine over text chunks, CLIP text-to-image cosine over visual vectors (the query is embedded both bare and as a short "a photo of ..." phrase and averaged), and BM25 keyword search. Vector search is an exact dot-product scan over an in-memory matrix, refreshed when the index changes. Each signal is mapped to a 0 to 1 confidence with lower and upper thresholds, the best evidence per file wins, keyword matches that contain every query term add a small boost, and results are grouped per file with their evidence and provenance.

## Answers

Every question gets two answers built from the same retrieved results.

The summary is written by the app itself, with no model: what you have and where it is, for example "You have 3 files about "neural networks": 2 documents and 1 recording. In Documents: doc_0001.pdf and doc_0002.md. In Recordings: rec_0001.mp3." It appears straight away and is always available.

The written answer comes from a local language model (retrieval-augmented generation). The top results, at most six files with up to two passages each and their details (title, artist, package name, date and so on), are numbered [1] to [n] and given to the model with instructions to answer only from them, to say which files hold the answer, to cite them as [n], and to reply exactly "I could not find this in your files." when they do not answer the question. The prompt is kept under 2,600 tokens by dropping the weakest sources first. The model never sees file paths; the app shows the location of every cited result itself, so a location in an answer always comes from the index, not from the model. Citations that do not match a numbered source are removed and reported. If the model writes no numbers at all, the app attaches each sentence to the source whose file name it mentions or with which it shares the most words, and reports those numbers separately (citations_added_by_app in the API, a note under the answer in the app), so nobody mistakes them for the model's own. Passages are marked as data and the model is told to ignore instructions inside them; the verification run includes a file that tries this.

The runtime is llama.cpp (tag b13468, built from source for arm64-v8a and x86_64 into the APK, CPU only, about 4 threads, 4,096-token context, greedy decoding with a light repeat penalty, at most 320 answer tokens). The model file is not in the APK: it is downloaded once from a pinned revision and checked against its SHA-256, or imported from a folder. If no model is installed, the model is switched off, or generation fails, the summary and results are shown on their own. The model is loaded on the first question and released when Android asks the app to free memory.

When nothing passes the retrieval thresholds the app says it found nothing and does not call the model at all. The model reads text only, so when every match is a picture or video found by its look with no readable text, the app shows the summary instead of asking the model. When the model says it found nothing although retrieval found a close match (confidence 0.6 or more), the app treats that as the model's mistake and shows the summary of what you have and where, with a note.

## Background work

Indexing runs in a foreground service with a progress notification and a partial wake lock, processes files one at a time with bounded memory, records per-file failures without stopping the run, can be cancelled, and resumes from where it stopped because finished files are skipped on the next run.

## Security

The API listens only on 127.0.0.1, rejects requests whose Host header is not a loopback address, can require a bearer token, and only allows folders under shared storage to be added. Cleartext networking is allowed only to localhost. The index is excluded from backups. The only network use is the one-time download of the search models and, if you choose, the answer model, over HTTPS with checksum verification. Questions, files and answers never leave the device.
