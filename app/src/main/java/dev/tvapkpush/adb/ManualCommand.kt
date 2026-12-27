package dev.tvapkpush.adb

import dev.tvapkpush.core.PushFailure

internal object ManualCommand {
    private val adb = Regex("^adb(?:\\.exe)?(?:\\s+|$)")
    private val shell = Regex("^shell(?:\\s+|$)")

    fun parse(value: String): String {
        fun invalid(message: String): Nothing = throw PushFailure("INVALID_COMMAND", message)
        if ('\u0000' in value || '\n' in value || '\r' in value) invalid("一次只能执行一行命令")
        val input = value.trim()
        val command = if (adb.containsMatchIn(input)) {
            val args = input.replaceFirst(adb, "")
            when {
                shell.containsMatchIn(args) -> args.replaceFirst(shell, "")
                args == "logcat" -> "logcat -d -t 100"
                args.startsWith("logcat ") -> args
                else -> invalid("支持 adb shell 命令和 adb logcat。连接与安装请使用应用内操作。")
            }
        } else input
        if (command.isBlank()) invalid("请输入要执行的命令")
        if (command.toByteArray().size > 3900) invalid("命令过长，请缩短到 3900 字节内")
        return command
    }
}
