package org.caojun.shizuku

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.util.Log

/**
 * 接收 shell 进程推来的 bridge binder。
 *
 * 只有 shell (UID 2000) 或 root (UID 0) 能写入，避免任意 App 伪造 binder。
 */
class ShellBridgeProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != ShellBridgeHolder.METHOD_SEND_BINDER) {
            return null
        }

        val callingUid = Binder.getCallingUid()
        if (callingUid != SHELL_UID && callingUid != ROOT_UID) {
            Log.w(TAG, "reject binder from uid=$callingUid")
            return null
        }

        val binder = extras?.getBinder(ShellBridgeHolder.KEY_BINDER)
        if (binder == null) {
            Log.w(TAG, "sendBinder without binder extra")
            return null
        }

        ShellBridgeHolder.onBinderReceived(binder)
        return null
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    private companion object {
        const val TAG = "ShellBridge"
        const val SHELL_UID = 2000
        const val ROOT_UID = 0
    }
}
