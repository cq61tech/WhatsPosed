package com.wmods.wppenhacer.xposed.utils.tinyasr

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Streaming windowed-sinc resampler: it removes what the output rate cannot hold, unlike linear interpolation. */
class MonoResampler(inputRate: Int, outputRate: Int) {

    private val up: Int
    private val down: Int
    private val halfWidth: Int
    private val phases: Array<FloatArray>

    // Input not consumed yet. It starts with silence, so that the first output is centered on the first input
    private var buffer: FloatArray
    private var size: Int
    private var position = 0
    private var phase = 0

    init {
        require(inputRate > 0 && outputRate > 0)
        val divisor = gcd(inputRate, outputRate)
        up = outputRate / divisor
        down = inputRate / divisor
        val cutoff = min(1.0, outputRate.toDouble() / inputRate) * CUTOFF
        halfWidth = ceil(ZERO_CROSSINGS / cutoff).toInt()
        phases = Array(up) { p -> filter(p.toDouble() / up, cutoff) }
        size = halfWidth - 1
        buffer = FloatArray(size + 4096)
    }

    private fun filter(offset: Double, cutoff: Double): FloatArray {
        val taps = FloatArray(2 * halfWidth) { i ->
            val x = i - (halfWidth - 1) - offset
            val sinc = if (x == 0.0) 1.0 else sin(PI * x * cutoff) / (PI * x * cutoff)
            (sinc * (0.5 + 0.5 * cos(PI * x / halfWidth))).toFloat()
        }
        val sum = taps.sum()
        for (i in taps.indices) taps[i] /= sum
        return taps
    }

    fun process(input: FloatArray, length: Int = input.size): FloatArray {
        if (size + length > buffer.size) buffer = buffer.copyOf((size + length) * 2)
        input.copyInto(buffer, size, 0, length)
        size += length

        val available = size - 2 * halfWidth - position
        if (available < 0) return FloatArray(0)
        val output = FloatArray(((available.toLong() * up + up - 1 - phase) / down + 1).toInt())
        for (i in output.indices) {
            val taps = phases[phase]
            var sum = 0f
            for (t in taps.indices) sum += taps[t] * buffer[position + t]
            output[i] = sum
            phase += down
            position += phase / up
            phase %= up
        }
        val consumed = min(position, size)
        buffer.copyInto(buffer, 0, consumed, size)
        size -= consumed
        position -= consumed
        return output
    }

    /** The end of the audio still held by the filter. */
    fun flush(): FloatArray = process(FloatArray(halfWidth))

    private companion object {
        private const val ZERO_CROSSINGS = 16
        private const val CUTOFF = 0.92

        private tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
    }
}
