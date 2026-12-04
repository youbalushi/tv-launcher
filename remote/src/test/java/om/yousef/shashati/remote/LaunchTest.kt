package om.yousef.shashati.remote

import android.content.Context
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LaunchTest {
    @get:Rule val rule = createEmptyComposeRule()

    private fun seed(last: String?) {
        val sp = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("remote", Context.MODE_PRIVATE)
        sp.edit().clear()
            .putString("tvs", """[{"host":"10.133.141.156","name":"TV","token":"abc","keys":true},{"host":"192.168.100.17","name":"TV","token":"","keys":false}]""")
            .apply { if (last != null) putString("last", last) }
            .commit()
    }

    @Test fun listAndRename() {
        seed(null)
        ActivityScenario.launch(MainActivity::class.java).use {
            Thread.sleep(3000); rule.waitForIdle()
            rule.onAllNodesWithText("تسمية").onFirst().performClick()
            rule.waitForIdle()
            rule.onAllNodesWithText("إلغاء").onFirst().performClick()
            rule.waitForIdle()
        }
    }

    @Test fun openLastTv() {
        seed("10.133.141.156")
        ActivityScenario.launch(MainActivity::class.java).use {
            Thread.sleep(4000); rule.waitForIdle()
        }
    }

    @Test fun speedAndInstallPages() {
        seed(null)
        ActivityScenario.launch(MainActivity::class.java).use {
            Thread.sleep(3000); rule.waitForIdle()
            rule.onAllNodesWithText("تسريع التلفزيون").onFirst().performClick(); rule.waitForIdle()
        }
    }
}
