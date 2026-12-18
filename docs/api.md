# Local REST API

The app serves a JSON API on http://127.0.0.1:8080 while it is running (Setup tab, "Local REST API"). It is reachable only from the same device, for example from Termux. If you set an access token on the Setup tab, send it as Authorization: Bearer TOKEN.

Endpoints:

GET / lists the endpoints. GET /status gives version, model readiness and indexing state. GET /stats gives counts by category and status, chunk and vector counts and database size. GET /categories lists the categories. GET /device gives storage access, Android version, ABIs and memory (app only).

GET /roots lists indexed folders. POST /roots with {"path": "/storage/emulated/0/Documents"} adds one. DELETE /roots/ID removes one and its index entries.

POST /index starts indexing all folders, or only {"roots": [ids]}. GET /index/progress reports scanned, indexed, failed, unsupported, current file and recent errors. POST /index/cancel stops the run.

POST /search with {"query": "...", "categories": ["document","image"], "limit": 20} (categories: document, image, audio, video, apk) returns ranked files with evidence. POST /query with {"query": "...", "conversation": "default"} returns the same results plus the interpreted query and a composed answer, and remembers the results so a follow-up such as "show me the original location of this information" in the same conversation returns the stored paths of those results.

GET /files?category=image&status=indexed&limit=100&offset=0 lists indexed files. GET /sources/ID returns one file's metadata, whether it still exists on storage, and its chunks.

GET /models, POST /models/download and POST /models/import with {"path": "/storage/emulated/0/Download/lsb-models"} manage the two models.

Errors are JSON: {"error": {"code": "models_missing", "message": "..."}} with a matching HTTP status (400, 401, 403, 404, 405, 409).

Example from Termux:

    curl -s -X POST http://127.0.0.1:8080/query -H 'Content-Type: application/json' -d '{"query":"photos of circuit boards"}'
