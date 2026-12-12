package com.yotam.receipts

import org.json.JSONObject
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

    companion object {
        private const val API = "https://api.github.com/repos/yotam-biu/receipts-drive/releases/latest"
        const val RELEASES_PAGE = "https://github.com/yotam-biu/receipts-drive/releases/latest"
    }
}
