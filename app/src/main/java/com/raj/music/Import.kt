package com.raj.music

fun csv(line: String): List<String> {
    val out = mutableListOf<String>()
    val cell = StringBuilder()
    var quoted = false
    var i = 0
    while (i < line.length) {
        val c = line[i]
        if (c == '"' && quoted && line.getOrNull(i + 1) == '"') { cell.append('"'); i++ }
        else if (c == '"') quoted = !quoted
        else if (c == ',' && !quoted) { out += cell.toString().trim(); cell.clear() }
        else cell.append(c)
        i++
    }
    out += cell.toString().trim()
    return out
}

/** CSV with a header row, or plain lines of: title,artist,album. Order is kept. */
fun parsePlaylist(text: String, name: String): List<Track> {
    val rows = text.removePrefix("\uFEFF").lines().filter { it.isNotBlank() }.map(::csv)
    val head = rows.firstOrNull()?.map { it.lowercase() } ?: return emptyList()
    fun col(vararg names: String) = head.indexOfFirst { it in names }
    val t = col("title", "track name", "song")
    val a = col("artist", "artist name", "artist name(s)")
    val b = col("album", "album name")
    val header = t >= 0 && (a >= 0 || head.size == 1)
    return rows.drop(if (header) 1 else 0).mapNotNull { r ->
        val title = r.getOrElse(if (header) t else 0) { "" }
        if (title.isEmpty()) null else Track(
            list = name, title = title,
            artist = r.getOrElse(if (header) a else 1) { "" },
            album = r.getOrElse(if (header) b else 2) { "" })
    }
}

fun norm(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKC)
    .lowercase().replace("&", "and").replace(Regex("[^\\p{L}\\p{M}\\p{N}]"), "")

/** Strict: title and artist must both be equal, so covers are not substituted. */
fun same(t: Track, title: String, artist: String) =
    t.artist.isNotBlank() && norm(t.title) == norm(title) && (norm(t.artist) == norm(artist) || norm(t.artist.substringBefore(';')) == norm(artist))

/** Playlist*.json from the user's own Spotify data download. */
fun parseSpotify(text: String): List<Track> {
    val lists = org.json.JSONObject(text).getJSONArray("playlists")
    return (0 until lists.length()).flatMap { i ->
        val list = lists.getJSONObject(i)
        val items = list.getJSONArray("items")
        (0 until items.length()).mapNotNull { j ->
            items.getJSONObject(j).optJSONObject("track")?.let {
                Track(list = list.optString("name", "Spotify"), title = it.optString("trackName"),
                    artist = it.optString("artistName"), album = it.optString("albumName"))
            }
        }
    }
}

fun licenceLabel(url: String): String {
    val m = Regex("creativecommons\\.org/licenses/([a-z-]+)/([0-9.]+)").find(url) ?: return "Licence: see source"
    return "CC " + m.groupValues[1].uppercase() + " " + m.groupValues[2]
}

/** Audius /v1/tracks/search response. Only tracks Audius marks as streamable. */
fun parseAudius(text: String): List<Track> {
    val data = org.json.JSONObject(text).getJSONArray("data")
    return (0 until data.length()).map { data.getJSONObject(it) }
        .filter { it.optBoolean("is_streamable") && it.optString("id").isNotEmpty() }
        .map {
            val secs = it.optInt("duration")
            val link = it.optString("permalink")
            Track(list = "Online", title = it.optString("title"),
                artist = it.optJSONObject("user")?.optString("name") ?: "",
                album = "%d:%02d".format(secs / 60, secs % 60),
                uri = "https://api.audius.co/v1/tracks/${it.optString("id")}/stream?app_name=RAJMusicPlayer",
                source = when { link.startsWith("https://") -> link; link.startsWith("/") -> "https://audius.co$link"; else -> "" },
                art = it.optJSONObject("artwork")?.optString("480x480") ?: "")
        }
}

fun parseJamendo(text: String): List<Track> {
    val json = org.json.JSONObject(text)
    val head = json.getJSONObject("headers")
    check(head.getString("status") == "success") { head.optString("error_message") }
    val data = json.getJSONArray("results")
    return (0 until data.length()).map { data.getJSONObject(it) }
        .filter { it.optString("audio").startsWith("https://") }
        .map {
            Track(list = "Online", title = it.optString("name"), artist = it.optString("artist_name"),
                album = it.optString("album_name"), uri = it.optString("audio"),
                licence = it.optString("license_ccurl"), source = it.optString("shareurl"), art = it.optString("image"))
        }
}

/** Internet Archive item metadata: first MP3, only when the item declares an open licence. */
fun parseArchive(text: String, id: String): Track? {
    val json = org.json.JSONObject(text)
    val meta = json.optJSONObject("metadata") ?: return null
    val licence = meta.optString("licenseurl")
    if (!licence.contains("creativecommons.org")) return null
    val files = json.optJSONArray("files") ?: return null
    val file = (0 until files.length()).map { files.getJSONObject(it) }
        .firstOrNull { it.optString("name").endsWith(".mp3", true) && it.optString("private") != "true" } ?: return null
    val path = file.optString("name").split("/").joinToString("/") {
        java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20")
    }
    return Track(list = "Online", title = meta.optString("title", id), artist = meta.optString("creator"),
        uri = "https://archive.org/download/$id/$path", licence = licence,
        source = "https://archive.org/details/$id", art = "https://archive.org/services/img/$id")
}
