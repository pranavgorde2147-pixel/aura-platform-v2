package com.aura.core

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri

class AuraSsoProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val ctx = context ?: return MatrixCursor(arrayOf("base_url", "token"))
        val prefs = ctx.getSharedPreferences("aura_core_prefs", Context.MODE_PRIVATE)
        val baseUrl = prefs.getString("base_url", "https://aura-server1a-core.onrender.com")
            ?: "https://aura-server1a-core.onrender.com"
        val token = prefs.getString("token", "") ?: ""
        val cursor = MatrixCursor(arrayOf("base_url", "token"))
        cursor.addRow(arrayOf(baseUrl, token))
        return cursor
    }

    override fun getType(uri: Uri): String = "vnd.android.cursor.item/vnd.aura.core.sso"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
