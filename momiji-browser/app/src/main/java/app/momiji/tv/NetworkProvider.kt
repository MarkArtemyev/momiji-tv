package app.momiji.tv

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.ParcelFileDescriptor
import java.io.File

/** Configuration only, restricted to the companion signed with the same certificate. */
class NetworkProvider: ContentProvider() {
    override fun onCreate()=true
    private fun authorize() {
        val app=context ?: error("No context")
        val packages=app.packageManager.getPackagesForUid(Binder.getCallingUid()).orEmpty()
        check("app.momiji.home" in packages || Binder.getCallingUid()==android.os.Process.myUid()) { "Unknown companion" }
    }
    override fun call(method: String,arg: String?,extras: Bundle?): Bundle {
        authorize(); require(method=="status")
        val app=context!!; val prefs=ProtectionPreferences(app); val config=prefs.config()
        return Bundle().apply {
            putInt("protocol",1); putString("mode",config.mode); putString("dns",config.dns)
            putString("socksHost",config.socksHost); putInt("socksPort",config.socksPort)
            putString("scope",config.scope)
            putStringArrayList("directHosts",ArrayList(config.directHosts))
            if(config.mode=="WIREGUARD") {
                NetworkRoute.configure(config)
                putInt("wirePort",checkNotNull(NetworkRoute.endpoint(true)).port)
            }
            putBoolean("adblock",Store(app).adBlock); putStringArrayList("allowedHosts",ArrayList(prefs.allowedHosts))
            putLong("dnsVersion",File(app.filesDir,"dns-table.bin.gz").lastModified())
        }
    }
    override fun openFile(uri: Uri,mode: String): ParcelFileDescriptor {
        authorize(); require(uri.path=="/domains" && mode=="r")
        return ParcelFileDescriptor.open(File(context!!.filesDir,"dns-table.bin.gz"),ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun query(uri: Uri,projection: Array<out String>?,selection: String?,selectionArgs: Array<out String>?,sortOrder: String?): Cursor?=null
    override fun getType(uri: Uri): String?=null
    override fun insert(uri: Uri,values: ContentValues?): Uri?=null
    override fun delete(uri: Uri,selection: String?,selectionArgs: Array<out String>?)=0
    override fun update(uri: Uri,values: ContentValues?,selection: String?,selectionArgs: Array<out String>?)=0
}
