package dev.tvapkpush

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dev.tvapkpush.adb.AdbSession
import dev.tvapkpush.core.Installer
import dev.tvapkpush.core.JobControl
import dev.tvapkpush.core.PushFailure
import dev.tvapkpush.core.TvDevice
import dev.tvapkpush.data.IdentityStore
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.Executors

internal enum class ConnectionPhase(val label: String) {
    OFFLINE("未连接"), CONNECTING("连接中"), AUTHORIZING("等待授权"), CONNECTED("已连接"),
    RETRYING("正在重连"), LOST("连接已断开"), FAILED("连接失败")
}

// 主线程管理当前目标和状态，所有 ADB 流（包括空闲检查）在同一队列执行。
internal class DeviceConnection(val device: TvDevice, private val changed: () -> Unit) : Closeable {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "adb-device") }
    private var session: AdbSession? = null
    private var active: JobControl? = null
    private var expiresAt = 0L
    private val expire = Runnable { disconnect() }
    private val retry = Runnable { connect(automatic = true) }
    private val checkIdle = Runnable { probe() }

    var phase = ConnectionPhase.OFFLINE
        private set
    var status = phase.label
        private set
    val connected get() = phase == ConnectionPhase.CONNECTED
    val busy get() = active != null || phase == ConnectionPhase.RETRYING
    val working get() = connected && active != null
    val action get() = when {
        busy -> "取消"
        connected -> "断开"
        phase == ConnectionPhase.LOST || phase == ConnectionPhase.FAILED -> "重连"
        else -> "连接"
    }

    fun toggle() {
        if (connected || busy) disconnect() else connect()
    }

    fun connect(automatic: Boolean = false) {
        if (connected || active != null || worker.isShutdown) return
        execute("已连接", JobControl(), automatic = automatic, task = { _, _ -> Unit }) {}
    }

    // 持续输出的日志流需要关闭套接字才能中断。恢复时只建立会话，不重放命令。
    fun cancelTask(restore: Boolean = false) {
        if (active == null || phase == ConnectionPhase.RETRYING || active?.cancelled == true) return
        val reconnect = restore && connected
        disconnect()
        if (reconnect) connect(automatic = true)
    }

    fun <T> run(title: String, progress: (String) -> Unit = {}, failed: (String) -> Unit = {},
                task: (AdbSession, JobControl) -> T, reconnect: Boolean = false, done: (T) -> Unit) {
        if (busy || worker.isShutdown || (!connected && !reconnect)) {
            failed(if (busy) "设备正忙，请稍后重试" else "连接已断开，请重新连接设备")
            return
        }
        execute(title, JobControl(), progress, task = task) { result ->
            result.fold(done) { failed(message(it)) }
        }
    }

    fun <T> execute(title: String, token: JobControl, progress: (String) -> Unit = {},
                    automatic: Boolean = false, task: (AdbSession, JobControl) -> T, complete: (Result<T>) -> Unit) {
        check(active == null && !worker.isShutdown)
        main.removeCallbacks(checkIdle)
        main.removeCallbacks(retry)
        val existing = session
        active = token
        fun update(next: ConnectionPhase, text: String = next.label) {
            setState(next, text)
            progress(text)
        }
        when {
            existing != null -> update(ConnectionPhase.CONNECTED, title)
            automatic -> update(ConnectionPhase.RETRYING)
            else -> update(ConnectionPhase.CONNECTING)
        }
        worker.execute {
            var client = existing
            var authorized = existing != null
            val result = runCatching {
                token.check()
                val adb = existing ?: AdbSession(IdentityStore()).also { client = it }
                token.attach(adb)
                if (existing == null) {
                    adb.connect(device.host, device.port) {
                        if (automatic) throw PushFailure("AUTH_REQUIRED", "请手动连接并在设备上确认调试授权")
                        main.post {
                            if (active === token) update(ConnectionPhase.AUTHORIZING, "请在设备上允许调试授权")
                        }
                    }
                    authorized = true
                    main.post {
                        if (active === token && !token.cancelled) {
                            session = adb
                            update(ConnectionPhase.CONNECTED, title)
                        }
                    }
                }
                token.check()
                if (adb.closed) throw IOException("ADB connection closed")
                task(adb, token)
            }
            if (!authorized) client?.close()
            main.post {
                if (active !== token) return@post
                active = null
                val adb = client
                when {
                    token.cancelled -> disconnect()
                    !authorized -> setState(ConnectionPhase.FAILED, result.exceptionOrNull()?.let(::message) ?: "连接失败")
                    adb == null || adb.closed -> lost()
                    else -> {
                        token.detach(adb)
                        setState(ConnectionPhase.CONNECTED)
                        scheduleProbe()
                    }
                }
                complete(result)
            }
        }
    }

    private fun setState(next: ConnectionPhase, detail: String = next.label) {
        phase = next
        status = detail
        changed()
    }

    private fun scheduleProbe() {
        main.removeCallbacks(checkIdle)
        if (expiresAt == 0L) main.postDelayed(checkIdle, 15_000)
    }

    private fun probe() {
        val adb = session ?: return
        if (busy) return
        worker.execute {
            val alive = runCatching { adb.shell(":", 5_000) }.isSuccess
            if (!alive) adb.close()
            main.post {
                if (session !== adb || busy) return@post
                if (alive) scheduleProbe() else lost()
            }
        }
    }

    private fun lost() {
        session = null
        if (expiresAt == 0L) {
            setState(ConnectionPhase.RETRYING)
            main.postDelayed(retry, 2_000)
        } else setState(ConnectionPhase.LOST)
    }

    fun background(finishing: Boolean) {
        main.removeCallbacks(checkIdle)
        if (active?.cancelled == true) return
        if (finishing || busy) return disconnect()
        if (!connected) return
        expiresAt = SystemClock.elapsedRealtime() + 30_000
        main.postDelayed(expire, 30_000)
    }

    fun foreground() {
        if (expiresAt == 0L) return
        main.removeCallbacks(expire)
        val expired = SystemClock.elapsedRealtime() >= expiresAt
        expiresAt = 0L
        if (expired) disconnect() else probe()
    }

    fun disconnect(message: String = ConnectionPhase.OFFLINE.label) {
        main.removeCallbacks(expire)
        expiresAt = 0L
        main.removeCallbacks(checkIdle)
        main.removeCallbacks(retry)
        val token = active
        val adb = session
        active = null
        session = null
        token?.requestCancellation()
        if (token != null || adb != null) Thread({
            token?.cancel()
            adb?.close()
        }, "adb-close").start()
        setState(ConnectionPhase.OFFLINE, message)
    }

    override fun close() {
        disconnect()
        worker.shutdownNow()
    }

    private fun message(error: Throwable) = when {
        error is PushFailure -> error.userMessage
        error.message == "Shell output exceeds limit" -> "命令输出超过 2 MiB，请缩小查询范围"
        error is Exception -> Installer.errorMessage(error).substringBefore('\n')
        else -> "无法完成操作"
    }
}
