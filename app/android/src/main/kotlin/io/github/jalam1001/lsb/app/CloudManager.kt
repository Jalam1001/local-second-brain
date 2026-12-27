package io.github.jalam1001.lsb.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import io.github.jalam1001.lsb.cloud.CloudClient
import io.github.jalam1001.lsb.cloud.CloudException
import io.github.jalam1001.lsb.cloud.CloudLanguageModel
import io.github.jalam1001.lsb.cloud.CloudModel
import io.github.jalam1001.lsb.cloud.CloudOrLocalModel
import io.github.jalam1001.lsb.cloud.CloudProviders
import io.github.jalam1001.lsb.rag.LanguageModel
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * API keys kept on this phone only (the tester's choice, Dec 24: Android Keystore).
 *
 * Each key is encrypted with AES-256-GCM under a key that Android Keystore makes and keeps in the phone's
 * secure hardware; that key cannot be read out, not even by this app. Only the encrypted bytes are written,
 * in this app's no-backup folder, so they are in no backup, device transfer or exported setting. A key is
 * decrypted only to send a request and is never logged, shown, returned by the REST API or put in an error.
 */
class SecretStore(context: Context) {
    private val dir = File(context.noBackupFilesDir, "cloud-keys").apply { mkdirs() }
    private fun file(name: String) = File(dir, "$name.key")

    private fun masterKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        fun make(strongBox: Boolean): SecretKey {
            val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .apply { if (strongBox) setIsStrongBoxBacked(true) }
                .build()
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }.generateKey()
        }
        // A separate security chip where the phone has one; the phone's trusted environment otherwise.
        return runCatching { make(true) }.getOrElse { make(false) }
    }

    @Synchronized fun has(name: String) = file(name).isFile

    @Synchronized fun put(name: String, secret: String) {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, masterKey()) }
        val sealed = c.iv + c.doFinal(secret.toByteArray(Charsets.UTF_8))
        val tmp = File(dir, "$name.tmp")
        tmp.writeText(Base64.encodeToString(sealed, Base64.NO_WRAP))
        if (!tmp.renameTo(file(name))) { tmp.delete(); throw IllegalStateException("the key could not be saved") }
    }

    /** The key, or null when none is saved or it can no longer be opened (then it is removed). */
    @Synchronized fun get(name: String): String? {
        val f = file(name)
        if (!f.isFile) return null
        return try {
            val sealed = Base64.decode(f.readText(), Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, masterKey(), GCMParameterSpec(128, sealed, 0, 12)) }
            String(c.doFinal(sealed, 12, sealed.size - 12), Charsets.UTF_8)
        } catch (e: Exception) { f.delete(); null }
    }

    @Synchronized fun remove(name: String) { file(name).delete() }

    companion object { private const val ALIAS = "lsb-cloud-keys" }
}

/**
 * Cloud answer models (v0.3.3). Off until turned on; when on, Ask and Chat (text) are written by the chosen
 * cloud model, marked as cloud answers, and by the phone's answer model when the cloud cannot answer.
 * Pictures, translation, OCR, voice and indexing always stay on the phone.
 */
class CloudManager(private val context: Context, private val local: () -> LanguageModel?) {
    private val prefs = context.getSharedPreferences("cloud", Context.MODE_PRIVATE)
    private val secrets = SecretStore(context)

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(v) { prefs.edit().putBoolean("enabled", v).apply() }
    var providerId: String
        get() = prefs.getString("provider", null)?.takeIf { CloudProviders.byId(it) != null } ?: CloudProviders.NVIDIA.id
        set(v) { require(CloudProviders.byId(v) != null); prefs.edit().putString("provider", v).apply() }
    val provider get() = CloudProviders.byId(providerId)!!

    /** Longest answer (v0.4.1): the most tokens a cloud answer may use, its thinking included. */
    var answerTokens: Int
        get() = prefs.getInt("answer_tokens", CloudLanguageModel.ANSWER_TOKENS).coerceIn(CloudLanguageModel.MIN_ANSWER_TOKENS, CloudLanguageModel.MAX_ANSWER_TOKENS)
        set(v) { prefs.edit().putInt("answer_tokens", v.coerceIn(CloudLanguageModel.MIN_ANSWER_TOKENS, CloudLanguageModel.MAX_ANSWER_TOKENS)).apply() }
        fun modelId(p: CloudProviders.Provider): String? = prefs.getString("model_${p.id}", null)
    fun selectModel(p: CloudProviders.Provider, id: String) { prefs.edit().putString("model_${p.id}", id).apply() }

    /**
     * Test addresses for the verification run only: a stand-in server on this device (127.0.0.1). Kept in memory,
     * never saved. Setting or clearing one removes that provider's saved key, so a real key is never sent to it.
     */
    private val testBase = HashMap<String, String>()
    fun base(p: CloudProviders.Provider) = synchronized(testBase) { testBase[p.id] } ?: p.base
    fun testAddress(p: CloudProviders.Provider) = synchronized(testBase) { testBase[p.id] }
    fun setTestAddress(p: CloudProviders.Provider, base: String?) {
        require(base == null || Regex("^http://127\\.0\\.0\\.1:\\d{2,5}(/[A-Za-z0-9/_-]*)?$").matches(base)) { "only http://127.0.0.1:<port> addresses are taken" }
        secrets.remove(p.id)
        synchronized(testBase) { if (base == null) testBase.remove(p.id) else testBase[p.id] = base.trimEnd('/') }
        prefs.edit().remove("models_${p.id}").apply()
    }

