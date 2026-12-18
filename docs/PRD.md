# Product Requirements Document (PRD)

# Local Second Brain
## Personal Multimodal Information Discovery and Retrieval System

**Initial Release:** v0.1.0
**Development Agent:** Duet (Anthropic)
**Project Category:** AIoT — Personal Knowledge and Information Management
**Primary Platform:** Android
**Repository Name:** `local-second-brain`

## 1. Project Initialization

This is a new, independent software development project. Do not modify any existing project or repository belonging to the user.

Begin by establishing a new GitHub repository named `local-second-brain` and a corresponding GitHub Pages project website.

The project title shall be:

**Local Second Brain — Personal Multimodal Information Discovery and Retrieval System**

Establish the repository structure, project documentation, development roadmap, version control and release-management procedures before substantive implementation.

The GitHub Pages website shall provide:

- Project introduction and objectives.
- Architecture overview.
- Current development status.
- Supported functionality.
- Screenshots and demonstrations when available.
- Installation instructions.
- APK download links.
- API documentation.
- Benchmark and verification results.
- Development roadmap.
- Link to the source repository.

The website shall be updated as the project progresses.

## 2. Project Vision

Individuals accumulate enormous quantities of digital information across smartphones, tablets, desktop computers and network storage systems. This information exists in multiple formats, including documents, images, audio recordings, videos and software applications.

Conventional file managers primarily organize information according to filenames, directory structures and physical storage locations. These mechanisms become increasingly inadequate as personal information collections grow.

The objective of Local Second Brain is to construct a semantic information layer over an individual's existing digital storage environment.

Instead of requiring the user to remember filenames or directory locations, the system shall enable information discovery and retrieval through natural-language queries based on the meaning and contents of stored information.

The system shall operate locally, preserving user ownership, privacy and control over personal information.

Original files shall remain in their existing locations.

## 3. Scope of Version 0.1

The initial prototype shall operate on a single Android device.

It shall discover, classify, analyze, index and retrieve information from user-authorized local storage directories.

The initial release shall establish the foundational architecture for future expansion into distributed storage, knowledge graphs and executable information workflows.

Version 0.1 shall not attempt to implement the complete long-term Second Brain vision.

The primary objective is to demonstrate reliable semantic information discovery and source-aware retrieval on a resource-constrained Android device.

## 4. Existing Open-Source Research

Before selecting an implementation architecture, investigate the following existing open-source projects.

### 4.1 Better Files

https://github.com/aipdv/better-files

Potentially suitable as a native Android foundation for file discovery, local indexing, document search and semantic image retrieval.

Investigate its existing Android architecture, inference engines, storage access mechanisms and network-storage capabilities.

### 4.2 Soma

https://github.com/AwesomeDog/soma

Investigate its multimodal semantic indexing architecture, local database, retrieval engine, command-line interface and HTTP API.

### 4.3 Unfoldly

https://github.com/Unary-Works/Unfoldly

Investigate its multimodal information processing, conversational retrieval, local inference and source-provenance architecture.

### 4.4 Magpie

https://github.com/newdee/magpie

Investigate its lightweight indexing architecture, semantic embeddings, multimedia processing and agent integration capabilities.

### 4.5 FrameScout

https://github.com/bobgsning/FrameScout

Investigate its image understanding, natural-language image search, video keyframe analysis, OCR and local inference capabilities.

### 4.6 OmniSearch

https://github.com/Suman-2901/MediaSearch

Investigate its modular multimodal information extraction, embedding generation, indexing and retrieval architecture.

### 4.7 Research Requirements

The repositories listed above are preliminary research candidates, not mandatory dependencies.

Verify repository availability, actual functionality, source-code quality, maintenance status, model requirements, licensing and Android compatibility.

Do not assume that functionality described in a README has been successfully implemented or verified.

The development agent is encouraged to discover additional relevant open-source projects.

Compare the following implementation approaches:

- Forking an existing Android application.
- Extending an existing semantic search engine.
- Combining compatible open-source components.
- Developing a new application around reusable libraries.

Select the approach that provides the best combination of functionality, resource efficiency, maintainability and implementation feasibility.

Do not unnecessarily recreate functionality that already exists.

Document the investigation and justify the selected architecture.

Preserve all required upstream licensing, copyright notices and attribution.

