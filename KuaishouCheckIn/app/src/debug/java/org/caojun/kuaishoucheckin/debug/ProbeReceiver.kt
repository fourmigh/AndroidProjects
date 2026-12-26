package org.caojun.kuaishoucheckin.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import org.caojun.kuaishoucheckin.accessibility.KuaishouAccessibilityService
import java.io.File

/**
 * debug-only：收到 adb 广播后抓取当前活动窗口的无障碍节点，写入应用私有目录。
 *
 * 触发：
 * adb shell am broadcast -a org.caojun.kuaishoucheckin.action.PROBE \
 *     -n org.caojun.kuaishoucheckin/.debug.ProbeReceiver
 */
class ProbeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val snapshot = KuaishouAccessibilityService.capture()
        val report = if (snapshot == null) {
            "serviceConnected=${KuaishouAccessibilityService.isConnected()}\n" +
                "snapshot=null (service not connected or rootInActiveWindow is null)"
        } else {
            snapshot.toReport()
        }
        val file = File(context.filesDir, "accessibility_probe.txt")
        runCatching { file.writeText(report) }
        Log.i("AccessibilityProbe", "captured: " + report.lineSequence().take(4).joinToString(" | "))
    }
}
