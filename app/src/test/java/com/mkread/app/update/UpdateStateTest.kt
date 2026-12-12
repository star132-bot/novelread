package com.mkread.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateStateTest {
    private val sampleRelease = AppRelease(
        versionCode = 6,
        versionName = "0.4.2",
        notes = "后台无打扰更新",
        apkUrl = "https://194834.xyz/aliyun-tools/downloads/MKread-Android.apk",
        apkSize = 1024L,
        apkSha256 = "0".repeat(64),
        mandatory = false,
    )

    @Test
    fun downloadingAndReadyStatesSupportBannerHidingWithoutLosingProgress() {
        val downloading = UpdateState.Downloading(sampleRelease, 0.42f)
        assertFalse(downloading.bannerHidden)

        val hidden = downloading.copy(bannerHidden = true)
        assertTrue(hidden.bannerHidden)
        assertEquals(0.42f, hidden.progress, 0.0001f)

        val ready = UpdateState.ReadyToInstall(sampleRelease)
        assertFalse(ready.bannerHidden)
        assertTrue(ready.copy(bannerHidden = true).bannerHidden)
    }
}
