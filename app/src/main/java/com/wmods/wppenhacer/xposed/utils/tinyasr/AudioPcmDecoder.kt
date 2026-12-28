package com.wmods.wppenhacer.xposed.utils.tinyasr

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.IOException
import java.nio.ByteOrder

/** Decodes any audio file Android can read to mono float audio, piece by piece. */
object AudioPcmDecoder {

    private const val TIMEOUT_US = 10_000L
    private const val PCM_16_SCALE = 1f / 32768f

    @Throws(IOException::class)
    fun decode(file: File, outputRate: Int, onAudio: (FloatArray) -> Unit) {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            extractor.setDataSource(file.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)
                    ?.startsWith("audio/") == true
            } ?: throw IllegalStateException("No audio track found")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            decoder.configure(format, null, null, 0)
            decoder.start()
            drain(extractor, decoder, format, outputRate, onAudio)
        } finally {
            runCatching { decoder?.release() }
            extractor.release()
        }
    }

    private fun drain(
        extractor: MediaExtractor,
        decoder: MediaCodec,
        inputFormat: MediaFormat,
        outputRate: Int,
        onAudio: (FloatArray) -> Unit
    ) {
        val info = MediaCodec.BufferInfo()
        var channels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var sampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var resampler: MonoResampler? = null
        var inputDone = false

        while (true) {
            if (!inputDone) {
                val index = decoder.dequeueInputBuffer(TIMEOUT_US)
                if (index >= 0) {
                    val size = extractor.readSampleData(decoder.getInputBuffer(index)!!, 0)
                    if (size < 0) {
                        decoder.queueInputBuffer(
                            index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                        )
                        inputDone = true
                    } else {
                        decoder.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }

            val index = decoder.dequeueOutputBuffer(info, TIMEOUT_US)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val format = decoder.outputFormat
                channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                if (rate != sampleRate) {
                    resampler?.let { onAudio(it.flush()) }
                    resampler = null
                    sampleRate = rate
                }
            } else if (index >= 0) {
                if (info.size > 0) {
                    val buffer = decoder.getOutputBuffer(index)!!
                    buffer.position(info.offset)
                    buffer.limit(info.offset + info.size)
                    val samples = buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
                    val mono = FloatArray(samples.remaining() / channels) {
                        var sum = 0
                        repeat(channels) { sum += samples.get() }
                        sum * PCM_16_SCALE / channels
                    }
                    val active = resampler
                        ?: MonoResampler(sampleRate, outputRate).also { resampler = it }
                    onAudio(active.process(mono))
                }
                decoder.releaseOutputBuffer(index, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
            }
        }
        resampler?.let { onAudio(it.flush()) }
    }
}