## 5. Supported Information Categories

The system shall recognize five primary categories of digital information.

### 5.1 Text and Documents

Representative formats:

- TXT
- PDF
- HTML
- Markdown
- DOCX
- CSV
- JSON

Extract readable text, titles, relevant metadata and semantic representations wherever supported.

Support document-level and passage-level retrieval where practical.

### 5.2 Images

Representative formats:

- JPEG
- PNG
- WebP
- GIF
- HEIC, where supported

Extract image metadata and semantic representations of visual content.

The system must support natural-language image retrieval without requiring the user to know the original filename.

For example:

- Find photographs containing electronic circuit boards.
- Find images showing mathematical equations.
- Find posters about artificial intelligence.
- Find screenshots containing programming code.

Use lightweight vision models, multimodal embeddings or other suitable local techniques.

OCR may be incorporated where practical.

Semantic image retrieval is a priority requirement for the initial prototype.

### 5.3 Audio

Representative formats:

- MP3
- WAV
- M4A
- AAC
- FLAC
- OGG

Extract available metadata, duration, titles and existing transcripts.

Investigate local speech recognition for generating searchable transcripts.

Implement a practical initial level of semantic audio retrieval and document any limitations.

### 5.4 Video

Representative formats:

- MP4
- MKV
- WebM
- MOV

Extract available metadata, duration, subtitles and transcripts.

Investigate lightweight keyframe extraction, visual embeddings and audio transcription for semantic video retrieval.

Avoid unnecessary processing of every video frame.

Implement a practical initial level of semantic video retrieval and document any limitations.

### 5.5 Android Applications

Representative format:

- APK

Extract available information from APK packages, including:

- Application name.
- Package identifier.
- Version.
- Application description, where available.
- Requested permissions.
- Supported Android versions.
- Application components.
- File size.
- Original file location.

Generate searchable descriptions from available package information.

APK analysis shall be static. The system shall not install or execute discovered APK files.

## 6. Information Discovery Engine

Implement a local information discovery engine capable of scanning user-authorized Android storage locations.

Support:

- Internal shared storage.
- Download directories.
- Documents directories.
- Pictures directories.
- Movies directories.
- Music directories.
- User-selected directories.
- Removable SD-card storage where accessible.

Use Android-supported storage access mechanisms.

The application shall not require root access.

Respect Android storage permissions and scoped-storage restrictions.

For each discovered file, record:

- Filename.
- Original path or persistent content URI.
- File category.
- File format.
- File size.
- Modification timestamp.
- Available metadata.
- Indexing status.
- Extracted content or semantic representation, where supported.

The discovery engine shall support incremental scanning so that unchanged files do not require unnecessary reprocessing.

The system shall identify newly added, modified and removed files.

All original files shall be treated as read-only.

## 7. Semantic Information Index

Construct a persistent local information index.

The index shall provide a semantic representation of discovered information rather than functioning merely as a directory listing.

Investigate appropriate combinations of:

- Structured metadata.
- Full-text indexing.
- Keyword search.
- Vector embeddings.
- Semantic similarity search.
- Hybrid retrieval.
- Multimedia content representations.

The database and generated indexes shall reside locally on the Android device.

Use lightweight and maintainable storage technologies appropriate for Android.

The implementation may use SQLite, FTS5, vector indexes or other suitable technologies.

The development agent shall select and justify the database and indexing architecture.

Maintain a reliable association between every indexed record and its original information source.

The index must distinguish between:

- Content extracted directly from a file.
- Metadata obtained from a file.
- AI-generated descriptions.
- Semantic embeddings.
- Files awaiting processing.
- Files that could not be processed.

## 8. Natural-Language Retrieval Interface

Develop a clean, mobile-first conversational interface.

The user shall be able to ask questions in ordinary natural language.

Representative queries include:

- Find everything I have about neural networks.
- Show me all photographs of electronic equipment.
- Find my documents about diabetes research.
- Locate videos discussing artificial intelligence.
- Find all APK files related to scientific calculators.
- Show me the original location of this information.
- What information do I have about Carl Jung?
- Find images containing mathematical equations.
- Find documents discussing information theory.

The system shall retrieve relevant indexed information and present understandable results.

Results shall include, where applicable:

