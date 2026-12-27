package dev.tvapkpush.install

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.StatFs
import android.os.UserManager
import dev.tvapkpush.core.ApkFile
import dev.tvapkpush.play.VerifiedDownload

internal data class LocalAvailability(val message: String, val blocked: Boolean = false)

internal class LocalDevice(
    private val sdk: Int,
    private val abis: Set<String>,
    private val available: Long,
    private val restricted: Boolean,
    private val permission: Boolean,
    private val installed: (String) -> Long?,
) {
    private val versions = mutableMapOf<String, Long?>()

    fun check(apk: ApkFile): LocalAvailability {
        val required = if (apk.libraryId != null) maxOf(apk.size * 2, apk.size + VerifiedDownload.SPACE_RESERVE) else apk.size
        fun blocked(message: String) = LocalAvailability(message, blocked = true)
        when {
            restricted -> return blocked("本机的用户或管理策略禁止安装此来源的应用。")
            sdk < apk.minSdk -> return blocked("安装包需要 Android API ${apk.minSdk} 或更高，本机为 API $sdk。")
            abis.isNotEmpty() && apk.abis.isNotEmpty() && apk.abis.none { it in abis } ->
                return blocked("安装包架构为 ${apk.abis.joinToString()}，本机支持 ${abis.joinToString()}。请选择本机机型重新下载。")
            available < required -> return blocked("本机剩余空间不足以准备安装包和系统安装会话，请清理后重试。")
        }
        if (apk.packageName !in versions) versions[apk.packageName] = installed(apk.packageName)
        val version = versions[apk.packageName]
        if (version != null && version > apk.versionCode) {
            return blocked("本机版本号 $version 高于安装包版本号 ${apk.versionCode}，请选择相同或更高的版本。")
        }
        val result = when (version) {
            null -> "系统版本与架构初检通过"
            apk.versionCode -> "本机已安装相同版本，可尝试覆盖安装"
            else -> "安装包版本高于本机版本，可尝试更新"
        }
        return LocalAvailability(
            "$result。" + (if (permission) "" else "请先允许 APK Push 安装应用。") + "签名和最终兼容性由系统安装器确认。")
    }

    companion object {
        @Suppress("DEPRECATION")
        fun read(context: Context): LocalDevice {
            val users = context.getSystemService(UserManager::class.java)
            val restricted = listOf(UserManager.DISALLOW_INSTALL_APPS, UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES,
                UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY).any(users::hasUserRestriction)
            val manager = context.packageManager
            return LocalDevice(Build.VERSION.SDK_INT, Build.SUPPORTED_ABIS.toSet(), StatFs(context.filesDir.path).availableBytes,
                restricted, manager.canRequestPackageInstalls()) { name ->
                try { manager.getPackageInfo(name, 0).longVersionCode }
                catch (_: PackageManager.NameNotFoundException) { null }
            }
        }
    }
}
