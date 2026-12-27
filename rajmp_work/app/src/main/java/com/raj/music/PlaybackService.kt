package com.raj.music

import android.content.Intent
import androidx.media3.common.Player
import kotlinx.coroutines.*
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()
        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(attrs, true)      // pauses for calls / focus loss
            .setHandleAudioBecomingNoisy(true)    // pauses when headphones unplug
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        session = MediaSession.Builder(this, player).build()
        val prefs = getSharedPreferences("resume", MODE_PRIVATE)
        scope.launch {
            val saved = prefs.getString("ids", "")!!.split(",").mapNotNull { it.toLongOrNull() }
            val tracks = saved.mapNotNull { Db.get(this@PlaybackService).get(it) }.filter { it.playable != null }
            if (tracks.isNotEmpty() && player.mediaItemCount == 0) {
                val index = tracks.indexOfFirst { it.id.toString() == prefs.getString("current", "") }
                player.setMediaItems(tracks.map(::item), index.coerceAtLeast(0),
                    if (index < 0) 0L else prefs.getLong("position", 0))
                player.prepare()
            }
            player.addListener(object : Player.Listener {
                override fun onEvents(p: Player, events: Player.Events) = save(p)
            })
            var last = ""
            while (isActive) {
                val id = player.currentMediaItem?.mediaId ?: ""
                if (player.isPlaying) {
                    save(player)
                    if (id != last) {
                        id.toLongOrNull()?.let { Db.get(this@PlaybackService).played(it, System.currentTimeMillis()) }
                        last = id
                    }
                }
                delay(5000)
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private fun save(p: Player) {
        if (p.mediaItemCount == 0) return
        getSharedPreferences("resume", MODE_PRIVATE).edit()
            .putString("ids", (0 until p.mediaItemCount).joinToString(",") { p.getMediaItemAt(it).mediaId })
            .putString("current", p.currentMediaItem?.mediaId)
            .putLong("position", p.currentPosition).apply()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player ?: return
        if (!p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        session?.run { player.release(); release() }
        session = null
        super.onDestroy()
    }
}
