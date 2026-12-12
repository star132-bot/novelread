package com.mkread.app.speech

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class VoiceCatalogTest {
    @Test
    fun presetsContainOnlyUsableBuiltInVoice() {
        assertEquals(listOf(VoiceCatalog.matcha), VoiceCatalog.presets)
        assertEquals(VoiceModel.MATCHA, VoiceCatalog.matcha.model)
    }

    @Test
    fun unknownOrRemovedIdsFallBackToTheDefaultVoice() {
        assertEquals(VoiceCatalog.matcha, VoiceCatalog.find(null))
        assertEquals(VoiceCatalog.matcha, VoiceCatalog.find("no-such-voice"))
        assertEquals(VoiceCatalog.matcha, VoiceCatalog.find("melo"))
        assertEquals(VoiceCatalog.matcha, VoiceCatalog.find("kokoro:3"))
        assertEquals(VoiceCatalog.matcha, VoiceCatalog.find("kokoro:58"))
        assertEquals(VoiceCatalog.matcha, VoiceCatalog.find("clone:${InstalledVoiceProvider.BUILT_IN_VOICE_ID}"))
    }

    @Test
    fun importedVoicesRoundTripThroughTheirCatalogId() {
        val option = VoiceCatalog.find(VoiceCatalog.cloneId("cn.mkread.yunlan"))
        assertEquals(VoiceModel.ZIPVOICE, option.model)
        assertEquals("cn.mkread.yunlan", option.cloneVoiceId)
    }

    @Test
    fun cloneIdsResolveToZipVoice() {
        val option = VoiceCatalog.find("clone:studio.anna")
        assertEquals(VoiceModel.ZIPVOICE, option.model)
        assertEquals("studio.anna", option.cloneVoiceId)
    }

    @Test
    fun presetVoiceNeedsNoReferenceAndResolvesToMatcha() = runTest {
        val provider = CatalogVoiceProvider(InstalledVoiceProvider(File("build/no-voices")))

        val voice = provider.resolve("matcha", "joy").getOrThrow()

        assertNull(voice.reference)
        assertEquals(VoiceModel.MATCHA, voice.model)
        assertEquals("neutral", voice.styleId)
        assertEquals(VoiceModel.MATCHA, provider.builtInNeutral().getOrThrow().model)
    }
}
