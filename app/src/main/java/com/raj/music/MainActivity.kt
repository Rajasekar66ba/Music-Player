package com.raj.music

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import com.google.common.util.concurrent.ListenableFuture

private var refreshing = false
private var again = false
private var lastRefresh = 0L
private val saving = mutableSetOf<Long>()

class MainActivity : ComponentActivity() {
    private var future: ListenableFuture<MediaController>? = null
    private var player by mutableStateOf<MediaController?>(null)

    override fun onStart() {
        super.onStart()
        if (System.currentTimeMillis() - lastRefresh > 60_000) {
            lastRefresh = System.currentTimeMillis()
            refresh()
        }
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val f = MediaController.Builder(this, token).buildAsync()
        future = f
        f.addListener({ if (!f.isCancelled) player = f.get() }, mainExecutor)
    }

    override fun onStop() {
        player = null
        future?.let { MediaController.releaseFuture(it) }
        super.onStop()
    }

    private val dao by lazy { Db.get(this) }
    private var status by mutableStateOf("")

    private fun io(block: suspend () -> Unit) = lifecycleScope.launch(Dispatchers.IO) { block() }

    /** Re-checks unmatched playlist tracks. Saved data is never erased on failure. */
    private fun refresh() {
        val key = getSharedPreferences("settings", MODE_PRIVATE).getString("jamendo", "")!!
        if (key.isBlank()) return
        if (refreshing) { again = true; return }
        refreshing = true
        status = "Matching..."
        lifecycleScope.launch {
            status = runCatching {
                withContext(Dispatchers.IO) {
                    dao.unmatched().forEach { t ->
                        findFree(t, key)?.let { dao.match(t.id, it.stream, it.licence, it.source) }
                        delay(500)
                    }
                }
                "Refreshed " + java.text.DateFormat.getDateTimeInstance().format(java.util.Date())
            }.getOrElse { "Refresh failed: " + (it.message ?: "check connection") }
            refreshing = false
            if (again) { again = false; refresh() }
        }
    }


    /** Downloads only when Jamendo marks the track as downloadable. */
    private fun saveOffline(t: Track) {
        val key = getSharedPreferences("settings", MODE_PRIVATE).getString("jamendo", "")!!
        if (!saving.add(t.id)) return
        status = "Saving..."
        lifecycleScope.launch {
            status = withContext(Dispatchers.IO) {
                runCatching {
                    val url = findFree(t, key)?.download
                    if (url == null) "The artist does not allow downloading this track"
                    else {
                        val file = java.io.File(filesDir, "offline_${t.id}")
                        download(url, file)
                        dao.setOffline(t.id, Uri.fromFile(file).toString())
                        "Saved for offline"
                    }
                }.getOrElse { "Download failed: " + it.message }
            }
            saving.remove(t.id)
        }
    }

    private fun play(queue: List<Track>, t: Track) {
        val list = queue.filter { it.playable != null }
        player?.run {
            setMediaItems(list.map(::item), list.indexOfFirst { it.id == t.id }, 0L)
            prepare()
            play()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settings = getSharedPreferences("settings", MODE_PRIVATE)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val all by remember { dao.all() }.collectAsState(emptyList())
                var tab by remember { mutableStateOf(0) }
                var full by remember { mutableStateOf(false) }
                var key by remember { mutableStateOf(settings.getString("jamendo", "")!!) }
                val media = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
                    io {
                        dao.add(uris.map {
                            runCatching {
                                contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            Track(list = "Local", title = nameOf(it), uri = it.toString())
                        })
                    }
                }
                val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) lifecycleScope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) {
                                val text = contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
                                val tracks = if (text.trimStart().startsWith("{")) parseSpotify(text) else parsePlaylist(text, nameOf(uri))
                                check(tracks.isNotEmpty())
                                dao.add(tracks)
                            }
                        }.onSuccess { refresh() }.onFailure { status = "Could not read that file" }
                    }
                }
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.safeDrawingPadding()) {
                        AndroidView(
                            factory = { context ->
                                PlayerView(context).apply {
                                    controllerShowTimeoutMs = 0
                                    controllerHideOnTouch = false
                                    setShowShuffleButton(true)
                                    setRepeatToggleModes(3)
                                    setFullscreenButtonClickListener { full = it }
                                }
                            },
                            update = { it.player = player },
                            modifier = if (full) Modifier.fillMaxSize() else Modifier.fillMaxWidth().height(240.dp)
                        )
                        if (full) return@Column
                        TabRow(tab) {
                            listOf("Local", "Playlists", "Favourites", "Recent").forEachIndexed { i, name ->
                                Tab(tab == i, { tab = i }, text = { Text(name, maxLines = 1) })
                            }
                        }
                        if (tab == 0) Button({ media.launch(arrayOf("audio/*", "video/*")) }) { Text("Add songs / videos") }
                        if (tab == 1) {
                            OutlinedTextField(key, {
                                key = it.trim()
                                settings.edit().putString("jamendo", key).apply()
                            }, label = { Text("Jamendo client ID") }, singleLine = true)
                            Row {
                                Button({ import.launch(arrayOf("text/*", "application/json")) }) { Text("Import CSV / Spotify JSON") }
                                TextButton({ refresh() }) { Text("Refresh") }
                            }
                            Text(status)
                        }
                        val shown = when (tab) {
                            0 -> all.filter { it.list == "Local" }
                            1 -> all.filter { it.list != "Local" }
                            2 -> all.filter { it.fav }
                            else -> all.filter { it.played > 0 }.sortedByDescending { it.played }
                        }
                        if (tab != 1 && status.isNotEmpty()) Text(status)
                        if (shown.isEmpty()) Text("Nothing here yet.", Modifier.padding(12.dp))
                        LazyColumn {
                            items(shown, key = { it.id }) { t ->
                                ListItem(
                                    overlineContent = { if (tab == 1) Text(t.list) },
                                    headlineContent = { Text(t.title) },
                                    supportingContent = {
                                        Text(when {
                                            t.playable == null -> t.artist + " - Unavailable from free sources"
                                            t.licence.isNotEmpty() -> t.artist + " - Jamendo, " + licenceLabel(t.licence)
                                            else -> "On this phone"
                                        })
                                    },
                                    trailingContent = {
                                        Row {
                                            TextButton({ io { dao.toggleFav(t.id) } }) { Text(if (t.fav) "\u2665" else "\u2661") }
                                            if (t.source.startsWith("https://")) TextButton({
                                                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(t.source)))
                                            }) { Text("Source") }
                                            if (t.offline == null && t.uri?.startsWith("https") == true) TextButton({ saveOffline(t) }) { Text("\u2193") }
                                            TextButton({ io {
                                                java.io.File(filesDir, "offline_${t.id}").delete()
                                                dao.delete(t)
                                            } }) { Text("\u2715") }
                                        }
                                    },
                                    modifier = Modifier.clickable(enabled = t.playable != null) { play(shown, t) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun nameOf(uri: Uri): String = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: "Unavailable file"
}
