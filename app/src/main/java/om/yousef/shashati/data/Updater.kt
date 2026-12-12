package om.yousef.shashati.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Updates شاشتي from the project's GitHub releases: checks now and then, downloads a newer
 * build in the background, and when the owner presses «تثبيت» hands it to Android's installer
 * (Android asks once on the TV to confirm). Build 101 was the first auto-update test.
 */
object Updater {
    private const val API = "https://api.github.com/repos/youbalushi/tv-launcher/releases/latest"
    private const val EVERY = 30 * 60_000L

    /** Build number that is downloaded and ready to install, or null. */
    var ready by mutableStateOf<Int?>(null)
        private set

    private var lastCheck = 0L
    @Volatile private var running = false
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    /**
     * Checks (and downloads) in the app's own background scope, so leaving the home screen or
     * opening a channel does not cut a download short. Called when شاشتي comes to the front.
     */
    fun start(context: Context, force: Boolean = false) {
        if (running) return
        val app = context.applicationContext
        running = true
        scope.launch { try { check(app, force) } finally { running = false } }
    }

    private fun current(context: Context): Long = runCatching {
        androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(
            context.packageManager.getPackageInfo(context.packageName, 0)
        )
    }.getOrDefault(0L)

    private fun file(context: Context, build: Int) = File(context.cacheDir, "update-$build.apk")

    /** Result of the last check, for the settings button. */
    var status by mutableStateOf("")
        private set

    suspend fun check(context: Context, force: Boolean = false) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (!force && now - lastCheck < EVERY) return@withContext
        if (force) status = "جاري التحقق…"
        runCatching {
            val c = URL(API).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000; c.readTimeout = 15_000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            val json = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val build = json.getString("tag_name").removePrefix("build-").toInt()
            if (build <= current(context)) { ready = null; status = "عندك آخر نسخة منشورة"; lastCheck = now; return@runCatching }
            val assets = json.getJSONArray("assets")
            var url: String? = null; var size = -1L
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.getString("name") == "shashati.apk") { url = a.getString("browser_download_url"); size = a.getLong("size") }
            }
            if (url == null) return@runCatching
            val f = file(context, build)
            if (f.length() != size) {
                context.cacheDir.listFiles { x -> x.name.startsWith("update-") }?.forEach { it.delete() }
                val tmp = File(context.cacheDir, "update.part")
                val d = URL(url).openConnection() as HttpURLConnection
                d.connectTimeout = 20_000; d.readTimeout = 60_000; d.instanceFollowRedirects = true
                d.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
                if (tmp.length() != size) { tmp.delete(); return@runCatching }
                tmp.renameTo(f)
            }
            ready = build
            lastCheck = now
            status = "تحديث جديد ($build) جاهز — زر «تثبيت» في الشاشة الرئيسية"
        }.onFailure { status = "ما قدرت أتحقق: ${it.javaClass.simpleName} ${it.message.orEmpty().take(80)}" }
    }

    fun install(context: Context) {
        val build = ready ?: return
        val f = file(context, build)
        if (!f.exists()) { ready = null; return }
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(context, "اسمح لشاشتي بتثبيت التطبيقات، ثم ارجع واضغط «تثبيت» مرة ثانية", Toast.LENGTH_LONG).show()
            val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(i) }.isFailure)
                runCatching { context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            return
        }
        runCatching {
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                .apply { setAppPackageName(context.packageName) }
            val id = installer.createSession(params)
            installer.openSession(id).use { s ->
                f.inputStream().use { input -> s.openWrite("shashati.apk", 0, f.length()).use { out -> input.copyTo(out); s.fsync(out) } }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val pi = PendingIntent.getBroadcast(context, id, Intent(context, UpdateReceiver::class.java), flags)
                s.commit(pi.intentSender)
            }
        }.onFailure {
            Toast.makeText(context, "ما قدرت أثبت التحديث: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }
}

/** Shows Android's "install update?" screen and reports failures. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            else -> Toast.makeText(
                context, "التحديث ما نجح: " + (intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""), Toast.LENGTH_LONG
            ).show()
        }
    }
}
