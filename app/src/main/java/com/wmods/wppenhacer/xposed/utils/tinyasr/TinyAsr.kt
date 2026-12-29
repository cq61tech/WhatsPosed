package com.wmods.wppenhacer.xposed.utils.tinyasr

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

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

    @Volatile
    private var checkingUpdates = false

    /**
     * Transcribes the audio that [decode] hands out (mono, [SAMPLE_RATE]). Call it on [executor].
     *
     * [languages] are codes of [TinyAsrModels]; with more than one, the spoken one is detected first.
     * [onDownload] is told the bytes to download, if any, before each download.
     * With [updates], the models in use are kept up to date with the published ones.
     *
     * Returns "text" and "words", each word with its "text", "start" and "end" in seconds.
     */
    fun transcribe(
        filesDir: File,
        languages: List<String>,
        onDownload: (Long) -> Unit,
        updates: Updates?,
        decode: (onAudio: (FloatArray) -> Unit) -> Unit
    ): JSONObject {
        require(languages.isNotEmpty()) { "No language selected" }
        unloadTask?.cancel(false)
        val store = TinyAsrStore(File(filesDir, MODELS_DIRECTORY))
        val session = Session(store, languages, onDownload, updates != null)
        try {
            decode(session::push)
            return session.finish()
        } finally {
            session.close()
            unloadTask = executor.schedule(::unload, UNLOAD_DELAY_SECONDS, TimeUnit.SECONDS)
            if (updates != null) checkUpdates(store, updates)
        }
    }

    class Updates(
        /** Whether a model may be downloaded now, without the user waiting for it (e.g. not on mobile data). */
        val isAllowed: () -> Boolean,
        val onUpdated: () -> Unit,
        val onError: (Throwable) -> Unit
    )

    /** Downloads on a thread of its own, so that transcriptions do not wait for it. */
    private fun checkUpdates(store: TinyAsrStore, updates: Updates) {
        if (checkingUpdates || !store.isCheckDue() || !updates.isAllowed()) return
        checkingUpdates = true
        thread(name = "WAE-TinyAsr-Update", isDaemon = true) {
            try {
                val published = store.published()
                store.installedModels().mapNotNull { published[it] }.filter(store::isNew).forEach {
                    if (!updates.isAllowed()) return@thread
                    val file = store.downloadUpdate(it)
                    if (executor.submit(Callable { applyUpdate(store, it, file) }).get()) updates.onUpdated()
                }
                store.setChecked()
            } catch (t: Throwable) {
                updates.onError(t)
            } finally {
                checkingUpdates = false
            }
        }
    }

    /** Replaces the installed model with [update], if this version of the library can use it. */
    private fun applyUpdate(store: TinyAsrStore, published: TinyAsrStore.Published, update: File): Boolean {
        // Also frees the memory for the model to try
        unload()
        // Its languages may have been deselected during the download
        if (!store.file(published.name).exists()) {
            update.delete()
            return false
        }
        if (!isUsable(store, published.name, update)) {
            store.reject(published, update)
            return false
        }
        store.install(published, update)
        return true
    }

    /** Whether the model loads and still knows the languages it is offered for. */
    private fun isUsable(store: TinyAsrStore, name: String, file: File): Boolean {
        val languages = TinyAsrModels.models.first { it.file.name == name }.languages
        val vad = store.ensure(TinyAsrModels.voiceDetector)
        return try {
            val model = TinyAsrNative.loadModel(file.path, vad.path)
            try {
                languages.forEach { TinyAsrNative.closeFile(TinyAsrNative.openFile(model, it)) }
            } finally {
                TinyAsrNative.freeModel(model)
            }
            true
        } catch (_: IllegalStateException) {
            false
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
        private val store: TinyAsrStore,
        private val languages: List<String>,
        private val onDownload: (Long) -> Unit,
        private val preferLatest: Boolean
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
            handle = try {
                TinyAsrNative.openFile(load(fetchModel(model.file), vad), language)
            } catch (_: IllegalStateException) {
                // Damaged, or left by another version of the module: back to the one that is certain to work
                unload()
                store.remove(model.file.name)
                TinyAsrNative.openFile(load(fetch(model.file), vad), language)
            }
            recognize(pending, pendingSize)
            pending = FloatArray(0)
        }

        private fun fetch(file: TinyAsrFile): File {
            if (!store.file(file.name).exists()) onDownload(file.downloadSize)
            return store.ensure(file)
        }

        /** Like [fetch], but a missing model is downloaded in its latest version, when that works. */
        private fun fetchModel(file: TinyAsrFile): File {
            val target = store.file(file.name)
            if (target.exists() || !preferLatest) return fetch(file)
            val published = runCatching { store.published()[file.name] }.getOrNull()
            if (published != null && store.isNew(published)) {
                onDownload(published.size)
                val update = runCatching { store.downloadUpdate(published) }.getOrNull()
                if (update != null) {
                    unload()
                    if (isUsable(store, file.name, update)) {
                        store.install(published, update)
                        return target
                    }
                    store.reject(published, update)
                }
            }
            return fetch(file)
        }

        /** Deletes the models of languages that are no longer selected. */
        private fun removeUnusedModels() {
            val used = languages.mapNotNull { TinyAsrModels.modelFor(it, languages)?.file?.name }
            store.installedModels().filter { it !in used }.forEach(store::remove)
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
