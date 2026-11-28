package com.kutija.nordclean.data

import android.content.ContentResolver
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.security.MessageDigest

object Hashing {
    suspend fun sha256(resolver: ContentResolver, uri: Uri): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(65536)
        (resolver.openInputStream(uri) ?: throw IOException("Unreadable")).use { stream ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = stream.read(buffer)
                if (n < 0) break
                if (n > 0) digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    fun dHash(resolver: ContentResolver, uri: Uri): Long {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSize(9, 8)
        }
        try {
            val pixels = IntArray(72)
            bitmap.getPixels(pixels, 0, 9, 0, 0, 9, 8)
            fun gray(p: Int) = 299 * Color.red(p) + 587 * Color.green(p) + 114 * Color.blue(p)
            var hash = 0L
            for (y in 0 until 8) for (x in 0 until 8)
                if (gray(pixels[y * 9 + x]) > gray(pixels[y * 9 + x + 1])) hash = hash or (1L shl (y * 8 + x))
            return hash
        } finally { bitmap.recycle() }
    }
    fun distance(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)
    fun bandKey(hash: Long, band: Int): Int = (band shl 8) or ((hash ushr (band * 8)) and 255L).toInt()
}
