package dev.tvapkpush.install

import dev.tvapkpush.core.ApkFile
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class LocalAvailabilityTest {
    private val apk = ApkFile(File("fixture.apk"), "App", "dev.fixture.app", "2", 2, 30,
        setOf("arm64-v8a"), downloadSize = 100_000_000)
    private fun phone(free: Long = 300_000_000, policy: Boolean = false, allowed: Boolean = true, version: Long? = null) =
        LocalDevice(31, setOf("arm64-v8a"), free, policy, allowed) { version }

    @Test fun rejectsKnownIncompatibilitiesAndDowngrades() {
        assertTrue(phone().check(apk.copy(minSdk = 32)).blocked)
        assertTrue(phone().check(apk.copy(abis = setOf("x86"))).blocked)
        assertTrue(phone(version = 3).check(apk).blocked)
        assertTrue(phone(policy = true, allowed = false).check(apk).blocked)
        assertFalse(phone(version = 2).check(apk.copy(abis = emptySet())).blocked)
        assertFalse(phone(version = 1).check(apk.copy(abis = setOf("x86", "arm64-v8a"))).blocked)
    }

    @Test fun distinguishesPermissionPromptFromPolicyBlock() {
        val check = phone(allowed = false).check(apk)
        assertFalse(check.blocked)
        assertTrue(check.message.contains("请先允许 APK Push 安装应用"))
        assertFalse(phone().check(apk).blocked)
    }

    @Test fun accountsForArchiveExtractionAndSessionStaging() {
        assertTrue(phone(free = 99_999_999).check(apk).blocked)
        val download = apk.copy(libraryId = "fixture")
        assertFalse(phone(free = 150_000_000).check(apk).blocked)
        assertTrue(phone(free = 150_000_000).check(download).blocked)
        assertFalse(phone(free = 200_000_000).check(download).blocked)
        assertTrue(phone(free = 1024).check(download.copy(downloadSize = 512)).blocked)
    }
}
