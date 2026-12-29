package app.momiji.home.media

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import app.momiji.home.data.HomeStore
import java.security.MessageDigest

/** History of actual native Momiji playback, separate from app launches and third-party feeds. */
class WatchHistory(context: Context, name: String = "watch-history.db") : SQLiteOpenHelper(context.applicationContext, name, null, 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE progress (profile TEXT NOT NULL, id TEXT NOT NULL, title TEXT NOT NULL, page TEXT NOT NULL, position INTEGER NOT NULL, duration INTEGER NOT NULL, updated INTEGER NOT NULL, completed INTEGER NOT NULL, PRIMARY KEY(profile,id))")
        db.execSQL("CREATE INDEX recent_progress ON progress(profile,updated DESC)")
        addCinema(db)
    }
    private fun addCinema(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE progress ADD COLUMN meta TEXT")
        db.execSQL("ALTER TABLE progress ADD COLUMN art BLOB")
        db.execSQL("ALTER TABLE progress ADD COLUMN later INTEGER NOT NULL DEFAULT 0")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if (old < 2) addCinema(db)
    }
    fun poster(record: WatchRecord): ByteArray? = readableDatabase.rawQuery(
        "SELECT art FROM progress WHERE profile=? AND id=? AND updated=?",
        arrayOf(record.profileId, record.id, record.updated.toString())).use { c ->
        if (c.moveToFirst() && !c.isNull(0)) c.getBlob(0) else null
    }
    fun list(profileId: String, unfinishedOnly: Boolean = true, limit: Int = 12): List<WatchRecord> {
        val count = limit.coerceIn(1, MAX_RECORDS)
        val result = ArrayList<WatchRecord>(count)
        readableDatabase.query("progress", COLUMNS, "profile=?" + if (unfinishedOnly) " AND completed=0 AND later=0" else "",
            arrayOf(profileId), null, null, RECENT_FIRST, count.toString()).use { cursor ->
            while (cursor.moveToNext()) result.add(record(cursor))
        }
        return result
    }
    fun find(profileId: String, page: String, contentId: String = ""): WatchRecord? = readableDatabase.query("progress",COLUMNS,
        "profile=? AND id=?",arrayOf(profileId,key(page,contentId)),null,null,null,"1").use { if (it.moveToFirst()) record(it) else null }

    // Both the provider and Home write here. Allocate a strictly increasing version inside
    // the SQLite write transaction, even if two saves share a millisecond or the clock moves back.
    private fun nextUpdate(db: SQLiteDatabase, profileId: String): Long {
        val latest = DatabaseUtils.longForQuery(db, "SELECT COALESCE(MAX(updated),0) FROM progress WHERE profile=?",
            arrayOf(profileId))
        return maxOf(System.currentTimeMillis(), latest + 1)
    }

    /** Toggle only the status of the exact row the viewer saw. The bookmark stays intact. */
    fun setCompleted(record: WatchRecord, completed: Boolean): Boolean {
        if (record.later || completed == record.completed || (!completed && !record.canRestore)) return false
        val db = writableDatabase
        db.beginTransaction()
        try {
            val values = ContentValues(2).apply {
                put("completed", if (completed) 1 else 0)
                put("updated", nextUpdate(db, record.profileId))
            }
            val changed = db.update("progress", values, CURRENT_ROW, currentArgs(record))
            db.setTransactionSuccessful()
            return changed == 1
        } finally { db.endTransaction() }
    }

    @Synchronized fun save(profileId: String, title: String, page: String, position: Long, duration: Long,
        ended: Boolean = false, contentId: String = "", legacyUpdated: Long = 0, details: Bundle? = null, later: Boolean = false) {
        require(profileId.matches(Regex("[A-Za-z0-9_-]{1,64}")))
        require(validPage(page)) { "Неподдерживаемая страница" }
        require(if (later) position == 0L && duration == 0L else duration in 1..1_209_600_000L && position in 0..duration)
        // A short first play does not create a card. Rewinding an existing item to the
        // beginning must also remove its old position, otherwise the next open jumps back.
        val progressKey = key(page,contentId)
        val id = if (later) "later-$progressKey" else progressKey
        if (!later && position < 10_000 && !ended) { forget(profileId,page,contentId,legacyUpdated); return }
        val completed=!later && (ended || !resumable(position, duration))
        val values=ContentValues().apply {
            put("profile",profileId); put("id",id); put("title",title.trim().filterNot(Char::isISOControl).take(200).ifBlank { Uri.parse(page).host ?: "Видео" })
            put("page",page); put("position",position); put("duration",duration); put("completed",if (completed) 1 else 0)
            put("later", if (later) 1 else 0)
            CinemaData.write(this, details)
        }
        val db=writableDatabase
        db.beginTransaction()
        try {
            values.put("updated", nextUpdate(db, profileId))
            // Preserve previously stored metadata and artwork on subsequent position-only writes.
            if (!later) {
                val exact = "later-$progressKey"
                val wholePage = "later-" + progressKey.substringBefore(':')
                val saved = arrayOf(profileId, exact, wholePage)
                val promoted = db.query("progress", arrayOf("id","meta","art"),
                    "profile=? AND id IN (?,?) AND later=1", saved, null,null,"length(id) DESC","1").use { row ->
                    if (!row.moveToFirst()) return@use null
                    val chosen = row.getString(0)
                    if (chosen != exact) {
                        val info = CinemaData.read(row.getString(1))
                        val now = CinemaData.read(values.getAsString("meta"))
                        if (info.episode != 0 && (info.episode != now.episode || info.season != now.season ||
                            !info.series.equals(now.series, true))) return@use null
                    }
                    if (!values.containsKey("meta") && !row.isNull(1)) values.put("meta", row.getString(1))
                    if (!values.containsKey("art") && !row.isNull(2)) values.put("art", row.getBlob(2))
                    chosen
                }
                if (promoted != null) db.delete("progress","profile=? AND id=?",arrayOf(profileId,promoted))
            }
            if (db.update("progress", values, "profile=? AND id=?", arrayOf(profileId,id)) == 0)
                db.insertOrThrow("progress", null, values)
            if (!later && contentId.isNotEmpty()) removeLegacy(db, profileId, page, legacyUpdated)
            db.execSQL("DELETE FROM progress WHERE rowid IN (SELECT rowid FROM progress WHERE profile=? " +
                "ORDER BY $RECENT_FIRST LIMIT -1 OFFSET $MAX_RECORDS)", arrayOf(profileId))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    // A pre-upgrade page-only record is retired only after a matching playback. Do not
    // delete a newer record written in the meantime by another version of Browser.
    private fun removeLegacy(db: SQLiteDatabase, profileId: String, page: String, updated: Long) {
        if (updated > 0) db.delete("progress", "profile=? AND id=? AND updated=?",
            arrayOf(profileId, key(page), updated.toString()))
    }
    fun forget(profileId: String, page: String, contentId: String, legacyUpdated: Long) {
        remove(profileId, key(page,contentId))
        if (contentId.isNotEmpty()) removeLegacy(writableDatabase, profileId, page, legacyUpdated)
    }
    private fun currentArgs(record: WatchRecord) = arrayOf(record.profileId, record.id, record.updated.toString(),
        if (record.completed) "1" else "0", record.position.toString(), record.duration.toString(), record.page, record.title)
    fun removeIfCurrent(record: WatchRecord): Boolean =
        writableDatabase.delete("progress", CURRENT_ROW, currentArgs(record)) == 1
    fun remove(profileId: String, id: String) { writableDatabase.delete("progress","profile=? AND id=?",arrayOf(profileId,id)) }
    fun clear(profileId: String) { writableDatabase.delete("progress","profile=?",arrayOf(profileId)) }
    private fun record(c: Cursor) = WatchRecord(c.getString(0), c.getString(1), c.getString(2), c.getString(3),
        c.getLong(4), c.getLong(5), c.getLong(6), c.getInt(7) != 0, CinemaData.read(c.getString(8)),
        c.getInt(9) > 0, c.getInt(10) != 0)
    companion object {
        private val COLUMNS = arrayOf("id", "profile", "title", "page", "position", "duration", "updated", "completed",
            "meta", "length(art)", "later")
        private const val CURRENT_ROW = "profile=? AND id=? AND updated=? AND completed=? AND position=? AND duration=? AND page=? AND title=?"
        private const val MAX_RECORDS = 200
        // Preserve the index order for legacy timestamp ties, both when listing and pruning.
        private const val RECENT_FIRST = "updated DESC, rowid ASC"
        fun validPage(page: String): Boolean = runCatching {
            val uri=Uri.parse(page)
            page.length in 1..8192 && page.none(Char::isISOControl) && uri.scheme in setOf("http","https") && !uri.host.isNullOrBlank() && uri.userInfo == null
        }.getOrDefault(false)
        // SQLite already keys by (profile, id). Keep the exact old id for page-only rows.
        private fun key(page: String, contentId: String = ""): String {
            require(contentId.isEmpty() || contentId.matches(Regex("[0-9a-f]{64}")))
            val hash = MessageDigest.getInstance("SHA-256").digest(page.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
            return if (contentId.isEmpty()) hash else "$hash:$contentId"
        }
    }
}

/** Signature permission plus package allowlist: only our browser can exchange playback progress. */
class HomeHistoryProvider : ContentProvider() {
    private lateinit var store: HomeStore
    private lateinit var history: WatchHistory
    override fun onCreate(): Boolean {
        val app=context ?: return false; store=HomeStore(app); history=WatchHistory(app); return true
    }
    private fun enforceClient() {
        val app=context ?: throw SecurityException("No context")
        val uid=Binder.getCallingUid()
        if (uid == Process.myUid()) return
        app.enforceCallingOrSelfPermission("app.momiji.permission.HOME_HISTORY","Momiji signature required")
        val packages=app.packageManager.getPackagesForUid(uid).orEmpty()
        if ("app.momiji.tv" !in packages || app.packageManager.checkSignatures(uid,Process.myUid()) != PackageManager.SIGNATURE_MATCH)
            throw SecurityException("Only Momiji Browser can access playback history")
    }
    @Synchronized override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        enforceClient()
        if (method == "profile") return Bundle().apply {
            val active=store.activeProfile(); putString("id",active.id); putString("name",active.name); putInt("protocol",1)
        }
        val data=extras ?: throw IllegalArgumentException("Missing data")
        val profile=data.getString("profile").orEmpty()
        require(store.profiles().any { it.id == profile }) { "Профиль удалён" }
        val page=data.getString("page").orEmpty(); require(WatchHistory.validPage(page))
        val contentId=data.getString("contentId").orEmpty()
        val legacyUpdated=data.getLong("legacyUpdated",0)
        return when (method) {
            "launch" -> Bundle().apply {
                putBoolean("ok", store.activeProfile().id == profile &&
                    CinemaLaunch.accept(data.getString("ticket"), profile, page, contentId))
            }
            "later" -> {
                require(store.activeProfile().id == profile)
                history.save(profile, data.getString("title").orEmpty(), page, 0, 0, contentId = contentId,
                    details = data.getBundle("details"), later = true)
                if (store.profiles().none { it.id == profile }) { history.clear(profile); throw IllegalArgumentException("Профиль удалён") }
                Bundle().apply { putBoolean("ok",true) }
            }
            "lookup" -> Bundle().apply {
                val exact=history.find(profile,page,contentId)
                val legacy=if (contentId.isNotEmpty() && exact == null) history.find(profile,page) else null
                (exact ?: legacy)?.let {
                    putLong("position",if (it.completed) 0 else it.position); putLong("duration",it.duration)
                    if (legacy != null) putLong("legacyUpdated",it.updated)
                }
            }
            "progress" -> {
                history.save(profile,data.getString("title").orEmpty(),page,data.getLong("position"),data.getLong("duration"),
                    data.getBoolean("ended"),contentId,legacyUpdated,data.getBundle("details"))
                if (store.profiles().none { it.id == profile }) { history.clear(profile); throw IllegalArgumentException("Профиль удалён") }
                Bundle().apply { putBoolean("ok",true) }
            }
            "forget" -> { history.forget(profile,page,contentId,legacyUpdated); Bundle().apply { putBoolean("ok",true) } }
            else -> throw IllegalArgumentException("Unknown method")
        }
    }
    override fun getType(uri: Uri): String { enforceClient(); return "vnd.android.cursor.item/vnd.momiji.progress" }
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? { enforceClient(); throw UnsupportedOperationException("Use versioned call API") }
    override fun insert(uri: Uri, values: ContentValues?): Uri? { enforceClient(); throw UnsupportedOperationException() }
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int { enforceClient(); throw UnsupportedOperationException() }
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int { enforceClient(); throw UnsupportedOperationException() }
}
