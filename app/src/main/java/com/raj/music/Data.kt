package com.raj.music

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity
data class Track(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val list: String, val title: String, val artist: String = "", val album: String = "",
    val uri: String? = null, val licence: String = "", val fav: Boolean = false, val played: Long = 0,
    val offline: String? = null, val source: String = ""
) { val playable get() = offline ?: uri }

@Dao
interface Tracks {
    @Query("SELECT * FROM Track ORDER BY list, id") fun all(): Flow<List<Track>>
    @Query("SELECT * FROM Track WHERE uri IS NULL OR (licence != '' AND source = '')") suspend fun unmatched(): List<Track>
    @Query("SELECT * FROM Track WHERE id = :id") suspend fun get(id: Long): Track?
    @Insert suspend fun add(t: List<Track>)
    @Query("UPDATE Track SET uri = :uri, licence = :licence, source = :source WHERE id = :id") suspend fun match(id: Long, uri: String, licence: String, source: String)
    @Query("UPDATE Track SET offline = :path WHERE id = :id") suspend fun setOffline(id: Long, path: String)
    @Query("UPDATE Track SET fav = NOT fav WHERE id = :id") suspend fun toggleFav(id: Long)
    @Query("UPDATE Track SET played = :time WHERE id = :id") suspend fun played(id: Long, time: Long)
    @Delete suspend fun delete(t: Track)
}

@Database(entities = [Track::class], version = 2, exportSchema = false)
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
        private var db: Db? = null
        fun get(c: Context): Tracks = (db ?: synchronized(this) {
            db ?: Room.databaseBuilder(c.applicationContext, Db::class.java, "raj.db").addMigrations(v2).build().also { db = it }
        }).tracks()
    }
}

fun item(t: Track) = androidx.media3.common.MediaItem.Builder()
    .setMediaId(t.id.toString()).setUri(t.playable)
    .setMediaMetadata(androidx.media3.common.MediaMetadata.Builder().setTitle(t.title).setArtist(t.artist).build())
    .build()
