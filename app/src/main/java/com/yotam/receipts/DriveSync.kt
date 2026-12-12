package com.yotam.receipts

import android.content.Context
import android.content.SharedPreferences

class DriveSync(context: Context, private val store: ExpenseStore) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var folderId: String?
        get() = prefs.getString(KEY_FOLDER, null)
        set(value) = prefs.edit().putString(KEY_FOLDER, value).apply()

    var dataFileId: String?
        get() = prefs.getString(KEY_DATA_FILE, null)
        set(value) = prefs.edit().putString(KEY_DATA_FILE, value).apply()

    var csvFileId: String?
        get() = prefs.getString(KEY_CSV_FILE, null)
        set(value) = prefs.edit().putString(KEY_CSV_FILE, value).apply()

    val folderUrl: String? get() = folderId?.let(DriveClient::folderLink)

    fun clearCachedIds() {
        prefs.edit()
            .remove(KEY_FOLDER)
            .remove(KEY_DATA_FILE)
            .remove(KEY_CSV_FILE)
            .apply()
    }

    /** Pull newer remote data if any, then push local snapshot + CSV. */
    fun sync(accessToken: String): String {
        val drive = DriveClient(accessToken)
        val folder = folderId?.takeIf { it.isNotBlank() }
            ?: drive.findOrCreateFolder(DriveClient.FOLDER_NAME).also { folderId = it }

        var dataId = dataFileId ?: drive.findFileInFolder(folder, DriveClient.DATA_FILE)
        if (dataId != null) {
            try {
                val remote = org.json.JSONObject(drive.downloadText(dataId))
                if (store.importSnapshot(remote)) {
                    // local replaced from Drive; still push to refresh CSV / ids
                }
            } catch (e: DriveException) {
                if (e.code == 404) {
                    dataId = null
                    dataFileId = null
                } else {
                    throw e
                }
            }
        }

        val snapshot = store.toSnapshotJson().toString(2)
        dataFileId = drive.createOrUpdateText(
            folderId = folder,
            fileId = dataId,
            name = DriveClient.DATA_FILE,
            mimeType = "application/json",
            text = snapshot,
        )

        val csvId = csvFileId ?: drive.findFileInFolder(folder, DriveClient.CSV_FILE)
        csvFileId = drive.createOrUpdateText(
            folderId = folder,
            fileId = csvId,
            name = DriveClient.CSV_FILE,
            mimeType = "text/csv",
            text = store.toCsv(),
        )

        return folder
    }

    companion object {
        private const val PREFS = "drive_sync"
        private const val KEY_FOLDER = "folder_id"
        private const val KEY_DATA_FILE = "data_file_id"
        private const val KEY_CSV_FILE = "csv_file_id"
    }
}
