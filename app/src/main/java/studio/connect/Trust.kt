package studio.connect

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager

/** [BARU] The one app each side talks to. The two are signed with different keys, so Android's signature permissions cannot be used; instead the name and the certificate are fixed here. */
class Peer(val name: String, private val cert: String) {
    fun authority(pkg: String) = "$pkg.connect"

    enum class Seen { NONE, STRANGER, OLD, READY }
    data class Found(val seen: Seen, val pkg: String = "", val version: String = "", val code: Long = 0)

    /** Test builds of both apps, signed with the same test key, may meet as well. A release build never accepts that. */
    private fun names(c: Context) = if (testing(c)) listOf(name, "$name.debug") else listOf(name)

    fun find(c: Context): Found {
        var out = Found(Seen.NONE)
        for (n in names(c)) {
            val info = try { c.packageManager.getPackageInfo(n, 0) } catch (e: PackageManager.NameNotFoundException) { continue }
            @Suppress("DEPRECATION") val code = info.longVersionCode
            val seen = if (!trusted(c, n)) Seen.STRANGER else if (c.packageManager.resolveContentProvider(authority(n), 0)?.packageName != n) Seen.OLD else Seen.READY
            val f = Found(seen, n, info.versionName.orEmpty(), code)
            if (seen == Seen.READY) return f
            if (seen > out.seen) out = f
        }
        return out
    }

    fun trusted(c: Context, pkg: String): Boolean = pkg in names(c) && try {
        c.packageManager.hasSigningCertificate(pkg, bytes(cert), PackageManager.CERT_INPUT_SHA256) ||
            testing(c) && c.packageManager.checkSignatures(c.packageName, pkg) == PackageManager.SIGNATURE_MATCH
    } catch (e: RuntimeException) { false }

    /** Both the name Android checked and every name of the calling user id must be right. */
    fun calls(c: Context, caller: String?, uid: Int): Boolean =
        caller != null && c.packageManager.getPackagesForUid(uid)?.toList() == listOf(caller) && trusted(c, caller)

    companion object {
        val HOME = Peer("my.iconora.app", "e9ff4ef1b130df6b56e9568d947ad9685446691bda0a0a187653be2eac842caa")
        val LOCK = Peer("com.lockstudio.depth", "f8c2aae472beae76f79146f7bbadebafc17eee4659dfd315233fc481132bae99")
        fun of(s: Side) = if (s == Side.HOME) HOME else LOCK
        private fun testing(c: Context) = c.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        private fun bytes(hex: String) = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
}
