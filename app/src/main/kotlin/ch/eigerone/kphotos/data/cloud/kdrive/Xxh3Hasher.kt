/*
 * kPhotos, a fork of Photos for Proton (Copyright (C) 2026 Akoos <https://akoos.eu>,
 * https://github.com/gitakoos/proton-photos).
 *
 * This file is part of kPhotos.
 *
 * kPhotos is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License version 3 as
 * published by the Free Software Foundation.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */


package ch.eigerone.kphotos.data.cloud.kdrive

/**
 * XXH3, 64-bit, seed 0, default secret: the content hash kDrive reports for a file ("xxh3:" and 16 hex digits).
 * Written out here so a local file can be compared with kDrive's copy without a new library; the unit test checks it
 * against the reference implementation's results.
 */
class Xxh3Hasher {
    private var total = 0L
    private var buffer = ByteArray(BUFFER_START)
    private var buffered = 0
    private val acc = LongArray(8)
    private var stripesInBlock = 0
    private var longMode = false
    private val tail = ByteArray(STRIPE)
    private var tailSize = 0

    fun update(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size) {
        var pos = offset
        val end = offset + length
        rememberTail(bytes, offset, length)
        // Short input is held as it is: only more than 240 bytes switches to the long algorithm.
        while (pos < end) {
            if (!longMode && total + (end - pos) <= SHORT_MAX) {
                ensure(buffered + (end - pos))
                System.arraycopy(bytes, pos, buffer, buffered, end - pos)
                buffered += end - pos
                total += end - pos
                return
            }
            if (!longMode) {
                startLong()
            }
            val take = minOf(end - pos, buffer.size - buffered)
            System.arraycopy(bytes, pos, buffer, buffered, take)
            buffered += take
            pos += take
            total += take
            drain()
        }
    }

    private fun ensure(size: Int) {
        if (size > buffer.size) buffer = buffer.copyOf(maxOf(size, buffer.size * 2))
    }

    private fun startLong() {
        longMode = true
        acc[0] = PRIME32_3; acc[1] = PRIME64_1; acc[2] = PRIME64_2; acc[3] = PRIME64_3
        acc[4] = PRIME64_4; acc[5] = PRIME32_2; acc[6] = PRIME64_5; acc[7] = PRIME32_1
        val held = buffered
        val data = buffer.copyOf(held)
        buffer = ByteArray(BUFFER_LONG)
        buffered = 0
        // Feed what was held through the same path as later input.
        var p = 0
        while (p < held) {
            val take = minOf(held - p, buffer.size - buffered)
            System.arraycopy(data, p, buffer, buffered, take)
            buffered += take
            p += take
            // total already counts these bytes; drain only needs the buffer
            drain()
        }
    }

    /** Takes every stripe that is followed by more than 64 bytes: the last 64 bytes of the input are handled at the end. */
    private fun drain() {
        var pos = 0
        while (buffered - pos >= STRIPE + 1) {
            accumulate(buffer, pos, stripesInBlock * 8)
            pos += STRIPE
            stripesInBlock++
            if (stripesInBlock == STRIPES_PER_BLOCK) {
                scramble()
                stripesInBlock = 0
            }
        }
        if (pos > 0) {
            System.arraycopy(buffer, pos, buffer, 0, buffered - pos)
            buffered -= pos
        }
    }

    /** The last 64 bytes of everything given so far; the final stripe reads them. */
    private fun rememberTail(bytes: ByteArray, offset: Int, length: Int) {
        if (length >= STRIPE) {
            System.arraycopy(bytes, offset + length - STRIPE, tail, 0, STRIPE)
        } else if (length > 0) {
            System.arraycopy(tail, length, tail, 0, STRIPE - length)
            System.arraycopy(bytes, offset, tail, STRIPE - length, length)
        }
        tailSize = minOf(STRIPE, tailSize + length)
    }

    fun digest(): Long {
        if (!longMode) return short(buffer, buffered)
        val last = tail.copyOf()
        val a = acc.copyOf()
        accumulateInto(a, last, 0, SECRET_SIZE - STRIPE - 7)
        return mergeAccs(a, 11, total * PRIME64_1)
    }

    private fun accumulate(data: ByteArray, off: Int, secretOffset: Int) = accumulateInto(acc, data, off, secretOffset)

    private fun scramble() {
        for (i in 0 until 8) {
            var a = acc[i]
            a = a xor (a ushr 47)
            a = a xor readLong(SECRET, SECRET_SIZE - STRIPE + 8 * i)
            a *= PRIME32_1
            acc[i] = a
        }
    }

