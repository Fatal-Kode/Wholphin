package com.github.damontecres.wholphin.util

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

/** URL checks for callers that accept URLs from outside the app. */
internal object RestrictedHttp {
    private val imagePath = Regex("Items/[0-9a-fA-F-]{32,36}/Images/[a-zA-Z]+(?:/[0-9]+)?", RegexOption.IGNORE_CASE)
    private val assetHosts = setOf("release-assets.githubusercontent.com", "objects.githubusercontent.com", "github-releases.githubusercontent.com")

    fun isServerImage(url: HttpUrl, serverUrls: List<String>): Boolean {
        if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.fragment != null) return false
        return serverUrls.any { value ->
            val base = value.toHttpUrlOrNull() ?: return@any false
            val prefix = base.encodedPath.trimEnd('/') + "/"
            url.scheme == base.scheme && url.host == base.host && url.port == base.port &&
                url.encodedPath.startsWith(prefix) && imagePath.matches(url.encodedPath.removePrefix(prefix))
        }
    }

    private fun isSecure(url: HttpUrl): Boolean =
        url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() && url.fragment == null

    fun isReleaseApi(url: HttpUrl): Boolean =
        isSecure(url) && url.host == "api.github.com" &&
            url.encodedPath.startsWith("/repos/Fatal-Kode/Wholphin/releases/", ignoreCase = true)

    fun isReleaseDownload(url: HttpUrl): Boolean =
        isSecure(url) && url.host == "github.com" &&
            url.encodedPath.startsWith("/Fatal-Kode/Wholphin/releases/download/", ignoreCase = true) &&
            url.encodedPath.endsWith(".apk", ignoreCase = true)

    fun isReleaseAsset(url: HttpUrl): Boolean =
        isReleaseDownload(url) || (isSecure(url) && url.host in assetHosts)

    /**
     * Follow only explicitly allowed redirects. The client must have automatic redirects disabled.
     * Every destination is checked before opening a connection.
     */
    fun get(
        client: OkHttpClient,
        initial: Request,
        allowed: (HttpUrl) -> Boolean,
        onCall: (okhttp3.Call) -> Unit = {},
    ): Response {
        check(!client.followRedirects && !client.followSslRedirects)
        var request = initial
        repeat(6) {
            if (!allowed(request.url)) throw IOException("Untrusted request destination")
            val call = client.newCall(request)
            onCall(call)
            val response = call.execute()
            if (response.code !in setOf(301, 302, 303, 307, 308)) return response
            val next = response.use { it.header("Location")?.let(request.url::resolve) }
                ?: throw IOException("Missing redirect destination")
            request = request.newBuilder().url(next).build()
        }
        throw IOException("Too many redirects")
    }
}
