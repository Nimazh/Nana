package app.Nana.audio

/**
 * Apple Lossless in plain Kotlin, because most Android phones have no ALAC decoder. Follows the bitstream of Apple's
 * reference (Apache License 2.0). Mono and stereo, 16, 20, 24 and 32 bits. The output is bit-exact little-endian PCM
 * (20-bit audio in 24-bit samples). One instance per stream; all buffers are reused.
 */
class AlacDecoder(cookie: ByteArray) {
    val frameLength: Int; val bitDepth: Int; val channels: Int; val sampleRate: Int; val maxFrameBytes: Int
    private val pb: Int; private val mb: Int; private val kb: Int
    /** Bytes of one output sample of one channel. */
    val sampleBytes: Int

    init {
        // Some files keep the old wrapper boxes around the 24 bytes.
        var o = 0
        if (cookie.size >= 36 && String(cookie, 4, 4, Charsets.ISO_8859_1) == "frma") o += 12
        if (cookie.size >= o + 36 && String(cookie, o + 4, 4, Charsets.ISO_8859_1) == "alac") o += 12
        require(cookie.size >= o + 24) { "ALAC config is too short" }
        fun u8(i: Int) = cookie[o + i].toInt() and 255
        fun u32(i: Int) = (u8(i) shl 24) or (u8(i + 1) shl 16) or (u8(i + 2) shl 8) or u8(i + 3)
        frameLength = u32(0); bitDepth = u8(5); pb = u8(6); mb = u8(7); kb = u8(8); channels = u8(9); maxFrameBytes = u32(12); sampleRate = u32(20)
        require(u8(4) == 0 && frameLength in 1..65_536 && bitDepth in setOf(16, 20, 24, 32) && channels in 1..2 && kb in 1..31 && sampleRate > 0) { "Unsupported ALAC stream" }
        sampleBytes = when (bitDepth) { 16 -> 2; 32 -> 4; else -> 3 }
    }
    private val a = IntArray(frameLength); private val b = IntArray(frameLength); private val residual = IntArray(frameLength); private val low = IntArray(if (bitDepth > 16) frameLength * 2 else 0)
    private val coefA = IntArray(32); private val coefB = IntArray(32)

    // ---- bits ----
    private var d = ByteArray(0); private var at = 0; private var end = 0
    private fun peek32(): Int { val i = at ushr 3; val s = at and 7
        fun x(k: Int) = if (i + k < end) d[i + k].toLong() and 255 else 0L
        val v = (x(0) shl 32) or (x(1) shl 24) or (x(2) shl 16) or (x(3) shl 8) or x(4); return (v shl s ushr 8).toInt() }
    private fun bits(n: Int): Int { if (n == 0) return 0; val v = peek32() ushr 32 - n; at += n; if (at > end * 8 + 32) throw IllegalStateException("ALAC frame is cut off"); return v }
    private fun signed(n: Int): Int { val v = bits(n); return v shl 32 - n shr 32 - n }

    /** Decodes one packet. Returns the number of frames now in [out] from its start. */
    fun decode(packet: ByteArray, offset: Int, length: Int, out: ByteArray): Int {
        d = packet; at = offset * 8; end = offset + length
        var frames = 0
        while (true) when (bits(3)) {
            0, 3 -> frames = element(1)
            1 -> frames = element(2)
            4 -> { bits(4); val align = bits(1); var n = bits(8); if (n == 255) n += bits(8); if (align == 1) at = at + 7 and 7.inv(); at += n * 8 }
            6 -> { var n = bits(4); if (n == 15) n += bits(8) - 1; at += n * 8 }
            7 -> { write(frames, out); return frames }
            else -> throw IllegalStateException("Unsupported ALAC element")
        }
    }

    private var stereo = false
    private fun element(n: Int): Int {
        check(n == channels) { "Channel layout changed" }
        stereo = n == 2; bits(4); check(bits(12) == 0) { "Damaged ALAC frame" }
        val partial = bits(1) == 1; val shiftBytes = bits(2); val raw = bits(1) == 1; check(shiftBytes < 3) { "Damaged ALAC frame" }
        val count = if (partial) bits(32) else frameLength
        check(count in 0..frameLength) { "Damaged ALAC frame" }
        if (raw) {
            for (i in 0 until count) { a[i] = wide(); if (stereo) b[i] = wide() }
            return count
        }
        val shift = shiftBytes * 8; val width = bitDepth - shift + if (stereo) 1 else 0
        val mixBits = bits(8); val mixRes = signed(8)
        val headA = bits(16); val nA = headA and 31; for (i in 0 until nA) coefA[i] = signed(16)
        val headB = if (stereo) bits(16) else 0; val nB = headB and 31; if (stereo) for (i in 0 until nB) coefB[i] = signed(16)
        val lowAt = at; at += shift * count * n
        channel(a, coefA, headA, nA, count, width); if (stereo) channel(b, coefB, headB, nB, count, width)
        if (stereo && mixRes != 0) for (i in 0 until count) { val u = a[i]; val v = b[i]; val l = u + v - (mixRes * v shr mixBits); a[i] = l; b[i] = l - v }
        if (shift > 0) { val back = at; at = lowAt; for (i in 0 until count * n) low[i] = bits(shift); at = back
            if (stereo) for (i in 0 until count) { a[i] = a[i] shl shift or low[2 * i]; b[i] = b[i] shl shift or low[2 * i + 1] } else for (i in 0 until count) a[i] = a[i] shl shift or low[i] }
        return count
    }
    private fun wide(): Int = if (bitDepth <= 16) signed(bitDepth) else { val hi = signed(16); hi shl bitDepth - 16 or bits(bitDepth - 16) }