    private fun accumulateInto(a: LongArray, data: ByteArray, off: Int, secretOffset: Int) {
        for (i in 0 until 8) {
            val value = readLong(data, off + 8 * i)
            val key = value xor readLong(SECRET, secretOffset + 8 * i)
            a[i xor 1] += value
            a[i] += (key and 0xFFFFFFFFL) * (key ushr 32)
        }
    }

    private fun mergeAccs(a: LongArray, secretOffset: Int, start: Long): Long {
        var result = start
        for (i in 0 until 4) {
            result += mul128Fold64(
                a[2 * i] xor readLong(SECRET, secretOffset + 16 * i),
                a[2 * i + 1] xor readLong(SECRET, secretOffset + 16 * i + 8),
            )
        }
        return avalanche(result)
    }

    companion object {
        private const val STRIPE = 64
        private const val STRIPES_PER_BLOCK = 16
        private const val SECRET_SIZE = 192
        private const val SHORT_MAX = 240
        private const val BUFFER_START = 256
        private const val BUFFER_LONG = 4096

        private const val PRIME32_1 = 0x9E3779B1L
        private const val PRIME32_2 = 0x85EBCA77L
        private const val PRIME32_3 = 0xC2B2AE3DL
        private const val PRIME64_1 = -0x61c8864e7a143579L
        private const val PRIME64_2 = -0x3d4d51c2d82b14b1L
        private const val PRIME64_3 = 0x165667B19E3779F9L
        private const val PRIME64_4 = -0x7a1435883d4d519dL
        private const val PRIME64_5 = 0x27D4EB2F165667C5L
        private const val PRIME_MX1 = 0x165667919E3779F9L
        private const val PRIME_MX2 = -0x604de39ae16720dbL

        private val SECRET = intArrayOf(
        0xb8, 0xfe, 0x6c, 0x39, 0x23, 0xa4, 0x4b, 0xbe, 0x7c, 0x01, 0x81, 0x2c, 0xf7, 0x21, 0xad, 0x1c,
        0xde, 0xd4, 0x6d, 0xe9, 0x83, 0x90, 0x97, 0xdb, 0x72, 0x40, 0xa4, 0xa4, 0xb7, 0xb3, 0x67, 0x1f,
        0xcb, 0x79, 0xe6, 0x4e, 0xcc, 0xc0, 0xe5, 0x78, 0x82, 0x5a, 0xd0, 0x7d, 0xcc, 0xff, 0x72, 0x21,
        0xb8, 0x08, 0x46, 0x74, 0xf7, 0x43, 0x24, 0x8e, 0xe0, 0x35, 0x90, 0xe6, 0x81, 0x3a, 0x26, 0x4c,
        0x3c, 0x28, 0x52, 0xbb, 0x91, 0xc3, 0x00, 0xcb, 0x88, 0xd0, 0x65, 0x8b, 0x1b, 0x53, 0x2e, 0xa3,
        0x71, 0x64, 0x48, 0x97, 0xa2, 0x0d, 0xf9, 0x4e, 0x38, 0x19, 0xef, 0x46, 0xa9, 0xde, 0xac, 0xd8,
        0xa8, 0xfa, 0x76, 0x3f, 0xe3, 0x9c, 0x34, 0x3f, 0xf9, 0xdc, 0xbb, 0xc7, 0xc7, 0x0b, 0x4f, 0x1d,
        0x8a, 0x51, 0xe0, 0x4b, 0xcd, 0xb4, 0x59, 0x31, 0xc8, 0x9f, 0x7e, 0xc9, 0xd9, 0x78, 0x73, 0x64,
        0xea, 0xc5, 0xac, 0x83, 0x34, 0xd3, 0xeb, 0xc3, 0xc5, 0x81, 0xa0, 0xff, 0xfa, 0x13, 0x63, 0xeb,
        0x17, 0x0d, 0xdd, 0x51, 0xb7, 0xf0, 0xda, 0x49, 0xd3, 0x16, 0x55, 0x26, 0x29, 0xd4, 0x68, 0x9e,
        0x2b, 0x16, 0xbe, 0x58, 0x7d, 0x47, 0xa1, 0xfc, 0x8f, 0xf8, 0xb8, 0xd1, 0x7a, 0xd0, 0x31, 0xce,
        0x45, 0xcb, 0x3a, 0x8f, 0x95, 0x16, 0x04, 0x28, 0xaf, 0xd7, 0xfb, 0xca, 0xbb, 0x4b, 0x40, 0x7e,
        ).let { ints -> ByteArray(ints.size) { ints[it].toByte() } }

        /** The hash of [bytes] in one step. */
        fun hash(bytes: ByteArray): Long = Xxh3Hasher().apply { update(bytes) }.digest()

        /** The form kDrive uses: "xxh3:" and 16 lower-case hex digits. */
        fun format(hash: Long): String = "xxh3:" + "%016x".format(hash)

        private fun readLong(b: ByteArray, o: Int): Long {
            var v = 0L
            for (i in 7 downTo 0) v = (v shl 8) or (b[o + i].toLong() and 0xFF)
            return v
        }

        private fun readInt(b: ByteArray, o: Int): Long {
            var v = 0L
            for (i in 3 downTo 0) v = (v shl 8) or (b[o + i].toLong() and 0xFF)
            return v
        }

        private fun mul128Fold64(a: Long, b: Long): Long {
            val aLo = a and 0xFFFFFFFFL
            val aHi = a ushr 32
            val bLo = b and 0xFFFFFFFFL
            val bHi = b ushr 32
            val ll = aLo * bLo
            val hl = aHi * bLo
            val lh = aLo * bHi
            val hh = aHi * bHi
            val cross = (ll ushr 32) + (hl and 0xFFFFFFFFL) + lh
            val upper = (hl ushr 32) + (cross ushr 32) + hh
            val lower = (cross shl 32) or (ll and 0xFFFFFFFFL)
            return lower xor upper
        }

        private fun avalanche(h0: Long): Long {
            var h = h0
            h = h xor (h ushr 37)
            h *= PRIME_MX1
            return h xor (h ushr 32)
        }

        private fun avalanche64(h0: Long): Long {
            var h = h0
            h = h xor (h ushr 33)
            h *= PRIME64_2
            h = h xor (h ushr 29)
            h *= PRIME64_3
            return h xor (h ushr 32)
        }

        private fun rrmxmx(h0: Long, len: Int): Long {
            var h = h0
            h = h xor (java.lang.Long.rotateLeft(h, 49) xor java.lang.Long.rotateLeft(h, 24))
            h *= PRIME_MX2
            h = h xor ((h ushr 35) + len)
            h *= PRIME_MX2
            return h xor (h ushr 28)
        }

        private fun mix16(b: ByteArray, o: Int, secretOffset: Int): Long =
            mul128Fold64(readLong(b, o) xor readLong(SECRET, secretOffset), readLong(b, o + 8) xor readLong(SECRET, secretOffset + 8))

        private fun short(b: ByteArray, len: Int): Long = when {
            len == 0 -> avalanche64(readLong(SECRET, 56) xor readLong(SECRET, 64))
            len <= 3 -> {
                val c1 = b[0].toLong() and 0xFF
                val c2 = b[len shr 1].toLong() and 0xFF
                val c3 = b[len - 1].toLong() and 0xFF
                val combined = (c1 shl 16) or (c2 shl 24) or c3 or (len.toLong() shl 8)
                val flip = readInt(SECRET, 0) xor readInt(SECRET, 4)
                avalanche64(combined xor flip)
            }
            len <= 8 -> {
                val in1 = readInt(b, 0)
                val in2 = readInt(b, len - 4)
                val flip = readLong(SECRET, 8) xor readLong(SECRET, 16)
                rrmxmx((in2 + (in1 shl 32)) xor flip, len)
            }
            len <= 16 -> {
                val flip1 = readLong(SECRET, 24) xor readLong(SECRET, 32)
                val flip2 = readLong(SECRET, 40) xor readLong(SECRET, 48)
                val lo = readLong(b, 0) xor flip1
                val hi = readLong(b, len - 8) xor flip2
                avalanche(len + java.lang.Long.reverseBytes(lo) + hi + mul128Fold64(lo, hi))
            }
            len <= 128 -> {
                var acc = len * PRIME64_1
                if (len > 32) {
                    if (len > 64) {
                        if (len > 96) {
                            acc += mix16(b, 48, 96)
                            acc += mix16(b, len - 64, 112)
                        }
                        acc += mix16(b, 32, 64)
                        acc += mix16(b, len - 48, 80)
                    }
                    acc += mix16(b, 16, 32)
                    acc += mix16(b, len - 32, 48)
                }
                acc += mix16(b, 0, 0)
                acc += mix16(b, len - 16, 16)
                avalanche(acc)
            }
            else -> {
                var acc = len * PRIME64_1
                val rounds = len / 16
                for (i in 0 until 8) acc += mix16(b, 16 * i, 16 * i)
                acc = avalanche(acc)
                for (i in 8 until rounds) acc += mix16(b, 16 * i, 16 * (i - 8) + 3)
                acc += mix16(b, len - 16, 136 - 17)
                avalanche(acc)
            }
        }
    }
}
