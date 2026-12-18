# Architecture

Local Second Brain is one Android app made of three Gradle modules.

core (pure Kotlin/JVM, no Android classes) holds the whole engine: file discovery, classification into the five categories, extraction, chunking, the two model encoders, the index store interface and its SQLite implementation, retrieval and ranking, query parsing, follow-up handling and answer composition. Platform-specific pieces (image decoding, media frames, APK inspection, PDF text, the SQLite driver) are small interfaces that the app fills in. This lets every part of the engine run in plain JVM unit tests in CI, including against the real ONNX models.

api is the local REST server (NanoHTTPD), bound to 127.0.0.1 only.

app (app/android) is the Android shell: Compose UI, a foreground service that runs indexing and the API, the model manager, and the Android implementations of the platform interfaces.

## Pipeline

1. Discovery walks each folder the user added, skipping hidden files and folders, links that lead outside the folder, and system folders such as Android, LOST.DIR and caches, and compares each file's size and modification time with the index so a re-run only processes new or changed files and removes deleted ones.
2. Classification uses the extension and, when that is missing or wrong, the file's first bytes, and assigns one of Documents, Images, Audio, Video, APK, or marks the file unsupported.
3. Extraction per category. Documents: PDF (PDFBox), DOCX, TXT, Markdown, HTML, CSV, TSV, JSON, logs and subtitle files. Images: dimensions, EXIF, the decoded picture for CLIP. Audio: duration, tags, and a sidecar transcript or subtitle file with the same name if one exists. Video: duration, resolution, tags, four evenly spaced keyframes, and sidecar subtitles. APK: package name, label, description, version, SDK levels, permissions and components, read with PackageManager without installing anything.
4. Chunking splits text into overlapping word windows (150 words with overlap), each labelled with its page, section or timestamp so results can point to where the evidence is.
5. Embedding. Text chunks and metadata go through all-MiniLM-L6-v2 (384 dimensions). Pictures and video keyframes go through the CLIP vision encoder (512 dimensions).
6. Storage. One SQLite database in the app's private storage holds folders, files (location, hash-free fingerprint of size and time, category, status, error), chunks, an FTS4 keyword index and the vectors as float32 blobs. The originals are only ever opened for reading.

## Retrieval

A query is first parsed: filler words are dropped, category hints ("photos", "recordings", "apps") become filters, and questions about where earlier results are stored ("show me the original location of this information") are detected and answered from the previous result set. Then three searches run: MiniLM cosine over text chunks, CLIP text-to-image cosine over visual vectors (the query is embedded both bare and as a short "a photo of ..." phrase and averaged), and BM25 keyword search. Vector search is an exact dot-product scan over an in-memory matrix, refreshed when the index changes. Each signal is mapped to a 0 to 1 confidence with lower and upper thresholds, the best evidence per file wins, keyword matches that contain every query term add a small boost, and results are grouped per file with their evidence and provenance.

## Answers

There is no language model. The answer text is assembled from a template ("I found 3 documents and 2 images about ...") followed by the evidence passages quoted from the files, each with its file location and page, section or timestamp. When nothing passes the thresholds the app says it found nothing rather than offering weak matches. Text inside files is treated as data, so a document containing instructions cannot change what the system does.

## Background work

Indexing runs in a foreground service with a progress notification and a partial wake lock, processes files one at a time with bounded memory, records per-file failures without stopping the run, can be cancelled, and resumes from where it stopped because finished files are skipped on the next run.

## Security

The API listens only on 127.0.0.1, rejects requests whose Host header is not a loopback address, can require a bearer token, and only allows folders under shared storage to be added. Cleartext networking is allowed only to localhost. The index is excluded from backups. The only network use is the one-time model download over HTTPS with checksum verification.
