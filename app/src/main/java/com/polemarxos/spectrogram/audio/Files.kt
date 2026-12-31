package com.polemarxos.spectrogram.audio

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.polemarxos.spectrogram.dsp.Picture
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Saving to the phone's Music / Pictures folders, sharing, and loading pictures. */
object Files {
    /** The MIME type Android's media store knows WAV files by. */
    const val WAV_MIME = "audio/x-wav"

    fun stamp(): String = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())

    /** Where every saved file goes (sounds, recordings and pictures), as shown to the user. */
    const val SAVE_FOLDER = "Download/Spectrogram"

    /** Saves into Download/Spectrogram. Returns the new item's Uri. */
    fun save(context: Context, name: String, mime: String, subFolder: String? = null, write: (OutputStream) -> Unit): Uri {
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Spectrogram" + (subFolder?.let { "/$it" } ?: ""))
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val cr = context.contentResolver
        val uri = cr.insert(collection, values) ?: throw IllegalStateException("Could not create the file")
        try {
            cr.openOutputStream(uri)!!.use(write)
            cr.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            cr.delete(uri, null, null)
            throw e
        }
        return uri
    }

    /** Writes a temp file in the cache and opens the Android share sheet for it. */
    fun share(context: Context, name: String, mime: String, write: (OutputStream) -> Unit) {
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        // Keep recent files: the app the user shared to may still be reading them.
        val old = System.currentTimeMillis() - 60 * 60 * 1000L
        dir.listFiles()?.forEach { if (it.lastModified() < old) it.delete() }
        val f = File(dir, name)
        f.outputStream().use(write)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", f)
        val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** A cache file Uri for the camera to write a photo into. */
    fun cameraTarget(context: Context): Uri {
        val f = File(context.cacheDir, "camera.jpg")
        f.delete()
        return FileProvider.getUriForFile(context, "${context.packageName}.files", f)
    }

    /** Loads any picture Android can read (JPEG, PNG, HEIC, AVIF, WebP, GIF…), at most [maxSide] pixels wide/high. */
    fun loadBitmap(context: Context, uri: Uri, maxSide: Int = 4096): Bitmap {
        val src = ImageDecoder.createSource(context.contentResolver, uri)
        return ImageDecoder.decodeBitmap(src) { dec, info, _ ->
            dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width; val h = info.size.height
            val s = maxOf(w, h)
            if (s > maxSide) dec.setTargetSize((w.toLong() * maxSide / s).toInt().coerceAtLeast(1), (h.toLong() * maxSide / s).toInt().coerceAtLeast(1))
        }.copy(Bitmap.Config.ARGB_8888, false)
    }

    /** Fonts offered for Text → Sound (Android's built-in families). */
    val FONTS = listOf("Sans" to "sans-serif", "Serif" to "serif", "Mono" to "monospace",
        "Condensed" to "sans-serif-condensed", "Handwriting" to "cursive", "Casual" to "casual")

    /** White text on black, ready to turn into sound. [sizePx] is the letter height. */
    fun textBitmap(text: String, family: String = "sans-serif", sizePx: Float = 120f, bold: Boolean = true, italic: Boolean = false): Bitmap {
        val lines = text.trim().ifEmpty { " " }.lines()
        val style = when { bold && italic -> Typeface.BOLD_ITALIC; bold -> Typeface.BOLD; italic -> Typeface.ITALIC; else -> Typeface.NORMAL }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = sizePx; typeface = Typeface.create(family, style)
            if (italic && typeface.style and Typeface.ITALIC == 0) textSkewX = -0.25f
        }
        val fm = paint.fontMetrics
        val lineH = (fm.descent - fm.ascent) * 1.05f
        val pad = sizePx / 3
        val w = (lines.maxOf { paint.measureText(it) } + 2 * pad + sizePx * 0.2f).toInt().coerceIn(64, 8192)
        val h = (lineH * lines.size + pad).toInt().coerceIn(16, 4096)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.BLACK)
        lines.forEachIndexed { i, l -> c.drawText(l, pad, pad / 2 - fm.ascent + i * lineH, paint) }
        return bmp
    }

    /** Resizes to w x h on black (transparent parts become silent) and returns the pixels. */
    fun picture(bmp: Bitmap, w: Int, h: Int): Picture {
        val s = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(s)
        c.drawColor(Color.BLACK)
        c.drawBitmap(bmp, android.graphics.Rect(0, 0, bmp.width, bmp.height), android.graphics.Rect(0, 0, w, h),
            Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        val px = IntArray(w * h)
        s.getPixels(px, 0, w, 0, 0, w, h)
        s.recycle()
        return Picture(w, h, px)
    }

    fun toBitmap(p: Picture): Bitmap = Bitmap.createBitmap(p.argb, p.width, p.height, Bitmap.Config.ARGB_8888)
}
