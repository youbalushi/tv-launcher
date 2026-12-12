package om.yousef.shashati.data

import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.net.Uri

/** The TV's input sources (HDMI ports, devices on them, the tuner) and opening one. */
object Inputs {
    data class Source(val id: String, val label: String, val connected: Boolean, val passthrough: Boolean)

    fun list(context: Context): List<Source> {
        val m = context.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager ?: return emptyList()
        val infos = runCatching { m.tvInputList }.getOrDefault(emptyList())
        // A device on an HDMI port (e.g. "PlayStation 4") shows instead of its port.
        val withChild = infos.mapNotNull { it.parentId }.toSet()
        return infos
            .filter { runCatching { !it.isHidden(context) }.getOrDefault(true) && it.id !in withChild }
            .map { info ->
                val label = runCatching { info.loadCustomLabel(context)?.toString() }.getOrNull()
                    ?.takeIf { it.isNotBlank() } ?: runCatching { info.loadLabel(context).toString() }.getOrDefault(info.id)
                val state = runCatching { m.getInputState(info.id) }.getOrDefault(TvInputManager.INPUT_STATE_CONNECTED)
                Source(info.id, label, state != TvInputManager.INPUT_STATE_DISCONNECTED, info.isPassthroughInput)
            }
            .sortedWith(compareByDescending<Source> { it.connected }.thenByDescending { it.passthrough }.thenBy { it.label })
    }

    fun open(context: Context, s: Source): Boolean {
        val uri: Uri = if (s.passthrough) TvContract.buildChannelUriForPassthroughInput(s.id) else TvContract.buildChannelsUriForInput(s.id)
        return start(context, Intent(Intent.ACTION_VIEW, uri))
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

    private fun start(context: Context, i: Intent): Boolean {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (i.resolveActivity(context.packageManager) == null) return false
        return runCatching { context.startActivity(i) }.isSuccess
    }

    @Suppress("unused") private fun typeOf(info: TvInputInfo) = info.type
}
