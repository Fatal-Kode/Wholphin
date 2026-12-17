package com.github.damontecres.wholphin.util

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class RestrictedHttpTest {
    private val image = "/Items/1234567890abcdef1234567890abcdef/Images/Primary"
    private val servers = listOf("http://192.168.1.10:8096/jellyfin", "https://media.example.com")

    @Test
    fun allowsOnlyConfiguredImageEndpoints() {
        assertTrue(RestrictedHttp.isServerImage("http://192.168.1.10:8096/jellyfin$image?tag=test".toHttpUrl(), servers))
        assertTrue(RestrictedHttp.isServerImage("https://media.example.com$image/0".toHttpUrl(), servers))
        for (url in listOf(
            "http://192.168.1.11:8096/jellyfin$image",
            "http://192.168.1.10:8097/jellyfin$image",
            "http://192.168.1.10:8096/jellyfin/System/Info",
            "http://192.168.1.10:8096$jellyfinPlaceholder",
            "https://media.example.com.evil.example$image",
            "https://user:pass@media.example.com$image",
        )) {
            assertFalse(url, RestrictedHttp.isServerImage(url.toHttpUrl(), servers))
        }
    }

    @Test
    fun releaseUrlsAreRestrictedToForkAndHttps() {
        val valid = "https://github.com/Fatal-Kode/Wholphin/releases/download/v1.2.57/Wholphin-release.apk"
        assertTrue(RestrictedHttp.isReleaseDownload(valid.toHttpUrl()))
        assertTrue(RestrictedHttp.isReleaseAsset("https://release-assets.githubusercontent.com/asset?token=example".toHttpUrl()))
        assertTrue(RestrictedHttp.isReleaseApi("https://api.github.com/repos/Fatal-Kode/Wholphin/releases/latest".toHttpUrl()))
        for (url in listOf(valid.replace("https:", "http:"), valid.replace("github.com", "github.com.evil.example"), valid.replace("Fatal-Kode", "other"), valid.replace("github.com", "github.com:8443"))) {
            assertFalse(url, RestrictedHttp.isReleaseDownload(url.toHttpUrl()))
        }
    }

    @Test(expected = IOException::class)
    fun rejectsRedirectBeforeMakingAnotherRequest() {
        val client = OkHttpClient.Builder()
            .followRedirects(false).followSslRedirects(false)
            .addInterceptor { chain ->
                assertEquals("media.example.com", chain.request().url.host)
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(302).message("Found").header("Location", "http://192.168.1.11$image")
                    .body(ByteArray(0).toResponseBody()).build()
            }.build()
        RestrictedHttp.get(
            client,
            Request.Builder().url("https://media.example.com$image").build(),
            { RestrictedHttp.isServerImage(it, servers) },
        ).close()
    }

    private val jellyfinPlaceholder = "/wrong-prefix" + image
}