    fun hasKey(p: CloudProviders.Provider) = secrets.has(p.id)
    fun saveKey(p: CloudProviders.Provider, key: String) {
        val k = key.trim()
        require(k.length in 8..400 && k.none { it.isWhitespace() }) { "this does not look like an API key" }
        secrets.put(p.id, k)
        lastError = null
    }
    fun removeKey(p: CloudProviders.Provider) { secrets.remove(p.id); if (p.id == providerId) lastError = null }

    private fun client(p: CloudProviders.Provider) = CloudClient(base(p), { secrets.get(p.id) })

    /** The provider's models as last read (empty until read once with a key). */
    fun models(p: CloudProviders.Provider): List<CloudModel> {
        val a = runCatching { JSONArray(prefs.getString("models_${p.id}", "[]")) }.getOrDefault(JSONArray())
        return (0 until a.length()).map { i -> a.getJSONObject(i).let { o ->
            CloudModel(o.getString("id"), o.optString("name"), o.optInt("ctx", 0).takeIf { it > 0 }, o.optBoolean("free"),
                o.optDouble("pin").takeIf { !it.isNaN() }, o.optDouble("pout").takeIf { !it.isNaN() }, o.optBoolean("pictures")) } }
    }
    @Volatile var refreshing = false; private set
    /** Reads the provider's model list now (network); keeps it for the drop-down. */
    fun refreshModels(p: CloudProviders.Provider): List<CloudModel> {
        refreshing = true
        try {
            val ms = client(p).models(p)
            val a = JSONArray(ms.map { m -> JSONObject().put("id", m.id).put("name", m.name).put("ctx", m.contextTokens ?: 0).put("free", m.free)
                .put("pin", m.promptPrice ?: Double.NaN).put("pout", m.completionPrice ?: Double.NaN).put("pictures", m.pictures) })
            prefs.edit().putString("models_${p.id}", a.toString()).apply()
            if (modelId(p) == null || ms.none { it.id == modelId(p) }) (ms.firstOrNull { it.id == p.suggested } ?: ms.firstOrNull { it.free })?.let { selectModel(p, it.id) }
            return ms
        } finally { refreshing = false }
    }

    fun online(): Boolean {
        if (testAddress(provider) != null) return true
        // Needs ACCESS_NETWORK_STATE (added Dec 25: without it this threw and GET /cloud failed, run 51752878373).
        // If the phone still refuses, the request is simply tried and the phone's model answers when it fails.
        return try {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
            val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (e: SecurityException) { true }
    }

    @Volatile var lastError: String? = null; private set
    @Volatile var lastUsedMillis: Long = 0; private set

    /** Whether answers go to the cloud now: on, a key saved and a model chosen. */
    fun active(): Boolean = enabled && hasKey(provider) && modelId(provider) != null

    private fun cloudModel(): CloudLanguageModel? {
        if (!active()) return null
        val p = provider
        val id = modelId(p)!!
        val m = models(p).firstOrNull { it.id == id } ?: CloudModel(id, id, null, p.id == CloudProviders.NVIDIA.id)
        return CloudLanguageModel(p, m, client(p), answerTokens = answerTokens)
    }

    /** The cloud model with the phone model ([fallback]) behind it, or null when cloud answers are off. */
    fun answerModel(fallback: () -> LanguageModel? = local): LanguageModel? {
        val c = cloudModel() ?: return null
        val inner = CloudOrLocalModel(c, fallback, ::online) { e -> lastError = e.message }
        return object : LanguageModel {
            override val id get() = inner.id
            override val contextTokens get() = inner.contextTokens
            override fun countTokens(text: String) = inner.countTokens(text)
            override fun generate(system: String, user: String, maxTokens: Int, onText: ((String) -> Boolean)?) =
                inner.generate(system, user, maxTokens, onText).also { if (it.modelId == null) { lastError = null; lastUsedMillis = System.currentTimeMillis() } }
        }
    }

    /** Sends a two-word question to the chosen model to check the key; the reply, or why it failed. */
    fun check(p: CloudProviders.Provider): Pair<Boolean, String> {
        val id = modelId(p) ?: return false to "Choose a model first."
        return try {
            val r = client(p).chat(id, "", "Reply with the single word: ready", 16)
            lastError = null
            true to "The key works. ${CloudLanguageModel.label("cloud:${p.id}:$id")} replied: " + r.text.trim().take(60)
        } catch (e: CloudException) { lastError = e.message; false to e.message.replaceFirstChar { it.uppercase() } + "." }
    }

    /** For the REST API: where the cloud stands. Keys are only said to be saved or not. */
    fun describe(): Map<String, Any?> = mapOf(
        "enabled" to enabled,
        "active" to active(),
        "provider" to providerId,
        "online" to online(),
        "last_error" to lastError,
        "last_used_ms" to lastUsedMillis.takeIf { it > 0 },
        "answer_tokens" to answerTokens,
        "answer_tokens_default" to CloudLanguageModel.ANSWER_TOKENS,
        "used_for" to listOf("ask", "chat"),
        "stays_on_phone" to listOf("pictures", "translation", "ocr", "voice", "indexing"),
        "providers" to CloudProviders.all.map { p ->
            mapOf("id" to p.id, "name" to p.name, "key_saved" to hasKey(p), "model" to modelId(p), "models_listed" to models(p).size,
                "free_models_listed" to models(p).count { it.free }, "test_address" to (testAddress(p) != null), "key_place" to p.keyPlace, "free_note" to p.freeNote)
        },
    )
}
