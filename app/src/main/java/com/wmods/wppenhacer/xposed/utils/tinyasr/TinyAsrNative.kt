package com.wmods.wppenhacer.xposed.utils.tinyasr

/** JNI bridge to tinyasr (app/src/main/cpp/tinyasr). Handles are not thread-safe. */
internal object TinyAsrNative {

    init {
        System.loadLibrary("tinyasr_jni")
    }

    /** Loads a model and pins the calling thread to the big cores: always call it from the same thread. */
    external fun loadModel(asrPath: String, vadPath: String): Long
    external fun freeModel(model: Long)

    /** The one of the comma-separated [candidates] that is spoken in [pcm]; null when there is no speech. */
    external fun detectLanguage(
        lidPath: String,
        vadPath: String,
        pcm: FloatArray,
        length: Int,
        candidates: String
    ): String?

    external fun openFile(model: Long, language: String): Long
    external fun push(file: Long, pcm: FloatArray, length: Int)
    external fun finish(file: Long)

    /** The next words as a JSON array in UTF-8, or null when more audio is needed. */
    external fun next(file: Long): ByteArray?
    external fun closeFile(file: Long)
}