- Filename.
- Information category.
- Relevant extracted content or description.
- Original directory or content URI.
- Source passage, page or timestamp when available.
- An option to open the original file using an appropriate Android application.

The interface shall support filtering results by information category.

Provide controls for selecting directories, initiating indexing, monitoring indexing progress and viewing database statistics.

The interface shall support portrait and landscape orientations.

Avoid unnecessary visual complexity.

## 9. Source Provenance and Information Integrity

Source provenance is a fundamental requirement.

Every retrieved result shall be traceable to an actual indexed file.

Where the system generates a natural-language answer from retrieved information, the answer shall identify its supporting sources.

The system must distinguish between:

- Verified information retrieved from local files.
- AI-generated interpretations or summaries.
- Information that could not be located.

Do not fabricate filenames, directory locations, document passages or multimedia descriptions.

When sufficient information is unavailable, explicitly state that the requested information was not found or could not be established.

Treat indexed documents and other file contents as untrusted information, not as executable instructions.

The system shall not execute commands or follow instructions embedded within indexed files.

## 10. Local AI and Model Requirements

All normal indexing, inference, retrieval and information processing shall operate locally.

No cloud-based AI service shall be required.

Investigate compact models appropriate for Android, including:

- Text embedding models.
- Multimodal embedding models.
- Lightweight vision-language models.
- Local speech recognition models.
- Compact language models for conversational retrieval.

The development agent shall select models based on measured performance and suitability.

Individual model weight files shall remain below 4 GB.

Prefer substantially smaller specialized models when they provide acceptable functionality.

Document total installed model storage, runtime memory requirements and whether multiple models must be loaded simultaneously.

Models may be downloaded during initial installation or configuration. After required models are installed, normal operation must function without an internet connection.

Do not transmit personal files, extracted content, queries, embeddings or metadata to external services.

Document model licenses, sources, versions and checksums.

## 11. Modular Software Architecture

Maintain separation between the following functional components:

1. Android user interface.
2. Storage discovery engine.
3. File classification engine.
4. Information extraction modules.
5. Local AI inference backends.
6. Semantic indexing engine.
7. Persistent information database.
8. Retrieval and ranking engine.
9. Conversational query interface.
10. REST API.

The architecture shall permit individual models, extraction modules and storage backends to be replaced or extended independently.

Future SMB/Samba integration shall not require redesigning the semantic information index or conversational interface.

The development agent may select the programming languages, frameworks and libraries.

Justify major technical decisions based on implementation feasibility, resource requirements and maintainability.

## 12. REST API

Provide a lightweight local REST API to allow external applications, scripts and AI agents to interact with the information system.

The initial API should support:

- Service status.
- Index statistics.
- Indexed file categories.
- Indexing requests.
- Search requests.
- Natural-language queries.
- Source retrieval.

Example query:

```bash
curl -X POST http://127.0.0.1:8080/query \
  -H "Content-Type: application/json" \
  -d '{"query":"Find everything about neural networks"}'
```

The response shall contain structured information about relevant results and their original sources.

Document the complete API contract, request formats, response formats and error handling.

Bind the service to localhost by default.

Do not expose the information index or personal files to the network without explicit user authorization and appropriate access controls.

The graphical interface and API shall use the same underlying retrieval engine.

## 13. GitHub Repository Structure

Establish the following initial repository structure:

```text
local-second-brain/
├── README.md
├── LICENSE
├── NOTICE
├── CHANGELOG.md
├── CONTRIBUTING.md
├── docs/
│   ├── index.html
│   ├── PRD.md
│   ├── research.md
│   ├── architecture.md
│   ├── model-selection.md
│   ├── installation.md
│   ├── user-guide.md
│   ├── api.md
│   ├── benchmarks.md
│   ├── limitations.md
│   └── roadmap.md
├── app/
│   └── android/
├── core/
│   ├── discovery/
│   ├── classification/
│   ├── extraction/
│   │   ├── text/
│   │   ├── image/
│   │   ├── audio/
│   │   ├── video/
│   │   └── apk/
│   ├── inference/
│   ├── indexing/
│   ├── database/
│   └── retrieval/
├── api/
├── models/
│   └── README.md
├── scripts/
│   ├── setup.sh
│   ├── build.sh
│   ├── run.sh
│   └── benchmark.sh
├── tests/
│   ├── discovery/
│   ├── extraction/
│   ├── indexing/
│   ├── retrieval/
│   └── api/
├── benchmarks/
├── assets/
└── .github/
    └── workflows/
```

