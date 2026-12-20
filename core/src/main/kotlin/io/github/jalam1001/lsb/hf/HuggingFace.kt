package io.github.jalam1001.lsb.hf

import io.github.jalam1001.lsb.rag.LlmCatalog
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Finding and adding answer models from Hugging Face (v0.3.0). Only GGUF files, which the app's
 * llama.cpp runs, are offered; picture reading only when the repository has an mmproj file.
 * The answers this parses were recorded from the live API in tools/hf-probe/.
 *
 * Searching sends the search words to Hugging Face; nothing is sent unless the user searches or adds a model.
 */
object HuggingFace {
    const val SITE = "https://huggingface.co"
    const val API = "$SITE/api"

    data class RepoHit(
        val id: String,
        val downloads: Long,
        val likes: Long,
        val architecture: String?,
        /** Parameters of the original model, from its GGUF header, when Hugging Face reports it. */
        val params: Long?,
        val gated: Boolean,
        val license: String?,
        val pipeline: String?,
    ) {
        /** Whether this llama.cpp knows the architecture; null when Hugging Face does not say. */
        val runnable: Boolean? get() = architecture?.let { LlamaArchitectures.supports(it) }
    }

    data class RepoInfo(
        val id: String,
        /** The repository's current commit; files are downloaded from it so they cannot change underneath. */
        val sha: String,
        val architecture: String?,
        val contextLength: Int?,
        val params: Long?,
        val gated: Boolean,
        val license: String?,
        val downloads: Long,
        /** The chat template asks for a thinking step (Qwen3.5 style): the app turns it off. */
        val thinks: Boolean,
    )

    data class RepoFile(val path: String, val bytes: Long, val sha256: String?)

    /** A file the app can run, with its quantization and the projector to read pictures, if any. */
    data class Choice(val file: RepoFile, val quant: Quant?, val projector: RepoFile?)

    data class Files(
        val choices: List<Choice>,
        val projectors: List<RepoFile>,
        /** Model files split into parts ("-00001-of-00003"), which the app does not download yet. */
        val split: List<String>,
    )

    private fun q(s: String) = URLEncoder.encode(s.trim(), "UTF-8")

    /** Search for GGUF repositories, most downloaded first. */
    fun searchUrl(words: String, limit: Int = 20) =
        "$API/models?search=${q(words)}&filter=gguf&sort=downloads&direction=-1&limit=$limit" +
            "&expand[]=downloads&expand[]=likes&expand[]=gguf&expand[]=gated&expand[]=cardData"

    fun infoUrl(repo: String) = "$API/models/${path(repo)}?expand[]=sha&expand[]=gguf&expand[]=gated&expand[]=cardData&expand[]=downloads"
    fun treeUrl(repo: String, revision: String) = "$API/models/${path(repo)}/tree/$revision"
    fun pageUrl(repo: String) = "$SITE/${path(repo)}"

