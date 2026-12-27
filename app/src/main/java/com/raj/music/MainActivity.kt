package com.raj.music

import android.content.ComponentName
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import coil.compose.AsyncImage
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
        scan()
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
    private val reasons = mutableStateMapOf<Long, String>()
    private var scanning = false

    private fun jamendoKey() = getSharedPreferences("settings", MODE_PRIVATE).getString("jamendo", "")!!
        .ifBlank { BuildConfig.JAMENDO_CLIENT_ID }

    private val audioPermission = if (android.os.Build.VERSION.SDK_INT >= 33)
        android.Manifest.permission.READ_MEDIA_AUDIO else android.Manifest.permission.READ_EXTERNAL_STORAGE

    /** Adds new MediaStore music to the Local list. Never touches playlists. */
    private fun scan() {
        if (scanning || checkSelfPermission(audioPermission) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        scanning = true
        lifecycleScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val known = dao.localUris().toSet() +
                        getSharedPreferences("settings", MODE_PRIVATE).getStringSet("hidden", emptySet())!!
                    val found = mutableListOf<Track>()
                    val base = android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                    contentResolver.query(base, arrayOf("_id", "title", "artist", "album"), "is_music != 0", null, "title")?.use {
                        while (it.moveToNext()) {
                            val uri = android.content.ContentUris.withAppendedId(base, it.getLong(0)).toString()
                            if (uri !in known) found += Track(list = "Local", title = it.getString(1) ?: "Unknown",
                                artist = it.getString(2) ?: "", album = it.getString(3) ?: "", uri = uri)
                        }
                    }
                    dao.add(found)
                }
            }.onFailure { status = "Scan failed: ${it.message}" }
            scanning = false
        }
    }

    private fun io(block: suspend () -> Unit) = lifecycleScope.launch(Dispatchers.IO) { block() }

    /** Re-checks unmatched playlist tracks. Saved data is never erased on failure. */
    private fun refresh() {
        val key = jamendoKey()
        if (key.isBlank()) return
        if (refreshing) { again = true; return }
        refreshing = true
        status = "Matching..."
        lifecycleScope.launch {
            status = runCatching {
                withContext(Dispatchers.IO) {
                    dao.unmatched().forEach { t ->
                        if (t.artist.isBlank()) { reasons[t.id] = "No artist in the imported file"; return@forEach }
                        val match = try { findFree(t, key) } catch (e: Exception) {
                            reasons[t.id] = "Check failed: ${e.message}"; throw e
                        }
                        if (match == null) reasons[t.id] = "No exact title and artist match on Jamendo"
                        else dao.match(t.id, match.stream, match.licence, match.source)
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
        val key = jamendoKey()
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
        setContent { MaterialTheme(colorScheme = darkColorScheme()) { App() } }
    }

    @Composable
    private fun App() {
        val all by remember { dao.all() }.collectAsState(emptyList())
        val playlists by remember { dao.playlists() }.collectAsState(emptyList())
        var tab by remember { mutableStateOf(0) }
        var full by remember { mutableStateOf(false) }
        var query by remember { mutableStateOf("") }
        var results by remember { mutableStateOf(listOf<Long>()) }
        var message by remember { mutableStateOf("Search for a song or artist.") }
        var job by remember { mutableStateOf<Job?>(null) }
        var language by remember { mutableStateOf("") }
        var settingsOpen by remember { mutableStateOf(false) }
        var keyText by remember { mutableStateOf("") }
        var adding by remember { mutableStateOf<Track?>(null) }
        var open by remember { mutableStateOf<Playlist?>(null) }
        var name by remember { mutableStateOf("") }
        val inside by remember(open?.id) { dao.items(open?.id ?: -1) }.collectAsState(emptyList())

        fun search() {
            val q = query.trim()
            val lang = language
            if (q.isEmpty() && lang.isEmpty()) return
            job?.cancel()
            results = emptyList()
            message = "Searching..."
            job = lifecycleScope.launch {
                val key = jamendoKey()
                val providers = listOf<Pair<String, (() -> List<Track>)?>>(
                    "Audius" to if (q.isEmpty()) null else ({ searchAudius(q) }),
                    "Jamendo" to if (q.isEmpty() || key.isBlank()) null else ({ searchJamendo(q, key) }),
                    "Internet Archive" to { searchArchive(q, lang) })
                val report = mutableListOf<String>()
                for ((label, call) in providers) {
                    if (call == null) {
                        report += "$label: " + if (q.isEmpty()) "needs a search word" else "not set up"
                        continue
                    }
                    try {
                        val ids = withContext(Dispatchers.IO) { call().map { dao.online(it.uri!!)?.id ?: dao.insert(it) } }
                        results = results + ids
                        report += "$label: " + if (ids.isEmpty()) "no match" else "${ids.size}"
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { report += "$label: failed (${e.message})" }
                    message = report.joinToString("\n")
                }
                message = report.joinToString("\n") +
                    if (lang.isNotEmpty()) "\nOnly Internet Archive is filtered by $lang." else ""
            }
        }
        fun web(url: String) = startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url + Uri.encode(query))))

        val media = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            io {
                dao.add(uris.map {
                    runCatching { contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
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

        @Composable
        fun Song(t: Track, queue: List<Track>, extra: @Composable RowScope.() -> Unit = {}) {
            ListItem(
                leadingContent = { AsyncImage(t.art.takeIf { it.isNotBlank() }, null, Modifier.size(48.dp)) },
                headlineContent = { Text(t.title, maxLines = 1) },
                supportingContent = {
                    Column {
                        Text(when {
                            t.playable == null -> t.artist + " - Unavailable: " + (reasons[t.id]
                                ?: if (jamendoKey().isBlank()) "not checked, add a Jamendo ID in Settings" else "not checked yet")
                            t.uri?.contains("api.audius.co") == true -> t.artist + " - " + t.album + " - Audius"
                            t.uri?.contains("archive.org") == true -> t.artist + " - Internet Archive, " + licenceLabel(t.licence)
                            t.licence.isNotEmpty() -> t.artist + " - Jamendo, " + licenceLabel(t.licence)
                            else -> "On this phone"
                        })
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            TextButton({ io { dao.toggleFav(t.id) } }) { Text(if (t.fav) "\u2665" else "\u2661") }
                            TextButton({ adding = t }) { Text("+ Playlist") }
                            if (t.source.startsWith("https://"))
                                TextButton({ startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(t.source))) }) { Text("Source") }
                            if (t.offline == null && t.licence.isNotEmpty() && t.uri?.startsWith("https") == true && t.source.contains("jamendo.com"))
                                TextButton({ saveOffline(t) }) { Text("\u2193") }
                            extra()
                        }
                    }
                },
                modifier = Modifier.clickable(enabled = t.playable != null) { play(queue, t) }
            )
        }

        if (settingsOpen) AlertDialog(onDismissRequest = { settingsOpen = false },
            title = { Text("Jamendo client ID") },
            text = {
                Column {
                    Text("Free from devportal.jamendo.com. Used for Jamendo search and import matching.")
                    OutlinedTextField(keyText, { keyText = it.trim() }, singleLine = true)
                }
            },
            confirmButton = { TextButton({
                getSharedPreferences("settings", MODE_PRIVATE).edit().putString("jamendo", keyText).apply()
                settingsOpen = false
                reasons.clear()
                refresh()
            }) { Text("Save") } })

        val allow = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) scan() }
        LaunchedEffect(tab) { if (tab == 5) { if (checkSelfPermission(audioPermission) == 0) scan() else allow.launch(audioPermission) } }

        adding?.let { t ->
            AlertDialog(onDismissRequest = { adding = null },
                confirmButton = { TextButton({ adding = null }) { Text("Close") } },
                title = { Text("Add to playlist") },
                text = {
                    Column {
                        if (playlists.isEmpty()) Text("Create one in the Playlists tab first.")
                        playlists.forEach { p ->
                            TextButton({
                                io { dao.addEntry(Entry(playlist = p.id, track = t.id, pos = System.currentTimeMillis())) }
                                adding = null
                            }) { Text(p.name) }
                        }
                    }
                })
        }

        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding()) {
                if (player?.currentMediaItem != null || (player?.mediaItemCount ?: 0) > 0 || tab != 0 || results.isNotEmpty()) AndroidView(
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
                    modifier = if (full) Modifier.fillMaxSize() else Modifier.fillMaxWidth().height(180.dp)
                )
                if (full) return@Column
                ScrollableTabRow(tab, edgePadding = 0.dp) {
                    listOf("Search", "Playlists", "Favourites", "Recent", "Imports", "Local").forEachIndexed { i, label ->
                        Tab(tab == i, { tab = i }, text = { Text(label) })
                    }
                }
                if (status.isNotEmpty()) Text(status)
                LazyColumn {
                    when (tab) {
                        0 -> {
                            item {
                                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(8.dp),
                                    label = { Text("Song, artist, album or movie") }, singleLine = true,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = { search() }))
                                LazyRow {
                                    items(listOf("Tamil", "Hindi", "English", "Malayalam", "Telugu", "Kannada", "Punjabi", "Bengali", "Marathi")) {
                                        FilterChip(language == it, { language = if (language == it) "" else it; search() }, { Text(it) }, Modifier.padding(4.dp))
                                    }
                                }
                                Row {
                                    Button({ search() }) { Text("Search") }
                                    TextButton({ keyText = jamendoKey(); settingsOpen = true }) { Text("Settings") }
                                }
                                if (message.isNotEmpty()) Text(message, Modifier.padding(12.dp))
                                if (query.isNotBlank()) Row {
                                    TextButton({ web("https://www.youtube.com/results?search_query=") }) { Text("Open in YouTube") }
                                    TextButton({ startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.jiosaavn.com/search/" + Uri.encode(query)))) }) { Text("Open in JioSaavn") }
                                }
                            }
                            val found = results.mapNotNull { id -> all.find { it.id == id } }
                            items(found, key = { it.id }) { Song(it, found) }
                        }
                        1 -> {
                            val p = open
                            item {
                                OutlinedTextField(name, { name = it }, label = { Text("Playlist name") }, singleLine = true)
                                Row {
                                    TextButton({
                                        val n = name.trim()
                                        if (n.isNotEmpty()) io { dao.create(Playlist(name = n)) }
                                        name = ""
                                    }) { Text("Create") }
                                    if (p != null) {
                                        TextButton({
                                            val n = name.trim()
                                            if (n.isNotEmpty()) { io { dao.rename(p.copy(name = n)) }; open = p.copy(name = n) }
                                            name = ""
                                        }) { Text("Rename") }
                                        TextButton({ io { dao.clear(p.id); dao.remove(p) }; open = null }) { Text("Delete") }
                                        TextButton({ open = null }) { Text("Back") }
                                    }
                                }
                                if (p != null) Text(p.name, Modifier.padding(12.dp))
                            }
                            if (p == null) items(playlists) {
                                ListItem(headlineContent = { Text(it.name) }, modifier = Modifier.clickable { open = it })
                            } else itemsIndexed(inside, key = { _, it -> it.entry }) { i, row ->
                                fun swap(j: Int) = inside.getOrNull(j)?.let { other ->
                                    io { dao.move(row.entry, other.pos); dao.move(other.entry, row.pos) }
                                }
                                Song(row.track, inside.map { it.track }) {
                                    TextButton({ swap(i - 1) }) { Text("Up") }
                                    TextButton({ swap(i + 1) }) { Text("Down") }
                                    TextButton({ io { dao.removeEntry(row.entry) } }) { Text("\u2715") }
                                }
                            }
                        }
                        else -> {
                            val shown = when (tab) {
                                2 -> all.filter { it.fav }
                                3 -> all.filter { it.played > 0 }.sortedByDescending { it.played }
                                4 -> all.filter { it.list != "Local" && it.list != "Online" }
                                else -> all.filter { it.list == "Local" }
                            }
                            item {
                                if (tab == 4) Row {
                                    Button({ import.launch(arrayOf("text/*", "application/json")) }) { Text("Import CSV / Spotify JSON") }
                                    TextButton({ refresh() }) { Text("Refresh") }
                                }
                                if (tab == 5) Button({ media.launch(arrayOf("audio/*", "video/*")) }) { Text("Add songs / videos") }
                                if (shown.isEmpty()) Text("Nothing here yet.", Modifier.padding(12.dp))
                            }
                            items(shown, key = { it.id }) { t ->
                                Song(t, shown) {
                                    if (tab >= 4) TextButton({ io {
                                        if (tab == 5) getSharedPreferences("settings", MODE_PRIVATE).let { p ->
                                            p.edit().putStringSet("hidden", p.getStringSet("hidden", emptySet())!! + t.uri.orEmpty()).apply()
                                        }
                                        java.io.File(filesDir, "offline_${t.id}").delete()
                                        dao.delete(t)
                                    } }) { Text("\u2715") }
                                }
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
