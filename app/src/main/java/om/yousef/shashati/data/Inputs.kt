package om.yousef.shashati.data

import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.media.tv.TvInputManager

/** The TV's input sources (HDMI ports, AV, the tuner) and opening one. */
object Inputs {
    /** True from opening an input until the Home key; the stock home app (which plays HDMI) is allowed meanwhile. */
    @Volatile var watching = false

    data class Source(val id: String, val label: String, val connected: Boolean, val passthrough: Boolean)

    /** Whether the TV really reports which ports have a device (some say "connected" for all). */
    var stateKnown = false
        private set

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
        stateKnown = list.any { !it.connected } && list.any { it.connected && it.passthrough }
        return list.sortedWith(compareByDescending<Source> { stateKnown && it.connected }.thenByDescending { it.passthrough }.thenBy { it.label })
    }

    /** Xiaomi TVs: the TV's own input-source chooser, the same one the remote's Input key opens. */
    fun openXiaomiChooser(context: Context): Boolean {
        val pkg = "com.mitv.tvhome.atv"
        val cls = "$pkg.app.tv.InputSourcePopupActivity"
        val exists = runCatching {
            context.packageManager.getPackageInfo(pkg, android.content.pm.PackageManager.GET_ACTIVITIES)
                .activities?.any { it.name == cls && it.exported } == true
        }.getOrDefault(false)
        if (!exists) return false
        watching = true
        return start(context, Intent().setClassName(pkg, cls))
    }

    /** Other TVs: open one input directly. */
    fun open(context: Context, s: Source): Boolean {
        watching = true
        val uri = if (s.passthrough) TvContract.buildChannelUriForPassthroughInput(s.id) else TvContract.buildChannelsUriForInput(s.id)
        return start(context, Intent(Intent.ACTION_VIEW, uri))
    }

    /** When the TV lists no inputs: open its own TV app. */
    fun openTvApp(context: Context): Boolean {
        watching = true
        return start(context, Intent(Intent.ACTION_VIEW, TvContract.Channels.CONTENT_URI))
    }

    private fun start(context: Context, i: Intent): Boolean =
        runCatching { context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true }.getOrDefault(false)
}
