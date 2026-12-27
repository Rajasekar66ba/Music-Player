package com.raj.music

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity
data class Track(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val list: String, val title: String, val artist: String = "", val album: String = "",
    val uri: String? = null, val licence: String = "", val fav: Boolean = false, val played: Long = 0,
    val offline: String? = null, val source: String = "",
    val art: String = ""
) { val playable get() = offline ?: uri }

@Entity data class Playlist(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String)
@Entity data class Entry(@PrimaryKey(autoGenerate = true) val id: Long = 0, val playlist: Long, val track: Long, val pos: Long)
data class Item(@Embedded val track: Track, val entry: Long, val pos: Long)

@Dao
interface Tracks {
    @Query("SELECT * FROM Track ORDER BY list, id") fun all(): Flow<List<Track>>
    @Query("SELECT * FROM Track WHERE uri IS NULL OR (licence != '' AND source = '')") suspend fun unmatched(): List<Track>
    @Query("SELECT * FROM Track WHERE id = :id") suspend fun get(id: Long): Track?
    @Query("SELECT uri FROM Track WHERE list = 'Local' AND uri IS NOT NULL") suspend fun localUris(): List<String>
    @Insert suspend fun add(t: List<Track>)
    @Query("UPDATE Track SET uri = :uri, licence = :licence, source = :source WHERE id = :id") suspend fun match(id: Long, uri: String, licence: String, source: String)
    @Query("UPDATE Track SET offline = :path WHERE id = :id") suspend fun setOffline(id: Long, path: String)
    @Query("UPDATE Track SET fav = NOT fav WHERE id = :id") suspend fun toggleFav(id: Long)
    @Query("UPDATE Track SET played = :time WHERE id = :id") suspend fun played(id: Long, time: Long)
    @Delete suspend fun delete(t: Track)
    @Query("SELECT * FROM Track WHERE list = 'Online' AND uri = :uri LIMIT 1") suspend fun online(uri: String): Track?
    @Insert suspend fun insert(t: Track): Long
    @Query("SELECT * FROM Playlist ORDER BY id") fun playlists(): Flow<List<Playlist>>
    @Query("SELECT Track.*, Entry.id AS entry, Entry.pos AS pos FROM Entry JOIN Track ON Track.id = Entry.track WHERE Entry.playlist = :id ORDER BY Entry.pos") fun items(id: Long): Flow<List<Item>>
    @Insert suspend fun create(p: Playlist)
    @Update suspend fun rename(p: Playlist)
    @Delete suspend fun remove(p: Playlist)
    @Query("DELETE FROM Entry WHERE playlist = :id") suspend fun clear(id: Long)
    @Insert suspend fun addEntry(e: Entry)
    @Query("DELETE FROM Entry WHERE id = :id") suspend fun removeEntry(id: Long)
    @Query("UPDATE Entry SET pos = :pos WHERE id = :id") suspend fun move(id: Long, pos: Long)
}

@Database(entities = [Track::class, Playlist::class, Entry::class], version = 3, exportSchema = false)
abstract class Db : RoomDatabase() {
    abstract fun tracks(): Tracks
    companion object {
        private val v2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE Track ADD COLUMN offline TEXT")
                db.execSQL("ALTER TABLE Track ADD COLUMN source TEXT NOT NULL DEFAULT ''")
                db.execSQL("UPDATE Track SET offline = uri, uri = NULL WHERE uri LIKE 'file:%' AND licence != ''")
            }
        }
        private val v3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE Track ADD COLUMN art TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE TABLE IF NOT EXISTS Playlist (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL)")
                db.execSQL("CREATE TABLE IF NOT EXISTS Entry (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, playlist INTEGER NOT NULL, track INTEGER NOT NULL, pos INTEGER NOT NULL)")
            }
        }
        private var db: Db? = null
        fun get(c: Context): Tracks = (db ?: synchronized(this) {
            db ?: Room.databaseBuilder(c.applicationContext, Db::class.java, "raj.db").addMigrations(v2, v3).build().also { db = it }
        }).tracks()
    }
}

fun item(t: Track) = androidx.media3.common.MediaItem.Builder()
    .setMediaId(t.id.toString()).setUri(t.playable)
    .setMediaMetadata(androidx.media3.common.MediaMetadata.Builder().setTitle(t.title).setArtist(t.artist)
        .setArtworkUri(t.art.takeIf { it.isNotEmpty() }?.let(android.net.Uri::parse)).build())
    .build()
