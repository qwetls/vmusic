package com.xeylabs.vmusic.data.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.xeylabs.vmusic.BuildConfig
import com.xeylabs.vmusic.MainActivity
import com.xeylabs.vmusic.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

data class UpdateInfo(
    val versionName: String,
    val releaseNotes: String,
    val downloadUrl: String,
    val apkFileName: String,
    val expectedSha256: String?,
    val releasePageUrl: String
)

class UpdateException(message: String) : Exception(message)

class UpdateManager private constructor(private val context: Context) {

    private val httpClient = com.xeylabs.vmusic.data.remote.HttpClientProvider.baseClient

    companion object {
        private const val TAG = "VmusicUpdateManager"
        private const val PREFS_NAME = "vmusic_update_prefs"
        private const val KEY_LAST_CHECK_TIME = "last_check_timestamp"
        private const val KEY_LAST_NOTIFIED_VERSION = "last_notified_version"
        private const val MIN_CHECK_INTERVAL_MS = 15 * 60 * 1000L
        private const val NOTIFICATION_CHANNEL_UPDATE = "vmusic_app_update_channel"
        private const val NOTIFICATION_ID_UPDATE = 2002

        @Volatile
        private var instance: UpdateManager? = null

        @Volatile
        var hasCheckedThisSession = false

        fun getInstance(context: Context): UpdateManager {
            return instance ?: synchronized(this) {
                instance ?: UpdateManager(context.applicationContext).also { instance = it }
            }
        }
    }

    private fun resolveDevicePrimaryAbi(): String {
        val supported = try {
            Build.SUPPORTED_ABIS?.firstOrNull { abi ->
                abi.equals("arm64-v8a", ignoreCase = true) ||
                    abi.equals("armeabi-v7a", ignoreCase = true)
            }
        } catch (_: Throwable) {
            null
        }
        if (!supported.isNullOrBlank()) return supported.lowercase()
        val is64 = try {
            Process.is64Bit()
        } catch (_: Throwable) {
            true
        }
        return if (is64) "arm64-v8a" else "armeabi-v7a"
    }

    /**
     * Checks GitHub API for newer releases and automatically selects the smaller
     * ABI-matched APK (arm64-v8a or armeabi-v7a) for the user's phone, with a
     * seamless fallback to the universal -release.apk asset.
     */
    suspend fun checkForUpdate(force: Boolean = false, postNotification: Boolean = true): UpdateInfo? = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastCheck = prefs.getLong(KEY_LAST_CHECK_TIME, 0L)
        val now = System.currentTimeMillis()

        if (!force && (now - lastCheck < MIN_CHECK_INTERVAL_MS)) {
            Log.d(TAG, "Update check throttled. Skipping.")
            return@withContext null
        }

        try {
            prefs.edit().putLong(KEY_LAST_CHECK_TIME, now).apply()
            val request = Request.Builder()
                .url("https://api.github.com/repos/qwetls/vmusic/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "vmusic-Android-App")
                .build()

            val response = httpClient.newCall(request).execute()
            if (!response.isSuccessful) {
                Log.w(TAG, "GitHub API returned ${response.code}")
                response.close()
                return@withContext null
            }

            val bodyString = try {
                response.body?.string()
            } finally {
                response.close()
            } ?: return@withContext null
            val json = JSONObject(bodyString)
            val tagName = json.optString("tag_name", "").removePrefix("v").trim()
            val releaseNotes = json.optString("body", "").trim()

            if (tagName.isBlank()) return@withContext null

            val currentVersion = BuildConfig.VERSION_NAME
            if (isNewerVersion(currentVersion, tagName)) {
                val assets = json.optJSONArray("assets") ?: return@withContext null
                val preferredAbi = resolveDevicePrimaryAbi()
                var downloadUrl: String? = null
                var fileName: String? = null

                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    val name = asset.optString("name", "")
                    if (name.endsWith(".apk", ignoreCase = true) &&
                        !name.contains("debug", ignoreCase = true) &&
                        name.contains(preferredAbi, ignoreCase = true)
                    ) {
                        downloadUrl = asset.optString("browser_download_url")
                        fileName = name
                        break
                    }
                }

                if (downloadUrl == null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.getJSONObject(i)
                        val name = asset.optString("name", "")
                        if (name.endsWith("-release.apk", ignoreCase = true)) {
                            downloadUrl = asset.optString("browser_download_url")
                            fileName = name
                            break
                        }
                    }
                }

                if (downloadUrl == null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.getJSONObject(i)
                        val name = asset.optString("name", "")
                        if (name.endsWith(".apk", ignoreCase = true) && !name.contains("debug", ignoreCase = true)) {
                            downloadUrl = asset.optString("browser_download_url")
                            fileName = name
                            break
                        }
                    }
                }

