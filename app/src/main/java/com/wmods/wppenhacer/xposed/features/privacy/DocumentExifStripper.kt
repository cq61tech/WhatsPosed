package com.wmods.wppenhacer.xposed.features.privacy

import android.content.ContentResolver
import android.content.SharedPreferences
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.content.res.AssetFileDescriptor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.widget.Toast
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.yukihookapi.extension.kavaref.hook
import com.wmods.wppenhacer.R
import android.os.SystemClock
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.core.WppCore
import com.wmods.wppenhacer.xposed.utils.Utils
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.SequenceInputStream
import java.util.concurrent.atomic.AtomicLong

class DocumentExifStripper(classLoader: ClassLoader, preferences: SharedPreferences) :
    Feature(classLoader, preferences) {

    companion object {
        private const val MAX_IMAGE_BYTES = 35 * 1024 * 1024 // 35 MB
        private const val TOAST_DEBOUNCE_MS = 3000L
        private val PNG_SIG = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
        )
        private val PNG_DROP_CHUNKS = setOf("eXIf", "tEXt", "zTXt", "iTXt", "tIME")
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val lastToastMs = AtomicLong(0L)
    private val lastPickerWindowMs = AtomicLong(0L)
    private val inHook = ThreadLocal.withInitial { false }

    override fun doHook() {
        if (!xprefs.getBoolean("strip_document_exif", false)) return

        WppCore.addListenerActivity { activity, _ ->
            val cls = activity.javaClass.name.lowercase()
            if (cls.contains("document") || cls.contains("picker") || cls.contains("share") || cls.contains("composer")) {
                lastPickerWindowMs.set(SystemClock.elapsedRealtime())
            }
        }
        hookOpenInputStream()
        hookOpenFileDescriptor()
        hookOpenAssetFileDescriptor()
    }

    private fun hookOpenInputStream() {
        ContentResolver::class.java.resolve().firstMethod {
            name = "openInputStream"
            parameters(Uri::class.java)
        }.hook {
            after {
                if (inHook.get() == true) return@after
                val uri = args.getOrNull(0) as? Uri ?: return@after
                val stream = result as? InputStream ?: return@after
                if (!isEligibleUri(uri)) return@after

                inHook.set(true)
                try {
                    val buffered = if (stream.markSupported()) stream else BufferedInputStream(stream, 16384)
                    buffered.mark(16)
                    val header = ByteArray(12)
                    val read = readFullyUpTo(buffered, header)
                    buffered.reset()
                    if (read < 12 || !isSupportedImageHeader(header)) {
                        result = buffered
                        return@after
                    }

                    val (data, exceeded) = readUpToLimit(buffered, MAX_IMAGE_BYTES)
                    if (exceeded) {
                        result = SequenceInputStream(ByteArrayInputStream(data), buffered)
                        return@after
                    }
                    runCatching { buffered.close() }

                    val cleaned = stripImageMetadata(data)
                    if (cleaned != null) {
                        result = ByteArrayInputStream(cleaned)
                        notifyStripped()
                    } else {
                        result = ByteArrayInputStream(data)
                    }
                } catch (t: Throwable) {
                    logDebug("DocumentExifStripper stream error", t)
                } finally {
                    inHook.set(false)
                }
            }
        }
    }

    private fun hookOpenFileDescriptor() {
        ContentResolver::class.java.resolve().firstMethod {
            name = "openFileDescriptor"
            parameters(Uri::class.java, String::class.java)
        }.hook {
            after {
                if (inHook.get() == true) return@after
                val uri = args.getOrNull(0) as? Uri ?: return@after
                val mode = args.getOrNull(1) as? String ?: return@after
                if (mode != "r") return@after
                val pfd = result as? ParcelFileDescriptor ?: return@after
                if (!isEligibleUri(uri)) return@after
                val statSize = pfd.statSize
                if (statSize in 0..32 || statSize > MAX_IMAGE_BYTES) return@after

                inHook.set(true)
                try {
                    val fis = FileInputStream(pfd.fileDescriptor)
                    val channel = fis.channel
                    val origPos = runCatching { channel.position() }.getOrDefault(0L)
                    val header = ByteArray(12)
                    val read = readFullyUpTo(fis, header)
                    if (read < 12 || !isSupportedImageHeader(header)) {
                        runCatching { channel.position(origPos) }
                        return@after
                    }

                    val baos = ByteArrayOutputStream(if (statSize > 0) statSize.toInt() else 65536)
                    baos.write(header, 0, read)
                    val buf = ByteArray(16384)
                    var total = read
                    var exceeded = false
                    while (true) {
                        val n = fis.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_IMAGE_BYTES) {
                            exceeded = true
                            break
                        }
                        baos.write(buf, 0, n)
                    }
                    if (exceeded) {
                        runCatching { channel.position(origPos) }
                        return@after
                    }

                    val cleaned = stripImageMetadata(baos.toByteArray())
                    if (cleaned == null) {
                        runCatching { channel.position(origPos) }
                        return@after
                    }

                    val cleanPfd = createUnlinkedCleanPfd(cleaned)
                    if (cleanPfd != null) {
                        runCatching { pfd.close() }
                        result = cleanPfd
                        notifyStripped()
                    } else {
                        runCatching { channel.position(origPos) }
                    }
                } catch (t: Throwable) {
                    logDebug("DocumentExifStripper pfd error", t)
                } finally {
                    inHook.set(false)
                }
            }
        }
    }


    private fun hookOpenAssetFileDescriptor() {
        runCatching {
            ContentResolver::class.java.resolve().firstMethod {
                name = "openFileDescriptor"
                parameters(Uri::class.java, String::class.java, CancellationSignal::class.java)
            }.hook {
                after {
                    if (inHook.get() == true) return@after
                    val uri = args.getOrNull(0) as? Uri ?: return@after
                    val mode = args.getOrNull(1) as? String ?: return@after
                    if (!mode.startsWith("r")) return@after
                    val pfd = result as? ParcelFileDescriptor ?: return@after
                    if (!isEligibleUri(uri)) return@after
                    val clean = processPfd(pfd) ?: return@after
                    runCatching { pfd.close() }
                    result = clean
                    notifyStripped()
                }
            }
        }
        runCatching {
            ContentResolver::class.java.resolve().firstMethod {
                name = "openAssetFileDescriptor"
                parameters(Uri::class.java, String::class.java)
            }.hook {
                after {
                    if (inHook.get() == true) return@after
                    val uri = args.getOrNull(0) as? Uri ?: return@after
                    val mode = args.getOrNull(1) as? String ?: return@after
                    if (!mode.startsWith("r")) return@after
                    val afd = result as? AssetFileDescriptor ?: return@after
                    if (!isEligibleUri(uri)) return@after
                    val pfd = afd.parcelFileDescriptor ?: return@after
                    val clean = processPfd(pfd) ?: return@after
                    runCatching { afd.close() }
                    result = AssetFileDescriptor(clean, 0L, AssetFileDescriptor.UNKNOWN_LENGTH)
                    notifyStripped()
                }
            }
        }
    }

    private fun processPfd(pfd: ParcelFileDescriptor): ParcelFileDescriptor? {
        val statSize = pfd.statSize
        if (statSize in 0..32 || statSize > MAX_IMAGE_BYTES) return null
        inHook.set(true)
        return try {
            val fis = FileInputStream(pfd.fileDescriptor)
            val channel = fis.channel
            val origPos = runCatching { channel.position() }.getOrDefault(0L)
            val header = ByteArray(12)
            val read = readFullyUpTo(fis, header)
            if (read < 12 || !isSupportedImageHeader(header)) {
                runCatching { channel.position(origPos) }
                return null
            }
            val baos = ByteArrayOutputStream(if (statSize > 0) statSize.toInt() else 65536)
            baos.write(header, 0, read)
            val buf = ByteArray(16384)
            var total = read
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                total += n
                if (total > MAX_IMAGE_BYTES) {
                    runCatching { channel.position(origPos) }
                    return null
                }
                baos.write(buf, 0, n)
            }
            val cleaned = stripImageMetadata(baos.toByteArray())
            if (cleaned == null) {
                runCatching { channel.position(origPos) }
                return null
            }
            createUnlinkedCleanPfd(cleaned).also {
                if (it == null) runCatching { channel.position(origPos) }
            }
        } catch (t: Throwable) {
            logDebug("DocumentExifStripper afd/pfd error", t)
            null
        } finally {
            inHook.set(false)
        }
    }

    private fun createUnlinkedCleanPfd(data: ByteArray): ParcelFileDescriptor? {
        return runCatching {
            val dir = File(Utils.application.cacheDir, "wp_exif_clean")
            if (!dir.exists()) dir.mkdirs()
            val tmp = File.createTempFile("clean_", ".img", dir)
            FileOutputStream(tmp).use { it.write(data) }
            val cleanPfd = ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY)
            tmp.delete()
            cleanPfd
        }.onFailure { logDebug(it) }.getOrNull()
    }

    private fun isEligibleUri(uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase() ?: return false
        val full = uri.toString().lowercase()
        // WhatsApp ic medya/duvar kagidi/profil/cache dosyalarini ASLA elleme
        if (full.contains("thumbnail") ||
            full.contains("wallpaper") ||
            full.contains("avatar") ||
            full.contains("profile") ||
            full.contains("sticker") ||
            full.contains("com.whatsapp") ||
            full.contains("/whatsapp/") ||
            full.contains("/cache/")
        ) return false

        if (scheme == "content") {
            val auth = uri.authority?.lowercase().orEmpty()
            if (auth.isEmpty()) return false
            if (auth.contains("whatsapp") || auth.contains("contacts") || auth.contains("settings")) {
                return false
            }
            // SAF belge secici saglayicilari her zaman belge gonderimidir
            if (auth.contains("documents") || auth.contains("downloads") || auth.contains("fileprovider")) {
                return true
            }
            // Galeri / MediaStore yalnizca belge/dosya secici yakin zamanda acildiysa
            val sincePicker = SystemClock.elapsedRealtime() - lastPickerWindowMs.get()
            return sincePicker in 0..90_000L
        }
        if (scheme == "file") {
            val path = uri.path?.lowercase().orEmpty()
            if (path.contains("/data/data/") || path.contains("/data/user/")) return false
            if (!path.startsWith("/sdcard/") && !path.startsWith("/storage/")) return false
            val sincePicker = SystemClock.elapsedRealtime() - lastPickerWindowMs.get()
            return sincePicker in 0..90_000L
        }
        return false
    }

    private fun isSupportedImageHeader(h: ByteArray): Boolean {
        if (h.size < 12) return false
        val isJpeg = (h[0].toInt() and 0xFF) == 0xFF && (h[1].toInt() and 0xFF) == 0xD8
        if (isJpeg) return true
        val isPng = PNG_SIG.indices.all { h[it] == PNG_SIG[it] }
        if (isPng) return true
        val isWebp = h[0] == 'R'.code.toByte() && h[1] == 'I'.code.toByte() &&
            h[2] == 'F'.code.toByte() && h[3] == 'F'.code.toByte() &&
            h[8] == 'W'.code.toByte() && h[9] == 'E'.code.toByte() &&
            h[10] == 'B'.code.toByte() && h[11] == 'P'.code.toByte()
        return isWebp
    }

    private fun stripImageMetadata(bytes: ByteArray): ByteArray? {
        if (bytes.size < 12) return null
        return when {
            (bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xFF) == 0xD8 -> stripJpeg(bytes)
            PNG_SIG.indices.all { bytes[it] == PNG_SIG[it] } -> stripPng(bytes)
            bytes[0] == 'R'.code.toByte() && bytes[8] == 'W'.code.toByte() -> stripWebp(bytes)
            else -> null
        }
    }

    private fun stripJpeg(bytes: ByteArray): ByteArray? {
        val out = ByteArrayOutputStream(bytes.size)
        out.write(0xFF)
        out.write(0xD8)
        var i = 2
        var stripped = false
        var preservedOrientation = 1

        while (i < bytes.size) {
            if ((bytes[i].toInt() and 0xFF) != 0xFF) {
                out.write(bytes, i, bytes.size - i)
                break
            }
            while (i < bytes.size && (bytes[i].toInt() and 0xFF) == 0xFF) i++
            if (i >= bytes.size) break
            val marker = bytes[i].toInt() and 0xFF
            i++

            // SOS or EOI -> copy remainder losslessly
            if (marker == 0xDA || marker == 0xD9) {
                if (preservedOrientation in 2..8) {
                    writeOrientationOnlyApp1(out, preservedOrientation)
                    preservedOrientation = 1
                }
                out.write(0xFF)
                out.write(marker)
                if (i < bytes.size) out.write(bytes, i, bytes.size - i)
                break
            }

            // Standalone markers without length
            if (marker == 0x01 || marker in 0xD0..0xD8) {
                out.write(0xFF)
                out.write(marker)
                continue
            }

            if (i + 2 > bytes.size) return null
            val segLen = ((bytes[i].toInt() and 0xFF) shl 8) or (bytes[i + 1].toInt() and 0xFF)
            if (segLen < 2 || i + segLen > bytes.size) return null

            val payloadStart = i + 2
            val payloadLen = segLen - 2
            val shouldDrop = when (marker) {
                0xE1 -> { // APP1 (EXIF / XMP)
                    if (isExifHeader(bytes, payloadStart, payloadLen)) {
                        val orient = extractExifOrientation(bytes, payloadStart + 6, payloadLen - 6)
                        if (orient in 2..8) preservedOrientation = orient
                    }
                    true
                }
                0xE2 -> !isIccProfileHeader(bytes, payloadStart, payloadLen)
                0xEC, 0xED, 0xFE -> true // APP12, APP13 (IPTC/Photoshop), COM
                else -> false
            }

            if (shouldDrop) {
                stripped = true
            } else {
                out.write(0xFF)
                out.write(marker)
                out.write(bytes, i, segLen)
            }
            i += segLen
        }
        return if (stripped) out.toByteArray() else null
    }

    private fun writeOrientationOnlyApp1(out: ByteArrayOutputStream, orientation: Int) {
        val seg = byteArrayOf(
            0xFF.toByte(), 0xE1.toByte(),
            0x00, 0x22, // length = 34
            0x45, 0x78, 0x69, 0x66, 0x00, 0x00, // "Exif\0\0"
            0x49, 0x49, 0x2A, 0x00, 0x08, 0x00, 0x00, 0x00, // TIFF LE header
            0x01, 0x00, // 1 IFD0 entry
            0x12, 0x01, // Tag 0x0112 (Orientation)
            0x03, 0x00, // SHORT
            0x01, 0x00, 0x00, 0x00, // Count = 1
            orientation.toByte(), 0x00, 0x00, 0x00, // Value
            0x00, 0x00, 0x00, 0x00 // Next IFD = 0
        )
        out.write(seg)
    }

    private fun isExifHeader(b: ByteArray, off: Int, len: Int): Boolean {
        return len >= 6 &&
            b[off] == 'E'.code.toByte() && b[off + 1] == 'x'.code.toByte() &&
            b[off + 2] == 'i'.code.toByte() && b[off + 3] == 'f'.code.toByte() &&
            b[off + 4] == 0.toByte() && b[off + 5] == 0.toByte()
    }

    private fun isIccProfileHeader(b: ByteArray, off: Int, len: Int): Boolean {
        val sig = "ICC_PROFILE"
        if (len < sig.length + 1) return false
        for (k in sig.indices) {
            if (b[off + k] != sig[k].code.toByte()) return false
        }
        return b[off + sig.length] == 0.toByte()
    }

    private fun extractExifOrientation(b: ByteArray, tiffOff: Int, tiffLen: Int): Int {
        if (tiffLen < 14) return 1
        val le = b[tiffOff] == 'I'.code.toByte() && b[tiffOff + 1] == 'I'.code.toByte()
        val be = b[tiffOff] == 'M'.code.toByte() && b[tiffOff + 1] == 'M'.code.toByte()
        if (!le && !be) return 1

        fun u16(pos: Int): Int = if (le) {
            (b[pos].toInt() and 0xFF) or ((b[pos + 1].toInt() and 0xFF) shl 8)
        } else {
            ((b[pos].toInt() and 0xFF) shl 8) or (b[pos + 1].toInt() and 0xFF)
        }

        fun u32(pos: Int): Int = if (le) {
            (b[pos].toInt() and 0xFF) or
                ((b[pos + 1].toInt() and 0xFF) shl 8) or
                ((b[pos + 2].toInt() and 0xFF) shl 16) or
                ((b[pos + 3].toInt() and 0xFF) shl 24)
        } else {
            ((b[pos].toInt() and 0xFF) shl 24) or
                ((b[pos + 1].toInt() and 0xFF) shl 16) or
                ((b[pos + 2].toInt() and 0xFF) shl 8) or
                (b[pos + 3].toInt() and 0xFF)
        }

        val ifd0Rel = u32(tiffOff + 4)
        if (ifd0Rel < 8 || ifd0Rel + 2 > tiffLen) return 1
        val ifd0 = tiffOff + ifd0Rel
        val count = u16(ifd0)
        for (entry in 0 until count) {
            val eOff = ifd0 + 2 + entry * 12
            if (eOff + 12 > tiffOff + tiffLen) break
            val tag = u16(eOff)
            if (tag == 0x0112) {
                return u16(eOff + 8)
            }
        }
        return 1
    }

    private fun stripPng(bytes: ByteArray): ByteArray? {
        val out = ByteArrayOutputStream(bytes.size)
        out.write(bytes, 0, 8)
        var i = 8
        var stripped = false

        while (i + 12 <= bytes.size) {
            val len = ((bytes[i].toInt() and 0xFF) shl 24) or
                ((bytes[i + 1].toInt() and 0xFF) shl 16) or
                ((bytes[i + 2].toInt() and 0xFF) shl 8) or
                (bytes[i + 3].toInt() and 0xFF)
            if (len < 0 || i + 12L + len > bytes.size) return null
            val type = String(bytes, i + 4, 4, Charsets.US_ASCII)
            val totalChunk = 12 + len
            if (type in PNG_DROP_CHUNKS) {
                stripped = true
            } else {
                out.write(bytes, i, totalChunk)
            }
            i += totalChunk
            if (type == "IEND") break
        }
        return if (stripped) out.toByteArray() else null
    }

    private fun stripWebp(bytes: ByteArray): ByteArray? {
        val out = ByteArrayOutputStream(bytes.size)
        out.write(bytes, 0, 12)
        var i = 12
        var stripped = false
        var vp8xPayloadOffset = -1

        while (i + 8 <= bytes.size) {
            val fourCc = String(bytes, i, 4, Charsets.US_ASCII)
            val size = (bytes[i + 4].toInt() and 0xFF) or
                ((bytes[i + 5].toInt() and 0xFF) shl 8) or
                ((bytes[i + 6].toInt() and 0xFF) shl 16) or
                ((bytes[i + 7].toInt() and 0xFF) shl 24)
            if (size < 0) return null
            val padded = size + (size and 1)
            if (i + 8L + padded > bytes.size) return null

            if (fourCc == "EXIF" || fourCc == "XMP ") {
                stripped = true
            } else {
                if (fourCc == "VP8X" && size >= 1) {
                    vp8xPayloadOffset = out.size() + 8
                }
                out.write(bytes, i, 8 + padded)
            }
            i += 8 + padded
        }
        if (!stripped) return null
        val res = out.toByteArray()
        val riffSize = res.size - 8
        res[4] = (riffSize and 0xFF).toByte()
        res[5] = ((riffSize ushr 8) and 0xFF).toByte()
        res[6] = ((riffSize ushr 16) and 0xFF).toByte()
        res[7] = ((riffSize ushr 24) and 0xFF).toByte()
        if (vp8xPayloadOffset in 12 until res.size) {
            res[vp8xPayloadOffset] = (res[vp8xPayloadOffset].toInt() and 0x0C.inv()).toByte()
        }
        return res
    }

    private fun readFullyUpTo(stream: InputStream, dst: ByteArray): Int {
        var total = 0
        while (total < dst.size) {
            val n = stream.read(dst, total, dst.size - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private fun readUpToLimit(stream: InputStream, limit: Int): Pair<ByteArray, Boolean> {
        val baos = ByteArrayOutputStream(32768)
        val buf = ByteArray(16384)
        var total = 0
        while (true) {
            val n = stream.read(buf)
            if (n <= 0) return baos.toByteArray() to false
            total += n
            baos.write(buf, 0, n)
            if (total > limit) return baos.toByteArray() to true
        }
    }

    private fun notifyStripped() {
        val now = System.currentTimeMillis()
        val prev = lastToastMs.get()
        if (now - prev >= TOAST_DEBOUNCE_MS && lastToastMs.compareAndSet(prev, now)) {
            mainHandler.post {
                Utils.showToast(Utils.getString(R.string.strip_document_exif_toast), Toast.LENGTH_SHORT)
            }
        }
    }

    override fun getPluginName(): String = "Document EXIF Stripper"
}
