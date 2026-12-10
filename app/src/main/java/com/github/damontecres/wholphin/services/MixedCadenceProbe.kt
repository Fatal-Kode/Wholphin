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
        private val results = LruCache<String, Result>(128)

        data class Result(val isMixed: Boolean, val allowsSoftIvTc: Boolean)

        // Called on the playback I/O dispatcher, using an authenticated Jellyfin static URL.
        fun classify(url: String): Result {
            results.get(url)?.let { return it }
            val first = try {
                sample(url, 0)
            } catch (ex: IOException) {
                Timber.d(ex, "MPEG-2 cadence probe unavailable")
                null
            } ?: return Result(isMixed = false, allowsSoftIvTc = false)
            var evidence = Mpeg2MixedCadence.scan(first.bytes)
            var softSamples = if (evidence == SOFT) 1 else 0
            val offsets =
                if (first.size > SAMPLE_BYTES) {
                    listOf(first.size / 2, first.size / 4, first.size / 4 * 3)
                        .distinct()
                        .filter { it > 0 }
                } else {
                    emptyList()
                }
            try {
                for (offset in offsets) {
                    if (evidence == MIXED) break
                    val part = sample(url, offset) ?: return Result(isMixed = false, allowsSoftIvTc = false)
                    val sampleEvidence = Mpeg2MixedCadence.scan(part.bytes)
                    evidence = evidence or sampleEvidence
                    if (sampleEvidence == SOFT) softSamples++
                }
            } catch (ex: IOException) {
                Timber.d(ex, "MPEG-2 cadence probe incomplete")
                return Result(isMixed = false, allowsSoftIvTc = false)
            }
            val requiredSoftSamples = if (offsets.isEmpty()) 1 else 2
            val result = Result(
                isMixed = evidence == MIXED,
                allowsSoftIvTc = evidence == SOFT && softSamples >= requiredSoftSamples,
            )
            results.put(url, result)
            Timber.i("NTSC MPEG-2 cadence: mixed=%b, soft IVTC=%b", result.isMixed, result.allowsSoftIvTc)
            return result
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
            const val SOFT = 1
            const val MIXED = 3
        }
    }
