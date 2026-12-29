package com.itbutik.passvault.device

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.result.ActivityResultLauncher
import com.itbutik.passvault.FilePort
import com.itbutik.passvault.PickedFile
import java.io.IOException

/** Android's own file picker. The app can reach only the one file the user picks, so it needs no storage permission. */
class AndroidFiles(private val newFile: ActivityResultLauncher<String>, private val oldFile: ActivityResultLauncher<Array<String>>) : FilePort {
    override fun chooseNew(name: String) = newFile.launch(name)
    override fun chooseExisting() = oldFile.launch(arrayOf("*/*"))
    companion object { const val TYPE = "application/octet-stream" }
}

class DocumentFile(private val files: ContentResolver, private val uri: Uri) : PickedFile {
    override fun read(): ByteArray = (files.openInputStream(uri) ?: throw IOException("Can't open")).use { input ->
        val out = java.io.ByteArrayOutputStream(); val part = ByteArray(64 * 1024)
        while (true) { val n = input.read(part); if (n < 0) break; out.write(part, 0, n); if (out.size() > MAX) throw IOException("Too big for a backup") }
        out.toByteArray()
    }
    override fun write(bytes: ByteArray) = (files.openOutputStream(uri, "wt") ?: throw IOException("Can't open")).use { it.write(bytes); it.flush() }
    override fun delete() { DocumentsContract.deleteDocument(files, uri) }
    private companion object { const val MAX = 64 * 1024 * 1024 }
}
