package com.example.mira

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.EditText
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File

// Everything stays inside the app and works offline: filesDir/projects/<project>/<file> plus <file>.index text
private fun MainActivity.root() = File(filesDir, "projects").apply { mkdirs() }
private fun safe(name: String) = name.replace('/', '_').trim().trimStart('.').take(80)
var noteProject: String? = null

private fun MainActivity.ocr(pages: (TessBaseAPI, StringBuilder) -> Unit): String {
    val data = File(filesDir, "tessdata").apply { mkdirs() }
    for (l in listOf("ben", "hin", "eng")) {
        val f = File(data, "$l.traineddata")
        if (!f.exists()) {
            val part = File(data, "$l.part")
            assets.open("tessdata/$l.traineddata").use { i -> part.outputStream().use { i.copyTo(it) } }
            part.renameTo(f)
        }
    }
    val api = TessBaseAPI()
    check(api.init(filesDir.absolutePath, "ben+hin+eng"))
    val out = StringBuilder()
    try { pages(api, out) } finally { api.recycle() }
    return out.toString()
}

private fun MainActivity.extract(file: File): String = when (file.extension.lowercase()) {
    "txt", "md", "csv" -> file.readText()
    "pdf" -> ocr { api, out ->
        android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { pdf ->
                for (i in 0 until minOf(pdf.pageCount, 20)) pdf.openPage(i).use { page ->
                    val bmp = Bitmap.createBitmap(page.width * 2, page.height * 2, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    api.setImage(bmp)
                    out.appendLine(api.utF8Text)
                    bmp.recycle()
                }
            }
        }
    }
    else -> ocr { api, out ->
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, size)
        val opts = BitmapFactory.Options().apply { inSampleSize = maxOf(1, maxOf(size.outWidth, size.outHeight) / 2000) }
        api.setImage(BitmapFactory.decodeFile(file.path, opts) ?: error("not an image"))
        out.append(api.utF8Text)
    }
}

fun MainActivity.importNote(uri: Uri) {
    val project = noteProject ?: return
    val name = safe(contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "file.txt")
    say(t("ফাইল পড়ছি, একটু অপেক্ষা করুন", "फ़ाइल पढ़ रही हूँ, थोड़ा रुकिए", "Reading the file, please wait"))
    Thread {
        val target = File(File(root(), project).apply { mkdirs() }, name)
        val ok = runCatching {
            contentResolver.openInputStream(uri)!!.use { i -> target.outputStream().use { i.copyTo(it) } }
            val text = extract(target)
            check(text.isNotBlank())
            File(target.path + ".index").writeText(text)
        }.isSuccess
        if (!ok) target.delete()
        runOnUiThread { done(ok) }
    }.start()
}

private fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { it.length > 1 }.toSet()

// Returns the saved passage that shares the most words with the question
fun MainActivity.findAnswer(question: String): String? {
    val asked = words(question)
    if (asked.isEmpty()) return null
    val need = maxOf(1, (asked.size + 1) / 2)
    return root().walk().filter { it.name.endsWith(".index") }
        .flatMap { it.readText().split(Regex("\\n\\s*\\n|(?<=[।?!])\\s+")).asSequence() }
        .map { p -> p.trim() to words(p).count { it in asked } }
        .filter { it.second >= need }
        .maxByOrNull { it.second }?.first?.take(1500)
}

fun MainActivity.offerAnswer(answer: String) {
    pending = { say(answer); true }
    say(t("আমার কাছে এটা আছে। শুনতে চাইলে হ্যাঁ বলুন।", "मेरे पास यह है। सुनना हो तो हाँ बोलिए।", "I have this. Say yes to hear it."), true)
}

private fun MainActivity.ask(title: String, ok: (String) -> Unit) {
    val input = EditText(this)
    AlertDialog.Builder(this).setTitle(title).setView(input)
        .setPositiveButton("OK") { _, _ -> safe(input.text.toString()).let { if (it.isNotEmpty()) ok(it) } }.show()
}

private fun MainActivity.confirmDelete(file: File) {
    AlertDialog.Builder(this).setTitle(t("মুছব: ", "हटाऊँ: ", "Delete: ") + file.name)
        .setPositiveButton("OK") { _, _ -> file.deleteRecursively(); File(file.path + ".index").delete() }
        .setNegativeButton("✗", null).show()
}

fun MainActivity.projects() {
    val list = root().listFiles().orEmpty().filter { it.isDirectory }
    val items = listOf("+ " + t("নতুন প্রজেক্ট", "नया प्रोजेक्ट", "New project")) + list.map { it.name }
    AlertDialog.Builder(this).setItems(items.toTypedArray()) { _, i ->
        if (i == 0) ask(items[0]) { File(root(), it).mkdirs(); projects() } else open(list[i - 1])
    }.show()
}

private fun MainActivity.open(project: File) {
    val files = project.listFiles().orEmpty().filter { !it.name.endsWith(".index") }
    val items = listOf("+ " + t("ছবি / PDF / টেক্সট যোগ", "Image / PDF / text जोड़ें", "Add image / PDF / text"),
        "+ " + t("নিজে লিখুন", "खुद लिखें", "Write a note"),
        "✗ " + t("প্রজেক্ট মুছুন", "प्रोजेक्ट हटाएँ", "Delete project")) + files.map { it.name }
    AlertDialog.Builder(this).setItems(items.toTypedArray()) { _, i ->
        when (i) {
            0 -> {
                noteProject = project.name
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "application/pdf", "text/*")), 3)
            }
            1 -> ask(items[1]) { note ->
                val f = File(project, "note-${System.currentTimeMillis()}.txt")
                f.writeText(note)
                File(f.path + ".index").writeText(note)
            }
            2 -> confirmDelete(project)
            else -> confirmDelete(files[i - 3])
        }
    }.show()
}
