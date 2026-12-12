package om.yousef.shashati.remote.net

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * شاشتي's builds on GitHub. Every build starts as a test build (prerelease); TVs only update to the
 * published one ("latest"). Publishing needs the owner's GitHub token, kept on this phone only.
 */
object Releases {
    private const val API = "https://api.github.com/repos/youbalushi/tv-launcher"

    data class Build(val id: Long, val number: Int, val test: Boolean, val date: String, val apk: String?, val remoteApk: String?)

    private fun open(path: String, token: String?, method: String = "GET"): HttpURLConnection {
        val c = URL(API + path).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 15_000; c.readTimeout = 20_000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        if (!token.isNullOrBlank()) c.setRequestProperty("Authorization", "Bearer " + token.trim())
        return c
    }

    private fun parse(o: JSONObject): Build {
        var apk: String? = null; var remote: String? = null
        val a = o.getJSONArray("assets")
        for (i in 0 until a.length()) {
            val x = a.getJSONObject(i)
            when (x.getString("name")) {
                "shashati.apk" -> apk = x.getString("browser_download_url")
                "shashati-remote.apk" -> remote = x.getString("browser_download_url")
            }
        }
        return Build(
            o.getLong("id"), o.getString("tag_name").removePrefix("build-").toIntOrNull() ?: 0,
            o.optBoolean("prerelease"), o.optString("published_at").take(10), apk, remote
        )
    }

    /** Newest first. (GitHub lists published builds before test builds, so all are read and sorted here.) */
    fun list(token: String? = null): List<Build> {
        val c = open("/releases?per_page=100", token)
        val arr = JSONArray(c.inputStream.bufferedReader().use { it.readText() })
        return (0 until arr.length()).map { parse(arr.getJSONObject(it)) }.sortedByDescending { it.number }.take(12)
    }

    /** The build TVs update to, or null. */
    fun published(token: String? = null): Build? = runCatching {
        parse(JSONObject(open("/releases/latest", token).inputStream.bufferedReader().use { it.readText() }))
    }.getOrNull()

    /** Makes [b] the published build, so every TV offers it. */
    fun publish(token: String, b: Build) {
        val c = open("/releases/${b.id}", token, "PATCH")
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write("""{"prerelease":false,"make_latest":"true"}""".toByteArray()) }
        val code = c.responseCode
        if (code !in 200..299) {
            val msg = runCatching { c.errorStream?.bufferedReader()?.use { it.readText() } }.getOrNull().orEmpty()
            throw IllegalStateException(
                when (code) {
                    401 -> "المفتاح غير صحيح أو انتهت صلاحيته"
                    403, 404 -> "المفتاح ما عنده صلاحية على المستودع (Contents: Read and write)"
                    else -> "خطأ $code ${msg.take(120)}"
                }
            )
        }
    }
}