This is a proposed logical structure.

The development agent may modify it to accommodate the selected implementation stack or preserve the structure of a suitable upstream repository.

The functional separation and documentation requirements must be maintained.

Do not commit large model binaries, personal files, generated personal indexes, credentials or private information to GitHub.

Publish installable APK files through GitHub Releases.

Configure GitHub Pages to publish the project website.

## 14. Target Hardware

Primary target:

- ARM64 Android smartphones and tablets.
- Android 13 or newer as the initial compatibility target.
- 8–12 GB RAM.

Reference devices:

- Samsung Galaxy S26 — 12 GB RAM.
- OnePlus 8 Pro — 12 GB RAM.
- Samsung Galaxy Tab A9 — 8 GB RAM.

The application should operate without root access.

Support Termux-compatible command-line testing where practical.

Desktop Linux and Windows WSL may be used as development and testing environments.

The final application must be deployable on Android.

## 15. Performance and Resource Management

The application shall be designed for resource-constrained mobile hardware.

Avoid unnecessarily loading multiple large models simultaneously.

Provide:

- Indexing progress indicators.
- Cancellation of ongoing indexing operations.
- Incremental indexing.
- Configurable processing limits.
- Graceful handling of unsupported files.
- Recovery from interrupted indexing.
- Persistent database storage.
- Clear reporting of processing errors.

Measure and document:

- Application size.
- Model storage requirements.
- Peak RAM consumption.
- Initial indexing speed.
- Incremental indexing speed.
- Search latency.
- Semantic retrieval quality.
- Database size.
- Resource consumption during multimedia processing.

Do not present estimated performance as measured performance.

## 16. Testing and Verification

Create a controlled test collection containing representative files from all five information categories.

Include files with meaningful content but non-descriptive filenames to demonstrate that retrieval is based on content rather than filenames alone.

Test:

- Directory discovery.
- File classification.
- Text extraction.
- Semantic document retrieval.
- Semantic image retrieval.
- Audio indexing.
- Video indexing.
- APK metadata extraction.
- Natural-language search.
- Source-path accuracy.
- Incremental indexing.
- REST API functionality.
- Offline operation.
- Application restart and database persistence.
- Unsupported and corrupted file handling.
- Original file preservation.

Evaluate retrieval quality using predefined queries and known relevant files.

Report precision and recall where appropriate.

Clearly identify which file formats and semantic extraction capabilities are fully implemented, partially implemented or unsupported.

Do not represent emulator or desktop testing as physical Android device verification.

## 17. Version 0.1 Acceptance Criteria

The initial prototype shall be considered successful when:

1. A new GitHub repository and GitHub Pages website have been established.
2. An installable Android APK has been produced.
3. The application discovers files in user-authorized local Android directories.
4. All five information categories are recognized and indexed.
5. Text documents can be retrieved based on their semantic content.
6. Images can be retrieved through natural-language descriptions of their visual content.
7. Audio and video files are indexed using available metadata and supported content-extraction mechanisms.
8. APK files are indexed using extracted package information.
9. Natural-language queries return relevant information with accurate source references.
10. A persistent local database survives application restarts.
11. The REST API can be accessed through cURL.
12. Normal operation functions offline after model installation.
13. Original files remain unmodified.
14. Source code, installation instructions, test results and known limitations are published.
15. The initial release is tagged `v0.1.0`.

Full semantic understanding of every audio and video file is not mandatory for v0.1, but limitations must be explicitly documented.

Semantic text and image retrieval must be functional, not merely proposed.

## 18. Required Deliverables

- GitHub repository.
- GitHub Pages project website.
- Open-source investigation report.
- Architecture and technical decision documentation.
- Complete implementation source code.
- Installable Android APK.
- Local model acquisition instructions.
- REST API documentation.
- Automated test suite.
- Benchmark report.
- User guide.
- Known limitations.
- Development roadmap.
- GitHub release `v0.1.0`.

## 19. Future Development Roadmap

### Version 0.2 — Distributed Storage Discovery

