package io.github.jalam1001.lsb.app

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import androidx.exifinterface.media.ExifInterface
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import io.github.jalam1001.lsb.extraction.Rgb
import io.github.jalam1001.lsb.extraction.apk.ApkInfo
import io.github.jalam1001.lsb.extraction.apk.ApkPlatform
import io.github.jalam1001.lsb.extraction.audio.MediaPlatform
import io.github.jalam1001.lsb.extraction.image.ImagePlatform
import io.github.jalam1001.lsb.extraction.text.PdfTextReader
import java.io.File

private fun Bitmap.toRgb(): Rgb {
    val bmp = if (config == Bitmap.Config.ARGB_8888) this else copy(Bitmap.Config.ARGB_8888, false)
    val px = IntArray(bmp.width * bmp.height)
    bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
    return Rgb(bmp.width, bmp.height, px)
}

/** Image metadata from the file header and EXIF; pixels from ImageDecoder (applies EXIF rotation). */
object AndroidImagePlatform : ImagePlatform {
    override fun metadata(location: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(location, opts)
        var w = opts.outWidth; var h = opts.outHeight
        if (w <= 0 || h <= 0) {
            // HEIC and some WebP variants: ask ImageDecoder for the size only.
            try {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(File(location))) { d, info, _ ->
                    w = info.size.width; h = info.size.height
                    d.setTargetSize(1, 1)
                }
            } catch (_: Exception) { return emptyMap() }
        }
        if (w <= 0 || h <= 0) return emptyMap()
        out["width"] = w.toString(); out["height"] = h.toString()
        opts.outMimeType?.let { out["mime"] = it }
        try {
            val exif = ExifInterface(location)
            exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)?.let { out["date_taken"] = it }
            exif.getAttribute(ExifInterface.TAG_MAKE)?.let { out["camera_make"] = it.trim() }
            exif.getAttribute(ExifInterface.TAG_MODEL)?.let { out["camera_model"] = it.trim() }
            exif.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION)?.takeIf { it.isNotBlank() }?.let { out["description"] = it.trim() }
            exif.getAttribute(ExifInterface.TAG_ORIENTATION)?.let { out["orientation"] = it }
            exif.latLong?.let { out["has_location"] = "true" }
        } catch (_: Exception) { }
        return out
    }

    override fun decode(location: String, minShortSide: Int): Rgb? = try {
        val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(File(location))) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            d.isMutableRequired = false
            val short = minOf(info.size.width, info.size.height)
            var sample = 1
            while (short / (sample * 2) >= minShortSide) sample *= 2
            d.setTargetSampleSize(sample)
        }
        bmp.toRgb().also { bmp.recycle() }
    } catch (e: Exception) { null } catch (e: OutOfMemoryError) { null }
}

/** Audio and video metadata and frames through MediaMetadataRetriever. */
object AndroidMediaPlatform : MediaPlatform {
    private val keys = listOf(
        MediaMetadataRetriever.METADATA_KEY_DURATION to "duration_ms",
        MediaMetadataRetriever.METADATA_KEY_TITLE to "title",
        MediaMetadataRetriever.METADATA_KEY_ARTIST to "artist",
        MediaMetadataRetriever.METADATA_KEY_ALBUM to "album",
        MediaMetadataRetriever.METADATA_KEY_GENRE to "genre",
        MediaMetadataRetriever.METADATA_KEY_YEAR to "year",
        MediaMetadataRetriever.METADATA_KEY_COMPOSER to "composer",
        MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH to "width",
        MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT to "height",
        MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO to "has_audio",
        MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO to "has_video",
        MediaMetadataRetriever.METADATA_KEY_BITRATE to "bitrate",
        MediaMetadataRetriever.METADATA_KEY_MIMETYPE to "mime",
        MediaMetadataRetriever.METADATA_KEY_DATE to "date",
    )

