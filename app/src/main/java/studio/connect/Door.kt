package studio.connect

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.ParcelFileDescriptor
import java.io.FileNotFoundException

/** [BARU] The only way in. It is open to Android's eyes, but every call is checked in code against the one name and certificate in [Peer]. */
abstract class Door : ContentProvider() {
    protected abstract fun link(): Link

    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val uid = Binder.getCallingUid(); val who = callingPackage
        // From here on this app acts for itself, with its own rights.
        val token = Binder.clearCallingIdentity()
        try { return link().incoming(who, uid, method, extras?.getString("j"))?.let { r -> Bundle().apply { putString("j", r.toString()) } } }
        finally { Binder.restoreCallingIdentity(token) }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val uid = Binder.getCallingUid(); val who = callingPackage
        val token = Binder.clearCallingIdentity()
        try {
            val f = (if (mode == "r") link().outgoing(who, uid, uri.pathSegments) else null) ?: throw FileNotFoundException("Nothing here")
            return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        } finally { Binder.restoreCallingIdentity(token) }
    }

    override fun getType(uri: Uri): String? = null
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun insert(uri: Uri, v: ContentValues?): Uri? = null
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
}
