package om.yousef.shashati.remote.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import om.yousef.shashati.remote.net.Releases

/** Choose which test build every TV gets: publishing makes the TVs show «تحديث جديد». */
@Composable
fun PublishScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("remote", android.content.Context.MODE_PRIVATE) }
    var token by remember { mutableStateOf(prefs.getString("ghToken", "") ?: "") }
    var editToken by remember { mutableStateOf(token.isBlank()) }
    val builds = remember { mutableStateListOf<Releases.Build>() }
    var published by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Releases.Build?>(null) }

    fun load() {
        busy = true
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val all = Releases.list(token)
                    val pub = Releases.published(token)?.number
                    all to pub
                }
            }.onSuccess { (all, pub) ->
                builds.clear(); builds.addAll(all); published = pub
            }.onFailure { message = "ما قدرت أجيب النسخ: ${it.message}" }
            busy = false
        }
    }
    LaunchedEffect(Unit) { load() }

    Box(Modifier.fillMaxSize()) {
        Background()
        Column(
            Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            BackHeader("نشر التحديث", "اختر النسخة اللي توصل لكل التلفزيونات") { if (!busy) onClose() }

            Card {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("كل تعديل يطلع «تجريبية». جرّبها على تلفزيون واحد من صفحة التثبيت.", color = C.dim, fontSize = 13.sp)
                    Text("لما تنشر نسخة، كل التلفزيونات يطلع فيها زر «تحديث جديد».", color = C.dim, fontSize = 13.sp)
                }
            }

            if (editToken) {
                Text("مفتاح GitHub (مرة وحدة)", color = C.gold, fontWeight = FontWeight.Medium)
                Card {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("١. افتح الرابط تحت وسجّل دخول GitHub", color = C.dim, fontSize = 13.sp)
                        Text("٢. Token name: شاشتي · Expiration: No expiration", color = C.dim, fontSize = 13.sp)
                        Text("٣. Repository access ← Only select repositories ← tv-launcher", color = C.dim, fontSize = 13.sp)
                        Text("٤. Permissions ← Contents ← Read and write", color = C.dim, fontSize = 13.sp)
                        Text("٥. Generate token ← انسخه والصقه هنا", color = C.dim, fontSize = 13.sp)
                        TextButtonGlass("فتح صفحة إنشاء المفتاح") {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/settings/personal-access-tokens/new")))
                            }
                        }
                    }
                }
                Field(token, { token = it.trim() }, "github_pat_…", Modifier.fillMaxWidth(), ltr = true)
                GoldButton("حفظ المفتاح", Modifier.fillMaxWidth(), enabled = token.length > 20) {
                    prefs.edit().putString("ghToken", token).apply()
                    editToken = false
                    message = "انحفظ المفتاح في هذا الجوال بس."
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("النسخ", color = C.gold, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = C.gold, strokeWidth = 2.dp)
                else TextButtonGlass("تحديث القائمة") { load() }
            }
            Card {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (builds.isEmpty() && !busy) Text("ما في نسخ", color = C.faint, fontSize = 13.sp)
                    builds.forEach { b ->
                        val isPub = b.number == published
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("الإصدار ${b.number}", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    b.date + " · " + when {
                                        isPub -> "المنشورة حاليًا"
                                        b.test -> "تجريبية"
                                        else -> "منشورة سابقًا"
                                    },
                                    color = if (isPub) C.green else C.faint, fontSize = 12.sp
                                )
                            }
                            if (!isPub && b.test && b.number > (published ?: 0) && b.apk != null) {
                                TextButtonGlass("نشر") {
                                    if (token.isBlank()) { editToken = true; message = "أضف مفتاح GitHub أول" } else confirm = b
                                }
                            }
                        }
                    }
                }
            }

            confirm?.let { b ->
                Card {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("تنشر الإصدار ${b.number} لكل التلفزيونات؟", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            GoldButton("نعم، انشر", enabled = !busy) {
                                busy = true; confirm = null
                                scope.launch {
                                    runCatching { withContext(Dispatchers.IO) { Releases.publish(token, b) } }
                                        .onSuccess { message = "تم ✓ الإصدار ${b.number} صار المنشور. التلفزيونات بتعرض زر التحديث خلال ساعات أو لما ترجع للرئيسية." ; busy = false; load() }
                                        .onFailure { message = "ما انتشر: ${it.message}"; busy = false }
                                }
                            }
                            TextButtonGlass("إلغاء") { confirm = null }
                        }
                    }
                }
            }

            message?.let {
                Text(
                    it, Modifier.fillMaxWidth().background(Color(0x22FFFFFF), RoundedCornerShape(14.dp)).padding(14.dp),
                    color = if (it.startsWith("تم")) C.green else Color(0xFFFFE2A8), fontSize = 14.sp
                )
            }
            if (!editToken) TextButtonGlass("تغيير مفتاح GitHub") { editToken = true }
            Spacer(Modifier.height(30.dp))
        }
    }
}
