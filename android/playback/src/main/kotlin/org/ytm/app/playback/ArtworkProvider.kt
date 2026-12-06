package org.ytm.app.playback

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Covers for Android Auto. The car reads a browse item's picture through a content URI and
 * can't fetch a web address itself, so this fetches the cover into the cache and hands the
 * car the file. It fetches only from YouTube's image servers, over HTTPS, so other apps
 * can't use it to reach anything else.
 */
class ArtworkProvider : ContentProvider() {
    override fun onCreate() = true

    override fun getType(uri: Uri) = "image/jpeg"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val address = uri.getQueryParameter(PARAM) ?: throw FileNotFoundException("No cover")
        val url = URL(address)
        if (url.protocol != "https" || HOSTS.none { url.host == it || url.host.endsWith(".$it") }) {
            throw FileNotFoundException("Not a cover")
        }
        val folder = File(requireNotNull(context).cacheDir, "auto-covers").apply { mkdirs() }
        val name = MessageDigest.getInstance("SHA-256").digest(address.toByteArray()).joinToString("") { "%02x".format(it) }
        val file = File(folder, name)
        if (!file.exists()) {
            val part = File(folder, "$name.part")
            try {
                (url.openConnection() as HttpURLConnection).run {
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    try {
                        if (responseCode != 200) throw FileNotFoundException("Cover answered $responseCode")
                        inputStream.use { input -> part.outputStream().use { input.copyTo(it) } }
                    } finally {
                        disconnect()
                    }
                }
                part.renameTo(file)
            } catch (e: java.io.IOException) {
                part.delete()
                throw FileNotFoundException(e.message)
            }
            trim(folder)
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    /** Keeps the newest covers, about 30 MB of them. */
    private fun trim(folder: File) {
        val files = folder.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        var kept = 0L
        files.forEach { file -> kept += file.length(); if (kept > 30L shl 20) file.delete() }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        private const val PARAM = "u"
        private val HOSTS = listOf("ytimg.com", "googleusercontent.com", "ggpht.com")

        fun uri(context: Context, cover: String): Uri =
            Uri.Builder().scheme("content").authority("${context.packageName}.artwork").path("cover")
                .appendQueryParameter(PARAM, cover).build()
    }
}
