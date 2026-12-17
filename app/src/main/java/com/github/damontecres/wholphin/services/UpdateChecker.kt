package com.github.damontecres.wholphin.services

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.github.damontecres.wholphin.BuildConfig
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.services.UpdateChecker.Companion.ASSET_NAME
import com.github.damontecres.wholphin.services.hilt.StandardOkHttpClient
import com.github.damontecres.wholphin.ui.isNotNullOrBlank
import com.github.damontecres.wholphin.ui.showToast
import com.github.damontecres.wholphin.util.RestrictedHttp
import com.github.damontecres.wholphin.util.Version
import com.github.damontecres.wholphin.util.WholphinDispatchers
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

/**
 * Checks if an app update is available
 */
@Singleton
class UpdateChecker
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        @param:StandardOkHttpClient private val okHttpClient: OkHttpClient,
    ) {
        private val updateHttp = okHttpClient.newBuilder()
            .followRedirects(false).followSslRedirects(false).build()

        companion object {
            private const val UPDATE_FEED = "https://api.github.com/repos/Fatal-Kode/Wholphin/releases/latest"
            const val ASSET_NAME = "Wholphin"
            const val APK_NAME = "$ASSET_NAME.apk"

            private val NOTE_REGEX = Regex("<!-- app-note:(.+) -->")

            val ACTIVE = BuildConfig.UPDATING_ENABLED
        }

        /**
         * If the app hasn't recently checked, check for any updates and if there is one, show a toast message
         *
         * This is safe to call many times because it will only show the toast at most once every 12 hours
         */
        suspend fun maybeShowUpdateToast(
            showNegativeToast: Boolean = false,
        ) {
            val pref = PreferenceManager.getDefaultSharedPreferences(context)
            val now = Date()
            val lastUpdateCheckThreshold =
                pref
                    .getLong(context.getString(R.string.pref_key_update_last_check_threshold), 12)
                    .hours
            val lastUpdateCheck =
                pref.getLong(
                    context.getString(R.string.pref_key_update_last_check),
                    0,
                )
            val timeSince = (now.time - lastUpdateCheck).milliseconds
            Timber.v("Last successful update check was $timeSince ago")
            val installedVersion = getInstalledVersion()
            val latestRelease = getLatestRelease()
            if (latestRelease != null && latestRelease.version.isGreaterThan(installedVersion)) {
                Timber.v("Update available $installedVersion => ${latestRelease.version}")
                pref.edit {
                    putLong(context.getString(R.string.pref_key_update_last_check), now.time)
                }
                if (lastUpdateCheckThreshold >= timeSince) {
                    Timber.i(
                        "Skipping update notification, threshold is $lastUpdateCheckThreshold",
                    )
                } else {
                    showToast(
                        context,
                        "Update available: $installedVersion => ${latestRelease.version}!",
                        Toast.LENGTH_LONG,
                    )
                }
            } else {
                Timber.v("No update available for $installedVersion")
                if (showNegativeToast) {
                    showToast(
                        context,
                        "No updates available, $installedVersion is the latest!",
                        Toast.LENGTH_LONG,
                    )
                }
            }
        }

        /**
         * Get the currently installed version
         */
        fun getInstalledVersion(): Version {
            val pkgInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            return Version.fromString(pkgInfo.versionName!!)
        }

        suspend fun getRelease(version: Version): Release? {
            val url = "https://api.github.com/repos/Fatal-Kode/Wholphin/releases/tags/v" + version.toString().removePrefix("v")
            return withContext(WholphinDispatchers.IO) {
                val request =
                    Request
                        .Builder()
                        .url(url)
                        .get()
                        .build()
                getRelease(request)?.takeIf { it.version == version }
            }
        }

        /**
         * Get the latest released version
         */
        suspend fun getLatestRelease(): Release? =
            withContext(WholphinDispatchers.IO) {
                val request =
                    Request
                        .Builder()
                        .url(UPDATE_FEED)
                        .get()
                        .build()
                getRelease(request)
            }

        private fun getRelease(request: Request): Release? {
            return RestrictedHttp.get(updateHttp, request, RestrictedHttp::isReleaseApi).use {
                if (it.isSuccessful) {
                    val result = Json.parseToJsonElement(it.body.string())
                    val name = result.jsonObject["name"]?.jsonPrimitive?.contentOrNull
                    val version = Version.tryFromString(name)
                    val publishedAt =
                        result.jsonObject["published_at"]?.jsonPrimitive?.contentOrNull
                    val body = result.jsonObject["body"]?.jsonPrimitive?.contentOrNull
                    val downloadUrl =
                        result.jsonObject["assets"]
                            ?.jsonArray
                            ?.let { assets -> getDownloadUrl(assets, BuildConfig.DEBUG) }
                            ?.takeIf { url -> url.toHttpUrlOrNull()?.let(RestrictedHttp::isReleaseDownload) == true }
                    val digest = result.jsonObject["assets"]?.jsonArray?.firstOrNull { asset ->
                        asset.jsonObject["browser_download_url"]?.jsonPrimitive?.contentOrNull == downloadUrl
                    }?.jsonObject?.get("digest")?.jsonPrimitive?.contentOrNull
                    Timber.v("version=$version, downloadUrl=$downloadUrl")
                    if (version != null) {
                        val notes =
                            if (body.isNotNullOrBlank()) {
                                NOTE_REGEX
                                    .findAll(body)
                                    .map { m ->
                                        m.groupValues[1]
                                    }.toList()
                            } else {
                                emptyList()
                            }
                        return@use Release(version, downloadUrl, publishedAt, body, notes, digest)
                    } else {
                        Timber.w("Update version parsing failed. name=$name")
                    }
                } else {
                    Timber.w("Update check failed ${it.code}: ${it.message}")
                }
                return@use null
            }
        }

        /**
         * Download and install an update
         */
        @SuppressLint("RequestInstallPackagesPolicy")
        suspend fun installRelease(
            release: Release,
            callback: DownloadCallback,
        ) {
            withContext(WholphinDispatchers.IO) {
                val url = release.downloadUrl?.toHttpUrlOrNull()
                    ?.takeIf(RestrictedHttp::isReleaseDownload)
                    ?: throw IOException("Invalid Wholphin release URL")
                val dir = File(context.cacheDir, "updates").apply { mkdirs() }
                val target = File(dir, APK_NAME)
                val partial = File(dir, "$APK_NAME.part.apk")
                cleanup()
                val job = coroutineContext.job
                try {
                    RestrictedHttp.get(
                        updateHttp,
                        Request.Builder().url(url).build(),
                        RestrictedHttp::isReleaseAsset,
                        { call -> job.invokeOnCompletion { call.cancel() } },
                    ).use { response ->
                        if (!response.isSuccessful) throw IOException("Download failed: HTTP ${response.code}")
                        callback.contentLength(response.body.contentLength())
                        partial.outputStream().use { output ->
                            response.body.byteStream().use { input -> copyTo(input, output, callback = callback) }
                        }
                    }
                    coroutineContext.ensureActive()
                    release.digest?.let { expected ->
                        if (!expected.matches(Regex("sha256:[0-9a-fA-F]{64}"))) {
                            throw IOException("Unsupported release checksum")
                        }
                        val hash = MessageDigest.getInstance("SHA-256")
                        partial.inputStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                coroutineContext.ensureActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                hash.update(buffer, 0, count)
                            }
                        }
                        val actual = hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
                        if (!expected.substringAfter(':').equals(actual, ignoreCase = true)) {
                            throw IOException("Release checksum mismatch")
                        }
                    }
                    val archive = context.packageManager.getPackageArchiveInfo(partial.absolutePath, 0)
                    if (archive?.packageName != context.packageName) throw IOException("Unexpected APK package")
                    if (!partial.renameTo(target)) throw IOException("Could not finalize APK")
                    val intent = Intent(Intent.ACTION_INSTALL_PACKAGE)
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    intent.data = FileProvider.getUriForFile(context, context.packageName + ".provider", target)
                    context.startActivity(intent)
                } finally {
                    partial.delete()
                }
            }
        }

        /** Delete only this application's previously downloaded APK files. */
        fun cleanup() {
            val dir = File(context.cacheDir, "updates")
            File(dir, APK_NAME).delete()
            File(dir, "$APK_NAME.part.apk").delete()
        }
    }

