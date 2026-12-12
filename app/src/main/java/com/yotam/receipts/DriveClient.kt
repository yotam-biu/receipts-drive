package com.yotam.receipts

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

class DriveException(val code: Int, body: String) : Exception("Drive API $code: ${body.take(300)}")

/** Minimal Drive v3 client. With drive.file it only sees files this app created. */
class DriveClient(private val accessToken: String) {

    fun findOrCreateFolder(name: String, parentId: String = "root"): String {
        val escaped = name.replace("\\", "\\\\").replace("'", "\\'")
        val query = "mimeType='$FOLDER_MIME' and name='$escaped' and '$parentId' in parents and trashed=false"
        val found = request("GET", "$API/files?q=${enc(query)}&fields=files(id)&spaces=drive")
        val files = JSONObject(found).getJSONArray("files")
        if (files.length() > 0) return files.getJSONObject(0).getString("id")

        val metadata = JSONObject()
            .put("name", name)
            .put("mimeType", FOLDER_MIME)
            .put("parents", JSONArray().put(parentId))
        val created = request(
            "POST",
            "$API/files?fields=id",
            metadata.toString().toByteArray(Charsets.UTF_8),
            "application/json; charset=UTF-8",
        )
        return JSONObject(created).getString("id")
    }

    fun findFileInFolder(folderId: String, name: String): String? {
        val escaped = name.replace("\\", "\\\\").replace("'", "\\'")
        val query = "name='$escaped' and '$folderId' in parents and trashed=false"
        val found = request("GET", "$API/files?q=${enc(query)}&fields=files(id)&spaces=drive")
        val files = JSONObject(found).getJSONArray("files")
        return if (files.length() > 0) files.getJSONObject(0).getString("id") else null
    }

    fun downloadText(fileId: String): String =
        request("GET", "$API/files/$fileId?alt=media")

    fun createOrUpdateText(folderId: String, fileId: String?, name: String, mimeType: String, text: String): String {
        val bytes = text.toByteArray(Charsets.UTF_8)
        return if (fileId == null) {
            multipartUpload(folderId, name, mimeType, bytes)
        } else {
            try {
                patchMedia(fileId, mimeType, bytes)
                fileId
            } catch (e: DriveException) {
                if (e.code != 404) throw e
                multipartUpload(folderId, name, mimeType, bytes)
            }
        }
    }

    private fun multipartUpload(folderId: String, name: String, mimeType: String, bytes: ByteArray): String {
        val boundary = "credit-${UUID.randomUUID()}"
        val metadata = JSONObject()
            .put("name", name)
            .put("parents", JSONArray().put(folderId))
        val body = ByteArrayOutputStream().apply {
            fun text(s: String) = write(s.toByteArray(Charsets.UTF_8))
            text("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$metadata\r\n")
            text("--$boundary\r\nContent-Type: $mimeType\r\n\r\n")
            write(bytes)
            text("\r\n--$boundary--\r\n")
        }.toByteArray()
        val response = request(
            "POST",
            "$UPLOAD_API/files?uploadType=multipart&fields=id",
            body,
            "multipart/related; boundary=$boundary",
        )
        return JSONObject(response).getString("id")
    }

    private fun patchMedia(fileId: String, mimeType: String, bytes: ByteArray) {
        request(
            "PATCH",
            "$UPLOAD_API/files/$fileId?uploadType=media",
            bytes,
            mimeType,
        )
    }

    private fun request(method: String, url: String, body: ByteArray? = null, contentType: String? = null): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 20_000
            conn.readTimeout = 120_000
            conn.setRequestProperty("Authorization", "Bearer $accessToken")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", contentType)
                conn.setFixedLengthStreamingMode(body.size)
                conn.outputStream.use { it.write(body) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw DriveException(code, text)
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    companion object {
        private const val API = "https://www.googleapis.com/drive/v3"
        private const val UPLOAD_API = "https://www.googleapis.com/upload/drive/v3"
        private const val FOLDER_MIME = "application/vnd.google-apps.folder"
        const val FOLDER_NAME = "קרדיט יומי"
        const val DATA_FILE = "credit-data.json"
        const val CSV_FILE = "הוצאות.csv"

        fun folderLink(id: String) = "https://drive.google.com/drive/folders/$id"
    }
}
