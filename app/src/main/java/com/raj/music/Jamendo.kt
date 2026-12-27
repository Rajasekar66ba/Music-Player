package com.raj.music

import android.net.Uri
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class Match(val stream: String, val licence: String, val download: String?, val source: String)

/** Official Jamendo API v3.0. Returns null when there is no exact match. */
fun findFree(t: Track, clientId: String): Match? {
    val url = Uri.parse("https://api.jamendo.com/v3.0/tracks/").buildUpon()
        .appendQueryParameter("client_id", clientId)
        .appendQueryParameter("format", "json")
        .appendQueryParameter("namesearch", t.title)
        .appendQueryParameter("limit", "50").build().toString()
    val con = URL(url).openConnection() as HttpURLConnection
    con.connectTimeout = 10000
    con.readTimeout = 10000
    try {
        check(con.responseCode != 429) { "Jamendo rate limit reached. Try later." }
        check(con.responseCode == 200) { "Jamendo error ${con.responseCode}" }
        val json = JSONObject(con.inputStream.bufferedReader().readText())
        val headers = json.getJSONObject("headers")
        check(headers.getString("status") == "success") { headers.optString("error_message") }
        val results = json.getJSONArray("results")
        for (i in 0 until results.length()) {
            val r = results.getJSONObject(i)
            val audio = r.optString("audio")
            if (audio.startsWith("https://") && same(t, r.getString("name"), r.getString("artist_name")))
                {
                val allowed = r.optBoolean("audiodownload_allowed")
                return Match(audio, r.optString("license_ccurl"),
                    r.optString("audiodownload").takeIf { allowed && it.startsWith("https://") }, r.optString("shareurl"))
            }
        }
        return null
    } finally { con.disconnect() }
}

/** Writes to a .part file and keeps it only if the response is complete audio. */
fun download(url: String, target: java.io.File) {
    val part = java.io.File(target.path + ".part")
    val con = URL(url).openConnection() as HttpURLConnection
    try {
        con.connectTimeout = 10000
        con.readTimeout = 20000
        con.setRequestProperty("Accept-Encoding", "identity")
        check(con.responseCode == 200) { "server returned ${con.responseCode}" }
        check(con.contentType?.startsWith("audio/") == true) { "response is not audio" }
        val expected = con.contentLengthLong
        con.inputStream.use { input -> part.outputStream().use { input.copyTo(it) } }
        check(part.length() > 10_000) { "file is too small" }
        check(expected < 0 || part.length() == expected) { "download was incomplete" }
        check(part.renameTo(target)) { "could not store file" }
    } finally {
        part.delete()
        con.disconnect()
    }
}
