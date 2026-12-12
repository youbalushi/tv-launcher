package om.yousef.shashati.data

import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.net.Uri

/** The TV's input sources (HDMI ports, devices on them, the tuner) and opening one. */
object Inputs {
    /** True from opening an input until شاشتي shows again; the stock home app is allowed meanwhile. */
    @Volatile var watching = false
        set(v) { if (v && !field) { trace.clear(); forwarded = false }; field = v }

    /** What happened on screen while an input was being opened (shown when it did not work). */
    val trace = java.util.Collections.synchronizedList(mutableListOf<String>())
    @Volatile var forwarded = false
    fun note(s: String) { if (watching && trace.size < 60) trace += s }

    data class Source(val id: String, val label: String, val connected: Boolean, val passthrough: Boolean)

    fun list(context: Context): List<Source> {
        val m = context.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager ?: return emptyList()
        val infos = runCatching { m.tvInputList }.getOrDefault(emptyList())
        // A device on an HDMI port (e.g. "PlayStation 4") shows instead of its port.
        val withChild = infos.mapNotNull { it.parentId }.toSet()
        val list = infos
            .filter { runCatching { !it.isHidden(context) }.getOrDefault(true) && it.id !in withChild }
            .map { info ->
                val label = runCatching { info.loadCustomLabel(context)?.toString() }.getOrNull()
                    ?.takeIf { it.isNotBlank() } ?: runCatching { info.loadLabel(context).toString() }.getOrDefault(info.id)
                val state = runCatching { m.getInputState(info.id) }.getOrDefault(TvInputManager.INPUT_STATE_CONNECTED)
                Source(info.id, label, state != TvInputManager.INPUT_STATE_DISCONNECTED, info.isPassthroughInput)
            }
        // Some TVs report every port as connected; then the state means nothing and isn't shown.
        val meaningful = list.any { !it.connected } && list.any { it.connected && it.passthrough }
        stateKnown = meaningful
        return list
            .sortedWith(compareByDescending<Source> { meaningful && it.connected }.thenByDescending { it.passthrough }.thenBy { it.label })
    }

    /** Whether the TV really reports which ports have a device. */
    var stateKnown = false
        private set

    /** What was tried on the last failed open, shown to help fix it. */
    var lastError = ""
        private set

    fun open(context: Context, s: Source): Boolean {
        val uri: Uri = if (s.passthrough) TvContract.buildChannelUriForPassthroughInput(s.id) else TvContract.buildChannelsUriForInput(s.id)
        val errors = mutableListOf<String>()
        watching = true
        fun attempt(tag: String, i: Intent): Boolean {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return try { context.startActivity(i); true } catch (e: Exception) { errors += "$tag:${e.javaClass.simpleName}"; false }
        }
        // 1. The standard way (Live TV app handles it).
        if (attempt("view", Intent(Intent.ACTION_VIEW, uri))) return true
        // 2. Same, sent to each installed TV player app.
        val pm = context.packageManager
        val players = pm.getInstalledPackages(0).map { it.packageName }.filter { p ->
            p == "com.android.tv" || p.contains("tvplayer") || p.contains("livetv") || p.contains("tvinput") || p.contains("mitv.tv")
        }
        for (p in players) if (attempt("view@$p", Intent(Intent.ACTION_VIEW, uri).setPackage(p))) return true
        // 3. Xiaomi's own source-switch action.
        for (p in players + listOf<String?>(null)) {
            val i = Intent("com.xiaomi.mitv.tvplayer.EXTSRC_PLAY").putExtra("input", s.id).putExtra("inputId", s.id)
            if (p != null) i.setPackage(p)
            if (attempt("mi@${p ?: "-"}", i)) return true
        }
        lastError = "players=" + players.joinToString(",").ifEmpty { "none" } + " | " + errors.joinToString(" ")
        return false
    }

    /** Xiaomi TVs (PatchWall): the TV's own input-source chooser, the same one the remote's Input key opens. */
    fun openXiaomiChooser(context: Context): Boolean {
        val pkg = "com.mitv.tvhome.atv"
        val cls = "$pkg.app.tv.InputSourcePopupActivity"
        val exists = runCatching {
            context.packageManager.getPackageInfo(pkg, android.content.pm.PackageManager.GET_ACTIVITIES)
                .activities?.any { it.name == cls && it.exported } == true
        }.getOrDefault(false)
        if (!exists) return false
        watching = true
        return runCatching {
            context.startActivity(Intent().setClassName(pkg, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
        }.getOrDefault(false)
    }

    /** When the TV lists no inputs: open its own TV / input app. */
    fun openTvApp(context: Context): Boolean {
        val pm = context.packageManager
        if (start(context, Intent(Intent.ACTION_VIEW, TvContract.Channels.CONTENT_URI))) return true
        val pkg = listOf("com.mitv.tvplayer", "com.xiaomi.mitv.tvplayer", "com.android.tv", "com.google.android.tv")
            .firstOrNull { p -> pm.getLeanbackLaunchIntentForPackage(p) != null || pm.getLaunchIntentForPackage(p) != null }
            ?: return false
        val i = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg) ?: return false
        return start(context, i)
    }

    /** Exported activities of the TV's own apps, to find the one that switches inputs. */
    fun diagnose(context: Context): String {
        val pm = context.packageManager
        val pkgs = pm.getInstalledPackages(0).map { it.packageName }.filter { p ->
            p.contains("mitv") || p.contains("mediatek") || p.contains("xiaomi") || p.contains("tvplayer") || p == "com.android.tv"
        }
        val sb = StringBuilder()
        for (p in pkgs.sorted()) {
            val acts = runCatching { pm.getPackageInfo(p, android.content.pm.PackageManager.GET_ACTIVITIES).activities?.toList() }.getOrNull().orEmpty()
                .filter { it.exported }.map { it.name.removePrefix(p) }
            if (acts.isNotEmpty()) sb.append("■ ").append(p).append('\n').append(acts.joinToString("\n") { "  $it" }).append('\n')
        }
        return sb.toString()
    }

    private fun start(context: Context, i: Intent): Boolean {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (i.resolveActivity(context.packageManager) == null) return false
        return runCatching { context.startActivity(i) }.isSuccess
    }

    @Suppress("unused") private fun typeOf(info: TvInputInfo) = info.type
}