@Serializable
data class Release(
    val version: Version,
    val downloadUrl: String?,
    val publishedAt: String?,
    val body: String?,
    val notes: List<String>,
    val digest: String? = null,
) {
    val content =
        "# ${version}\n" +
            (
                (notes.joinToString("\n").takeIf { it.isNotNullOrBlank() } ?: "") +
                    (body ?: "")
            ).replace(
                Regex("https://github.com/\\w*/\\w+/pull/(\\d+)"),
                "#$1",
            )
                // Remove the last line for full changelog since it's just a link
                .replace(Regex("\\*\\*Full Changelog\\*\\*.*"), "")
}

interface DownloadCallback {
    fun contentLength(contentLength: Long)

    fun bytesDownloaded(bytes: Long)
}

suspend fun copyTo(
    input: InputStream,
    out: OutputStream,
    bufferSize: Int = 64 * 1024,
    callback: DownloadCallback,
): Long =
    withContext(WholphinDispatchers.IO) {
        var bytesCopied: Long = 0
        val buffer = ByteArray(bufferSize)
        var bytes = input.read(buffer)
        while (bytes >= 0) {
            coroutineContext.ensureActive()
            out.write(buffer, 0, bytes)
            bytesCopied += bytes
            callback.bytesDownloaded(bytesCopied)
            bytes = input.read(buffer)
        }
        return@withContext bytesCopied
    }

fun getDownloadUrl(
    assets: JsonArray,
    debug: Boolean,
    supportedABIs: List<String> = Build.SUPPORTED_ABIS.toList(),
): String? {
    val abiSuffix = supportedABIs.firstOrNull().let { if (it != null) "-$it" else "" }
    val releaseSuffix = if (debug) "-debug" else "-release"
    val preferredNames =
        buildList {
            add("$ASSET_NAME${releaseSuffix}$abiSuffix.apk")
            add("$ASSET_NAME$releaseSuffix.apk")
            if (!debug) {
                if (abiSuffix.isNotNullOrBlank()) {
                    add("$ASSET_NAME$abiSuffix.apk")
                }
                add("$ASSET_NAME.apk")
            }
        }
    var preferredAsset: JsonObject? = null
    outer@ for (name in preferredNames) {
        for (asset in assets) {
            val assetName =
                asset.jsonObject["name"]?.jsonPrimitive?.contentOrNull
            if (name == assetName) {
                preferredAsset = asset.jsonObject
                break@outer
            }
        }
    }
    return preferredAsset
        ?.get("browser_download_url")
        ?.jsonPrimitive
        ?.contentOrNull
}
