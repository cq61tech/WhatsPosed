package com.wmods.wppenhacer.xposed.utils.tinyasr

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** On-device transcription with tinyasr. */
object TinyAsr {

    const val SAMPLE_RATE = 16_000
    private const val MODELS_DIRECTORY = "tinyasr"

    // As much audio as language detection makes use of
    private const val DETECTION_SAMPLES = 60 * SAMPLE_RATE

    // The loaded model takes about 45 MB in the WhatsApp process
    private const val UNLOAD_DELAY_SECONDS = 60L

    /**
     * The only thread that runs tinyasr: the native side pins it to the big cores, and one transcription at a
     * time is enough to keep them busy.
     */
    val executor = ScheduledThreadPoolExecutor(1) { runnable ->
        Thread(runnable, "WAE-TinyAsr").apply { isDaemon = true }
    }

    private var loadedModel = 0L
    private var loadedPath: String? = null
    private var unloadTask: ScheduledFuture<*>? = null

    /**
     * Transcribes the audio that [decode] hands out (mono, [SAMPLE_RATE]). Call it on [executor].
     *
     * [languages] are codes of [TinyAsrModels]; with more than one, the spoken one is detected first.
     * [onDownload] is told the bytes to download, if any, before each download.
     *
     * Returns "text" and "words", each word with its "text", "start" and "end" in seconds.
     */
    fun transcribe(
        filesDir: File,
        languages: List<String>,
        onDownload: (Long) -> Unit,
        decode: (onAudio: (FloatArray) -> Unit) -> Unit
    ): JSONObject {
        require(languages.isNotEmpty()) { "No language selected" }
        unloadTask?.cancel(false)
        val session = Session(File(filesDir, MODELS_DIRECTORY), languages, onDownload)
        try {
            decode(session::push)
            return session.finish()
        } finally {
            session.close()
            unloadTask = executor.schedule(::unload, UNLOAD_DELAY_SECONDS, TimeUnit.SECONDS)
        }
    }

    private fun load(asr: File, vad: File): Long {
        if (loadedPath != asr.path) {
            unload()
            loadedModel = TinyAsrNative.loadModel(asr.path, vad.path)
            loadedPath = asr.path
        }
        return loadedModel
    }

    private fun unload() {
        if (loadedModel != 0L) TinyAsrNative.freeModel(loadedModel)
        loadedModel = 0L
        loadedPath = null
    }

    private class Session(
        private val directory: File,
        private val languages: List<String>,
        private val onDownload: (Long) -> Unit
    ) {
        // The start of the audio, kept until the language is known
        private var pending = FloatArray(if (languages.size > 1) DETECTION_SAMPLES else 0)
        private var pendingSize = 0
        private var handle = 0L
        private val words = JSONArray()
        private val text = StringBuilder()

        fun push(audio: FloatArray) {
            if (handle == 0L) {
                if (pendingSize + audio.size < pending.size) {
                    audio.copyInto(pending, pendingSize)
                    pendingSize += audio.size
                    return
                }
                open()
            }
            recognize(audio, audio.size)
        }

        fun finish(): JSONObject {
            if (handle == 0L) open()
            TinyAsrNative.finish(handle)
            collect()
            return JSONObject().put("text", text.toString()).put("words", words)
        }

        fun close() {
            if (handle != 0L) TinyAsrNative.closeFile(handle)
            handle = 0L
        }

        private fun open() {
            val vad = fetch(TinyAsrModels.voiceDetector)
            val language = if (languages.size > 1) {
                val lid = fetch(TinyAsrModels.languageDetector)
                TinyAsrNative.detectLanguage(
                    lid.path, vad.path, pending, pendingSize, languages.joinToString(",")
                ) ?: languages.first()
            } else {
                languages.first()
            }
            val model = TinyAsrModels.modelFor(language, languages)
                ?: throw IllegalStateException("Unsupported language: $language")
            removeUnusedModels()
            handle = TinyAsrNative.openFile(load(fetch(model.file), vad), language)
            recognize(pending, pendingSize)
            pending = FloatArray(0)
        }

        private fun fetch(file: TinyAsrFile): File {
            if (!File(directory, file.name).exists()) onDownload(file.downloadSize)
            return TinyAsrModels.ensure(directory, file)
        }

        /** Deletes the models of languages that are no longer selected. */
        private fun removeUnusedModels() {
            val used = languages.mapNotNull { TinyAsrModels.modelFor(it, languages)?.file?.name }
            directory.listFiles { file -> file.name.endsWith(".tzf") && file.name !in used }
                ?.forEach { it.delete() }
        }

        private fun recognize(audio: FloatArray, length: Int) {
            TinyAsrNative.push(handle, audio, length)
            collect()
        }

        private fun collect() {
            while (true) {
                val batch = JSONArray(String(TinyAsrNative.next(handle) ?: return))
                for (i in 0 until batch.length()) {
                    val word = batch.getJSONObject(i)
                    // "join": written without a space before, as in Chinese
                    if (text.isNotEmpty() && !word.optBoolean("join")) text.append(' ')
                    text.append(word.getString("text"))
                    words.put(word)
                }
            }
        }
    }
}