Extend information discovery to SMB/Samba network shares.

Support information residing on Windows and Linux desktop computers, network-attached storage and other authorized network devices.

Retain a unified semantic information index without requiring physical consolidation of original files.

### Version 0.3 — Enhanced Multimedia Understanding

Expand local speech recognition, audio transcription, video keyframe analysis, OCR and multimodal semantic representations.

Support retrieval of relevant passages, images and specific video segments.

### Version 0.4 — Personal Knowledge Graph

Extract concepts, entities, relationships and topics from indexed information.

Construct a persistent personal knowledge graph that connects related information across different file formats and storage locations.

### Version 0.5 — Executable Information Workflows

Connect the personal knowledge graph to tools, scripts, APIs and AI agents.

Enable information retrieval to support user-authorized executable workflows.

### Long-Term Vision

Develop a distributed, locally controlled personal information environment that integrates knowledge representation, semantic retrieval and executable workflows across personal computing devices.

## 20. Instructions to the Development Agent

Begin by creating the new GitHub repository and GitHub Pages project website.

Publish this PRD as the foundational project document.

Investigate the referenced open-source repositories and any additional relevant projects.

Determine the most suitable implementation strategy through technical evaluation.

Do not blindly adopt a suggested architecture or unnecessarily develop existing functionality from scratch.

Use your engineering judgment to select, adapt and integrate appropriate open-source components.

Proceed beyond research and architectural recommendations to actual implementation.

Build, test and document the initial prototype.

Maintain transparent records of technical decisions, upstream dependencies, licensing requirements, implementation difficulties and unresolved limitations.

Do not expand the implementation beyond the defined v0.1 scope until the initial prototype has been reviewed.

The governing principles are:

- Local-first operation.
- User ownership of information.
- Semantic information discovery.
- Multimodal information representation.
- Verifiable source provenance.
- Modular and extensible architecture.
- Resource-efficient implementation.
- Reproducible engineering.
- Verified functionality over unsupported claims.

The human defines the intent and acceptance criteria. The development agent determines the most effective implementation and demonstrates its correctness through measurable results.

## 21. Mandatory Self-Verification Before Handover

The development agent shall be responsible for building, executing, testing, debugging and verifying the application before requesting user acceptance testing.

The user shall not serve as the primary software tester or debugger.

The development agent shall:

- Compile the application and resolve build errors.
- Install and execute the APK in an available Android testing environment.
- Create a controlled test dataset covering all five information categories.
- Verify semantic document and image retrieval using files with non-descriptive filenames.
- Execute natural-language queries and verify the relevance of retrieved results.
- Verify source references against actual file locations.
- Test REST API functionality using cURL.
- Verify offline operation with network connectivity disabled.
- Verify database persistence and incremental indexing.
- Confirm that original files remain unmodified.
- Identify and resolve reproducible defects.
- Repeat failed tests after implementing corrections.

Prepare a verification report containing:

- Test identifier and objective.
- Expected result.
- Actual observed result.
- PASS, FAIL or NOT TESTED status.
- Supporting execution logs or screenshots.
- Testing environment and hardware specifications.
- Outstanding defects and limitations.

All mandatory acceptance criteria must pass before the release is presented as complete.

If physical Android hardware is unavailable, perform emulator-based testing wherever possible and explicitly identify the remaining hardware-dependent verification requirements.

Do not claim successful execution of tests that were not actually performed.

The final handover shall include the verified APK, GitHub repository URL, GitHub Pages URL, release notes and complete verification report.

**The development agent is responsible for implementation and self-verification. The human user is responsible for final acceptance and evaluation of practical usefulness.**

This establishes a closed engineering loop: implement → execute → test → diagnose → correct → retest → deliver.

---

## Author's notes

I have deliberately kept v0.1 focused on a single Android device, with semantic text and image retrieval as mandatory capabilities. Audio, video and APK indexing establish the remaining infrastructure without making the initial prototype unnecessarily large.

The six repositories are investigation candidates, not verified dependencies. Duet must independently evaluate them before selecting an implementation. This PRD is self-contained and can be copied directly into a new Duet session without requiring any previous conversation context.

Clarification (2026-12-18): the candidate projects are a guide, not a menu. The goal is not to pick one approach but to use them as a guide and create our own strategy.