    override fun probe(location: String): Map<String, String>? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(location)
            val out = LinkedHashMap<String, String>()
            for ((k, name) in keys) r.extractMetadata(k)?.takeIf { it.isNotBlank() }?.let { out[name] = it.trim() }
            if (out["has_audio"] == null && out["has_video"] == null && out["duration_ms"] == null) null else out
        } catch (e: Exception) { null } finally { try { r.release() } catch (_: Exception) {} }
    }

    override fun frame(location: String, timeUs: Long, minShortSide: Int): Rgb? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(location)
            val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val bmp = if (w > 0 && h > 0 && minOf(w, h) > minShortSide) {
                val s = minShortSide.toDouble() / minOf(w, h)
                r.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, (w * s).toInt().coerceAtLeast(1), (h * s).toInt().coerceAtLeast(1))
            } else r.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            bmp?.toRgb()?.also { bmp.recycle() }
        } catch (e: Exception) { null } finally { try { r.release() } catch (_: Exception) {} }
    }
}

/** Reads an APK's manifest information statically with PackageManager; never installs or runs it. */
class AndroidApkPlatform(private val pm: PackageManager) : ApkPlatform {
    override fun inspect(location: String): ApkInfo? {
        val flags = PackageManager.GET_PERMISSIONS or PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or
            PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS
        val info = try {
            pm.getPackageArchiveInfo(location, PackageManager.PackageInfoFlags.of(flags.toLong()))
                ?: pm.getPackageArchiveInfo(location, PackageManager.PackageInfoFlags.of(0))
        } catch (e: Exception) { null } ?: return null
        val app = info.applicationInfo
        var label: String? = null
        var description: String? = null
        if (app != null) {
            app.sourceDir = location; app.publicSourceDir = location
            label = try { app.loadLabel(pm).toString() } catch (_: Exception) { null }
            description = try { app.loadDescription(pm)?.toString() } catch (_: Exception) { null }
        }
        return ApkInfo(
            label = label?.takeIf { it != info.packageName },
            packageName = info.packageName,
            versionName = info.versionName,
            versionCode = info.longVersionCode,
            minSdk = app?.minSdkVersion,
            targetSdk = app?.targetSdkVersion,
            permissions = info.requestedPermissions?.toList() ?: emptyList(),
            activities = info.activities?.map { it.name } ?: emptyList(),
            services = info.services?.map { it.name } ?: emptyList(),
            receivers = info.receivers?.map { it.name } ?: emptyList(),
            providers = info.providers?.map { it.name } ?: emptyList(),
            description = description,
        )
    }
}

/** PDF text with PdfBox-Android, one string per page. */
class PdfBoxReader(context: Context) : PdfTextReader {
    init { PDFBoxResourceLoader.init(context.applicationContext) }

    override fun read(bytes: ByteArray, maxChars: Int): Pair<List<String>, String?> {
        PDDocument.load(bytes).use { doc ->
            val title = doc.documentInformation?.title?.takeIf { it.isNotBlank() }
            val pages = ArrayList<String>()
            val stripper = PDFTextStripper()
            var total = 0
            for (p in 1..doc.numberOfPages) {
                if (total >= maxChars) break
                stripper.startPage = p; stripper.endPage = p
                val t = stripper.getText(doc)
                pages += t; total += t.length
            }
            return pages to title
        }
    }
}

/** Renders PDF pages with Android's PdfRenderer, so pages without a text layer can be read by OCR. */
object AndroidPdfPageRenderer : io.github.jalam1001.lsb.extraction.text.PdfPageRenderer {
    override fun render(location: String, page: Int, longSide: Int): Rgb? = try {
        android.os.ParcelFileDescriptor.open(File(location), android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            android.graphics.pdf.PdfRenderer(fd).use { r ->
                if (page !in 0 until r.pageCount) return null
                r.openPage(page).use { p ->
                    val scale = longSide.toFloat() / maxOf(p.width, p.height)
                    val w = (p.width * scale).toInt().coerceAtLeast(1); val h = (p.height * scale).toInt().coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(android.graphics.Color.WHITE)
                    p.render(bmp, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp.toRgb().also { bmp.recycle() }
                }
            }
        }
    } catch (e: Exception) { null } catch (e: OutOfMemoryError) { null }
}
