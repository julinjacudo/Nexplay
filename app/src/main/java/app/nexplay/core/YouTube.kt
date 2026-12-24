package app.nexplay.core
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.Html
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
object YouTube {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private const val BASE = "https://www.googleapis.com/youtube/v3/"
    fun search(key: String, query: String, music: Boolean, done: (Result<List<Item>>) -> Unit) = run(done) {
        val extra = if (music) "&videoCategoryId=10" else ""
        val found = get("search?part=snippet&type=video&videoEmbeddable=true&maxResults=20$extra&q=${Uri.encode(query)}&key=${Uri.encode(key)}").getJSONArray("items")
        val ids = (0 until found.length()).joinToString(",") { found.getJSONObject(it).getJSONObject("id").getString("videoId") }
        if (ids.isEmpty()) emptyList() else parse(get("videos?part=snippet,contentDetails&id=$ids&key=${Uri.encode(key)}"))
    }
    fun popular(key: String, music: Boolean, done: (Result<List<Item>>) -> Unit) = run(done) {
        val extra = if (music) "&videoCategoryId=10" else ""
        parse(get("videos?part=snippet,contentDetails&chart=mostPopular&regionCode=BR&maxResults=20$extra&key=${Uri.encode(key)}"))
    }
    private fun run(done: (Result<List<Item>>) -> Unit, block: () -> List<Item>) {
        io.execute {
            val result = runCatching(block)
            main.post { done(result) }
        }
    }
    private fun get(path: String): JSONObject {
        val c = URL(BASE + path).openConnection() as HttpURLConnection
        c.connectTimeout = 10000
        c.readTimeout = 10000
        try {
            if (c.responseCode != 200) {
                val body = c.errorStream?.bufferedReader()?.readText().orEmpty()
                throw RuntimeException(runCatching { JSONObject(body).getJSONObject("error").getString("message") }.getOrDefault("Erro HTTP ${c.responseCode}"))
            }
            return JSONObject(c.inputStream.bufferedReader().readText())
        } finally { c.disconnect() }
    }
    private fun parse(o: JSONObject): List<Item> {
        val a = o.getJSONArray("items")
        return List(a.length()) {
            val v = a.getJSONObject(it)
            val s = v.getJSONObject("snippet")
            Item(v.getString("id"), text(s.getString("title")), text(s.getString("channelTitle")),
                s.getJSONObject("thumbnails").optJSONObject("medium")?.optString("url").orEmpty(),
                duration(v.optJSONObject("contentDetails")?.optString("duration").orEmpty()))
        }
    }
    private fun text(s: String) = Html.fromHtml(s, Html.FROM_HTML_MODE_LEGACY).toString()
    private fun duration(iso: String): String {
        val m = Regex("PT(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?").matchEntire(iso) ?: return ""
        val (h, min, sec) = m.destructured
        val tail = "%02d".format(sec.toIntOrNull() ?: 0)
        return if (h.isEmpty()) "${min.toIntOrNull() ?: 0}:$tail" else "$h:${"%02d".format(min.toIntOrNull() ?: 0)}:$tail"
    }
}
