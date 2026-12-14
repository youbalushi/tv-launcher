package om.yousef.shashati.remote.net

import android.content.Context
import dadb.AdbKeyPair
import dadb.Dadb
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Installs and sets up شاشتي on a TV through the TV's own debugging service (ADB over Wi-Fi),
 * doing exactly what install_shashati.bat did from the laptop.
 */
class TvInstaller(private val context: Context, private val log: (String) -> Unit) {

    companion object {
        const val APK_URL = "https://github.com/youbalushi/tv-launcher/releases/latest/download/shashati.apk"
        private const val PKG = "om.yousef.shashati"
        private const val DATA = "/sdcard/Android/data/$PKG/files"
    }

    private fun keys(): AdbKeyPair {
        val dir = File(context.filesDir, "adb").apply { mkdirs() }
        val priv = File(dir, "adbkey")
        val pub = File(dir, "adbkey.pub")
        if (!priv.exists() || !pub.exists()) AdbKeyPair.generate(priv, pub)
        return AdbKeyPair.read(priv, pub)
    }

    /** Downloads the latest شاشتي. */
    fun download(url: String = APK_URL, onProgress: (Int) -> Unit): File {
        val out = File(context.cacheDir, "shashati.apk")
        val c = URL(url).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = true
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        val total = c.contentLengthLong
        c.inputStream.use { input ->
            out.outputStream().use { o ->
                val buf = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    o.write(buf, 0, n)
                    done += n
                    if (total > 0) onProgress((done * 100 / total).toInt())
                }
            }
        }
        c.disconnect()
        return out
    }

    /** Connects to the TV. The TV shows "Allow USB debugging?" the first time. */
    fun connect(host: String): Dadb {
        val d = Dadb.create(host, 5555, keys())
        // dadb connects lazily: run a command now so a refused or unanswered prompt fails at this step.
        val r = d.shell("echo ok")
        if (!r.output.contains("ok")) throw IllegalStateException("no answer from $host")
        log("متصل بـ $host")
        return d
    }

    fun shell(d: Dadb, cmd: String): String {
        val r = d.shell(cmd)
        val text = (r.output + r.errorOutput).trim()
        log("$ $cmd" + if (text.isNotEmpty()) "\n$text" else "")
        return text
    }

    /**
     * Sends the app in 1 MB pieces, reconnecting and resending a piece if the TV drops the connection
     * (older TVs cut long transfers with "Broken pipe"), then joins them on the TV and installs.
     * Returns the connection in use at the end (it may be a new one).
     */
    fun install(host: String, first: Dadb, apk: File, onProgress: (Int) -> Unit = {}): Dadb {
        var d = first
        // Without this, older TVs (Android 9) stop and wait for a hidden "verify app" check on the TV.
        shell(d, "settings put global verifier_verify_adb_installs 0")
        shell(d, "settings put global package_verifier_enable 0")
        val dir = "/data/local/tmp/shashati_parts"
        shell(d, "rm -rf $dir; mkdir -p $dir")
        val bytes = apk.readBytes()
        val size = 1024 * 1024
        val count = (bytes.size + size - 1) / size
        log("جاري نقل التطبيق للتلفزيون (${bytes.size / 1_000_000} ميغا، $count جزء)…")
        val tmp = File(context.cacheDir, "part.bin")
        for (i in 0 until count) {
            val from = i * size
            tmp.writeBytes(bytes.copyOfRange(from, minOf(bytes.size, from + size)))
            val name = "$dir/p" + i.toString().padStart(3, '0')
            var tries = 0
            while (true) {
                try {
                    d.push(tmp, name)
                    break
                } catch (e: Exception) {
                    tries++
                    if (tries > 4) throw e
                    log("انقطع الاتصال في الجزء ${i + 1}، أعيد المحاولة ($tries)…")
                    runCatching { d.close() }
                    Thread.sleep(1500L * tries)
                    d = runCatching { connect(host) }.getOrElse { d }
                }
            }
            onProgress((i + 1) * 100 / count)
        }
        tmp.delete()
        shell(d, "cat $dir/p* > /data/local/tmp/shashati.apk; rm -rf $dir")
        val got = shell(d, "wc -c < /data/local/tmp/shashati.apk").trim().toLongOrNull()
        if (got != bytes.size.toLong()) throw IllegalStateException("الملف وصل ناقص ($got من ${bytes.size})")
        log("انتقل كامل، جاري التثبيت…")
        val r = shell(d, "pm install -r /data/local/tmp/shashati.apk")
        shell(d, "rm -f /data/local/tmp/shashati.apk")
        if (!r.contains("Success")) throw IllegalStateException("التثبيت ما نجح: $r")
        log("تم التثبيت")
        return d
    }

    /** Same settings the laptop script applied. */
    fun setup(d: Dadb) {
        shell(d, "appops set $PKG SYSTEM_ALERT_WINDOW allow")
        shell(d, "cmd role add-role-holder android.app.role.HOME $PKG")
        shell(d, "cmd package set-home-activity $PKG/.MainActivity")
        val current = shell(d, "settings get secure enabled_accessibility_services")
        val service = "$PKG/$PKG.overlay.HomeKeyService"
        val list = current.split(":").map { it.trim() }.filter { it.isNotEmpty() && it != "null" && it != service }
        shell(d, "settings put secure enabled_accessibility_services " + (list + service).joinToString(":"))
        shell(d, "settings put secure accessibility_enabled 1")
        shell(d, "appops set $PKG WRITE_SETTINGS allow")
        // Lets شاشتي install its own updates from GitHub.
        shell(d, "appops set $PKG REQUEST_INSTALL_PACKAGES allow")
        shell(d, "settings put secure screensaver_enabled 1")
        shell(d, "settings put secure screensaver_components $PKG/$PKG.overlay.PrayerDream")
    }

    fun start(d: Dadb) {
        shell(d, "am start -n $PKG/.MainActivity")
    }

    /** Google Drive file id from any share link (file/d/ID, open?id=ID, uc?id=ID) or a bare id. */
    fun driveId(link: String): String? {
        val t = link.trim()
        Regex("/d/([A-Za-z0-9_-]{20,})").find(t)?.let { return it.groupValues[1] }
        Regex("[?&]id=([A-Za-z0-9_-]{20,})").find(t)?.let { return it.groupValues[1] }
        return if (t.matches(Regex("[A-Za-z0-9_-]{20,}"))) t else null
    }

    /**
     * Downloads shashati_files.zip from Google Drive (shared "anyone with the link").
     * Large files get a "can't scan for viruses" page first; its form is followed automatically.
     */
    fun downloadDrive(link: String, onProgress: (Int) -> Unit): File {
        val id = driveId(link) ?: throw IllegalArgumentException("رابط درايف غير صحيح")
        val out = File(context.cacheDir, "shashati_files.zip")
        var url = "https://drive.usercontent.google.com/download?id=$id&export=download&confirm=t"
        repeat(3) {
            val c = URL(url).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = true
            c.connectTimeout = 15_000
            c.readTimeout = 60_000
            val total = c.contentLengthLong
            val type = c.contentType ?: ""
            if (type.startsWith("text/html")) {
                val html = c.inputStream.bufferedReader().use { it.readText() }
                c.disconnect()
                val action = Regex("action=\"([^\"]+)\"").find(html)?.groupValues?.get(1)
                    ?: throw IllegalStateException("درايف رفض التنزيل. تأكد إن الملف مشارك لأي أحد عنده الرابط")
                val inputs = Regex("name=\"([^\"]+)\" value=\"([^\"]*)\"").findAll(html)
                    .joinToString("&") { "${it.groupValues[1]}=${java.net.URLEncoder.encode(it.groupValues[2], "UTF-8")}" }
                url = action.replace("&amp;", "&") + (if (action.contains("?")) "&" else "?") + inputs
                return@repeat
            }
            c.inputStream.use { input ->
                out.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        done += n
                        if (total > 0) onProgress((done * 100 / total).toInt())
                    }
                }
            }
            c.disconnect()
            log("تم تنزيل ملفات شاشتي من درايف (${out.length() / 1024 / 1024} ميجا)")
            return out
        }
        throw IllegalStateException("ما قدرت أنزّل الملف من درايف")
    }

    /**
     * Puts the adhkar recordings from the Drive file on the TV. The file can be a zip (with or
     * without an adhkar/ folder) holding morning.* and evening.*. Logos are built into شاشتي now.
     */
    fun pushZip(d: Dadb, zip: File): Int {
        val tmp = File(context.cacheDir, "zip").apply { deleteRecursively(); mkdirs() }
        var count = 0
        java.util.zip.ZipFile(zip).use { z ->
            for (e in z.entries()) {
                if (e.isDirectory) continue
                val parts = e.name.replace('\\', '/').split('/').filter { it.isNotEmpty() }
                val name = parts.last()
                if (name.startsWith(".")) continue
                val base = name.substringBeforeLast('.').lowercase()
                if (base != "morning" && base != "evening") continue
                val folder = "adhkar"
                val f = File(tmp, name)
                z.getInputStream(e).use { i -> f.outputStream().use { i.copyTo(it) } }
                d.shell("mkdir -p $DATA/$folder")
                d.push(f, "$DATA/$folder/$name")
                f.delete()
                count++
            }
        }
        log("نُقل $count ملف أذكار")
        return count
    }

    /** Copies the adhkar recordings from another TV that already has them. */
    fun copyFiles(from: Dadb, to: Dadb): Int {
        val tmp = File(context.cacheDir, "copy").apply { deleteRecursively(); mkdirs() }
        var count = 0
        for (folder in listOf("adhkar")) {
            val names = from.shell("ls $DATA/$folder").output.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.contains("No such") }
            if (names.isEmpty()) continue
            to.shell("mkdir -p $DATA/$folder")
            for (name in names) {
                val f = File(tmp, name)
                runCatching {
                    from.pull(f, "$DATA/$folder/$name")
                    to.push(f, "$DATA/$folder/$name")
                    count++
                }.onFailure { log("تعذّر نسخ $name") }
                f.delete()
            }
            log("نُسخ ${names.size} ملف من $folder")
        }
        return count
    }

    // ---------- تسريع التلفزيون ----------

    data class App(val pkg: String, val label: String, val note: String, val suggested: Boolean, val disabled: Boolean)

    /** Known apps that are safe to turn off. suggested = ticked by default. */
    private val known = linkedMapOf(
        "com.google.android.tvrecommendations" to Triple("توصيات جوجل", "تشتغل بالخلفية لعرض اقتراحات", true),
        "com.google.android.leanbacklauncher.recommendations" to Triple("توصيات الواجهة", "تشتغل بالخلفية لعرض اقتراحات", true),
        "com.google.android.play.games" to Triple("Google Play Games", "", true),
        "com.google.android.videos" to Triple("Google TV / أفلام Play", "", true),
        "com.google.android.feedback" to Triple("إرسال الملاحظات لجوجل", "", true),
        "com.android.printspooler" to Triple("خدمة الطباعة", "", true),
        "com.google.android.youtube.tvmusic" to Triple("YouTube Music", "", false),
        "com.netflix.ninja" to Triple("Netflix", "", false),
        "com.amazon.amazonvideo.livingroom" to Triple("Prime Video", "", false),
        "com.google.android.apps.mediashell" to Triple("Chromecast", "يلزم إذا تعرض من الجوال للتلفزيون", false),
        "com.mitv.tvhome.atv" to Triple("واجهة شاومي PatchWall", "الواجهة الأصلية — شاشتي تغني عنها", false),
        "com.mitv.tvhome" to Triple("واجهة شاومي PatchWall", "الواجهة الأصلية — شاشتي تغني عنها", false),
    )

    /** Never offered: the system, remote/voice, store, YouTube, and شاشتي itself. */
    private val keep = setOf(
        PKG, "com.android.vending", "com.google.android.youtube.tv", "com.google.android.katniss",
        "com.android.tv.settings", "com.google.android.tvlauncher", "com.google.android.gms",
        "com.google.android.tv.remote.service", "com.android.systemui",
    )

    /** Apps on the TV that can be turned off: the known list, any other launchable app, and anything already off. */
    fun scanApps(d: Dadb): List<App> {
        val enabled = d.shell("pm list packages -e").output.lines().mapNotNull { it.removePrefix("package:").trim().ifEmpty { null } }.toSet()
        val disabledNow = d.shell("pm list packages -d").output.lines().mapNotNull { it.removePrefix("package:").trim().ifEmpty { null } }.toSet()
        val launchable = d.shell("cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER")
            .output.lines().mapNotNull { l -> l.trim().substringBefore('/').takeIf { l.contains('/') && it.isNotEmpty() } }.toSet()
        val out = mutableListOf<App>()
        for ((pkg, info) in known) {
            if (pkg in enabled || pkg in disabledNow) out += App(pkg, info.first, info.second, info.third, pkg in disabledNow)
        }
        for (pkg in (launchable + disabledNow).sorted()) {
            if (pkg in keep || pkg in known || out.any { it.pkg == pkg }) continue
            val tvCore = Regex("(?i)mediatek|tvcenter|tvinput|tvplayer|livetv|hdmi|tvsetting|tvlock").containsMatchIn(pkg)
            // The TV's own player / input apps: never offered for turning off (HDMI stops working),
            // but listed if already off, ticked off, so one tap brings them back.
            if (tvCore && pkg !in disabledNow) continue
            out += App(pkg, pkg.substringAfterLast('.'), if (tvCore) "تطبيق أساسي للتلفزيون (HDMI والقنوات) — شغّله" else pkg, false, pkg in disabledNow)
        }
        log("وُجد ${out.size} تطبيق ممكن تعطيله")
        return out
    }

    /** Faster animations, then turns apps off/on to match [off]. Disabling is per-user and reversible. */
    fun speedUp(d: Dadb, apps: List<App>, off: Set<String>) {
        for (k in listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale"))
            shell(d, "settings put global $k 0.5")
        for (a in apps) {
            val want = a.pkg in off
            if (want && !a.disabled) shell(d, "pm disable-user --user 0 ${a.pkg}")
            if (!want && a.disabled) shell(d, "pm enable ${a.pkg}")
        }
        shell(d, "am kill-all")
    }
}
