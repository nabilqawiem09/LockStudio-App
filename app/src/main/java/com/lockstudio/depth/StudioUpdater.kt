package com.lockstudio.depth

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.text.InputType
import android.util.Base64
import android.widget.EditText
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// [BARU] Release transport contract, shared with JVM regression tests.
internal object StudioUpdatePolicy {
    const val API="https://api.github.com/repos/nabilqawiem09/LockStudio-App"
    const val RELEASE="https://github.com/nabilqawiem09/LockStudio-App/releases/latest"
    const val MAX_APK=256L*1024*1024 // [BARU] Bundled vision models exceed the old 100 MiB cap.
    fun acceptsAsset(name:String,version:String)=name=="app-debug.apk"||name=="LockStudio-V${version}-FINAL.apk"
    fun acceptsSize(size:Long)=size in 1L..MAX_APK
}

// [BARU] User-initiated, authenticated in-app updates. Never embed a GitHub token,
// install in the background, bypass Android authentication, or accept another signer.
internal object StudioUpdater {
    private const val API=StudioUpdatePolicy.API // [BARU] The private repository that holds the releases.
    private const val RELEASE=StudioUpdatePolicy.RELEASE
    private const val ALIAS="lockstudio_update_access"
    private const val MAX_APK=StudioUpdatePolicy.MAX_APK
    private data class Release(val code:Long,val version:String,val asset:Long,val size:Long,val sha:String,val stable:Boolean)
    private class UpdateError(val reason:String):Exception()
    private fun t(c:Context,ms:String,en:String)=if(StudioLocale.ms(c))ms else en
    private fun prefs(c:Context)=c.getSharedPreferences("update_access",Context.MODE_PRIVATE)
    private fun key():SecretKey {
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (ks.getKey(ALIAS,null) as? SecretKey)?.let{return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
            init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    private fun saveToken(c:Context,token:String){
        if(token.isBlank()){prefs(c).edit().clear().apply();return}
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        val bytes=cipher.iv+cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        prefs(c).edit().putString("encrypted",Base64.encodeToString(bytes,Base64.NO_WRAP)).apply()
    }
    private fun token(c:Context):String=runCatching{
        val data=Base64.decode(prefs(c).getString("encrypted","").orEmpty(),Base64.NO_WRAP)
        if(data.size<=12)return@runCatching ""
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,data.copyOfRange(0,12)))
        cipher.doFinal(data.copyOfRange(12,data.size)).toString(Charsets.UTF_8)
    }.getOrDefault("")
    private fun request(url:String,auth:String,accept:String):HttpURLConnection{
        var target=URL(url)
        repeat(5){
            val host=target.host.lowercase(java.util.Locale.ROOT)
            if(target.protocol!="https"||target.userInfo!=null||target.port !in listOf(-1,443)||
                !(host=="api.github.com"||host=="github.com"||host.endsWith(".githubusercontent.com")))throw UpdateError("host")
            val con=(target.openConnection() as HttpURLConnection).apply{
                instanceFollowRedirects=false;connectTimeout=15000;readTimeout=30000
                setRequestProperty("User-Agent","LockStudio-Updater")
                setRequestProperty("Accept",accept)
                // Authorization only goes to GitHub's API, not the signed asset redirect.
                if(host=="api.github.com"&&auth.isNotBlank())setRequestProperty("Authorization","Bearer "+auth)
            }
            val status=con.responseCode
            if(status in 300..399){
                val dest=con.getHeaderField("Location");con.disconnect()
                target=URL(target,dest?:throw UpdateError("network"))
            }else if(status==200)return con
            else{con.disconnect();throw UpdateError(if(status in listOf(401,403,404))"access" else "network")}
        }
        throw UpdateError("network")
    }
    private fun latest(c:Context):Release{
        val con=request("$API/releases/latest",token(c),"application/vnd.github+json")
        val json=try{
            val bytes=con.inputStream.use{input->
                val out=java.io.ByteArrayOutputStream();val buf=ByteArray(8192)
                while(true){val n=input.read(buf);if(n<0)break;out.write(buf,0,n);if(out.size()>1024*1024)throw UpdateError("metadata")}
                out.toByteArray()
            }
            JSONObject(bytes.toString(Charsets.UTF_8))
        }finally{con.disconnect()}
        val body=json.optString("body")
        fun field(name:String)=body.lineSequence().firstOrNull{it.startsWith("$name: ")}?.substringAfter(": ")?.trim().orEmpty()
        val code=field("VersionCode").toLongOrNull()?:throw UpdateError("metadata")
        val version=field("VersionName").takeIf{it.isNotBlank()&&it.length<=40}?:throw UpdateError("metadata")
        val sha=field("APK SHA256").lowercase(java.util.Locale.ROOT)
        if(!sha.matches(Regex("[0-9a-f]{64}")))throw UpdateError("metadata")
        val assets=json.getJSONArray("assets")
        for(i in 0 until assets.length()){
            val a=assets.getJSONObject(i)
            if(!StudioUpdatePolicy.acceptsAsset(a.optString("name"),version)||a.optString("state")!="uploaded")continue // [BARU]
            val size=a.optLong("size")
            val digest=a.optString("digest")
            if(!StudioUpdatePolicy.acceptsSize(size)||a.optLong("id")<=0||
                (digest.isNotBlank()&&digest!="null"&&digest!="sha256:$sha"))throw UpdateError("metadata")
            return Release(code,version,a.getLong("id"),size,sha,field("Signing mode")=="stable")
        }
        throw UpdateError("metadata")
    }
    @Suppress("DEPRECATION")
    private fun installed(c:Context)=c.packageManager.getPackageInfo(c.packageName,PackageManager.GET_SIGNING_CERTIFICATES)
    private fun signatures(info:PackageInfo)=info.signingInfo?.apkContentsSigners?.map{it.toByteArray().toList()}?.toSet().orEmpty()
    private fun hash(file:File):String{
        val md=MessageDigest.getInstance("SHA-256")
        file.inputStream().use{input->val b=ByteArray(65536);while(true){val n=input.read(b);if(n<0)break;md.update(b,0,n)}}
        return md.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    @Suppress("DEPRECATION")
    private fun verify(c:Context,file:File,release:Release){
        if(file.length()!=release.size||hash(file)!=release.sha)throw UpdateError("integrity")
        val current=installed(c)
        val apk=c.packageManager.getPackageArchiveInfo(file.absolutePath,PackageManager.GET_SIGNING_CERTIFICATES)?:throw UpdateError("integrity")
        if(apk.packageName!=c.packageName||apk.longVersionCode!=release.code||apk.longVersionCode<=current.longVersionCode)
            throw UpdateError("integrity")
        val signer=signatures(current)
        if(signer.isEmpty()||signer!=signatures(apk))throw UpdateError("signer")
    }
    private fun message(c:Context,e:Throwable)=when((e as? UpdateError)?.reason){
        "access"->t(c,"Akses GitHub diperlukan atau token telah tamat. Semak akses baca repositori.","GitHub access is required or expired. Check the read-only repository token.")
        "metadata"->t(c,"Maklumat kemas kini belum tersedia atau tidak lengkap.","Update metadata is not available or is incomplete.")
        "signer"->t(c,"Tandatangan APK tidak sama. Pemasangan disekat untuk melindungi data. Kunci signing yang sama diperlukan.","APK signing certificate differs. Installation blocked to protect data. The same signing key is required.")
        "integrity","host"->t(c,"Pengesahan fail gagal. APK tidak dipasang.","File verification failed. APK was not installed.")
        else->t(c,"Sambungan gagal. Cuba semula.","Connection failed. Try again.")
    }
    private fun browser(a:Activity,url:String){runCatching{a.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)))}}
    private fun usable(a:Activity)=!a.isFinishing&&!a.isDestroyed&&LockNotificationService.unlocked(a)
    fun show(a:Activity){
        if(!usable(a))return
        val current=installed(a)
        val text=t(a,"Versi dipasang: ","Installed version: ")+current.versionName+
            "\n\n"+t(a,"Semak dan pasang APK daripada GitHub. Repo private memerlukan akses baca sahaja. Android akan meminta pengesahan pemasangan.",
                "Check and install APKs from GitHub. A private repository needs read-only access. Android will request installation confirmation.")
        AlertDialog.Builder(a).setTitle(t(a,"Kemas kini LockStudio","LockStudio update")).setMessage(text)
            .setPositiveButton(t(a,"Semak kemas kini","Check for update")){_,_->check(a)}
            .setNeutralButton(t(a,"Akses GitHub","GitHub access")){_,_->access(a)}
            .setNegativeButton(t(a,"GitHub Releases","GitHub Releases")){_,_->browser(a,RELEASE)}.show()
    }
    private fun access(a:Activity){
        val input=EditText(a).apply{
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint=t(a,"Token baca sahaja","Read-only token")
            setSingleLine(true)
        }
        AlertDialog.Builder(a).setTitle(t(a,"Akses repo private","Private repository access"))
            .setMessage(t(a,"Cipta fine-grained token semasa log masuk sebagai nabilqawiem09, untuk repo LockStudio-App sahaja, Contents: Read-only. Tampal di sini, bukan dalam chat. Token disimpan dengan Android Keystore.",
                "Create a fine-grained token while signed in as nabilqawiem09, for the LockStudio-App repository only, Contents: Read-only. Paste here, not in chat. Stored encrypted with Android Keystore."))
            .setView(input)
            .setPositiveButton(t(a,"Simpan","Save")){_,_->
                val value=input.text.toString().trim()
                if(value.isBlank()||!runCatching{saveToken(a,value)}.isSuccess)
                    Toast.makeText(a,t(a,"Token tidak disimpan","Token not saved"),Toast.LENGTH_SHORT).show()
                else check(a)
                input.text.clear()
            }
            .setNeutralButton(t(a,"Cipta token","Create token")){_,_->browser(a,"https://github.com/settings/personal-access-tokens/new")}
            .setNegativeButton(t(a,"Padam akses","Remove access")){_,_->saveToken(a,"")}.show()
    }
    private fun check(a:Activity){
        if(!usable(a))return
        val progress=AlertDialog.Builder(a).setMessage(t(a,"Menyemak versi terkini…","Checking latest version…")).setCancelable(false).show()
        Thread{
            val result=runCatching{latest(a.applicationContext)}
            a.runOnUiThread{
                progress.dismiss();if(!usable(a))return@runOnUiThread
                result.fold(onSuccess={r->
                    if(r.code<=installed(a).longVersionCode){
                        AlertDialog.Builder(a).setMessage(t(a,"Versi kau sudah terkini.","You are up to date.")).setPositiveButton(android.R.string.ok,null).show()
                    }else{
                        val note=if(r.stable)"" else "\n\n"+t(a,"Build debug: tandatangan mesti sepadan.","Debug build: signing certificate must match.")
                        AlertDialog.Builder(a).setTitle(t(a,"Versi baharu ","New version ")+r.version)
                            .setMessage(t(a,"Saiz: ","Size: ")+String.format(java.util.Locale.ROOT,"%.2f MB",r.size/1000000.0)+note)
                            .setPositiveButton(t(a,"Muat turun & pasang","Download & install")){_,_->download(a,r)}
                            .setNegativeButton(android.R.string.cancel,null).show()
                    }
                },onFailure={e->
                    AlertDialog.Builder(a).setMessage(message(a,e))
                        .setPositiveButton(android.R.string.ok,null)
                        .setNeutralButton(t(a,"Akses GitHub","GitHub access")){_,_->access(a)}
                        .setNegativeButton("GitHub Releases"){_,_->browser(a,RELEASE)}.show()
                })
            }
        }.start()
    }
    private fun download(a:Activity,r:Release){
        if(!usable(a))return
        if(!a.packageManager.canRequestPackageInstalls()){
            AlertDialog.Builder(a).setMessage(t(a,"Benarkan pemasangan daripada LockStudio dalam tetapan Android, kemudian semak kemas kini sekali lagi.","Allow installs from LockStudio in Android settings, then check for updates again."))
                .setPositiveButton(t(a,"Buka tetapan","Open settings")){_,_->runCatching{a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+a.packageName)))}}
                .setNegativeButton(android.R.string.cancel,null).show();return
        }
        val progress=AlertDialog.Builder(a).setMessage(t(a,"Memuat turun dan mengesahkan APK…","Downloading and verifying APK…")).setCancelable(false).show()
        Thread{
            val c=a.applicationContext
            val tmp=File(c.cacheDir,"lockstudio-download.apk")
            val dest=File(c.cacheDir,"lockstudio-update.apk")
            val result=runCatching{
                val con=request("$API/releases/assets/${r.asset}",token(c),"application/octet-stream")
                try{con.inputStream.use{input->tmp.outputStream().use{out->
                    val buf=ByteArray(65536);var total=0L
                    while(true){val n=input.read(buf);if(n<0)break;total+=n;if(total>r.size||total>MAX_APK)throw UpdateError("integrity");out.write(buf,0,n)}
                }}}finally{con.disconnect()}
                verify(c,tmp,r)
                check(IntelligentStudio.checkpoint(c)){"Unable to save clock settings checkpoint"} // [BARU]
                if(dest.exists()&&!dest.delete())throw UpdateError("integrity")
                if(!tmp.renameTo(dest))throw UpdateError("integrity")
            }
            tmp.delete()
            a.runOnUiThread{
                progress.dismiss();if(!usable(a)){dest.delete();return@runOnUiThread}
                result.fold(onSuccess={
                    val uri=Uri.parse("content://"+a.packageName+".updates/lockstudio-update.apk")
                    try{a.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))}
                    catch(_:Exception){Toast.makeText(a,t(a,"Installer Android tidak tersedia.","Android installer unavailable."),Toast.LENGTH_LONG).show()}
                },onFailure={e->dest.delete();AlertDialog.Builder(a).setMessage(message(a,e)).setPositiveButton(android.R.string.ok,null).show()})
            }
        }.start()
    }
}
