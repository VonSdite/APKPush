package dev.tvapkpush

import android.os.Handler
import android.os.Looper
import dev.tvapkpush.adb.AdbSession
import dev.tvapkpush.core.Installer
import dev.tvapkpush.core.JobControl
import dev.tvapkpush.core.PushFailure
import dev.tvapkpush.core.TvDevice
import dev.tvapkpush.data.IdentityStore
import java.io.Closeable
import java.util.concurrent.Executors

internal class ToolConnection(val device: TvDevice, private val changed: () -> Unit) : Closeable {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "adb-tools") }
    private val main = Handler(Looper.getMainLooper())
    private var control: JobControl? = null
    private var session: AdbSession? = null
    var busy = false
        private set
    var status = "未连接"
        private set
    val connected get() = session != null

    fun <T> run(title: String, progress: (String) -> Unit = {}, failed: (String) -> Unit = {},
                task: (AdbSession, JobControl) -> T, done: (T) -> Unit) {
        if (busy || worker.isShutdown) return
        val token = control ?: JobControl().also { control = it }
        val existing = session
        busy = true
        fun update(message: String) {
            status = message
            changed()
            progress(message)
        }
        update(if (existing == null) "正在连接…" else title)
        worker.execute {
            try {
                token.check()
                val adb = existing ?: AdbSession(IdentityStore()).also { client ->
                    token.attach(client)
                    client.connect(device.host, device.port) {
                        main.post { if (control === token) update("请在设备上允许调试授权") }
                    }
                    main.post { if (control === token) { session = client; update(title) } }
                }
                token.check()
                val value = task(adb, token)
                main.post {
                    if (control !== token) return@post
                    busy = false
                    status = "已连接"
                    changed()
                    done(value)
                }
            } catch (error: Exception) {
                val message = when {
                    error is PushFailure -> error.userMessage
                    error.message == "Shell output exceeds limit" -> "命令输出超过 2 MiB，请缩小查询范围"
                    else -> Installer.errorMessage(error).substringBefore('\n')
                }
                main.post {
                    if (control !== token) return@post
                    disconnect(message)
                    failed(message)
                }
            }
        }
    }

    fun disconnect(message: String = "未连接") {
        val token = control
        control = null
        session = null
        busy = false
        status = message
        if (token != null) {
            token.requestCancellation()
            Thread({ token.cancel() }, "adb-tools-close").start()
        }
        changed()
    }

    override fun close() {
        disconnect()
        worker.shutdownNow()
    }
}
