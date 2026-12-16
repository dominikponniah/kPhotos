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

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Random

class Xxh3HasherTest {
    private fun data(n: Int) = ByteArray(n) { ((it * 31 + 7) and 0xFF).toByte() }

    // Expected values come from the reference implementation (python-xxhash 3.x, xxh3_64) on the same bytes.
    private val expected = listOf(
        0 to 0x2d06800538d394c2UL.toLong(),
        1 to 0x4c5cca45d0f4811fUL.toLong(),
        2 to 0xa7e250c97710ff27UL.toLong(),
        3 to 0x15f7093b173d005cUL.toLong(),
        4 to 0xdca012f95811b6b9UL.toLong(),
        5 to 0xb290cafc7b254345UL.toLong(),
        8 to 0xdec6a9a43575982eUL.toLong(),
        9 to 0xcbe393399f17ffbdUL.toLong(),
        15 to 0x545e19990471dc37UL.toLong(),
        16 to 0x7e484c18d74895d0UL.toLong(),
        17 to 0x208bde5ee2bed407UL.toLong(),
        31 to 0xa937652b0119ca11UL.toLong(),
        32 to 0x03df0ac5255d1446UL.toLong(),
        33 to 0x199a362122d71f46UL.toLong(),
        64 to 0xdd30702ab46b3745UL.toLong(),
        65 to 0xfab36b851b94ce20UL.toLong(),
        96 to 0xd245cd2541582982UL.toLong(),
        97 to 0x60e3e1d0d43785b3UL.toLong(),
        128 to 0xf92b70eaa21a6288UL.toLong(),
        129 to 0xf8f76713f2bb60faUL.toLong(),
        200 to 0x12fdb864685f344dUL.toLong(),
        239 to 0xcaa9b7a588464745UL.toLong(),
        240 to 0xccc7375172c41f03UL.toLong(),
        241 to 0x0b3b630948ce4a00UL.toLong(),
        255 to 0x89932170686cdd9aUL.toLong(),
        256 to 0xec85b75bafe6ca74UL.toLong(),
        300 to 0xbaad8e6a5f186ce6UL.toLong(),
        512 to 0xefc2e52d1c2ffbaaUL.toLong(),
        1023 to 0xf0d330ce2b3300fbUL.toLong(),
        1024 to 0x23bc880ebf0d29c6UL.toLong(),
        1025 to 0xc09fdfbc398c7d82UL.toLong(),
        1088 to 0xa16bad67843c5a45UL.toLong(),
        1089 to 0x822327a86aad957cUL.toLong(),
        2047 to 0xc49f1b36d955611eUL.toLong(),
        2048 to 0x19f6f9c987331373UL.toLong(),
        2049 to 0x5045460f5d85c275UL.toLong(),
        4095 to 0x931f2730a6e6e594UL.toLong(),
        4096 to 0xa3c19f8174cde0bbUL.toLong(),
        4097 to 0xb319759b4671c221UL.toLong(),
        5000 to 0x559fff92c2b7f8eeUL.toLong(),
        10000 to 0x441f01d9711bebedUL.toLong(),
        70000 to 0xff6e8ad95018ccd9UL.toLong()
    )

    @Test
    fun matchesTheReferenceForEveryLengthClass() {
        for ((n, want) in expected) assertEquals("length $n", want, Xxh3Hasher.hash(data(n)))
    }

    @Test
    fun streamingInAnyChunkingGivesTheSameHash() {
        val random = Random(42)
        for ((n, want) in expected) {
            repeat(5) {
                val hasher = Xxh3Hasher()
                val bytes = data(n)
                var pos = 0
                while (pos < n) {
                    val step = minOf(n - pos, 1 + random.nextInt(if (it % 2 == 0) 40 else 3000))
                    hasher.update(bytes, pos, step)
                    pos += step
                }
                assertEquals("length $n chunked", want, hasher.digest())
            }
        }
    }

    @Test
    fun formatsLikeKDrive() {
        assertEquals("xxh3:2d06800538d394c2", Xxh3Hasher.format(0x2d06800538d394c2L))
    }
}
