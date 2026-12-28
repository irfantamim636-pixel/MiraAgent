package com.example.mira.files

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Xml
import android.webkit.MimeTypeMap
import com.example.mira.ai.Gemini
import com.example.mira.core.nfc
import com.example.mira.data.Doc
import com.example.mira.data.LocalStore
import com.googlecode.tesseract.android.TessBaseAPI
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.util.zip.ZipFile

/** Offline OCR for Bengali, Hindi and English using bundled Tesseract data. */
object Ocr {
    private val mutex = Mutex()

    private fun prepare(context: Context): String {
        val dir = File(context.filesDir, "tesseract/tessdata").apply { mkdirs() }
        for (lang in listOf("ben", "hin", "eng")) {
            val target = File(dir, "$lang.traineddata")
            if (target.length() > 0) continue
            val tmp = File(dir, "$lang.tmp")
            val available = runCatching { context.assets.list("tessdata")?.toSet().orEmpty() }.getOrDefault(emptySet())
            if ("$lang.traineddata" !in available) {
                throw IllegalStateException("OCR data missing: $lang.traineddata. Add ben/hin/eng.traineddata to app/src/main/assets/tessdata/ and rebuild.")
            }
            context.assets.open("tessdata/$lang.traineddata").use { input -> tmp.outputStream().use { input.copyTo(it) } }
            tmp.renameTo(target)
        }
        return dir.parentFile!!.absolutePath
    }

    suspend fun recognize(context: Context, bitmap: Bitmap): String = mutex.withLock {
        withContext(Dispatchers.Default) {
            val api = TessBaseAPI()
            try {
                check(api.init(prepare(context), "eng+ben+hin")) { "Tesseract failed to start" }
                api.setImage(bitmap)
                api.utF8Text.orEmpty().trim()
            } finally {
                api.recycle()
            }
        }
    }

    /** Decodes a photo at a size suited to OCR and applies its EXIF rotation. */
    fun load(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2600) sample *= 2
        val bmp = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val degrees = runCatching {
            when (ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)
        return if (degrees == 0f) bmp else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(degrees) }, true)
    }
}

object Library {
    private const val MAX_BYTES = 200L * 1024 * 1024
    private const val MAX_CHARS = 1_000_000

