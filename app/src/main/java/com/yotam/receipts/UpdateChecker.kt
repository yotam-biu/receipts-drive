package com.yotam.receipts

import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(
    val tag: String,
    val versionName: String,
    val apkUrl: String?,
    val releaseUrl: String,
)

class UpdateChecker {
    fun latest(): UpdateInfo {
        val conn = URL(API).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "GET"
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", USER_AGENT)
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) error("בדיקת עדכון נכשלה ($code)")
            val json = JSONObject(body)
            val tag = json.getString("tag_name")
            val assets = json.getJSONArray("assets")
            var apk: String? = null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.getString("name")
                if (name.endsWith(".apk", ignoreCase = true)) {
                    apk = a.getString("browser_download_url")
                    break
                }
            }
            return UpdateInfo(
                tag = tag,
                versionName = tag.removePrefix("v"),
                apkUrl = apk,
                releaseUrl = json.getString("html_url"),
            )
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Download release APK into [dest].
     * [onProgress] reports downloadedBytes to totalBytes (total may be -1 if unknown).
     */
    fun downloadApk(url: String, dest: File, onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> }) {
        dest.parentFile?.mkdirs()
        val temp = File(dest.parentFile, "${dest.name}.part")
        if (temp.exists()) temp.delete()
        if (dest.exists()) dest.delete()

        var current = url
        repeat(10) { hop ->
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 180_000
                setRequestProperty("User-Agent", USER_AGENT)
                // Only ask GitHub for octet-stream; CDN links dislike that Accept header.
                if (hop == 0 || current.contains("github.com")) {
                    setRequestProperty("Accept", "application/octet-stream")
                }
            }
            val code = try {
                conn.responseCode
            } catch (e: Exception) {
                conn.disconnect()
                throw e
            }
            if (code in 300..399) {
                val next = conn.getHeaderField("Location")
                conn.disconnect()
                if (next.isNullOrBlank()) error("הפניה בלי יעד")
                current = resolveRedirect(current, next)
                return@repeat
            }
            try {
                if (code !in 200..299) {
                    val err = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    error("הורדה נכשלה ($code) ${err.take(100)}")
                }
                val total = conn.contentLengthLong
                var downloaded = 0L
                conn.inputStream.buffered().use { input ->
                    temp.outputStream().buffered().use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            downloaded += n
                            onProgress(downloaded, total)
                        }
                        output.flush()
                    }
                }
                if (downloaded < 100_000) error("קובץ העדכון קטן מדי ($downloaded בתים) — ההורדה כנראה נכשלה")
                if (!temp.renameTo(dest)) {
                    temp.copyTo(dest, overwrite = true)
                    temp.delete()
                }
                return
            } finally {
                conn.disconnect()
            }
        }
        error("יותר מדי הפניות בהורדה")
    }

    private fun resolveRedirect(current: String, location: String): String =
        if (location.startsWith("http://") || location.startsWith("https://")) location
        else URL(URL(current), location).toString()

    companion object {
        private const val API = "https://api.github.com/repos/yotam-biu/receipts-drive/releases/latest"
        private const val USER_AGENT = "ReceiptsDailyCredit/1.0 (Android)"
    }
}
