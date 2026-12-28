package com.wmods.wppenhacer.xposed.utils.tinyasr

import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/**
 * The model files on the device.
 *
 * Next to "x.tzf", "x.tzf.version" holds the git hash of the published file it comes from, and "x.tzf.rejected"
 * the one of an update that this version of the library cannot use.
 */
class TinyAsrStore(private val directory: File) {

    /** A file as published now; [hash] is its git blob hash. */
    class Published(val name: String, val hash: String, val size: Long)

    fun file(name: String) = File(directory, name)

    /** Downloads the version of [file] that the library was released with, unless some version is there. */
    @Throws(IOException::class)
    fun ensure(file: TinyAsrFile): File {
        val target = file(file.name)
        if (target.exists()) return target
        val url = "$RAW_URL/${TinyAsrModels.COMMIT}/models/${file.name}.gz"
        val hash = BlobHash(file.downloadSize)
        download(url, target, listOf(MessageDigest.getInstance("SHA-256") to file.sha256, hash.digest to null))
        versionFile(file.name).writeText(hash.result)
        return target
    }

    /** The recognition models as published now, by name. */
    @Throws(IOException::class)
    fun published(): Map<String, Published> {
        val connection = open(LIST_URL)
        val json = try {
            connection.inputStream.use { it.readBytes().decodeToString() }
        } finally {
            connection.disconnect()
        }
        val files = JSONArray(json)
        return (0 until files.length()).map { files.getJSONObject(it) }
            .filter { it.getString("name").endsWith(".tzf.gz") }
            .map {
                Published(
                    it.getString("name").removeSuffix(".gz"),
                    it.getString("sha"),
                    it.getLong("size")
                )
            }
            .associateBy { it.name }
    }

    /** Whether [published] is neither what is installed nor an update already found unusable. */
    fun isNew(published: Published): Boolean =
        read(versionFile(published.name)) != published.hash &&
            read(rejectedFile(published.name)) != rejection(published)

    /** Downloads [published] beside the installed version; then call [install] or [reject]. */
    @Throws(IOException::class)
    fun downloadUpdate(published: Published): File {
        val target = file(published.name + UPDATE_SUFFIX)
        val hash = BlobHash(published.size)
        // A file that changed after it was listed does not match, and is tried again at the next check
        download("$RAW_URL/main/models/${published.name}.gz", target, listOf(hash.digest to published.hash))
        return target
    }

    @Throws(IOException::class)
    fun install(published: Published, update: File) {
        // Without a version, an interrupted installation only means one more download
        versionFile(published.name).delete()
        if (!update.renameTo(file(published.name))) throw IOException("Cannot save ${published.name}")
        versionFile(published.name).writeText(published.hash)
        rejectedFile(published.name).delete()
    }

    fun reject(published: Published, update: File) {
        update.delete()
        rejectedFile(published.name).writeText(rejection(published))
    }

    fun remove(name: String) {
        file(name).delete()
        versionFile(name).delete()
    }

    fun installedModels(): List<String> =
        directory.list().orEmpty().filter { it.endsWith(".tzf") }

    fun isCheckDue(now: Long = System.currentTimeMillis()): Boolean {
        val last = read(file(LAST_CHECK))?.toLongOrNull() ?: return true
        // A date in the future comes from a clock that was wrong
        return now - last !in 0 until CHECK_INTERVAL_MS
    }

    fun setChecked(now: Long = System.currentTimeMillis()) {
        file(LAST_CHECK).writeText(now.toString())
    }

    private fun versionFile(name: String) = file("$name.version")
    private fun rejectedFile(name: String) = file("$name.rejected")

    // Another version of the library may be able to use it
    private fun rejection(published: Published) = "${TinyAsrModels.COMMIT} ${published.hash}"

    private fun read(file: File): String? = runCatching { file.readText().trim() }.getOrNull()

    /** The hash git gives a file, which depends on its size too. */
    private class BlobHash(size: Long) {
        val digest: MessageDigest = MessageDigest.getInstance("SHA-1")
            .apply { update("blob $size\u0000".toByteArray()) }
        val result: String by lazy { digest.digest().toHex() }
    }

    private fun open(url: String): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        // Files are hashed as published
        connection.setRequestProperty("Accept-Encoding", "identity")
        connection.setRequestProperty("User-Agent", "WhatsPosed")
        val code = connection.responseCode
        if (code != HttpURLConnection.HTTP_OK) {
            connection.disconnect()
            throw IOException("HTTP $code")
        }
        return connection
    }

    /** Downloads and unzips [url]; each digest sees the zipped file and, with a hash, must match it. */
    private fun download(url: String, target: File, digests: List<Pair<MessageDigest, String?>>) {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create $directory")
        val partial = File(directory, "${target.name}.part")
        val connection = open(url)
        try {
            val hashed = digests.fold(connection.inputStream) { input, (digest, _) ->
                DigestInputStream(input, digest)
            }
            GZIPInputStream(hashed).use { input ->
                partial.outputStream().use { input.copyTo(it) }
                // What gzip did not need to read still belongs to the hash
                val rest = ByteArray(DEFAULT_BUFFER_SIZE)
                while (hashed.read(rest) >= 0) Unit
            }
            digests.forEach { (digest, expected) ->
                if (expected != null && digest.digest().toHex() != expected) {
                    throw IOException("${target.name} is corrupted")
                }
            }
            if (!partial.renameTo(target)) throw IOException("Cannot save ${target.name}")
        } finally {
            partial.delete()
            connection.disconnect()
        }
    }

    private companion object {
        private const val RAW_URL = "https://raw.githubusercontent.com/dkaraush/tinyasr"
        private const val LIST_URL = "https://api.github.com/repos/dkaraush/tinyasr/contents/models?ref=main"
        private const val UPDATE_SUFFIX = ".update"
        private const val LAST_CHECK = "last_check"
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 60_000
        private val CHECK_INTERVAL_MS = TimeUnit.DAYS.toMillis(7)

        private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
    }
}
