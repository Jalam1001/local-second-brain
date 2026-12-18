# Changelog

## 0.1.0 (unreleased)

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
