# Roadmap

v0.2: OCR for images and scanned PDFs (on-device text recognition), so screenshots and whiteboard photos become searchable by their words. Speech-to-text for audio and video with a small Whisper model, run only when the device is charging. XLSX, PPTX and EPUB extraction.

v0.3: a stronger multilingual text model (for example EmbeddingGemma or multilingual-e5-small) and SigLIP 2 for images, offered as optional larger downloads with the current models as the small default. A reranker for the top results.

v0.4: an optional on-device language model for real summaries over the evidence, on devices with enough memory, keeping the quote-only answer as the default. Automatic re-indexing when files change. Search by example image.

Always: everything stays on the device, files are never modified, every release carries a verification report.
