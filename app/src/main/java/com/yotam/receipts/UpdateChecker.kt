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
            conn.setRequestProperty("User-Agent", "com.yotam.receipts")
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

    /** Download release APK into [dest]. Follows redirects (GitHub asset URLs). */
    fun downloadApk(url: String, dest: File) {
        dest.parentFile?.mkdirs()
        if (dest.exists()) dest.delete()
        var current = url
        repeat(8) {
            val conn = URL(current).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 20_000
            conn.readTimeout = 120_000
            conn.setRequestProperty("User-Agent", "com.yotam.receipts")
            conn.setRequestProperty("Accept", "application/octet-stream")
            val code = conn.responseCode
            if (code in 300..399) {
                val next = conn.getHeaderField("Location") ?: error("הפניה בלי יעד")
                conn.disconnect()
                current = if (next.startsWith("http")) next else URL(URL(current), next).toString()
                return@repeat
            }
            try {
                if (code !in 200..299) {
                    val err = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    error("הורדה נכשלה ($code) ${err.take(120)}")
                }
                conn.inputStream.use { input ->
                    dest.outputStream().use { output -> input.copyTo(output) }
                }
                return
            } finally {
                conn.disconnect()
            }
        }
        error("יותר מדי הפניות בהורדה")
    }

    companion object {
        private const val API = "https://api.github.com/repos/yotam-biu/receipts-drive/releases/latest"
    }
}
