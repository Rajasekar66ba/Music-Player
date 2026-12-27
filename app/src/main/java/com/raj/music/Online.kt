package com.raj.music

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

fun searchAudius(query: String): List<Track> {
    val url = "https://api.audius.co/v1/tracks/search?app_name=RAJMusicPlayer&query=" + URLEncoder.encode(query, "UTF-8")
    val con = URL(url).openConnection() as HttpURLConnection
    con.connectTimeout = 10000
    con.readTimeout = 10000
    try {
        check(con.responseCode == 200) { "Audius returned ${con.responseCode}" }
        return parseAudius(con.inputStream.bufferedReader().readText())
    } finally { con.disconnect() }
}

private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

private fun get(url: String): String {
    val con = URL(url).openConnection() as HttpURLConnection
    con.connectTimeout = 10000
    con.readTimeout = 15000
    try {
        check(con.responseCode != 429) { "rate limit reached" }
        check(con.responseCode == 200) { "server returned ${con.responseCode}" }
        return con.inputStream.bufferedReader().readText()
    } finally { con.disconnect() }
}

fun searchJamendo(query: String, key: String) = parseJamendo(get(
    "https://api.jamendo.com/v3.0/tracks/?format=json&limit=20&client_id=${enc(key)}&search=${enc(query)}"))

/** Official advancedsearch and metadata APIs. Language is the uploader's own tag. */
fun searchArchive(query: String, language: String): List<Track> {
    var q = "mediatype:audio AND licenseurl:*creativecommons*"
    val words = query.replace(Regex("[^\\p{L}\\p{M}\\p{N} ]"), " ").trim()
    if (words.isNotEmpty()) q += " AND ($words)"
    if (language.isNotEmpty()) q += " AND language:($language)"
    val docs = org.json.JSONObject(get(
        "https://archive.org/advancedsearch.php?q=${enc(q)}&fl[]=identifier&rows=8&output=json"))
        .getJSONObject("response").getJSONArray("docs")
    return (0 until docs.length()).mapNotNull {
        val id = docs.getJSONObject(it).getString("identifier")
        runCatching { parseArchive(get("https://archive.org/metadata/${enc(id)}"), id) }.getOrNull()
    }
}
