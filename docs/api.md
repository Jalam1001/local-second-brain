# Local REST API

The app serves a JSON API on http://127.0.0.1:8080 while it is running (Setup tab, "Local REST API"). It is reachable only from the same device, for example from Termux. If you set an access token on the Setup tab, send it as Authorization: Bearer TOKEN.

Endpoints:

GET / lists the endpoints. GET /status gives version, model readiness and indexing state. GET /stats gives counts by category and status, chunk and vector counts and database size. GET /categories lists the categories. GET /device gives storage access, Android version, ABIs and memory (app only).

GET /roots lists indexed folders. POST /roots with {"path": "/storage/emulated/0/Documents"} adds one. DELETE /roots/ID removes one and its index entries.

POST /index starts indexing all folders, or only {"roots": [ids]}. GET /index/progress reports scanned, indexed, failed, unsupported, current file and recent errors, and for the describing pass that follows indexing to_describe, described, describe_failed, last_describe_ms and describe_ms_total. POST /index/cancel stops the run.

POST /search with {"query": "...", "categories": ["document","image"], "limit": 20} (categories: document, image, audio, video, apk) returns ranked files with evidence. POST /query with {"query": "...", "conversation": "default", "answer": "auto"} (add "describe": true to have pictures among the first three results described first, when a picture model is selected) returns the same results, each numbered with "source": n, plus the interpreted query, "summary" (what you have and where, written by the app), "retrieval_ms" and an "answer" object: text, kind ("llm" or "summary"), model, model_text (what the model wrote, also when the summary was shown instead), citations (each with source, file_id, name and location from the index), citations_added_by_app (the numbers the app matched itself because the model wrote none), invalid_citations, says_not_found, stopped_by_limit, generation (prompt_tokens, output_tokens, prefill_ms, generate_ms, prefill_tokens_per_s, output_tokens_per_s) and llm_note when the model could not be used. Add "include_prompt": true to get the exact text given to the model under answer.prompt. "answer" can be auto (use the model if it is installed and switched on), llm (always try it, and say why in llm_note if it cannot) or summary (retrieval only, fast). It remembers the results so a follow-up such as "show me the original location of this information" in the same conversation returns the stored paths of those results.

GET /files?category=image&status=indexed&limit=100&offset=0 lists indexed files. GET /sources/ID returns one file's metadata, whether it still exists on storage, and its chunks.

GET /models, POST /models/download and POST /models/import with {"path": "/storage/emulated/0/Download/lsb-models"} manage the two search models.

GET /llm describes the answer models (each with its files), which one is selected and suggested for this device's memory, whether it is installed and loaded, whether pictures are being described (describe_status), and any download in progress. POST /llm/download {"model": "qwen3.5-4b-q4_k_m"} downloads a model; the ids are qwen3.5-4b-q4_k_m (two files: the model and its image part), qwen2.5-1.5b-instruct-q4_k_m and qwen2.5-0.5b-instruct-q4_k_m. POST /llm/import {"model": ..., "path": "/storage/emulated/0/Download"} copies files you already have from a folder (or give the main .gguf file; the image part is looked for beside it); both check every file's SHA-256. POST /llm/select {"model": ..., "enabled": true} picks the model or switches written answers off; POST /llm/settings {"describe_pictures": true, "max_image_tokens": 256} turns picture descriptions on or off and sets how many image tokens one picture may use (64 to 1024; fewer is faster); POST /llm/unload frees its memory; POST /llm/remove deletes its files; POST /llm/cancel stops a download.

Errors are JSON: {"error": {"code": "models_missing", "message": "..."}} with a matching HTTP status (400, 401, 403, 404, 405, 409).

Example from Termux:

    curl -s -X POST http://127.0.0.1:8080/query -H 'Content-Type: application/json' -d '{"query":"what do I have about neural networks?"}'
