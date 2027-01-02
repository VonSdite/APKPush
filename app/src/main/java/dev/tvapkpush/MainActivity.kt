package dev.tvapkpush

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Path
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.*
import dev.tvapkpush.core.InputRules
import dev.tvapkpush.core.ApkFile
import dev.tvapkpush.core.Stage
import dev.tvapkpush.core.TvDevice
import dev.tvapkpush.install.LocalDevice
import dev.tvapkpush.install.LocalInstallActivity
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val ui = AppUi(this)
    private val controller get() = (application as PushApplication).controller
    private val ink = AppPalette.INK
    private val secondary = AppPalette.SECONDARY
    private val blue = AppPalette.BLUE
    private val pageColor = AppPalette.BACKGROUND
    private val separator = AppPalette.LINE
    private val green = AppPalette.SUCCESS
    private val warning = AppPalette.WARNING

    private lateinit var deviceCard: DeviceCard
    private lateinit var fileRow: LinearLayout
    private lateinit var fileIcon: ImageView
    private val iconWorker = Executors.newSingleThreadExecutor { Thread(it, "apk-icon") }
    private var iconKey: String? = null
    private lateinit var fileTitle: TextView
    private lateinit var fileSubtitle: TextView
    private lateinit var fileActions: LinearLayout
    private lateinit var replaceApk: Button
    private lateinit var clearApk: Button
    private lateinit var installHere: TextView
    private lateinit var localDevice: LocalDevice
    private lateinit var statusCard: LinearLayout
    private lateinit var statusTitle: TextView
    private lateinit var statusMessage: TextView
    private lateinit var statusDetails: Button
    private lateinit var progress: ProgressBar
    private lateinit var progressText: TextView
    private lateinit var primary: Button
    private var moreMenu: PopupWindow? = null
    private var devicePicker: DevicePicker? = null
    private lateinit var pages: FrameLayout
    private lateinit var pushPage: LinearLayout
    private lateinit var pushScroll: ScrollView
    private lateinit var pushTab: LinearLayout
    private lateinit var appsTab: LinearLayout
    private lateinit var toolsTab: LinearLayout
    private var toolbox: ToolboxPage? = null
    private var fileDestination: Bundle? = null
    private var playPage: PlayPage? = null
    private var playSavedState: Bundle? = null
    private enum class Page { PUSH, APPS, TOOLS }
    private var currentPage = Page.PUSH
    private var started = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        playSavedState = savedInstanceState?.getBundle("play_page")
        buildScreen()
        fileDestination = savedInstanceState?.getBundle("tool_destination")
        showPage(when {
            savedInstanceState?.getBoolean("tools_selected") == true -> Page.TOOLS
            savedInstanceState?.getBoolean("apps_selected") == true -> Page.APPS
            else -> Page.PUSH
        })
        pushScroll.post { pushScroll.scrollTo(0, savedInstanceState?.getInt("push_scroll") ?: 0) }
        if (savedInstanceState == null) handleIncoming(intent)
    }

    override fun onStart() {
        super.onStart()
        localDevice = LocalDevice.read(this)
        started = true
        controller.connectionChanged = ::renderConnection
        controller.listener = ::render
        controller.connection?.foreground()
        render(controller.state)
        playPage?.start()
        (application as PushApplication).play.enterForeground()
    }

    override fun onStop() {
        moreMenu?.dismiss()
        devicePicker?.dismiss()
        started = false
        controller.listener = null
        controller.connectionChanged = null
        if (!isChangingConfigurations) {
            if (controller.state.busy) controller.cancel()
            controller.connection?.background(isFinishing)
        }
        playPage?.stop(isChangingConfigurations)
        if (!isChangingConfigurations) (application as PushApplication).play.leaveForeground()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onStop()
    }

    override fun onDestroy() {
        iconWorker.shutdownNow()
        playPage?.destroy()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("apps_selected", currentPage == Page.APPS)
        outState.putBoolean("tools_selected", currentPage == Page.TOOLS)
        outState.putBundle("tool_destination", fileDestination)
        outState.putInt("push_scroll", pushScroll.scrollY)
        outState.putBundle("play_page", playPage?.saveState() ?: playSavedState)
        super.onSaveInstanceState(outState)
    }

    @Deprecated("兼容 Android 10 及以上系统的返回键")
    override fun onBackPressed() {
        if (currentPage == Page.APPS && playPage?.cancelSelection() == true) return
        if (currentPage != Page.PUSH) showPage(Page.PUSH) else super.onBackPressed()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncoming(intent)
    }

    @Deprecated("兼容所有受支持系统版本的文件选择回调")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICK_APK && resultCode == RESULT_OK) data?.data?.let { controller.import(it) }
        if (requestCode == PICK_TOOL_FILE) {
            val target = fileDestination ?: return
            fileDestination = null
            if (currentPage != Page.TOOLS) return
            val files = if (resultCode == RESULT_OK) data?.toolFileUris().orEmpty() else emptyList()
            toolbox?.receiveSelection(files, target.getString("folder").orEmpty(), target.getString("device").orEmpty(),
                target.getString("address").orEmpty())
        }
    }

    @Suppress("DEPRECATION")
    private fun pickToolFile(device: TvDevice, folder: String) {
        fileDestination = Bundle().apply {
            putString("device", device.id)
            putString("address", device.address)
            putString("folder", folder)
        }
        for (action in listOf(Intent.ACTION_OPEN_DOCUMENT, Intent.ACTION_GET_CONTENT)) {
            try {
                startActivityForResult(Intent(action).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }, PICK_TOOL_FILE)
                return
            } catch (_: android.content.ActivityNotFoundException) {
                continue
            } catch (_: SecurityException) {
                continue
            }
        }
        fileDestination = null
        ui.toast("无法打开文件选择器，请检查本机文件管理应用")
    }

    private fun handleIncoming(intent: Intent) {
        if (intent.getBooleanExtra("show_downloads", false)) {
            showPage(Page.APPS)
            playPage?.showLibrary()
            intent.removeExtra("show_downloads")
        }
        @Suppress("DEPRECATION")
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_SEND -> intent.getParcelableExtra(Intent.EXTRA_STREAM) ?: intent.clipData?.getItemAt(0)?.uri
            Intent.ACTION_VIEW -> intent.data
            else -> null
        }
        if (uri != null) {
            showPage(Page.PUSH)
            if (controller.state.busy) Toast.makeText(this, "请等待当前任务结束", Toast.LENGTH_SHORT).show()
            else controller.import(uri)
        }
    }

    private fun buildScreen() {
        val compact = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val wide = compact && resources.configuration.fontScale <= 1.3f
        val root = column().apply { setBackgroundColor(pageColor) }
        pages = FrameLayout(this)
        root.addView(pages, LinearLayout.LayoutParams(-1, 0, 1f))
        pushPage = column()
        pages.addView(pushPage, FrameLayout.LayoutParams(-1, -1))
        val contentWidth = dp(minOf(resources.configuration.screenWidthDp, if (wide) 760 else 560))
        val page = column().apply { setPadding(dp(24), dp(12), dp(24), dp(8)) }
        pushScroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            addView(page, FrameLayout.LayoutParams(contentWidth, -2, Gravity.CENTER_HORIZONTAL))
        }
        pushPage.addView(pushScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        page.addView(ui.header("推送", "更多选项", action = ::showMenu), margin(bottom = if (compact) 4 else 12))

        val selection = if (wide) row() else column()
        page.addView(selection, LinearLayout.LayoutParams(-1, -2, 1f))
        fileRow = column().apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(if (compact) 180 else 300)
            setPadding(dp(16), dp(if (compact) 16 else 32), dp(16), dp(if (compact) 16 else 32))
            isFocusable = true
            setOnClickListener { if (controller.state.apk == null) chooseApk() else showApkDetails() }
        }
        val iconSize = if (compact) 72 else 104
        fileIcon = object : ImageView(this) {
            private val shape = Path()
            override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
                super.onSizeChanged(width, height, oldWidth, oldHeight)
                shape.reset()
                val radius = dp(if (compact) 20 else 28).toFloat()
                shape.addRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, Path.Direction.CW)
            }
            override fun onDraw(canvas: Canvas) {
                val saved = canvas.save()
                canvas.clipPath(shape)
                super.onDraw(canvas)
                canvas.restoreToCount(saved)
            }
        }.apply {
            background = rounded(AppPalette.SURFACE, if (compact) 20 else 28)
            setPadding(dp(24), dp(24), dp(24), dp(24))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        fileRow.addView(fileIcon, LinearLayout.LayoutParams(dp(iconSize), dp(iconSize)).apply { bottomMargin = dp(if (compact) 16 else 24) })
        fileTitle = label("选择安装包", if (compact) 21 else 24, ink, true).apply {
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        fileSubtitle = label("从文件或下载库选择", 13, secondary).apply {
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            fontFeatureSettings = "tnum"
        }
        fileRow.addView(fileTitle, margin())
        fileRow.addView(fileSubtitle, margin(top = 10).apply { width = -2; gravity = Gravity.CENTER_HORIZONTAL })
        fileActions = row().apply { gravity = Gravity.CENTER }
        replaceApk = button("更换安装包") { chooseApk() }.apply {
            textSize = 14f
        }
        clearApk = button("取消选择") { controller.clearApk() }.apply {
            textSize = 14f
            setTextColor(secondary)
        }
        fileActions.addView(replaceApk, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(10) })
        fileActions.addView(clearApk, LinearLayout.LayoutParams(0, -2, 1f))
        fileRow.addView(fileActions, margin(top = 24).apply { width = dp(280).coerceAtMost(contentWidth - dp(80)) })
        installHere = LocalInstallActivity.link(this, 14f) {
            controller.state.apk?.let { LocalInstallActivity.open(this, it) }
        }
        fileRow.addView(installHere, margin(top = 12).apply { width = -2; gravity = Gravity.CENTER_HORIZONTAL })
        selection.addView(fileRow, if (wide) weight().apply { marginEnd = dp(32) } else LinearLayout.LayoutParams(-1, -2, 1f))

        val destination = column()
        selection.addView(destination, if (wide) weight() else margin())
        deviceCard = DeviceCard(ui, ::selectDevice)
        destination.addView(deviceCard.view, margin())

        statusCard = column().apply { setPadding(dp(4), dp(16), dp(4), dp(4)) }
        val statusHeader = row()
        statusTitle = label("", 16, ink, true)
        statusHeader.addView(statusTitle, weight())
        statusDetails = button("详情") { showStatusDetails() }.apply { textSize = 13f; setTextColor(secondary) }
        statusHeader.addView(statusDetails)
        statusCard.addView(statusHeader)
        statusMessage = label("", 14, secondary).apply { setLineSpacing(dp(3).toFloat(), 1f) }
        statusCard.addView(statusMessage, margin(top = 6))
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressTintList = ColorStateList.valueOf(blue)
            progressBackgroundTintList = ColorStateList.valueOf(separator)
            indeterminateTintList = ColorStateList.valueOf(blue)
        }
        statusCard.addView(progress, LinearLayout.LayoutParams(-1, dp(3)).apply { topMargin = dp(12) })
        progressText = label("", 12, secondary).apply { fontFeatureSettings = "tnum" }
        statusCard.addView(progressText, margin(top = 10))
        destination.addView(statusCard, margin())

        val footer = column().apply { setPadding(dp(24), dp(16), dp(24), dp(if (compact) 16 else 24)) }
        primary = button("推送并安装", filled = true) { performPrimaryAction() }.apply {
            minHeight = dp(56)
            minimumHeight = dp(56)
            textSize = 16f
        }
        footer.addView(primary, margin())
        pushPage.addView(footer, LinearLayout.LayoutParams(contentWidth, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })

        val navigation = column().apply { setBackgroundColor(Color.WHITE) }
        navigation.addView(divider(), LinearLayout.LayoutParams(-1, 1))
        val tabs = row()
        pushTab = tab("推送", UiIcon.Kind.PUSH) { showPage(Page.PUSH) }
        appsTab = tab("应用", UiIcon.Kind.APPS) { showPage(Page.APPS) }
        toolsTab = tab("工具箱", UiIcon.Kind.TOOLS) { showPage(Page.TOOLS) }
        tabs.addView(pushTab, weight())
        tabs.addView(appsTab, weight())
        tabs.addView(toolsTab, weight())
        navigation.addView(tabs, LinearLayout.LayoutParams(minOf(contentWidth, dp(480)), -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
        root.addView(navigation)
        setContentView(root)
    }

    private fun tab(title: String, kind: UiIcon.Kind, action: () -> Unit) = column().apply {
        val compact = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        orientation = if (compact) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        minimumHeight = dp(if (compact) 44 else 56)
        setPadding(dp(8), dp(7), dp(8), dp(6))
        background = ripple(Color.TRANSPARENT, 16)
        isFocusable = true
        contentDescription = "${title}标签"
        val colors = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()), intArrayOf(blue, secondary))
        addView(icon(kind, secondary), LinearLayout.LayoutParams(dp(22), dp(22)))
        addView(label(title, 11, secondary, true).apply {
            setTextColor(colors)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, margin(top = if (compact) 0 else 3).apply { width = -2; marginStart = if (compact) dp(8) else 0 })
        setOnClickListener { action() }
    }

    private fun showPage(page: Page) {
        val apps = page == Page.APPS
        val tools = page == Page.TOOLS
        if (!apps) playPage?.cancelSelection()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(pages.windowToken, 0)
        currentFocus?.clearFocus()
        if (apps && playPage == null) {
            playPage = PlayPage(this, playSavedState, { showPage(Page.PUSH) }, ::updateKeepScreenOn).also {
                pages.addView(it.view, FrameLayout.LayoutParams(-1, -1))
                if (started) it.start()
            }
            playSavedState = null
        }
        if (tools && toolbox == null) {
            toolbox = ToolboxPage(this, ::selectDevice, ::pickToolFile).also {
                pages.addView(it.view, FrameLayout.LayoutParams(-1, -1))
                it.bind(controller.connection, controller.state.busy)
            }
        }
        currentPage = page
        pushPage.visibility = visible(page == Page.PUSH)
        playPage?.view?.visibility = visible(apps)
        toolbox?.view?.visibility = visible(tools)
        fun select(tab: LinearLayout, kind: UiIcon.Kind, active: Boolean) {
            tab.isSelected = active
            (tab.getChildAt(0) as ImageView).setImageDrawable(UiIcon(kind, if (active) blue else secondary))
        }
        select(pushTab, UiIcon.Kind.PUSH, page == Page.PUSH)
        select(appsTab, UiIcon.Kind.APPS, apps)
        select(toolsTab, UiIcon.Kind.TOOLS, tools)
        updateKeepScreenOn()
    }

    private fun updateKeepScreenOn() {
        val state = controller.state
        val playBusy = playPage?.busy == true
        enable(fileRow, !state.busy && (state.apk != null || !playBusy))
        enable(replaceApk, !state.busy && !playBusy)
        enable(clearApk, !state.busy)
        enable(installHere, !state.busy && !playBusy)
        val foregroundPlayTask = playPage?.foregroundBusy == true
        if (started && (state.busy || foregroundPlayTask)) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun renderConnection() {
        val state = controller.state
        val link = controller.connection
        deviceCard.bind(link, state.busy, state.hasPending)
        toolbox?.bind(link, state.busy)
        devicePicker?.render()
        if (!state.busy) {
            val ready = link?.busy != true && (state.decision != null || state.hasPending || state.installed != null ||
                (link != null && state.apk != null))
            primary.isEnabled = ready
            primary.background = ripple(if (ready) blue else AppPalette.SURFACE, 18)
            primary.setTextColor(if (ready) Color.WHITE else secondary)
        }
    }

    private fun render(state: ScreenState) {
        renderConnection()
        val apk = state.apk
        fileTitle.text = apk?.label ?: "选择安装包"
        fileSubtitle.text = apk?.let { "${it.versionName} · ${size(it.size)}" } ?: "从文件或下载库选择"
        fileRow.contentDescription = if (apk == null) "选择 APK" else "安装包详情"
        fileActions.visibility = visible(apk != null)
        installHere.visibility = visible(apk != null && !localDevice.check(apk).blocked)
        showApkIcon(apk)

        val stage = state.progress.stage
        val failed = stage == Stage.FAILED || stage == Stage.UNCERTAIN
        statusCard.visibility = visible(stage != Stage.IDLE)
        statusTitle.text = when (stage) {
            Stage.IDLE -> ""
            Stage.PREPARING -> "正在读取"
            Stage.CONNECTING -> "正在连接"
            Stage.AUTHORIZING -> "在设备上授权"
            Stage.CHECKING -> "正在检查"
            Stage.UPLOADING -> "正在发送"
            Stage.INSTALLING -> "正在安装"
            Stage.VERIFYING -> "正在核对"
            Stage.SUCCESS -> if (state.progress.message.startsWith("已请求")) "已请求打开" else "安装完成"
            Stage.FAILED -> "未能完成"
            Stage.CANCELLED -> "已取消"
            Stage.UNCERTAIN -> "结果待确认"
        }
        statusTitle.setTextColor(when { stage == Stage.SUCCESS -> green; failed -> warning; else -> ink })
        statusMessage.text = when (stage) {
            Stage.AUTHORIZING -> "请在设备上选择「允许」。"
            Stage.INSTALLING, Stage.VERIFYING -> "停止等待不会中止设备上的安装。"
            Stage.SUCCESS -> ""
            Stage.FAILED -> state.progress.message.lineSequence().firstOrNull().orEmpty()
            Stage.UNCERTAIN -> "设备可能仍在安装，请重新连接核对。"
            Stage.CANCELLED -> if (state.hasPending) "下次连接时清理临时文件。" else ""
            else -> ""
        }
        statusMessage.visibility = visible(statusMessage.text.isNotBlank())
        statusDetails.visibility = visible(!state.busy && (failed || state.hasPending || stage == Stage.SUCCESS))

        val transfer = stage == Stage.UPLOADING || stage == Stage.PREPARING
        val total = state.progress.total
        progress.visibility = visible(state.busy)
        progress.isIndeterminate = !transfer || total <= 0
        if (transfer && total > 0) progress.progress = (state.progress.bytes * 1000 / total).toInt().coerceIn(0, 1000)
        progressText.text = if (transfer) buildString {
            if (total > 0) append("${state.progress.bytes * 100 / total}%   ·   ")
            append(size(state.progress.bytes))
            if (total > 0) append(" / ${size(total)}")
            if (stage == Stage.UPLOADING) append(" · ${size(state.progress.bytesPerSecond)}/s")
        } else ""
        progressText.visibility = visible(transfer && state.busy)

        enable(fileRow, !state.busy)
        val stopping = state.busy && state.progress.message.startsWith("正在停止")
        primary.text = when {
            stopping -> "正在停止…"
            state.busy -> if (stage == Stage.INSTALLING || stage == Stage.VERIFYING) "停止等待" else "取消"
            state.decision != null -> "处理安装结果"
            state.hasPending -> "核对结果"
            state.installed != null -> "在设备上打开"
            else -> "推送并安装"
        }
        if (state.busy) {
            primary.background = ripple(AppPalette.SURFACE, 18)
            primary.setTextColor(blue)
            primary.isEnabled = !stopping
        }
        playPage?.refreshPushState()
        updateKeepScreenOn()
    }

    private fun showApkIcon(apk: ApkFile?) {
        val key = apk?.file?.let { "${it.path}:${it.lastModified()}:${it.length()}" } ?: ""
        if (iconKey == key) return
        iconKey = key
        fileIcon.visibility = visible(apk != null)
        fileTitle.setTextColor(if (apk == null) blue else ink)
        fileTitle.layoutParams = (fileTitle.layoutParams as LinearLayout.LayoutParams).apply {
            width = if (apk == null) -2 else -1
            gravity = Gravity.CENTER_HORIZONTAL
        }
        fileTitle.compoundDrawablePadding = dp(8)
        fileTitle.setCompoundDrawablesRelative(
            if (apk == null) UiIcon(UiIcon.Kind.PLUS, blue).apply { setBounds(0, 0, dp(22), dp(22)) } else null,
            null, null, null)
        fileSubtitle.compoundDrawablePadding = dp(6)
        fileSubtitle.setCompoundDrawablesRelative(null, null,
            if (apk != null) UiIcon(UiIcon.Kind.CHEVRON, secondary).apply { setBounds(0, 0, dp(12), dp(12)) } else null, null)
        val inset = dp(if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) 18 else 26)
        fileIcon.setPadding(inset, inset, inset, inset)
        fileIcon.setImageDrawable(UiIcon(UiIcon.Kind.FILE, blue))
        if (apk == null) return
        iconWorker.execute {
            val drawable = runCatching {
                @Suppress("DEPRECATION")
                val info = packageManager.getPackageArchiveInfo(apk.file.path, 0)?.applicationInfo
                info?.apply {
                    sourceDir = apk.file.path
                    publicSourceDir = apk.file.path
                    splitSourceDirs = apk.splits.map { it.path }.toTypedArray()
                    splitPublicSourceDirs = splitSourceDirs
                }?.loadIcon(packageManager)
            }.getOrNull()
            runOnUiThread {
                if (!isDestroyed && iconKey == key && drawable != null) {
                    fileIcon.setPadding(0, 0, 0, 0)
                    fileIcon.setImageDrawable(drawable)
                }
            }
        }
    }

    private fun performPrimaryAction() {
        val state = controller.state
        when {
            state.busy -> controller.cancel()
            state.decision != null -> sheet("核对安装结果") { body, dialog ->
                AppSheet.message(body, "先查看目标设备的安装提示。确认安装结束后，可以清理记录并重新安装。")
                AppSheet.action(body, "重新核对", primary = true) { dialog.dismiss(); controller.checkPending() }
                AppSheet.action(body, "安装已结束，清理记录") { dialog.dismiss(); controller.acknowledge() }
            }
            state.hasPending -> controller.checkPending()
            state.installed != null -> controller.launch()
            state.device == null -> selectDevice()
            state.apk == null -> chooseApk()
            else -> confirmInstall()
        }
    }

    private fun confirmInstall() {
        val state = controller.state
        val apk = state.apk ?: return
        val device = state.device ?: return
        sheet("安装到 ${device.name}？") { body, dialog ->
            body.addView(label(apk.label, 21, ink, true), margin(bottom = 16))
            AppSheet.message(body, "${apk.versionName} · ${size(apk.size)}")
            AppSheet.message(body, "同签名更新将保留应用数据。")
            AppSheet.action(body, "安装到此设备", primary = true) { dialog.dismiss(); controller.install() }
        }
    }

    private fun chooseApk() {
        if (playPage?.busy == true) {
            Toast.makeText(this, "请先完成或取消应用页任务", Toast.LENGTH_SHORT).show()
            return
        }
        sheet("选择安装包") { body, dialog ->
            AppSheet.action(body, "从文件选择", primary = true) { dialog.dismiss(); chooseLocalApk() }
            AppSheet.action(body, "从下载库选择", primary = true) {
                dialog.dismiss()
                showPage(Page.APPS)
                playPage?.showLibrary()
            }
        }
    }

    private fun chooseLocalApk() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        @Suppress("DEPRECATION")
        try { startActivityForResult(intent, PICK_APK) } catch (_: Exception) {
            controller.report("无法打开文件选择器，请从文件管理器分享 APK")
        }
    }

    private fun selectDevice() {
        devicePicker?.dismiss()
        val picker = DevicePicker(ui, controller, ::manageDevice) { editDevice(null) }
        devicePicker = picker
        picker.show { if (devicePicker === picker) devicePicker = null }
    }

    private fun manageDevice(device: TvDevice) {
        sheet(device.name) { body, dialog ->
            val link = controller.connection?.takeIf { it.device.id == device.id }
            val active = link != null && (link.connected || link.busy)
            AppSheet.details(body, "连接地址" to device.address, "连接状态" to (link?.status ?: "未连接"))
            if (link?.connected == true) controller.state.tvInfo?.let {
                AppSheet.details(body, "设备型号" to it.model, "系统版本" to "Android API ${it.sdk}", "架构" to it.abis.joinToString())
            }
            val action = if (active) (if (link.connected) "断开连接" else "取消连接") else "连接设备"
            AppSheet.action(body, action, primary = true) {
                dialog.dismiss()
                if (active) link.disconnect() else controller.select(device.id)
            }
            AppSheet.action(body, "设备工具箱") {
                dialog.dismiss()
                controller.select(device.id)
                if (controller.state.selectedId == device.id) showPage(Page.TOOLS)
            }
            AppSheet.action(body, "编辑设备") { dialog.dismiss(); editDevice(device) }
            AppSheet.action(body, "删除设备", destructive = true) {
                dialog.dismiss()
                AppSheet.confirm(this, "删除设备？", "${device.name}\n设备上的调试授权仍会保留。", "删除设备", destructive = true) {
                    controller.deleteDevice(device.id)
                }
            }
        }
    }

    private fun editDevice(device: TvDevice?) {
        sheet(if (device == null) "添加设备" else "编辑设备") { body, dialog ->
            fun field(title: String, value: String, hintText: String, input: Int): EditText {
                body.addView(label(title, 13, secondary), margin(top = 12, bottom = 8))
                return ui.field(hintText).apply {
                    inputType = input
                    imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
                    setSelectAllOnFocus(true)
                    contentDescription = title
                    setText(value)
                    body.addView(this, margin())
                }
            }
            val name = field("名称", device?.name.orEmpty(), "Android 设备", InputType.TYPE_CLASS_TEXT)
            val host = field("IP 地址", device?.host.orEmpty(), "192.168.1.100", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
            val port = field("端口", device?.port?.toString() ?: "5555", "5555", InputType.TYPE_CLASS_NUMBER)
            body.addView(label("设备需开启网络 ADB", 12, secondary), margin(top = 14, bottom = 14))
            fun saveDevice(connect: Boolean) {
                try {
                    InputRules.host(host.text.toString())
                    InputRules.port(port.text.toString())
                    controller.saveDevice(name.text.toString(), host.text.toString(), port.text.toString(), device?.id, connect)
                    dialog.dismiss()
                } catch (error: dev.tvapkpush.core.PushFailure) {
                    if (error.code == "INVALID_ADDRESS") host.error = error.userMessage else port.error = error.userMessage
                }
            }
            val save = AppSheet.action(body, "保存并连接", primary = true) { saveDevice(true) }
            AppSheet.action(body, "仅保存") { saveDevice(false) }
            port.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            port.setOnEditorActionListener { _, action, _ ->
                if (action == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) { save.performClick(); true } else false
            }
        }
    }

    private fun showApkDetails() {
        val apk = controller.state.apk ?: return
        sheet("安装包详情") { body, _ ->
            body.addView(label(apk.label, 21, ink, true), margin(bottom = 16))
            AppSheet.details(body, "版本" to "${apk.versionName} (${apk.versionCode})", "大小" to size(apk.size),
                "包名" to apk.packageName, "系统要求" to "Android API ${apk.minSdk}+", "架构" to apk.abis.joinToString().ifBlank { "通用" })
            if (apk.libraryId != null) AppSheet.details(body, "来源" to "Google Play · ${apk.files.size} 个 APK", "下载机型" to apk.downloadProfile)
            AppSheet.details(body, "本机安装" to LocalDevice.read(this).check(apk).message)
        }
    }

    private fun showStatusDetails() {
        sheet("任务详情") { body, dialog ->
            val state = controller.state
            AppSheet.details(body, "设备" to (state.device?.name ?: "未选择"), "应用" to (state.apk?.label ?: "未选择"))
            body.addView(label(state.progress.message.ifBlank { "暂无任务记录" }, 14, secondary).apply {
                setTextIsSelectable(true)
                setLineSpacing(dp(4).toFloat(), 1f)
            }, margin(bottom = 20))
            AppSheet.action(body, "复制详情") { copyStatus(); dialog.dismiss() }
        }
    }

    private fun showMenu(anchor: View) {
        moreMenu?.dismiss()
        val body = column().apply { background = rounded(Color.WHITE, 16); clipToOutline = true }
        val popup = PopupWindow(body, minOf(dp(192), resources.displayMetrics.widthPixels - dp(48)), -2, true).apply {
            setBackgroundDrawable(rounded(Color.WHITE, 16))
            elevation = dp(12).toFloat()
            isOutsideTouchable = true
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
        }
        fun item(title: String, action: () -> Unit) {
            if (body.childCount > 0) body.addView(divider(), LinearLayout.LayoutParams(-1, 1).apply {
                marginStart = dp(16)
                marginEnd = dp(16)
            })
            body.addView(row().apply {
                minimumHeight = dp(50)
                setPadding(dp(16), dp(13), dp(16), dp(13))
                background = ripple(Color.TRANSPARENT, 0)
                isFocusable = true
                contentDescription = title
                addView(label(title, 15, ink), weight())
                setOnClickListener { popup.dismiss(); action() }
            }, margin())
        }
        item("使用帮助") { showHelp() }
        if (controller.state.progress.stage != Stage.IDLE || controller.state.hasPending) item("任务详情") { showStatusDetails() }
        item("开源许可") { showLicenses() }
        if (!controller.state.busy && controller.state.installed != null && controller.state.apk != null) {
            item("再次安装") { confirmInstall() }
        }
        popup.setOnDismissListener { if (moreMenu === popup) moreMenu = null }
        moreMenu = popup
        popup.showAsDropDown(anchor, 0, dp(8), Gravity.END)
    }

    private fun copyStatus() {
        val state = controller.state
        val text = "APK Push $appVersion\n${state.device?.name.orEmpty()} ${state.device?.address.orEmpty()}\n${state.apk?.packageName.orEmpty()}\n${state.progress.stage}\n${state.progress.message}"
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("任务详情", text))
        Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show()
    }

    @Suppress("DEPRECATION")
    private val appVersion: String get() = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()

    private fun showHelp() {
        sheet("使用帮助 · $appVersion") { body, _ ->
            body.addView(label("连接设备", 17, ink, true), margin(bottom = 8))
            body.addView(label("在目标设备上开启网络 ADB。打开“选择设备”可查看已保存设备的可达性。点击设备即可连接，点击“扫描设备”查找新设备，也可以手动添加 IP 和端口。首次连接需在目标设备允许调试授权。", 15, secondary), margin(bottom = 22))
            body.addView(label("选择并安装", 17, ink, true), margin(bottom = 8))
            body.addView(label("从文件或下载库选择 APK 后，点击“推送并安装”发送到设备，或点击“安装到本机”查看本机安装提示。", 15, secondary), margin(bottom = 22))
            body.addView(label("设备工具箱", 17, ink, true), margin(bottom = 8))
            body.addView(label("打开底部“工具箱”，与推送页共用设备连接。连接后可使用遥控器、查看设备信息、截屏、传文件、管理应用和进程、查看实时日志或重启设备。“手动命令”支持单行 Shell 指令和命令历史。请核对目标，仅执行可信指令。", 15, secondary), margin(bottom = 22))
            body.addView(label("发现范围", 17, ink, true), margin(bottom = 8))
            body.addView(label("手机与目标设备需在可互访的局域网。手动扫描使用服务广播，并检查本机所在子网内的 5555 端口；小网段按实际范围检查。未广播的自定义端口可手动添加。", 15, secondary), margin(bottom = 22))
            body.addView(label("连接范围", 17, ink, true), margin(bottom = 8))
            body.addView(label("支持手机、平板、电视和盒子的传统网络 ADB。配对码设备会显示连接限制；TLS 安装暂不支持。请在可信局域网内使用。", 15, secondary))
        }
    }

    private fun showLicenses() {
        sheet("开源许可") { body, _ ->
            body.addView(label("APK Push · GPL-3.0-or-later", 17, ink, true), margin(bottom = 12))
            body.addView(label(assets.open("NOTICE.txt").bufferedReader().use { it.readText() }, 14, secondary), margin(bottom = 16))
            AppSheet.action(body, "查看 GPLv3 全文") {
                sheet("GNU GPLv3") { content, _ ->
                    content.addView(label(assets.open("GPL-3.0.txt").bufferedReader().use { it.readText() }, 13, secondary))
                }
            }
        }
    }

    private fun sheet(title: String, content: (LinearLayout, Dialog) -> Unit) = AppSheet.show(this, title, content)

    private fun column() = ui.column()
    private fun row() = ui.row()
    private fun divider() = View(this).apply { setBackgroundColor(separator); minimumHeight = 1 }

    private fun label(value: String, size: Int, color: Int, medium: Boolean = false) = ui.label(value, size, color, medium)
    private fun TextView.singleLine() { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private fun button(title: String, filled: Boolean = false, action: () -> Unit) = ui.button(title, filled, action)
    private fun icon(kind: UiIcon.Kind, color: Int) = ui.icon(kind, color)
    private fun iconButton(kind: UiIcon.Kind, description: String, action: (View) -> Unit) = ui.iconButton(kind, description, action)
    private fun ripple(color: Int, radius: Int) = ui.ripple(color, radius)
    private fun rounded(color: Int, radius: Int) = ui.rounded(color, radius)
    private fun dp(value: Int) = ui.dp(value)
    private fun margin(top: Int = 0, bottom: Int = 0) = ui.margin(top, bottom)
    private fun weight() = ui.weight()
    private fun visible(show: Boolean) = if (show) View.VISIBLE else View.GONE
    private fun enable(view: View, enabled: Boolean) { view.isEnabled = enabled }

    companion object {
        private const val PICK_APK = 10
        private const val PICK_TOOL_FILE = 11
        fun size(bytes: Long): String = when {
            bytes >= 1024 * 1024 * 1024 -> String.format(Locale.ROOT, "%.2f GiB", bytes / (1024.0 * 1024 * 1024))
            bytes >= 1024 * 1024 -> String.format(Locale.ROOT, "%.1f MiB", bytes / (1024.0 * 1024))
            bytes >= 1024 -> String.format(Locale.ROOT, "%.1f KiB", bytes / 1024.0)
            else -> "$bytes B"
        }
    }
}
