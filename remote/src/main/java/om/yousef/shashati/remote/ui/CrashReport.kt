package om.yousef.shashati.remote.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

/** Saves the reason the app closed, so it can be shown and sent on the next launch. */
object CrashReport {
    private fun file(context: Context) = File(context.filesDir, "crash.txt")

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val build = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull()
                file(app).writeText("v$build · ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE} · ${t.name}\n" + e.stackTraceToString().take(6000))
            }
            previous?.uncaughtException(t, e)
        }
    }

    fun pending(context: Context): String? = file(context).takeIf { it.exists() }?.readText()

    fun clear(context: Context) { file(context).delete() }
}

@Composable
fun CrashScreen(text: String, onContinue: () -> Unit) {
    val context = LocalContext.current
    Box(Modifier.fillMaxSize()) {
        Background()
        Column(
            Modifier.fillMaxSize().systemBarsPadding().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("التطبيق انغلق المرة اللي فاتت", color = C.gold, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Text("اضغط «نسخ» وأرسل النص لـ Claude (أو صوّر الشاشة) عشان نعرف السبب.", color = C.dim, fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GoldButton("نسخ") {
                    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                        .setPrimaryClip(ClipData.newPlainText("crash", text))
                }
                TextButtonGlass("متابعة") { CrashReport.clear(context); onContinue() }
            }
            Card(Modifier.weight(1f)) {
                SelectionContainer(Modifier.verticalScroll(rememberScrollState())) {
                    Text(text, color = C.faint, fontSize = 11.sp, lineHeight = 15.sp)
                }
            }
        }
    }
}