    fun displayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) return it.getString(0)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "file"
    }

    /** Copies a picked or shared file into private storage, then extracts and indexes its text. */
    suspend fun import(context: Context, uri: Uri, typeHint: String? = null): Doc {
        val (file, name, mime) = withContext(Dispatchers.IO) {
            var name = displayName(context, uri).replace(Regex("[\\\\/:*?\"<>|]"), "_").takeLast(100)
            val mime = context.contentResolver.getType(uri) ?: typeHint ?: "application/octet-stream"
            if (!name.contains('.')) MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)?.let { name = "$name.$it" }
            val dir = File(context.filesDir, "library").apply { mkdirs() }
            val file = File(dir, "${System.currentTimeMillis()}_$name")
            context.contentResolver.openInputStream(uri).use { input ->
                checkNotNull(input) { "Cannot open file" }
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        total += n
                        if (total > MAX_BYTES) { out.close(); file.delete(); error("File is larger than 200 MB") }
                        out.write(buf, 0, n)
                    }
                }
            }
            Triple(file, name, mime)
        }
        return index(context, file, name, mime)
    }

    suspend fun index(context: Context, file: File, name: String, mime: String): Doc {
        val text = runCatching { extract(context, file, name, mime) }.getOrDefault("").take(MAX_CHARS)
        val textPath = if (text.isBlank()) "" else File(file.path + ".extracted").also { it.writeText(text) }.path
        val id = LocalStore.addDoc(name, file.path, mime, textPath, text.length)
        return Doc(id, name, file.path, mime, textPath, text.length)
    }

    private suspend fun extract(context: Context, file: File, name: String, mime: String): String = withContext(Dispatchers.IO) {
        val ext = name.substringAfterLast('.', "").lowercase()
        when {
            ext == "pdf" || mime == "application/pdf" -> pdf(context, file)
            ext == "docx" -> docx(file)
            ext == "xlsx" -> xlsx(file)
            mime.startsWith("image/") -> Ocr.load(file)?.let { Ocr.recognize(context, it) }.orEmpty()
            mime.startsWith("text/") || ext in listOf("txt", "md", "csv", "json", "log") ->
                file.bufferedReader().use { r -> val buf = CharArray(MAX_CHARS); var n = 0
                    while (n < buf.size) { val c = r.read(buf, n, buf.size - n); if (c < 0) break; n += c }
                    String(buf, 0, n) }
            // Audio and video need the online transcriber; the file is still saved when offline.
            (mime.startsWith("audio/") || mime.startsWith("video/")) && Gemini.key().isNotEmpty() -> Gemini.transcribe(file, mime)
            else -> ""
        }
    }

    private suspend fun pdf(context: Context, file: File): String {
        val text = PDDocument.load(file).use { PDFTextStripper().getText(it).trim() }
        if (text.length > 20) return text
        // Scanned PDF: render the first pages and run OCR.
        val out = StringBuilder()
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { renderer ->
                for (i in 0 until minOf(renderer.pageCount, 10)) {
                    renderer.openPage(i).use { page ->
                        val scale = 1800f / maxOf(page.width, page.height)
                        val bmp = Bitmap.createBitmap((page.width * scale).toInt(), (page.height * scale).toInt(), Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        out.appendLine(Ocr.recognize(context, bmp))
                        bmp.recycle()
                    }
                }
            }
        }
        return out.toString().trim()
    }

    private val XmlPullParser.local: String get() = name.substringAfter(':')

    private fun walk(zip: ZipFile, entry: String, onEvent: (XmlPullParser, Int) -> Unit) {
        val e = zip.getEntry(entry) ?: return
        zip.getInputStream(e).use { stream ->
            val parser = Xml.newPullParser()
            // Android enables namespaces by default, which changes element names; match on local names instead.
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(stream, "UTF-8")
            var event = parser.eventType
            var seen = 0
            while (event != XmlPullParser.END_DOCUMENT && seen++ < 3_000_000) {
                onEvent(parser, event)
                event = parser.next()
            }
        }
    }

    private fun docx(file: File): String = ZipFile(file).use { zip ->
        val out = StringBuilder()
        var inText = false
        walk(zip, "word/document.xml") { p, ev ->
            when (ev) {
                XmlPullParser.START_TAG -> when (p.local) { "t" -> inText = true; "tab" -> out.append('\t'); "br" -> out.append('\n') }
                XmlPullParser.END_TAG -> when (p.local) { "t" -> inText = false; "p" -> out.append('\n') }
                XmlPullParser.TEXT -> if (inText && out.length < MAX_CHARS) out.append(p.text)
            }
        }
        out.toString().trim()
    }

    private fun xlsx(file: File): String = ZipFile(file).use { zip ->
        val shared = ArrayList<String>()
        val current = StringBuilder()
        var inText = false
        walk(zip, "xl/sharedStrings.xml") { p, ev ->
            when (ev) {
                XmlPullParser.START_TAG -> when (p.local) { "si" -> current.clear(); "t" -> inText = true }
                XmlPullParser.END_TAG -> when (p.local) { "si" -> shared.add(current.toString()); "t" -> inText = false }
                XmlPullParser.TEXT -> if (inText) current.append(p.text)
            }
        }
        val out = StringBuilder()
        val sheets = zip.entries().toList().map { it.name }.filter { it.matches(Regex("xl/worksheets/sheet\\d+\\.xml")) }.sorted()
        for (sheet in sheets) {
            var type = ""
            var inValue = false
            walk(zip, sheet) { p, ev ->
                when (ev) {
                    XmlPullParser.START_TAG -> when (p.local) {
                        "c" -> type = p.getAttributeValue(null, "t") ?: ""
                        "v", "t" -> inValue = true
                    }
                    XmlPullParser.END_TAG -> when (p.local) { "v", "t" -> inValue = false; "row" -> out.append('\n') }
                    XmlPullParser.TEXT -> if (inValue && out.length < MAX_CHARS) {
                        out.append(if (type == "s") shared.getOrElse(p.text.toIntOrNull() ?: -1) { "" } else p.text).append(" | ")
                    }
                }
            }
        }
        out.toString().trim()
    }

    private val stop = setOf("the", "a", "an", "is", "are", "was", "of", "in", "on", "to", "and", "what", "who", "when", "where",
        "how", "my", "for", "with", "কী", "কি", "কে", "কখন", "কোথায়", "এর", "আমার", "क्या", "कौन", "कब", "कहाँ", "का", "की", "के", "है", "में", "मेरा").map(::nfc).toSet()

    private fun words(s: String) = nfc(s).lowercase().split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { it.length > 1 && it !in stop }

    /** Offline retrieval: returns the passages that best match the question, weighted by term rarity. */
    fun answer(question: String): List<Pair<String, String>> {
        val terms = words(question).distinct()
        if (terms.isEmpty()) return emptyList()
        val passages = ArrayList<Pair<String, String>>()
        for (doc in LocalStore.docs()) {
            if (doc.textPath.isEmpty()) continue
            val text = runCatching { File(doc.textPath).readText() }.getOrNull() ?: continue
            val chunk = StringBuilder()
            for (piece in text.split(Regex("(?<=[.!?।])\\s+|\\n+"))) {
                chunk.append(piece.trim()).append(' ')
                if (chunk.length > 280) { passages.add(doc.name to chunk.toString().trim().take(600)); chunk.clear() }
            }
            if (chunk.isNotBlank()) passages.add(doc.name to chunk.toString().trim().take(600))
        }
        val lowered = passages.map { nfc(it.second).lowercase() }
        val weight = terms.associateWith { t -> kotlin.math.ln(1.0 + passages.size.toDouble() / (1 + lowered.count { it.contains(t) })) }
        return passages.indices
            .map { i -> i to terms.sumOf { t -> if (lowered[i].contains(t)) weight.getValue(t) else 0.0 } }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(3)
            .map { passages[it.first] }
    }
}
