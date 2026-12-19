# Changelog

## 0.1.1 (not released yet)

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
