package com.github.damontecres.wholphin.services

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MixedCadenceProbeTest {
    @Test
    fun ignoresNonPartialResponsesAndMalformedRanges() {
        for ((code, range) in listOf(200 to null, 206 to "bytes 1-20/21", 206 to "bytes 0-20/unknown")) {
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                assertEquals("bytes=0-2097151", chain.request().header("Range"))
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(code).message("Test").apply {
                        if (range != null) header("Content-Range", range)
                    }.body(byteArrayOf(0, 0, 1).toResponseBody()).build()
            }.build()
            assertEquals(MixedCadenceProbe.Result(false, false), MixedCadenceProbe(client).classify("http://media.example.com/video"))
        }
    }
}
