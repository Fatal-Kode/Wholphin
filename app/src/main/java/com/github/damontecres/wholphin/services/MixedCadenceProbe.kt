package com.github.damontecres.wholphin.services

import android.util.LruCache
import com.github.damontecres.wholphin.services.hilt.AuthOkHttpClient
import com.github.damontecres.wholphin.util.Mpeg2MixedCadence
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MixedCadenceProbe
    @Inject
    constructor(
        @param:AuthOkHttpClient client: OkHttpClient,
    ) {
        private val http = client.newBuilder().callTimeout(1500, TimeUnit.MILLISECONDS).build()
        private val results = LruCache<String, Boolean>(128)

        // Called on the playback I/O dispatcher, using an authenticated Jellyfin static URL.
        fun requiresServerDeinterlacing(url: String): Boolean {
            results.get(url)?.let { return it }
            var evidence = 0
            try {
                val first = sample(url, 0) ?: return false
                evidence = Mpeg2MixedCadence.scan(first.bytes)
                if (evidence != MIXED && first.size > SAMPLE_BYTES) {
                    for (offset in listOf(first.size / 4, first.size / 2, first.size / 4 * 3).distinct()) {
                        val part = sample(url, offset) ?: return false
                        evidence = evidence or Mpeg2MixedCadence.scan(part.bytes)
                        if (evidence == MIXED) break
                    }
                }
            } catch (ex: IOException) {
                Timber.d(ex, "Mixed-cadence probe unavailable")
                return false
            }
            val mixed = evidence == MIXED
            results.put(url, mixed)
            Timber.i("NTSC MPEG-2 mixed cadence: %b (evidence %d)", mixed, evidence)
            return mixed
        }

        private fun sample(url: String, start: Long): Sample? {
            val request = Request.Builder().url(url)
                .header("Range", "bytes=$start-${start + SAMPLE_BYTES - 1}")
                .header("Accept-Encoding", "identity")
                .build()
            return http.newCall(request).execute().use { response ->
                if (response.code != 206) return null
                val range = response.header("Content-Range") ?: return null
                if (!range.startsWith("bytes $start-")) return null
                val size = range.substringAfterLast('/').toLongOrNull() ?: return null
                val body = response.body ?: return null
                val buffer = ByteArray(SAMPLE_BYTES)
                val stream = body.byteStream()
                var length = 0
                while (length < buffer.size) {
                    val count = stream.read(buffer, length, buffer.size - length)
                    if (count < 0) break
                    length += count
                }
                Sample(size, buffer.copyOf(length))
            }
        }

        private data class Sample(val size: Long, val bytes: ByteArray)

        private companion object {
            const val SAMPLE_BYTES = 2 * 1024 * 1024
            const val MIXED = 3
        }
    }
