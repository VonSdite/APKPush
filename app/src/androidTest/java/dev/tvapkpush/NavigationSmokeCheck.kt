package dev.tvapkpush

import android.app.Instrumentation
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import dev.tvapkpush.adb.AdbPacket
import dev.tvapkpush.core.JobControl
import dev.tvapkpush.core.PushFailure
import dev.tvapkpush.core.TvDevice
import dev.tvapkpush.play.VerifiedDownload
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID

object NavigationSmokeCheck {
    private val tools = listOf("遥控器", "设备截屏", "文件传输", "应用管理", "进程管理", "设备信息", "实时日志", "手动命令", "重启设备")

    fun run(instrumentation: Instrumentation, report: (String) -> Unit): String {
        val automation = instrumentation.uiAutomation
        val application = instrumentation.targetContext.applicationContext as PushApplication
        val library = application.downloads
        val id = UUID.randomUUID().toString()
        val folder = library.staging(id)
        val control = JobControl()
        var activity: MainActivity? = null
        try {
            report("Preparing an owned APK fixture for navigation checks.")
            val file = File(folder, "base.apk")
            File(application.applicationInfo.sourceDir).copyTo(file)
            val info = application.packageManager.getPackageInfo(application.packageName, 0)
            library.save(id, folder, "APK Push UI Test", application.packageName, info.longVersionCode,
                "UI test fixture", listOf(VerifiedDownload.digest(file, control)), control)
            activity = instrumentation.startActivitySync(Intent(application, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            instrumentation.waitForIdleSync()
            var current = checkNotNull(activity)
            report("Checking tab selection, input preservation and download library navigation.")
            main(instrumentation) {
                find(current, "应用标签").performClick()
                (find(current, "搜索应用") as EditText).setText("Fossify")
                find(current, "下载分类").performClick()
                find(current, "工具箱标签").performClick()
                check(find(current, "工具箱标签").isSelected)
                tools.forEach { title ->
                    val item = find(current, title)
                    check(item.isShown && !item.isEnabled && !item.isClickable && !item.isFocusable) { "Tool active before connection: $title" }
                }
                check(views(current.window.decorView).filterIsInstance<Button>().none { it.isShown && it.text == "重启设备" })
                find(current, "推送标签").performClick()
                find(current, "应用标签").performClick()
                check(find(current, "下载分类").isSelected) { "Library selection was lost during tab switching" }
                find(current, "搜索分类").performClick()
                check((find(current, "搜索应用") as EditText).text.toString() == "Fossify") { "Search input was lost during tab switching" }
            }
            report("Checking saved devices before and after switching filters.")
            checkDevicePicker(instrumentation, current, application.controller)
            report("Checking toolbox connection and authorization states.")
            checkToolbox(instrumentation, current)
            report("Checking single and multiple document selection.")
            val first = Uri.parse("content://fixture/a")
            val second = Uri.parse("content://fixture/b")
            val selection = Intent().setData(first)
            check(selection.toolFileUris() == listOf(first))
            selection.clipData = ClipData.newRawUri("Files", first).apply { addItem(ClipData.Item(second)) }
            check(selection.toolFileUris() == listOf(first, second))
            selection.data = null
            check(selection.toolFileUris() == listOf(first, second))
            report("Checking recreation with the app tab selected and a sheet open.")
            var dismissCount = 0
            val sheet = main(instrumentation) {
                AppSheet.show(current, "Navigation test") { body, dialog ->
                    AppSheet.message(body, "Activity lifecycle check")
                    dialog.setOnDismissListener { dismissCount++ }
                }
            }
            val monitor = instrumentation.addMonitor(MainActivity::class.java.name, null, false)
            try {
                main(instrumentation) { current.recreate() }
                current = monitor.waitForActivityWithTimeout(10_000) as? MainActivity ?: error("Activity recreation timed out")
                activity = current
            } finally { instrumentation.removeMonitor(monitor) }
            instrumentation.waitForIdleSync()
            await { main(instrumentation) { current.hasWindowFocus() && !application.play.state.busy } }
            report("Checking restored state and opening APK sources.")
            main(instrumentation) {
                check(!sheet.isShowing) { "Sheet remained visible after activity recreation" }
                check(dismissCount == 1) { "Sheet dismiss listener did not run exactly once" }
                check(find(current, "应用标签").isSelected) { "Active tab was lost during recreation" }
                check((find(current, "搜索应用") as EditText).text.toString() == "Fossify") { "Search input was lost during recreation" }
                find(current, "推送标签").performClick()
                val source = find(current, "选择 APK")
                check(source.isEnabled && source.performClick()) { "APK source selector was disabled" }
            }
            report("Selecting the download library from the APK source sheet.")
            var libraryAction: AccessibilityNodeInfo? = null
            await {
                libraryAction = automation.rootInActiveWindow?.findAccessibilityNodeInfosByText("从下载库选择")
                    ?.singleOrNull { it.isClickable && it.text?.toString() == "从下载库选择" }
                libraryAction != null
            }
            check(libraryAction!!.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "Library source action was unavailable" }
            automation.waitForIdle(100, 5_000)
            main(instrumentation) {
                check(find(current, "下载分类").isSelected) { "Library shortcut opened the wrong section" }
            }
            await { !application.play.state.busy }
            main(instrumentation) {
                fixtureAction(current).performClick()
                check(find(current, "推送标签").isSelected) { "Selecting a download did not open the push tab" }
            }
            await { !application.controller.state.busy }
            check(application.controller.state.apk?.libraryId == id) { "Selected download was not passed to the push page" }
            main(instrumentation) { find(current, "应用标签").performClick() }
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            instrumentation.waitForIdleSync()
            main(instrumentation) {
                check(find(current, "推送标签").isSelected) { "Back did not return to the push tab" }
                check(!current.isFinishing) { "Back unexpectedly finished the activity" }
            }
            return "Bottom tabs, preserved input and section, activity recreation, sheet dismissal, library-to-push selection and Back navigation passed.\n"
        } finally {
            main(instrumentation) {
                application.controller.clearDownload(id)
                application.play.delete(id)
                activity?.finish()
            }
            await { !application.play.state.busy && !application.play.state.libraryBusy }
            if (folder.exists()) folder.deleteRecursively()
            if (library.list().any { it.libraryId == id }) library.delete(id)
        }
    }

    private fun checkDevicePicker(instrumentation: Instrumentation, activity: MainActivity, controller: PushController) {
        // 使用回环地址，首次显示不依赖真实设备响应或测试机的保存记录。
        val saved = (1..5).map { TvDevice("fixture-$it", "Device $it", "127.0.0.1", 5550 + it) }
        val dialog = main(instrumentation) {
            DevicePicker(AppUi(activity), controller, {}, saved) {}.show {}
        }
        try {
            instrumentation.waitForIdleSync()
            val root = dialog.window!!.decorView
            val list = main(instrumentation) { views(root).filterIsInstance<ListView>().single() }
            fun choose(title: String) {
                main(instrumentation) { views(root).filterIsInstance<Button>().single { it.text == title }.performClick() }
                instrumentation.waitForIdleSync()
            }
            val initialHeight = main(instrumentation) {
                check(list.count == saved.size && list.childCount > 0) { "Saved devices missing on first open" }
                val first = list.getChildAt(0)
                check(first.bottom <= list.height) { "First saved device clipped: row=${first.bottom}, list=${list.height}" }
                list.height
            }
            choose("只看可达")
            main(instrumentation) { check(list.count == 0) { "Unreachable devices survived the filter" } }
            choose("全部设备")
            main(instrumentation) {
                check(list.count == saved.size && list.height == initialHeight) {
                    "Inconsistent device list height: initial=$initialHeight, restored=${list.height}"
                }
            }
        } finally { main(instrumentation) { dialog.dismiss() } }
    }

    private fun checkToolbox(instrumentation: Instrumentation, activity: MainActivity) {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5_000
            val device = TvDevice("test", "Fixture", "127.0.0.1", server.localPort)
            val page = main(instrumentation) {
                ToolboxPage(activity, { error("Unexpected device selection") }, { _, _ -> error("Unexpected file picker") })
            }
            lateinit var link: DeviceConnection
            link = DeviceConnection(device) { page.bind(link, false) }
            fun button(text: String) = views(page.view).filterIsInstance<Button>().single { it.text == text }
            fun verify(enabled: Boolean) {
                tools.forEach { title ->
                    val item = views(page.view).first { it.contentDescription == title }
                    check(item.isEnabled == enabled && item.isClickable == enabled && item.isFocusable == enabled) {
                        "Unexpected tool availability: $title, expected=$enabled"
                    }
                }
            }
            try {
                main(instrumentation) {
                    verify(false)
                    page.bind(link, false)
                    verify(false)
                    button("连接").performClick()
                    verify(false)
                }
                server.accept().use { peer ->
                    peer.soTimeout = 5_000
                    val input = peer.getInputStream()
                    check(AdbPacket.read(input).command == "CNXN")
                    repeat(2) {
                        AdbPacket("AUTH", 1, 0, ByteArray(20)).write(peer.getOutputStream())
                        check(AdbPacket.read(input).command == "AUTH")
                    }
                    main(instrumentation) {
                        check(link.phase == ConnectionPhase.AUTHORIZING)
                        verify(false)
                    }
                    AdbPacket("CNXN", 0x01000000, 4096).write(peer.getOutputStream())
                    await { main(instrumentation) { views(page.view).any { it is Button && it.text == "断开" } } }
                    main(instrumentation) {
                        verify(true)
                        page.bind(link, true)
                        verify(false)
                        page.bind(link, false)
                        verify(true)
                        link.run("Checking rejection", task = { _, _ -> throw PushFailure("TEST", "Rejected") }) {
                            error("Rejected command succeeded")
                        }
                    }
                    await { main(instrumentation) { !link.busy } }
                    main(instrumentation) {
                        verify(true)
                        link.background(finishing = false)
                        check(link.connected)
                    }
                }
                main(instrumentation) { link.foreground() }
                server.accept().use { peer ->
                    peer.soTimeout = 5_000
                    val input = peer.getInputStream()
                    check(AdbPacket.read(input).command == "CNXN")
                    AdbPacket("CNXN", 0x01000000, 4096).write(peer.getOutputStream())
                    await { main(instrumentation) { link.connected && !link.busy } }
                    main(instrumentation) {
                        verify(true)
                        button("断开").performClick()
                        verify(false)
                    }
                    check(input.read() == -1)
                }
            } finally { main(instrumentation) { link.close() } }
        }
    }

    private fun find(activity: MainActivity, description: String): View =
        views(activity.window.decorView).first { it.contentDescription?.toString() == description }

    private fun fixtureAction(activity: MainActivity): Button {
        val title = views(activity.window.decorView).filterIsInstance<TextView>().first { it.isShown && it.text == "APK Push UI Test" }
        var parent = title.parent as? View
        while (parent != null) {
            views(parent).filterIsInstance<Button>().singleOrNull { it.isShown && it.text == "推送" }?.let { return it }
            parent = parent.parent as? View
        }
        error("Owned fixture push action was not found")
    }

    private fun views(root: View): Sequence<View> = sequence {
        yield(root)
        if (root is ViewGroup) for (index in 0 until root.childCount) yieldAll(views(root.getChildAt(index)))
    }

    private fun <T> main(instrumentation: Instrumentation, action: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(action) }
        return result!!.getOrThrow()
    }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (!condition()) {
            check(SystemClock.uptimeMillis() < deadline) { "UI operation timed out" }
            SystemClock.sleep(50)
        }
    }
}
