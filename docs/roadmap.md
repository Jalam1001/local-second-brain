# Roadmap

The version plan follows section 19 of the [PRD](PRD.md). The items under each version that come from v0.1.0's own limitations are my proposals.

v0.2, distributed storage discovery: index SMB/Samba shares on Windows and Linux computers and network storage into the same index, without copying the files. The engine already reads files through a storage-source interface (core/.../discovery), so a network source plugs in beside the local one. Also proposed for v0.2: user-adjustable processing limits in the app (they are fixed defaults in v0.1.0) and automatic re-indexing when files change.

v0.1.1 brought forward two v0.3 items after the first phone test: on-device OCR for screenshots, photos of text and scanned PDFs, and a larger answer model (Qwen3.5 4B) that also describes pictures.

v0.3, enhanced multimedia understanding: speech recognition for recordings and videos with a small Whisper model, run while charging; more keyframes per video with segment-level results; optional larger models (for example EmbeddingGemma or multilingual-e5 for text, SigLIP 2 for images) offered as extra downloads; a reranker for the top results; larger or faster answer models and GPU or NPU acceleration for them; answers that use earlier questions in the conversation; XLSX, PPTX and EPUB extraction; APK icon analysis.

v0.4, personal knowledge graph: extract concepts, entities and relationships from the index and connect related information across formats and storage locations.

v0.5, executable information workflows: connect the knowledge graph and the REST API to user-authorised scripts, tools and agents.

Always: processing stays on the user's devices, files are never modified, and every release ships with a verification report.