    private val repoName = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,95}/[A-Za-z0-9][A-Za-z0-9._-]{0,95}$")

    /** A repository name typed or pasted by the user ("owner/name", or its huggingface.co address), or null. */
    fun repoFrom(input: String): String? {
        var s = input.trim().removeSuffix("/")
        s = s.removePrefix("https://").removePrefix("http://").removePrefix("www.").removePrefix("huggingface.co/").removePrefix("hf.co/")
        s = s.split('/').take(2).joinToString("/")
        return s.takeIf { repoName.matches(it) && !it.contains("..") }
    }

    private fun path(repo: String): String {
        require(repoName.matches(repo)) { "not a repository name: $repo" }
        return repo
    }

    private fun license(o: JSONObject): String? {
        o.optJSONObject("cardData")?.let { c -> c.opt("license")?.let { if (it is String) return it } }
        o.optJSONArray("tags")?.let { t -> for (i in 0 until t.length()) t.optString(i).takeIf { it.startsWith("license:") }?.let { return it.removePrefix("license:") } }
        return null
    }

    private fun gated(o: JSONObject): Boolean = when (val g = o.opt("gated")) { is Boolean -> g; is String -> g != "false" && g.isNotBlank(); else -> false }

    fun parseSearch(json: String): List<RepoHit> {
        val a = JSONArray(json)
        return (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val g = o.optJSONObject("gguf")
            RepoHit(
                id = o.getString("id"),
                downloads = o.optLong("downloads"),
                likes = o.optLong("likes"),
                architecture = g?.optString("architecture")?.takeIf { it.isNotBlank() },
                params = g?.optLong("total")?.takeIf { it > 0 },
                gated = gated(o),
                license = license(o),
                pipeline = o.optString("pipeline_tag").takeIf { it.isNotBlank() },
            )
        }
    }

    fun parseInfo(json: String): RepoInfo {
        val o = JSONObject(json)
        val g = o.optJSONObject("gguf")
        val template = g?.optString("chat_template").orEmpty()
        return RepoInfo(
            id = o.getString("id"),
            sha = o.getString("sha"),
            architecture = g?.optString("architecture")?.takeIf { it.isNotBlank() },
            contextLength = g?.optInt("context_length")?.takeIf { it > 0 },
            params = g?.optLong("total")?.takeIf { it > 0 },
            gated = gated(o),
            license = license(o),
            downloads = o.optLong("downloads"),
            thinks = template.contains("enable_thinking") && template.contains("<think>"),
        )
    }

    fun parseTree(json: String): List<RepoFile> {
        val a = JSONArray(json)
        return (0 until a.length()).mapNotNull { i ->
            val o = a.getJSONObject(i)
            if (o.optString("type") != "file") return@mapNotNull null
            val lfs = o.optJSONObject("lfs")
            RepoFile(o.getString("path"), o.optLong("size"), lfs?.optString("oid")?.takeIf { it.matches(Regex("[0-9a-f]{64}")) })
        }
    }

    private val splitPart = Regex("-\\d{5}-of-\\d{5}\\.gguf$", RegexOption.IGNORE_CASE)
    private fun isProjector(p: String) = p.substringAfterLast('/').lowercase().let { it.startsWith("mmproj") || it.contains("-mmproj") || it.contains(".mmproj") }

    /** The model files of a repository, smallest first, each with the projector to use when there is one. */
    fun files(all: List<RepoFile>): Files {
        val gguf = all.filter { it.path.lowercase().endsWith(".gguf") }
        val projectors = gguf.filter { isProjector(it.path) }.sortedBy { projectorRank(it.path) }
        val split = gguf.filter { !isProjector(it.path) && splitPart.containsMatchIn(it.path) }.map { it.path }
        val models = gguf.filter { !isProjector(it.path) && !splitPart.containsMatchIn(it.path) && !it.path.lowercase().contains("imatrix") }
        val proj = projectors.firstOrNull()
        return Files(models.sortedBy { it.bytes }.map { Choice(it, Quant.of(it.path), proj) }, projectors, split)
    }

    /** F16 first (what the built-in models use), then BF16, Q8_0, other, F32 last. */
    private fun projectorRank(p: String): Int {
        val n = p.uppercase()
        return when {
            "F16" in n && "BF16" !in n -> 0
            "BF16" in n -> 1
            "Q8_0" in n -> 2
            "F32" in n -> 4
            else -> 3
        }
    }

    /** Saved file name: the repository and file, so two repositories' "mmproj-F16.gguf" do not collide. */
    fun localName(repo: String, file: String) = "hf__" + (repo.replace('/', '__') + "__" + file.substringAfterLast('/')).replace(Regex("[^A-Za-z0-9._-]"), "_")

    fun modelId(repo: String, file: String) = "hf:$repo/${file.substringAfterLast('/')}"

    /**
     * The library entry for [choice] of [info]. Fails (with a reason in plain words) when the file
     * cannot be checked or downloaded without a sign-in.
     */
    fun toModel(info: RepoInfo, choice: Choice, withPictures: Boolean = true): LlmCatalog.LlmModel {
        if (info.gated) throw IllegalArgumentException("${info.id} needs a Hugging Face sign-in to download, which the app does not do.")
        val f = choice.file
        val sha = f.sha256 ?: throw IllegalArgumentException("Hugging Face gives no SHA-256 for ${f.path}, so it could not be checked.")
        val proj = choice.projector?.takeIf { withPictures }
        if (proj != null && proj.sha256 == null) throw IllegalArgumentException("Hugging Face gives no SHA-256 for ${proj.path}.")
        val name = info.id.substringAfter('/').removeSuffix("-GGUF").removeSuffix("-gguf").removeSuffix("_GGUF")
        val quant = choice.quant?.name?.let { " $it" }.orEmpty()
        val gb = String.format(java.util.Locale.US, "%.1f", (f.bytes + (proj?.bytes ?: 0)) / 1e9)
        return LlmCatalog.LlmModel(
            id = modelId(info.id, f.path),
            displayName = "$name$quant" + (if (proj != null) " with picture reading" else "") + " (${info.id.substringBefore('/')})",
            main = LlmCatalog.LlmFile(info.id, info.sha, f.path, sha, f.bytes, localName(info.id, f.path)),
            projector = proj?.let { LlmCatalog.LlmFile(info.id, info.sha, it.path, it.sha256!!, it.bytes, localName(info.id, it.path)) },
            license = info.license ?: "see the model page",
            note = "Added from Hugging Face (${info.id}). $gb GB download." + (choice.quant?.let { " ${it.plain}" } ?: ""),
            noThink = false,
            family = LlmCatalog.HF_FAMILY,
            paramsBillions = (info.params ?: 0L) / 1e9,
            downloads = info.downloads,
            thinks = info.thinks,
        )
    }

    /** The saved list of added models (kept beside the model files, so a reinstall finds them). */
    fun saveList(models: List<LlmCatalog.LlmModel>): String = JSONArray(models.map { m ->
        JSONObject().put("id", m.id).put("name", m.displayName).put("license", m.license).put("note", m.note)
            .put("params_b", m.paramsBillions).put("downloads", m.downloads).put("thinks", m.thinks)
            .put("main", file(m.main)).put("projector", m.projector?.let { file(it) } ?: JSONObject.NULL)
    }).toString(2)

    private fun file(f: LlmCatalog.LlmFile) = JSONObject().put("repo", f.repo).put("revision", f.revision).put("file", f.file)
        .put("sha256", f.sha256).put("bytes", f.bytes).put("local", f.localName)

    private fun file(o: JSONObject): LlmCatalog.LlmFile {
        val f = LlmCatalog.LlmFile(o.getString("repo"), o.getString("revision"), o.getString("file"), o.getString("sha256"), o.getLong("bytes"), o.getString("local"))
        require(repoName.matches(f.repo) && f.revision.matches(Regex("[0-9a-f]{40}")) && f.sha256.matches(Regex("[0-9a-f]{64}"))) { "bad entry" }
        require(f.localName == localName(f.repo, f.file)) { "bad file name" }
        return f
    }

    fun loadList(json: String): List<LlmCatalog.LlmModel> {
        val a = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            runCatching {
                val o = a.getJSONObject(i)
                LlmCatalog.LlmModel(
                    id = o.getString("id"), displayName = o.getString("name"), main = file(o.getJSONObject("main")),
                    projector = o.optJSONObject("projector")?.let { file(it) },
                    license = o.optString("license"), note = o.optString("note"), family = LlmCatalog.HF_FAMILY,
                    paramsBillions = o.optDouble("params_b", 0.0), downloads = o.optLong("downloads"), thinks = o.optBoolean("thinks"),
                )
            }.getOrNull()
        }.distinctBy { it.id }
    }
}