                if (downloadUrl != null && fileName != null) {
                    val updateInfo = UpdateInfo(
                        versionName = tagName,
                        releaseNotes = cleanReleaseNotes(releaseNotes),
                        downloadUrl = downloadUrl,
                        apkFileName = fileName,
                        expectedSha256 = fetchExpectedSha256(assets, fileName),
                        releasePageUrl = "https://github.com/qwetls/vmusic/releases/tag/v$tagName"
                    )
                    if (postNotification) {
                        showUpdateAvailableNotification(updateInfo)
                    }
                    return@withContext updateInfo
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error checking for update: ${e.message}")
        }
        null
    }

    private fun fetchExpectedSha256(assets: org.json.JSONArray, apkFileName: String): String? {
        val checksumName = "$apkFileName.sha256"
        var checksumUrl: String? = null
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            if (asset.optString("name", "") == checksumName) {
                checksumUrl = asset.optString("browser_download_url").takeIf { it.isNotBlank() }
                break
            }
        }
        val url = checksumUrl ?: return null
        return try {
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/octet-stream")
                .header("User-Agent", "vmusic-Android-App")
                .build()
            val response = httpClient.newCall(request).execute()
            if (!response.isSuccessful) {
                response.close()
                return null
            }
            val body = try {
                response.body?.string()
            } finally {
                response.close()
            } ?: return null
            val token = body.trim().split("\\s+".toRegex()).firstOrNull() ?: return null
            if (token.matches(Regex("[0-9a-fA-F]{64}"))) token.lowercase() else null
        } catch (e: Exception) {
            Log.w(TAG, "Unable to fetch update checksum: ${e.message}")
            null
        }
    }

    private fun computeSha256Hex(file: File): String? {
        return try {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { stream ->
                val buffer = ByteArray(8192)
                var read: Int
                while (stream.read(buffer).also { read = it } != -1) {
                    digest.update(buffer, 0, read)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to hash downloaded update: ${e.message}")
            null
        }
    }

    private fun cleanReleaseNotes(raw: String): String {
        return raw.lines()
            .filterNot { it.contains("Published signed release", ignoreCase = true) }
            .take(10)
            .joinToString("\n")
            .trim()
    }

    suspend fun downloadUpdate(info: UpdateInfo, onProgress: (Float) -> Unit): File =
        withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "updates").apply { if (!exists()) mkdirs() }
            val destination = File(dir, info.apkFileName)
            if (destination.exists()) destination.delete()
            val request = Request.Builder()
                .url(info.downloadUrl)
                .header("User-Agent", "vmusic-Android-App")
                .build()
            try {
                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw UpdateException("Unduhan gagal (server menjawab ${response.code}).")
                    }
                    val body = response.body
                        ?: throw UpdateException("Unduhan gagal (tidak ada data).")
                    val total = body.contentLength()
                    var downloaded = 0L
                    body.byteStream().use { input ->
                        java.io.FileOutputStream(destination).use { output ->
                            val buffer = ByteArray(8192)
                            var read: Int
                            while (input.read(buffer).also { read = it } != -1) {
                                output.write(buffer, 0, read)
                                downloaded += read
                                if (total > 0) onProgress(downloaded.toFloat() / total.toFloat())
                            }
                        }
                    }
                }
            } catch (e: UpdateException) {
                destination.delete()
                throw e
            } catch (e: Exception) {
                destination.delete()
                throw UpdateException("Unduhan gagal: ${e.message ?: "tidak ada koneksi"}.")
            }
            if (!destination.exists() || destination.length() <= 0L) {
                destination.delete()
                throw UpdateException("File unduhan kosong atau rusak.")
            }
            val actualHash = computeSha256Hex(destination)
            val expectedHash = info.expectedSha256
            if (expectedHash.isNullOrBlank() || actualHash == null ||
                !actualHash.equals(expectedHash, ignoreCase = true)
            ) {
                destination.delete()
                throw UpdateException("Verifikasi gagal: sidik digital APK tidak cocok. File dihapus dan tidak diinstal.")
            }
            destination
        }

    fun openUnknownSourcesSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    private fun ensureChannel(): NotificationManager? {
        val notificationManager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                NOTIFICATION_CHANNEL_UPDATE,
                context.getString(R.string.update_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.update_channel_desc)
                enableVibration(true)
            }
            notificationManager.createNotificationChannel(channel)
        }
        return notificationManager
    }

    private fun showUpdateAvailableNotification(updateInfo: UpdateInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                Log.d(TAG, "Notification permission not granted; skipping update notification")
                return
            }
        }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_LAST_NOTIFIED_VERSION, null) == updateInfo.versionName) {
            return
        }
        val notificationManager = ensureChannel() ?: return
        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_SHOW_UPDATE, true)
        }
        val openAppPendingIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID_UPDATE + 3,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, NOTIFICATION_CHANNEL_UPDATE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.update_available_title, updateInfo.versionName))
            .setContentText(context.getString(R.string.update_available_text))
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(context.getString(R.string.update_available_text))
            )
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(openAppPendingIntent)
            .build()
        notificationManager.notify(NOTIFICATION_ID_UPDATE, notification)
        prefs.edit().putString(KEY_LAST_NOTIFIED_VERSION, updateInfo.versionName).apply()
    }

    private fun createInstallIntent(file: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun installApk(file: File) {
        if (!file.exists()) return
        try {
            context.startActivity(createInstallIntent(file))
        } catch (e: Exception) {
            Log.w(TAG, "Direct install prompt unavailable: ${e.message}")
        }
    }

    fun hasInstallPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                context.packageManager.canRequestPackageInstalls()
            } catch (_: Exception) {
                false
            }
        } else {
            true
        }
    }

    /**
     * Compares semantic versioning (e.g. "3.4.5" vs "3.5.0").
     */
    private fun isNewerVersion(current: String, latest: String): Boolean {
        val currParts = current.split(".").mapNotNull { it.toIntOrNull() }
        val latestParts = latest.split(".").mapNotNull { it.toIntOrNull() }

        val maxLen = maxOf(currParts.size, latestParts.size)
        for (i in 0 until maxLen) {
            val currVal = currParts.getOrElse(i) { 0 }
            val latestVal = latestParts.getOrElse(i) { 0 }
            if (latestVal > currVal) return true
            if (latestVal < currVal) return false
        }
        return false
    }
}
