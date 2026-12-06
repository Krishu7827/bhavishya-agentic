// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.voice

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Signal processing ported from the DhVaani ONNX reference script (dhvaani_torchfree.py). */
internal object DhVaaniDsp {
    const val SAMPLE_RATE = 24_000
    const val N_FFT = 1024
    const val HOP = 256
    const val MELS = 100
    const val BINS = N_FFT / 2 + 1

    class NpyArray(val shape: IntArray, val data: FloatArray)

    /** Reads a .npz (zip of little-endian, C-order .npy arrays) as floats. */
    fun readNpz(file: File): Map<String, NpyArray> = ZipFile(file).use { zip ->
        zip.entries().asSequence().associate { entry ->
            val bytes = zip.getInputStream(entry).use { it.readBytes() }
            entry.name.removeSuffix(".npy") to readNpy(bytes)
        }
    }

    private fun readNpy(bytes: ByteArray): NpyArray {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val v1 = bytes[6].toInt() == 1
        val headerLength = if (v1) buf.getShort(8).toInt() and 0xFFFF else buf.getInt(8)
        val headerStart = if (v1) 10 else 12
        val header = String(bytes, headerStart, headerLength, Charsets.ISO_8859_1)
        require(!header.contains("'fortran_order': True")) { "fortran order npy is not supported" }
        val type = Regex("'descr':\\s*'([^']+)'").find(header)!!.groupValues[1]
        val shape = Regex("'shape':\\s*\\(([^)]*)\\)").find(header)!!.groupValues[1]
            .split(',').mapNotNull { it.trim().toIntOrNull() }.toIntArray()
        val count = shape.fold(1) { a, b -> a * b }
        buf.position(headerStart + headerLength)
        val data = FloatArray(count) {
            when (type) {
                "<f4" -> buf.float
                "<f8" -> buf.double.toFloat()
                "<i8" -> buf.long.toFloat()
                "<i4" -> buf.int.toFloat()
                else -> error("unsupported npy type $type")
            }
        }
        return NpyArray(shape, data)
    }

    /** In-place radix-2 FFT; size must be a power of two. */
    fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j or bit
            if (i < j) {
                re[i] = re[j].also { re[j] = re[i] }
                im[i] = im[j].also { im[j] = im[i] }
            }
        }
        var len = 2
        while (len <= n) {
            val angle = -2.0 * PI / len
            val wr = cos(angle)
            val wi = sin(angle)
            var i = 0
            while (i < n) {
                var cr = 1.0
                var ci = 0.0
                for (k in 0 until len / 2) {
                    val a = i + k
                    val b = a + len / 2
                    val tr = re[b] * cr - im[b] * ci
                    val ti = re[b] * ci + im[b] * cr
                    re[b] = re[a] - tr; im[b] = im[a] - ti
                    re[a] += tr; im[a] += ti
                    val next = cr * wr - ci * wi
                    ci = cr * wi + ci * wr
                    cr = next
                }
                i += len
            }
            len = len shl 1
        }
    }

    fun rms(wav: FloatArray): Float {
        if (wav.isEmpty()) return 0f
        var sum = 0.0
        for (v in wav) sum += v * v
        return sqrt(sum / wav.size).toFloat()
    }

    /** Log-mel features, flattened (frames x MELS). [filter] is (BINS x MELS). */
    fun logMel(wav: FloatArray, filter: FloatArray, window: FloatArray): FloatArray {
        val padded = FloatArray(wav.size + N_FFT)
        wav.copyInto(padded, N_FFT / 2)
        val available = 1 + (padded.size - N_FFT) / HOP
        val frames = (wav.size + HOP / 2) / HOP
        val out = FloatArray(frames * MELS)
        val re = DoubleArray(N_FFT)
        val im = DoubleArray(N_FFT)
        for (t in 0 until frames) {
            val start = min(t, available - 1) * HOP
            for (i in 0 until N_FFT) { re[i] = (padded[start + i] * window[i]).toDouble(); im[i] = 0.0 }
            fft(re, im)
            val mag = FloatArray(BINS) { sqrt(re[it] * re[it] + im[it] * im[it]).toFloat() }
            for (m in 0 until MELS) {
                var sum = 0f
                for (k in 0 until BINS) sum += mag[k] * filter[k * MELS + m]
                out[t * MELS + m] = ln(max(sum, 1e-7f))
            }
        }
        return out
    }

    /** Vocos ISTFT, padding="same". [head] is (frames x 2*BINS): log-magnitudes then phases. */
    fun istft(head: Array<FloatArray>, window: FloatArray): FloatArray {
        val frames = head.size
        val size = (frames - 1) * HOP + N_FFT
        val y = FloatArray(size)
        val env = FloatArray(size)
        val re = DoubleArray(N_FFT)
        val im = DoubleArray(N_FFT)
        for (t in 0 until frames) {
            for (k in 0 until BINS) {
                val mag = exp(min(head[t][k], ln(100f))).toDouble()
                val phase = head[t][BINS + k].toDouble()
                re[k] = mag * cos(phase)
                // Inverse FFT through a forward FFT of the conjugate.
                im[k] = -mag * sin(phase)
            }
            // A real signal ignores the imaginary part of the DC and Nyquist bins.
            im[0] = 0.0
            im[BINS - 1] = 0.0
            for (k in 1 until N_FFT / 2) { re[N_FFT - k] = re[k]; im[N_FFT - k] = -im[k] }
            fft(re, im)
            for (i in 0 until N_FFT) {
                y[t * HOP + i] += (re[i] / N_FFT).toFloat() * window[i]
                env[t * HOP + i] += window[i] * window[i]
            }
        }
        val pad = (N_FFT - HOP) / 2
        return FloatArray(size - 2 * pad) { (y[it + pad] / max(env[it + pad], 1e-11f)).coerceIn(-1f, 1f) }
    }
}
