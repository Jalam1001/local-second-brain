package io.github.jalam1001.lsb.extraction.apk

import io.github.jalam1001.lsb.extraction.Extraction
import io.github.jalam1001.lsb.extraction.Extractor
import io.github.jalam1001.lsb.extraction.FileAccess
import io.github.jalam1001.lsb.extraction.Limits
import io.github.jalam1001.lsb.extraction.UnsupportedFormatException
import io.github.jalam1001.lsb.model.Chunk
import io.github.jalam1001.lsb.model.FileRecord
import io.github.jalam1001.lsb.model.SourceType

/** Static package information read from an APK without installing or running it. */
data class ApkInfo(
    val label: String?,
    val packageName: String,
    val versionName: String?,
    val versionCode: Long?,
    val minSdk: Int?,
    val targetSdk: Int?,
    val permissions: List<String>,
    val activities: List<String>,
    val services: List<String>,
    val receivers: List<String>,
    val providers: List<String>,
    /** Free-text description if the package carries one (rare). */
    val description: String? = null,
)

/** Platform APK reader (PackageManager.getPackageArchiveInfo on Android). */
fun interface ApkPlatform {
    fun inspect(location: String): ApkInfo?
}

/** Android application extraction (PRD section 5.5). Static only. */
class ApkExtractor(private val platform: ApkPlatform) : Extractor {
    override fun supports(format: String) = format == "apk"

    override fun extract(file: FileRecord, access: FileAccess, limits: Limits): Extraction {
        val info = platform.inspect(file.location)
            ?: throw UnsupportedFormatException("not a readable Android package")
        val meta = linkedMapOf(
            "package" to info.packageName,
        )
        info.label?.let { meta["app_name"] = it }
        info.versionName?.let { meta["version_name"] = it }
        info.versionCode?.let { meta["version_code"] = it.toString() }
        info.minSdk?.let { meta["min_sdk"] = it.toString() }
        info.targetSdk?.let { meta["target_sdk"] = it.toString() }
        meta["permissions"] = info.permissions.joinToString(",")
        meta["activities"] = info.activities.size.toString()
        meta["services"] = info.services.size.toString()
        meta["receivers"] = info.receivers.size.toString()
        meta["providers"] = info.providers.size.toString()
        val chunks = listOf(
            Chunk(ordinal = 0, sourceType = SourceType.METADATA, locator = "AndroidManifest", text = describe(file, info)),
            // A short second passage with only the names, so meaning search is not diluted by the permission list.
            Chunk(ordinal = 1, sourceType = SourceType.METADATA, locator = "app and screen names", text = nameText(info)),
        )
        return Extraction(meta, chunks)
    }

    companion object {
        fun androidVersion(sdk: Int?): String? = sdk?.let {
            val names = mapOf(21 to "5.0", 22 to "5.1", 23 to "6", 24 to "7.0", 25 to "7.1", 26 to "8.0", 27 to "8.1", 28 to "9", 29 to "10",
                30 to "11", 31 to "12", 32 to "12L", 33 to "13", 34 to "14", 35 to "15", 36 to "16")
            names[it]?.let { v -> "Android $v (API $it)" } ?: "API $it"
        }

        private fun short(name: String) = name.substringAfterLast('.')

        /** Common short forms in app names, spelled out so meaning search can match them. */
        private val ABBREVIATIONS = mapOf(
            "calc" to "calculator", "cam" to "camera", "cal" to "calendar", "msg" to "messages", "sms" to "text messages",
            "pdf" to "PDF documents", "mgr" to "manager", "nav" to "navigation", "vpn" to "virtual private network",
            "kb" to "keyboard", "dict" to "dictionary", "notes" to "notes", "wx" to "weather", "fm" to "radio", "tv" to "television",
        )

        private fun spaced(s: String) = s.replace(Regex("([a-z])([A-Z])"), "$1 $2").replace('_', ' ').trim()

        /** "Android app Arity (arity, calculator). Screens: Calculator, Show Graph, ..." built from names inside the package. */
        fun nameText(i: ApkInfo) = buildString {
            append("Android app ").append(i.label ?: short(i.packageName))
            val screens = i.activities.map { spaced(short(it)) }.filter { it.isNotBlank() && !it.contains('$') }.distinct().take(8)
            val words = nameWords(i.label, i.packageName + (screens.firstOrNull()?.let { "." + it.replace(" ", "") } ?: ""))
            if (words.isNotBlank()) append(" (").append(words.split(' ').joinToString(", ")).append(")")
            append(".")
            if (screens.isNotEmpty()) append(" Screens: ").append(screens.joinToString(", ")).append(".")
            if (i.description != null) append(" ").append(i.description)
        }

        /** Splits the label and the package's last parts into words (ArityCalc -> arity calc) and spells out short forms. */
        fun nameWords(label: String?, packageName: String): String {
            val parts = (listOfNotNull(label) + packageName.split('.').drop(2).filter { it.length > 2 && it !in setOf("android", "com", "org", "app", "apps") })
            val words = LinkedHashSet<String>()
            for (p in parts) for (w in p.replace(Regex("([a-z])([A-Z])"), "$1 $2").replace(Regex("([A-Za-z])([0-9])"), "$1 $2").split(Regex("[^A-Za-z0-9]+"))) {
                val lw = w.lowercase(); if (lw.length < 2 || lw.all { it.isDigit() }) continue
                words += lw
                ABBREVIATIONS.entries.firstOrNull { (k, _) -> lw == k || (lw.endsWith(k) && lw.length > k.length + 2) }?.let { words += it.value }
            }
            return words.joinToString(" ")
        }

        fun describe(file: FileRecord, i: ApkInfo) = buildString {
            append("Android application")
            if (i.label != null) append(" \"").append(i.label).append("\"")
            append(", package ").append(i.packageName)
            if (i.versionName != null) append(", version ").append(i.versionName)
            append(". APK file ").append(file.name).append(", ").append("%.1f".format(file.size / 1048576.0)).append(" MB.")
            androidVersion(i.minSdk)?.let { append(" Requires ").append(it).append(" or newer.") }
            androidVersion(i.targetSdk)?.let { append(" Targets ").append(it).append(".") }
            nameWords(i.label, i.packageName).takeIf { it.isNotBlank() }?.let { append(" Name words: ").append(it).append('.') }
            if (i.description != null) append(" Description: ").append(i.description).append('.')
            if (i.permissions.isNotEmpty()) append(" Requests permissions: ").append(i.permissions.joinToString(", ") { short(it) }).append(".")
            else append(" Requests no permissions.")
            val comps = listOf("activities" to i.activities, "services" to i.services, "receivers" to i.receivers, "providers" to i.providers)
                .filter { it.second.isNotEmpty() }
                .joinToString("; ") { (k, v) -> "$k: " + v.take(12).joinToString(", ") { short(it) } + if (v.size > 12) " and ${v.size - 12} more" else "" }
            if (comps.isNotEmpty()) append(" Components: ").append(comps).append(".")
        }
    }
}
