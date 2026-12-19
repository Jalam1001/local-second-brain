package io.github.jalam1001.lsb.api

import io.github.jalam1001.lsb.database.Root
import io.github.jalam1001.lsb.database.Stats
import io.github.jalam1001.lsb.indexing.IndexProgress
import io.github.jalam1001.lsb.model.Chunk
import io.github.jalam1001.lsb.model.FileRecord
import io.github.jalam1001.lsb.retrieval.Answer
import io.github.jalam1001.lsb.retrieval.Hit
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** JSON encoding shared by the REST API and the app (the same shapes everywhere). */
object Json {
    private fun iso(ms: Long?): Any = if (ms == null) JSONObject.NULL else
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

    fun file(f: FileRecord): JSONObject = JSONObject()
        .put("id", f.id)
        .put("name", f.name)
        .put("category", f.category.label)
        .put("format", f.format)
        .put("location", f.location)
        .put("directory", f.location.substringBeforeLast('/', ""))
        .put("source", f.sourceId)
        .put("size_bytes", f.size)
        .put("modified", iso(f.modifiedMillis))
        .put("status", f.status.label)
        .put("error", f.error ?: JSONObject.NULL)
        .put("indexed_at", iso(f.indexedAtMillis))
        .put("metadata", JSONObject(f.metadata as Map<*, *>))

    fun chunk(c: Chunk, maxText: Int = 2000): JSONObject = JSONObject()
        .put("chunk_id", c.id)
        .put("ordinal", c.ordinal)
        .put("source_type", c.sourceType.label)
        .put("provenance", Answer.provenance(c.sourceType))
        .put("locator", c.locator ?: JSONObject.NULL)
        .put("text", if (c.text.length > maxText) c.text.substring(0, maxText) + "…" else c.text)

    fun hit(h: Hit): JSONObject = JSONObject()
        .put("score", round(h.score))
        .put("file", file(h.file))
        .put("evidence", JSONArray(h.evidence.map { e ->
            chunk(e.chunk, 400).put("matched_by", e.matchedBy).put("similarity", round(e.similarity))
        }))

    fun round(f: Float): Double = Math.round(f * 10000.0) / 10000.0

    fun stats(s: Stats): JSONObject = JSONObject()
        .put("files", s.files)
        .put("by_category", JSONObject(s.byCategory.mapKeys { it.key.label } as Map<*, *>))
        .put("by_status", JSONObject(s.byStatus.mapKeys { it.key.label } as Map<*, *>))
        .put("chunks", s.chunks)
        .put("chunks_by_source_type", JSONObject(s.chunksBySource as Map<*, *>))
        .put("vectors", JSONObject(s.vectors as Map<*, *>))
        .put("database_bytes", s.databaseBytes)
        .put("last_indexed_at", iso(s.lastIndexedAtMillis))

    fun progress(p: IndexProgress): JSONObject = JSONObject()
        .put("running", p.running)
        .put("phase", p.phase)
        .put("scanned", p.scanned)
        .put("added", p.added)
        .put("modified", p.modified)
        .put("unchanged", p.unchanged)
        .put("removed", p.removed)
        .put("to_process", p.toProcess)
        .put("processed", p.processed)
        .put("indexed", p.indexed)
        .put("failed", p.failed)
        .put("unsupported", p.unsupported)
        .put("to_describe", p.toDescribe)
        .put("described", p.described)
        .put("describe_failed", p.describeFailed)
        .put("last_describe_ms", p.lastDescribeMillis ?: JSONObject.NULL)
        .put("describe_ms_total", p.describeMillisTotal)
        .put("current", p.current ?: JSONObject.NULL)
        .put("started_at", iso(p.startedAtMillis))
        .put("finished_at", iso(p.finishedAtMillis))
        .put("elapsed_ms", p.elapsedMillis ?: JSONObject.NULL)
        .put("cancelled", p.cancelled)
        .put("error", p.error ?: JSONObject.NULL)
        .put("recent_errors", JSONArray(p.recentErrors))

    fun root(r: Root): JSONObject = JSONObject().put("id", r.id).put("location", r.location).put("label", r.label).put("enabled", r.enabled)

    fun any(v: Any?): Any = when (v) {
        null -> JSONObject.NULL
        is Map<*, *> -> JSONObject().also { o -> v.forEach { (k, x) -> o.put(k.toString(), any(x)) } }
        is Collection<*> -> JSONArray(v.map { any(it) })
        else -> v
    }
}