    private fun channel(out: IntArray, coef: IntArray, head: Int, n: Int, count: Int, width: Int) {
        golomb(residual, count, width, pb * (head ushr 5 and 7) / 4)
        val den = head ushr 8 and 15
        if (head ushr 12 != 0) { predict(residual, residual, count, coef, 31, width, 0) }
        predict(residual, out, count, coef, n, width, den)
    }

    /** Adaptive Golomb-Rice codes with runs of zeros. */
    private fun golomb(out: IntArray, count: Int, width: Int, pb: Int) {
        var mean = mb; var sign = 0; var i = 0
        while (i < count) {
            var k = 31 - Integer.numberOfLeadingZeros((mean ushr 9) + 3); if (k > kb) k = kb
            val m = (1 shl k) - 1
            val ones = Integer.numberOfLeadingZeros(peek32().inv()); val v: Int
            if (ones >= 9) { at += 9; v = bits(width) } else { at += ones + 1; if (k == 1) v = ones else { val x = peek32() ushr 32 - k; if (x >= 2) { at += k; v = ones * m + x - 1 } else { at += k - 1; v = ones * m } } }
            val s = v + sign; out[i++] = (s + 1 ushr 1) * (-(s and 1) or 1)
            mean = pb * s + mean - (pb * mean ushr 9); if (Integer.compareUnsigned(v, 0xFFFF) > 0) mean = 0xFFFF
            sign = 0
            if (mean shl 2 < 512 && i < count) {
                sign = 1
                val zk = Integer.numberOfLeadingZeros(mean) - 24 + (mean + 16 ushr 6); val zm = (1 shl zk) - 1 and (1 shl kb) - 1
                val o = Integer.numberOfLeadingZeros(peek32().inv()); var run: Int
                if (o >= 9) { at += 9; run = bits(16) } else { at += o + 1; val x = peek32() ushr 32 - zk; at += zk; run = o * zm + x - 1; if (x < 2) { run -= x - 1; at-- } }
                check(i + run <= count) { "Damaged ALAC frame" }
                java.util.Arrays.fill(out, i, i + run, 0); i += run
                if (run >= 65_535) sign = 0
                mean = 0
            }
            if (at > end * 8 + 64) throw IllegalStateException("ALAC frame is cut off")
        }
    }

    /** The adaptive FIR predictor; its coefficients learn from the sign of every error. */
    private fun predict(x: IntArray, out: IntArray, count: Int, c: IntArray, n: Int, width: Int, den: Int) {
        if (count == 0) return
        val s = 32 - width; out[0] = x[0]
        if (n == 0) { if (x !== out) System.arraycopy(x, 1, out, 1, count - 1); return }
        if (n == 31) { var p = out[0]; for (j in 1 until count) { p = x[j] + p shl s shr s; out[j] = p }; return }
        for (j in 1..minOf(n, count - 1)) out[j] = x[j] + out[j - 1] shl s shr s
        val half = if (den > 0) 1 shl den - 1 else 0
        for (j in n + 1 until count) {
            val top = out[j - n - 1]; var sum = 0
            for (k in 0 until n) sum += c[k] * (out[j - 1 - k] - top)
            var e = x[j]; out[j] = e + top + (sum + half shr den) shl s shr s
            if (e > 0) { var k = n - 1; while (k >= 0) { val dd = top - out[j - 1 - k]; val g = Integer.signum(dd); c[k] = (c[k] - g).toShort().toInt(); e -= (n - k) * (g * dd shr den); if (e <= 0) break; k-- } }
            else if (e < 0) { var k = n - 1; while (k >= 0) { val dd = top - out[j - 1 - k]; val g = Integer.signum(dd); c[k] = (c[k] + g).toShort().toInt(); e -= (n - k) * (-g * dd shr den); if (e >= 0) break; k-- } }
        }
    }

    private fun write(count: Int, out: ByteArray) {
        var o = 0; val up = if (bitDepth == 20) 4 else 0
        for (i in 0 until count) for (c in 0 until channels) { val v = (if (c == 0) a[i] else b[i]) shl up
            out[o] = v.toByte(); out[o + 1] = (v shr 8).toByte(); if (sampleBytes > 2) out[o + 2] = (v shr 16).toByte(); if (sampleBytes > 3) out[o + 3] = (v shr 24).toByte(); o += sampleBytes }
    }
}
