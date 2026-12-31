package app.linkpoint.core

import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaPlaybackState
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaPlugin
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class MediaPlaybackTest {
    private val objectId = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val textureId = UUID.fromString("22222222-3333-4444-5555-666666666666")
    private val entry = MediaEntry(
        homeUrl = "https://example.com/",
        currentUrl = "https://example.com/page",
        autoPlay = true,
        autoLoop = true,
        widthPx = 512,
        heightPx = 256,
    )
    private val noAutoEntry = entry.copy(autoPlay = false)

    private fun impl() = ObjectMediaPlayback.newImpl(objectId, 0, textureId, entry)

    @Test fun autoPlayableNeedsAllThree() {
        assertTrue(ObjectMediaPlayback.isAutoPlayable(entry, true, true))
        assertFalse(ObjectMediaPlayback.isAutoPlayable(noAutoEntry, true, true))
        assertFalse(ObjectMediaPlayback.isAutoPlayable(entry, false, true))
        assertFalse(ObjectMediaPlayback.isAutoPlayable(entry, true, false))
    }

    @Test fun newImplNavigatesOnlyWhenAutoPlayable() {
        assertTrue(ObjectMediaPlayback.shouldNavigateOnEntry(entry, "", wasLoaded = false, updateFromSelf = false, true, true))
        assertFalse(ObjectMediaPlayback.shouldNavigateOnEntry(noAutoEntry, "", wasLoaded = false, updateFromSelf = false, true, true))
        assertFalse(ObjectMediaPlayback.shouldNavigateOnEntry(entry, "", wasLoaded = false, updateFromSelf = true, true, true))
    }

    @Test fun loadedImplNavigatesOnUrlChangeOnly() {
        assertTrue(ObjectMediaPlayback.shouldNavigateOnEntry(entry, "https://example.com/other", wasLoaded = true, updateFromSelf = false, true, true))
        assertFalse(ObjectMediaPlayback.shouldNavigateOnEntry(entry, "https://example.com/page", wasLoaded = true, updateFromSelf = false, true, true))
        assertFalse(ObjectMediaPlayback.shouldNavigateOnEntry(entry, "https://example.com/other", wasLoaded = true, updateFromSelf = true, true, true))
        assertFalse(ObjectMediaPlayback.shouldNavigateOnEntry(entry.copy(currentUrl = "", homeUrl = ""), "", wasLoaded = true, updateFromSelf = false, true, true))
    }

    @Test fun effectiveUrlFallsBackToHome() {
        assertEquals("https://example.com/page", ObjectMediaPlayback.effectiveUrl(entry))
        assertEquals("https://example.com/", ObjectMediaPlayback.effectiveUrl(entry.copy(currentUrl = "")))
    }

    @Test fun textureSizeUsesEntryThenNaturalThenDefault() {
        assertEquals(512 to 256, ObjectMediaPlayback.resolveTextureSize(512, 256, 0, 0, lowPriority = false))
        assertEquals(512 to 256, ObjectMediaPlayback.resolveTextureSize(0, 0, 512, 256, lowPriority = false))
        assertEquals(1024 to 1024, ObjectMediaPlayback.resolveTextureSize(0, 0, 0, 0, lowPriority = false))
    }

    @Test fun textureSizeIsAlwaysPowerOfTwoAndClamped() {
        assertEquals(512 to 512, ObjectMediaPlayback.resolveTextureSize(300, 300, 0, 0, lowPriority = false))
        assertEquals(2048 to 2048, ObjectMediaPlayback.resolveTextureSize(3000, 3000, 0, 0, lowPriority = false))
        assertEquals(2048 to 1024, ObjectMediaPlayback.resolveTextureSize(2048, 1000, 0, 0, lowPriority = false))
    }

    @Test fun lowPriorityHalvesUntil256() {
        assertEquals(256 to 128, ObjectMediaPlayback.resolveTextureSize(1024, 512, 0, 0, lowPriority = true))
        assertEquals(256 to 256, ObjectMediaPlayback.resolveTextureSize(256, 256, 0, 0, lowPriority = true))
    }

    @Test fun entrySizeOver2048IsInvalid() {
        assertFalse(ObjectMediaPlayback.isValidEntrySize(2049, 256))
        assertFalse(ObjectMediaPlayback.isValidEntrySize(256, 2049))
        assertTrue(ObjectMediaPlayback.isValidEntrySize(2048, 2048))
        assertTrue(ObjectMediaPlayback.isValidEntrySize(0, 0))
    }

    @Test fun pluginFromContentType() {
        assertEquals(MediaPlugin.WEB, ObjectMediaPlayback.resolvePlugin("https://example.com/", "text/html"))
        assertEquals(MediaPlugin.WEB, ObjectMediaPlayback.resolvePlugin("https://example.com/", "text/html; charset=utf-8"))
        assertEquals(MediaPlugin.VIDEO, ObjectMediaPlayback.resolvePlugin("https://example.com/v.mp4", "video/mp4"))
        assertEquals(MediaPlugin.VIDEO, ObjectMediaPlayback.resolvePlugin("https://example.com/a.mp3", "audio/mpeg"))
        assertEquals(MediaPlugin.UNKNOWN, ObjectMediaPlayback.resolvePlugin("https://example.com/i.png", "image/png"))
    }

    @Test fun pluginFromSchemeWithoutType() {
        assertEquals(MediaPlugin.UNKNOWN, ObjectMediaPlayback.resolvePlugin("https://example.com/", null))
        assertEquals(MediaPlugin.WEB, ObjectMediaPlayback.resolvePlugin("data:text/html,hi", null))
        assertEquals(MediaPlugin.WEB, ObjectMediaPlayback.resolvePlugin("file:///x.html", null))
        assertEquals(MediaPlugin.VIDEO, ObjectMediaPlayback.resolvePlugin("libvlc://x", null))
        assertEquals(MediaPlugin.UNKNOWN, ObjectMediaPlayback.resolvePlugin("rtsp://example.com/x", null))
    }

    @Test fun navigatePayloadHasNoVerb() {
        val payload = ObjectMediaPlayback.navigatePayload(objectId, 2, "https://example.com/page")
        assertEquals(objectId, payload["object_id"])
        assertEquals("https://example.com/page", payload["current_url"])
        assertEquals(2, payload["texture_index"])
        assertFalse(payload.containsKey("verb"))
    }

    @Test fun permitsInteractFollowsBits() {
        assertTrue(ObjectMediaPlayback.permitsInteract(ObjectMediaPlayback.PERM_ALL, isOwner = false, isGroupMember = false))
        assertTrue(ObjectMediaPlayback.permitsInteract(ObjectMediaPlayback.PERM_OWNER, isOwner = true, isGroupMember = false))
        assertFalse(ObjectMediaPlayback.permitsInteract(ObjectMediaPlayback.PERM_OWNER, isOwner = false, isGroupMember = true))
        assertTrue(ObjectMediaPlayback.permitsInteract(ObjectMediaPlayback.PERM_GROUP, isOwner = false, isGroupMember = true))
        assertFalse(ObjectMediaPlayback.permitsInteract(0, isOwner = true, isGroupMember = true))
    }

    @Test fun navigationAllowedNeedsWhitelistAndPerms() {
        val whitelisted = entry.copy(whitelistEnable = true, whitelist = listOf("https://example.com/"))
        assertTrue(ObjectMediaPlayback.isNavigationAllowed(whitelisted, "https://example.com/page", isOwner = false, isGroupMember = false))
        assertFalse(ObjectMediaPlayback.isNavigationAllowed(whitelisted, "https://evil.example/", isOwner = false, isGroupMember = false))
        assertTrue(ObjectMediaPlayback.isNavigationAllowed(entry, "https://example.com/page", isOwner = false, isGroupMember = false))
        val permsNone = entry.copy(permsInteract = 0)
        assertFalse(ObjectMediaPlayback.isNavigationAllowed(permsNone, "https://example.com/page", isOwner = true, isGroupMember = true))
        val ownerOnly = entry.copy(permsInteract = ObjectMediaPlayback.PERM_OWNER)
        assertTrue(ObjectMediaPlayback.isNavigationAllowed(ownerOnly, "https://example.com/page", isOwner = true, isGroupMember = false))
        assertFalse(ObjectMediaPlayback.isNavigationAllowed(ownerOnly, "https://example.com/page", isOwner = false, isGroupMember = false))
    }

    @Test fun whitelistSupportsPathGlobsAndTrailingSlashPrefixes() {
        val pathGlob = entry.copy(whitelistEnable = true, whitelist = listOf("https://example.org/*"))
        assertTrue(ObjectMediaPlayback.passesWhitelist(pathGlob, "https://example.org"))
        assertTrue(ObjectMediaPlayback.passesWhitelist(pathGlob, "https://example.org/"))
        assertTrue(ObjectMediaPlayback.passesWhitelist(pathGlob, "https://example.org/app/page?tab=1"))
        assertFalse(ObjectMediaPlayback.passesWhitelist(pathGlob, "http://example.org/app/page"))
        assertFalse(ObjectMediaPlayback.passesWhitelist(pathGlob, "https://example.org.evil.test/app/page"))

        val scopedGlob = entry.copy(whitelistEnable = true, whitelist = listOf("https://example.org/app/*"))
        assertTrue(ObjectMediaPlayback.passesWhitelist(scopedGlob, "https://example.org/app/"))
        assertTrue(ObjectMediaPlayback.passesWhitelist(scopedGlob, "https://example.org/app/v1/index.html"))
        assertFalse(ObjectMediaPlayback.passesWhitelist(scopedGlob, "https://example.org/app2/index.html"))
        assertFalse(ObjectMediaPlayback.passesWhitelist(scopedGlob, "https://example.org/app/../secret"))

        val trailingSlash = entry.copy(whitelistEnable = true, whitelist = listOf("https://example.com/"))
        assertTrue(ObjectMediaPlayback.passesWhitelist(trailingSlash, "https://example.com"))
        assertTrue(ObjectMediaPlayback.passesWhitelist(trailingSlash, "https://example.com/"))
        assertTrue(ObjectMediaPlayback.passesWhitelist(trailingSlash, "https://example.com/nested/path?q=1"))
        assertFalse(ObjectMediaPlayback.passesWhitelist(trailingSlash, "https://example.com.evil.test/nested"))

        val exactDir = entry.copy(whitelistEnable = true, whitelist = listOf("https://example.com/app"))
        assertTrue(ObjectMediaPlayback.passesWhitelist(exactDir, "https://example.com/app"))
        assertTrue(ObjectMediaPlayback.passesWhitelist(exactDir, "https://example.com/app/child"))
        assertTrue(ObjectMediaPlayback.passesWhitelist(exactDir, "https://example.com/app?k=v"))
        assertFalse(ObjectMediaPlayback.passesWhitelist(exactDir, "https://example.com/app2"))
    }

    @Test fun whitelistChecksBrowserCanonicalPathRatherThanJavaUriPath() {
        val scoped = entry.copy(whitelistEnable = true, whitelist = listOf("https://example.org/app/*"))
        // WebView removes escaped dot segments, including mixed escaped/literal dots.
        for (segment in listOf("%2e%2e", "%2E.", ".%2E")) {
            assertFalse(ObjectMediaPlayback.passesWhitelist(scoped, "https://example.org/app/$segment/private"))
        }
        // WebView preserves empty path segments; .. removes only the preceding empty segment.
        assertFalse(ObjectMediaPlayback.passesWhitelist(scoped, "https://example.org/outside//../app/page"))
        assertTrue(ObjectMediaPlayback.passesWhitelist(scoped, "https://example.org/app//../page"))
        assertTrue(ObjectMediaPlayback.passesWhitelist(scoped, "https://example.org/app/%2e/page"))
        assertTrue(ObjectMediaPlayback.passesWhitelist(scoped, "https://example.org/app/a%2eb.html?x=%2e%2e"))
        assertTrue(ObjectMediaPlayback.passesWhitelist(scoped, "https://example.org/app/a/.."))
    }

    @Test fun whitelistSupportsSubdomainWildcardsAndSchemelessDomains() {
        val wildcardDomain = entry.copy(whitelistEnable = true, whitelist = listOf("*.example.com"))
        assertTrue(ObjectMediaPlayback.passesWhitelist(wildcardDomain, "https://sub.example.com/page"))
        assertTrue(ObjectMediaPlayback.passesWhitelist(wildcardDomain, "http://a.b.example.com/page"))
        assertFalse(ObjectMediaPlayback.passesWhitelist(wildcardDomain, "https://example.com/page"))
        assertFalse(ObjectMediaPlayback.passesWhitelist(wildcardDomain, "https://evil-example.com/page"))
        assertFalse(ObjectMediaPlayback.passesWhitelist(wildcardDomain, "https://sub.example.com.evil.test/page"))
        assertFalse(ObjectMediaPlayback.passesWhitelist(wildcardDomain, "ftp://sub.example.com/page"))

        val wildcardWithSchemeAndPath = entry.copy(whitelistEnable = true, whitelist = listOf("https://*.example.com/app/*"))
        assertTrue(ObjectMediaPlayback.passesWhitelist(wildcardWithSchemeAndPath, "https://hud.example.com/app/main"))
        assertTrue(ObjectMediaPlayback.passesWhitelist(wildcardWithSchemeAndPath, "https://eu.hud.example.com/app/main?x=1"))
        assertFalse(ObjectMediaPlayback.passesWhitelist(wildcardWithSchemeAndPath, "http://hud.example.com/app/main"))
        assertFalse(ObjectMediaPlayback.passesWhitelist(wildcardWithSchemeAndPath, "https://hud.example.com/other/main"))
        assertFalse(ObjectMediaPlayback.passesWhitelist(wildcardWithSchemeAndPath, "https://example.com/app/main"))

        val schemeless = entry.copy(whitelistEnable = true, whitelist = listOf("example.com"))
        assertTrue(ObjectMediaPlayback.passesWhitelist(schemeless, "https://example.com/page"))
        assertTrue(ObjectMediaPlayback.passesWhitelist(schemeless, "http://example.com/page"))
        assertFalse(ObjectMediaPlayback.passesWhitelist(schemeless, "https://sub.example.com/page"))
        assertFalse(ObjectMediaPlayback.passesWhitelist(schemeless, "https://example.com.evil.test/"))
        assertFalse(ObjectMediaPlayback.passesWhitelist(schemeless, "javascript:alert(1)"))
    }

    @Test fun whitelistHandlesCaseInsensitiveHostsPortsSpoofingAndMalformedEntries() {
        val caseAndDot = entry.copy(whitelistEnable = true, whitelist = listOf("HTTPS://Example.COM/"))
        assertTrue(ObjectMediaPlayback.passesWhitelist(caseAndDot, "https://EXAMPLE.com./page"))

        val explicitPort = entry.copy(whitelistEnable = true, whitelist = listOf("https://example.com:8443/app/*"))
        assertTrue(ObjectMediaPlayback.passesWhitelist(explicitPort, "https://example.com:8443/app/index"))
        assertFalse(ObjectMediaPlayback.passesWhitelist(explicitPort, "https://example.com/app/index"))
        assertFalse(ObjectMediaPlayback.passesWhitelist(explicitPort, "https://example.com:9443/app/index"))

        val defaultPort = entry.copy(whitelistEnable = true, whitelist = listOf("https://example.com:443/"))
        assertTrue(ObjectMediaPlayback.passesWhitelist(defaultPort, "https://example.com/page"))
        assertTrue(ObjectMediaPlayback.passesWhitelist(defaultPort, "https://example.com:443/page"))
        assertFalse(ObjectMediaPlayback.passesWhitelist(defaultPort, "https://example.com:8443/page"))

        val bareOrigin = entry.copy(whitelistEnable = true, whitelist = listOf("https://example.com"))
        assertTrue(ObjectMediaPlayback.passesWhitelist(bareOrigin, "https://example.com/page"))
        assertFalse(ObjectMediaPlayback.passesWhitelist(bareOrigin, "https://example.com.evil.test/"))
        assertFalse(ObjectMediaPlayback.passesWhitelist(bareOrigin, "https://example.com@evil.test/"))
        assertFalse(ObjectMediaPlayback.passesWhitelist(bareOrigin, "https://user:pass@example.com/"))

        val emptyEnabled = entry.copy(whitelistEnable = true, whitelist = emptyList())
        assertFalse(ObjectMediaPlayback.passesWhitelist(emptyEnabled, "https://example.com/page"))

        val malformedAndBlank = entry.copy(
            whitelistEnable = true,
            whitelist = listOf("", "   ", "://bad", "https://*", "https://example.com:notaport/", "https://user@example.com/"),
        )
        assertFalse(ObjectMediaPlayback.passesWhitelist(malformedAndBlank, "https://example.com/page"))
        assertFalse(ObjectMediaPlayback.passesWhitelist(bareOrigin, ""))
        assertFalse(ObjectMediaPlayback.passesWhitelist(bareOrigin, "not a url"))

        val disabled = entry.copy(whitelistEnable = false, whitelist = emptyList())
        assertTrue(ObjectMediaPlayback.passesWhitelist(disabled, "https://anything.example/page"))
    }

    @Test fun firstClickNeedsFocusOrFlagAndSetting() {
        assertTrue(ObjectMediaPlayback.firstClickShouldInteract(focused = true, firstClickInteract = false, settingAllows = false))
        assertTrue(ObjectMediaPlayback.firstClickShouldInteract(focused = false, firstClickInteract = true, settingAllows = true))
        assertFalse(ObjectMediaPlayback.firstClickShouldInteract(focused = false, firstClickInteract = true, settingAllows = false))
        assertFalse(ObjectMediaPlayback.firstClickShouldInteract(focused = false, firstClickInteract = false, settingAllows = true))
    }

    @Test fun newImplDefaults() {
        val s = impl()
        assertEquals(MediaPlaybackState.IDLE, s.state)
        assertEquals("", s.currentUrl)
        assertEquals("https://example.com/", s.homeUrl)
        assertEquals(512, s.textureWidth)
        assertEquals(256, s.textureHeight)
        assertTrue(s.needsNewTexture)
        assertFalse(s.hasSource)
        assertEquals(0xFFFFFFFF.toInt(), s.backgroundColorArgb)
    }

    @Test fun entryArrivalStartsAutoPlayableImpl() {
        val next = ObjectMediaPlayback.onEntryArrived(impl(), entry, wasLoaded = false, updateFromSelf = false, true, true)
        assertNotNull(next)
        assertEquals(MediaPlaybackState.LOADING, next!!.state)
        assertEquals("https://example.com/page", next.currentUrl)
    }

    @Test fun entryArrivalWithoutUrlUnloads() {
        assertNull(ObjectMediaPlayback.onEntryArrived(impl(), entry.copy(currentUrl = "", homeUrl = ""), wasLoaded = true, updateFromSelf = false, true, true))
    }

    @Test fun entryArrivalResolvesNewSize() {
        val next = ObjectMediaPlayback.onEntryArrived(impl(), entry.copy(widthPx = 1024, heightPx = 1024), wasLoaded = true, updateFromSelf = false, true, true)
        assertNotNull(next)
        assertEquals(1024, next!!.textureWidth)
        assertTrue(next.needsNewTexture)
    }

    @Test fun playPauseStartStop() {
        val playing = ObjectMediaPlayback.play(impl())
        assertEquals(MediaPlaybackState.PLAYING, playing.state)
        assertTrue(playing.hasSource)
        assertNull(playing.previousState)
        assertEquals(MediaPlaybackState.PAUSED, ObjectMediaPlayback.pause(playing).state)
        assertEquals(MediaPlaybackState.STOPPED, ObjectMediaPlayback.stop(playing).state)
    }

    @Test fun pauseAndStartWithoutSourceOnlyRemember() {
        val paused = ObjectMediaPlayback.pause(impl())
        assertEquals(MediaPlaybackState.IDLE, paused.state)
        assertEquals(MediaPlaybackState.PAUSED, paused.previousState)
        val started = ObjectMediaPlayback.start(impl())
        assertEquals(MediaPlaybackState.IDLE, started.state)
        assertEquals(MediaPlaybackState.PLAYING, started.previousState)
    }

    @Test fun seekRemembersTimeWithoutSource() {
        assertEquals(42.5f, ObjectMediaPlayback.seek(impl(), 42.5f).previousTime)
    }

    @Test fun navigateToLoadsAndFlagsPluginChange() {
        val loading = ObjectMediaPlayback.navigateTo(impl(), "https://example.com/v.mp4", MediaPlugin.VIDEO)
        assertEquals(MediaPlaybackState.LOADING, loading.state)
        assertEquals("https://example.com/v.mp4", loading.currentUrl)
        assertEquals(MediaPlugin.VIDEO, loading.plugin)
        assertTrue(loading.needsNewTexture)
        assertEquals(0f, loading.previousTime)
    }

    @Test fun navigateToSamePluginKeepsTexture() {
        val cleared = ObjectMediaPlayback.onTextureCreated(impl())
        assertFalse(cleared.needsNewTexture)
        val again = ObjectMediaPlayback.navigateTo(cleared, "https://example.com/other", MediaPlugin.UNKNOWN)
        assertFalse(again.needsNewTexture)
    }

    @Test fun firstFrameStartsLoadingImpl() {
        val loading = ObjectMediaPlayback.navigateTo(impl(), "https://example.com/page", MediaPlugin.WEB)
        assertEquals(MediaPlaybackState.PLAYING, ObjectMediaPlayback.onFrameArrived(loading).state)
        assertEquals(MediaPlaybackState.PAUSED, ObjectMediaPlayback.onFrameArrived(ObjectMediaPlayback.pause(ObjectMediaPlayback.play(impl()))).state)
    }

    @Test fun unloadAndPluginExit() {
        val unloaded = ObjectMediaPlayback.unload(ObjectMediaPlayback.play(impl()))
        assertEquals(MediaPlaybackState.IDLE, unloaded.state)
        assertEquals("", unloaded.currentUrl)
        assertFalse(unloaded.hasSource)
        val exited = ObjectMediaPlayback.onPluginExited(ObjectMediaPlayback.play(impl()))
        assertFalse(exited.hasSource)
        assertTrue(exited.needsNewTexture)
        assertEquals(MediaPlaybackState.IDLE, exited.state)
    }

    @Test fun bounceBackPrefersCurrentThenHomeThenFails() {
        val (toCurrent, url1) = ObjectMediaPlayback.bounceBack(impl().copy(currentUrl = "https://example.com/page"))
        assertEquals("https://example.com/page", url1)
        assertEquals(MediaPlaybackState.LOADING, toCurrent.state)
        val (toHome, url2) = ObjectMediaPlayback.bounceBack(impl())
        assertEquals("https://example.com/", url2)
        assertEquals(MediaPlaybackState.LOADING, toHome.state)
        val (failed, url3) = ObjectMediaPlayback.bounceBack(impl().copy(homeUrl = ""))
        assertNull(url3)
        assertTrue(failed.failed)
        assertEquals(MediaPlaybackState.IDLE, failed.state)
    }

    @Test fun frameValidation() {
        val good = ObjectMediaPlayback.MediaFrame(512, 256, 0, 0, 512, 256, ByteArray(512 * 256 * 4))
        assertTrue(good.isValid)
        val rect = ObjectMediaPlayback.MediaFrame(512, 256, 10, 20, 64, 32, ByteArray(64 * 32 * 4))
        assertTrue(rect.isValid)
        assertFalse(ObjectMediaPlayback.MediaFrame(512, 256, 500, 0, 64, 32, ByteArray(64 * 32 * 4)).isValid)
        assertFalse(ObjectMediaPlayback.MediaFrame(512, 256, 0, 0, 64, 32, ByteArray(64 * 32 * 3)).isValid)
        assertFalse(ObjectMediaPlayback.MediaFrame(0, 256, 0, 0, 64, 32, ByteArray(64 * 32 * 4)).isValid)
    }

    @Test fun renderTierPolicyDefinesMediaTextureDimensionCeilings() {
        assertEquals(256, RenderTierPolicy.forTier(DeviceTier.CONSTRAINED).maxMediaTextureDimension)
        assertEquals(1024, RenderTierPolicy.forTier(DeviceTier.STANDARD).maxMediaTextureDimension)
        assertEquals(2048, RenderTierPolicy.forTier(DeviceTier.HIGH_END).maxMediaTextureDimension)
        assertEquals(RenderTierPolicy.CONSTRAINED.maxMediaTextureDimension, DeviceTierDefaults.CONSTRAINED.maxMediaTextureDimension)
        assertEquals(RenderTierPolicy.STANDARD.maxMediaTextureDimension, DeviceTierDefaults.STANDARD.maxMediaTextureDimension)
        assertEquals(RenderTierPolicy.HIGH_END.maxMediaTextureDimension, DeviceTierDefaults.HIGH_END.maxMediaTextureDimension)
    }

    @Test fun resolveTextureSizeRespectsDeviceTierCeilings() {
        val constrainedCap = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED).maxMediaTextureDimension
        val standardCap = RenderTierPolicy.forTier(DeviceTier.STANDARD).maxMediaTextureDimension
        val highEndCap = RenderTierPolicy.forTier(DeviceTier.HIGH_END).maxMediaTextureDimension

        // Unset dimensions default to min(DEFAULT_TEXTURE_SIZE, tierCap).
        assertEquals(256 to 256, ObjectMediaPlayback.resolveTextureSize(0, 0, 0, 0, lowPriority = false, maxTextureDimension = constrainedCap))
        assertEquals(1024 to 1024, ObjectMediaPlayback.resolveTextureSize(0, 0, 0, 0, lowPriority = false, maxTextureDimension = standardCap))
        assertEquals(1024 to 1024, ObjectMediaPlayback.resolveTextureSize(0, 0, 0, 0, lowPriority = false, maxTextureDimension = highEndCap))

        // Large requested dimensions clamp to each tier's ceiling.
        assertEquals(256 to 256, ObjectMediaPlayback.resolveTextureSize(2048, 2048, 0, 0, lowPriority = false, maxTextureDimension = constrainedCap))
        assertEquals(256 to 128, ObjectMediaPlayback.resolveTextureSize(1024, 128, 0, 0, lowPriority = false, maxTextureDimension = constrainedCap))
        assertEquals(128 to 64, ObjectMediaPlayback.resolveTextureSize(128, 64, 0, 0, lowPriority = false, maxTextureDimension = constrainedCap))
        assertEquals(1024 to 1024, ObjectMediaPlayback.resolveTextureSize(2048, 2048, 0, 0, lowPriority = false, maxTextureDimension = standardCap))
        assertEquals(2048 to 2048, ObjectMediaPlayback.resolveTextureSize(2048, 2048, 0, 0, lowPriority = false, maxTextureDimension = highEndCap))
        assertEquals(2048 to 1024, ObjectMediaPlayback.resolveTextureSize(2048, 1000, 0, 0, lowPriority = false, maxTextureDimension = highEndCap))
    }

    @Test fun newImplAndOnEntryArrivedClampToTierCeiling() {
        val constrainedCap = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED).maxMediaTextureDimension
        val standardCap = RenderTierPolicy.forTier(DeviceTier.STANDARD).maxMediaTextureDimension
        val highEndCap = RenderTierPolicy.forTier(DeviceTier.HIGH_END).maxMediaTextureDimension

        val bigEntry = entry.copy(widthPx = 2048, heightPx = 1024)
        val constrainedImpl = ObjectMediaPlayback.newImpl(objectId, 0, textureId, bigEntry, maxTextureDimension = constrainedCap)
        assertEquals(256, constrainedImpl.textureWidth)
        assertEquals(256, constrainedImpl.textureHeight)

        val standardImpl = ObjectMediaPlayback.newImpl(objectId, 0, textureId, bigEntry, maxTextureDimension = standardCap)
        assertEquals(1024, standardImpl.textureWidth)
        assertEquals(1024, standardImpl.textureHeight)

        val highEndImpl = ObjectMediaPlayback.newImpl(objectId, 0, textureId, bigEntry, maxTextureDimension = highEndCap)
        assertEquals(2048, highEndImpl.textureWidth)
        assertEquals(1024, highEndImpl.textureHeight)

        val updated = ObjectMediaPlayback.onEntryArrived(
            state = constrainedImpl,
            entry = entry.copy(widthPx = 0, heightPx = 0),
            wasLoaded = true,
            updateFromSelf = false,
            parcelMediaAutoPlayEnabled = true,
            tentativeAutoPlay = true,
            maxTextureDimension = constrainedCap,
        )
        assertNotNull(updated)
        assertEquals(256, updated!!.textureWidth)
        assertEquals(256, updated.textureHeight)
    }

    @Test fun focusAndUnfocusHelpersToggleFocusedFlag() {
        val initial = impl()
        assertFalse(initial.focused)

        val focused = ObjectMediaPlayback.focus(initial)
        assertTrue(focused.focused)
        assertEquals(focused, ObjectMediaPlayback.focus(focused))

        val unfocused = ObjectMediaPlayback.unfocus(focused)
        assertFalse(unfocused.focused)
        assertEquals(unfocused, ObjectMediaPlayback.unfocus(unfocused))
    }

    @Test fun viewerSessionFocusObjectMediaMaintainsSingleFocusAndCreatesMissingImpl() {
        val dummyHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createTestViewerSession(http = dummyHttp, scope = scope)
            val objAId = UUID.randomUUID()
            val objBId = UUID.randomUUID()
            val entryA0 = MediaEntry(homeUrl = "https://example.invalid/a0", firstClickInteract = false)
            val entryA1 = MediaEntry(homeUrl = "https://example.invalid/a1", firstClickInteract = false)
            val entryB0 = MediaEntry(homeUrl = "https://example.invalid/b0", firstClickInteract = false)

            session.scene.putForTest(
                SimObject(
                    localId = 101L,
                    fullId = objAId,
                    position = Vec3.ZERO,
                    mediaEntries = listOf(entryA0, entryA1),
                ),
            )
            session.scene.putForTest(
                SimObject(
                    localId = 102L,
                    fullId = objBId,
                    position = Vec3.ZERO,
                    mediaTextureIds = listOf(UUID.randomUUID()),
                    mediaEntries = listOf(entryB0),
                ),
            )

            // Focusing a face with a MediaEntry but no MediaImplState creates and focuses it.
            assertNull(session.mediaImplFor(objAId, 0))
            session.focusObjectMedia(objAId, 0)
            assertTrue(session.mediaImplFor(objAId, 0)?.focused == true)

            // Focusing another face on the same object clears focus on the previous face.
            session.focusObjectMedia(objAId, 1)
            assertFalse(session.mediaImplFor(objAId, 0)?.focused == true)
            assertTrue(session.mediaImplFor(objAId, 1)?.focused == true)

            // Focusing a face on a different object clears focus on the first object.
            session.focusObjectMedia(objBId, 0)
            assertFalse(session.mediaImplFor(objAId, 1)?.focused == true)
            assertTrue(session.mediaImplFor(objBId, 0)?.focused == true)

            // Focusing a face with no MediaEntry clears prior focus without creating a bogus impl.
            session.focusObjectMedia(objBId, 2)
            assertFalse(session.mediaImplFor(objBId, 0)?.focused == true)
            assertNull(session.mediaImplFor(objBId, 2))

            // Refocusing and clearing clears all active focus.
            session.focusObjectMedia(objBId, 0)
            assertTrue(session.mediaImplFor(objBId, 0)?.focused == true)
            session.clearObjectMediaFocus()
            assertFalse(session.mediaImplFor(objBId, 0)?.focused == true)
        } finally {
            scope.cancel()
        }
    }

    @Test fun focusAndLoadTransitionsIdleAndStoppedToLoadingAndPreservesActiveStates() {
        val idle = ObjectMediaPlayback.newImpl(objectId, 0, textureId, noAutoEntry)
        assertEquals(MediaPlaybackState.IDLE, idle.state)
        assertEquals("", idle.currentUrl)

        val loadedFromIdle = ObjectMediaPlayback.focusAndLoad(idle, noAutoEntry)
        assertTrue(loadedFromIdle.focused)
        assertEquals(MediaPlaybackState.LOADING, loadedFromIdle.state)
        assertEquals("https://example.com/page", loadedFromIdle.currentUrl)

        // Pure focus() remains unchanged for backward compatibility.
        val pureFocus = ObjectMediaPlayback.focus(idle)
        assertTrue(pureFocus.focused)
        assertEquals(MediaPlaybackState.IDLE, pureFocus.state)
        assertEquals("", pureFocus.currentUrl)

        // STOPPED transitions to LOADING with homeUrl fallback and resolved plugin.
        val stopped = ObjectMediaPlayback.stop(loadedFromIdle.copy(focused = false))
        val homeOnly = MediaEntry(homeUrl = "data:text/html,<h1>HUD</h1>", currentUrl = "", autoPlay = false)
        val loadedFromStopped = ObjectMediaPlayback.focusAndLoad(stopped, homeOnly)
        assertTrue(loadedFromStopped.focused)
        assertEquals(MediaPlaybackState.LOADING, loadedFromStopped.state)
        assertEquals("data:text/html,<h1>HUD</h1>", loadedFromStopped.currentUrl)
        assertEquals(MediaPlugin.WEB, loadedFromStopped.plugin)

        // PLAYING and PAUSED states are focused without resetting playback or currentUrl.
        val playing = ObjectMediaPlayback.play(loadedFromIdle).copy(focused = false)
        val focusedPlaying = ObjectMediaPlayback.focusAndLoad(playing, noAutoEntry)
        assertTrue(focusedPlaying.focused)
        assertEquals(MediaPlaybackState.PLAYING, focusedPlaying.state)
        assertEquals("https://example.com/page", focusedPlaying.currentUrl)

        val paused = ObjectMediaPlayback.pause(playing)
        val focusedPaused = ObjectMediaPlayback.focusAndLoad(paused, noAutoEntry)
        assertTrue(focusedPaused.focused)
        assertEquals(MediaPlaybackState.PAUSED, focusedPaused.state)

        // Blank effective URL stays IDLE.
        val blankEntry = MediaEntry(homeUrl = "   ", currentUrl = "", autoPlay = false)
        val focusedBlank = ObjectMediaPlayback.focusAndLoad(idle, blankEntry)
        assertTrue(focusedBlank.focused)
        assertEquals(MediaPlaybackState.IDLE, focusedBlank.state)
        assertEquals("", focusedBlank.currentUrl)
    }

    @Test fun focusObjectMediaLoadsNonAutoplayFaceLocallyWithoutPostingCap() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var httpCalls = 0
        try {
            val trackingHttp = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse {
                    httpCalls++
                    return HttpResponse(200, ByteArray(0))
                }

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse {
                    httpCalls++
                    return HttpResponse(200, ByteArray(0))
                }
            }
            val session = createTestViewerSession(http = trackingHttp, scope = scope)
            val hudId = UUID.randomUUID()
            val nonAutoEntry = MediaEntry(
                homeUrl = "https://example.invalid/hud-home",
                currentUrl = "",
                autoPlay = false,
                firstClickInteract = false,
            )
            session.scene.putForTest(
                SimObject(
                    localId = 201L,
                    fullId = hudId,
                    position = Vec3.ZERO,
                    mediaTextureIds = listOf(UUID.randomUUID()),
                    mediaEntries = listOf(nonAutoEntry),
                ),
            )

            // Seed an IDLE impl via startObjectMedia (non-autoplay stays IDLE).
            session.startObjectMedia(hudId, listOf(nonAutoEntry))
            val beforeFocus = session.mediaImplFor(hudId, 0)
            assertNotNull(beforeFocus)
            assertEquals(MediaPlaybackState.IDLE, beforeFocus!!.state)
            assertEquals("", beforeFocus.currentUrl)

            // Focusing transitions the IDLE impl to LOADING and populates currentUrl without HTTP posts.
            session.focusObjectMedia(hudId, 0)
            val afterFocus = session.mediaImplFor(hudId, 0)
            assertNotNull(afterFocus)
            assertTrue(afterFocus!!.focused)
            assertEquals(MediaPlaybackState.LOADING, afterFocus.state)
            assertEquals("https://example.invalid/hud-home", afterFocus.currentUrl)
            assertEquals(0, httpCalls)

            // Stopping and re-focusing also transitions STOPPED -> LOADING.
            session.stopObjectMedia(hudId, 0)
            session.clearObjectMediaFocus()
            assertEquals(MediaPlaybackState.STOPPED, session.mediaImplFor(hudId, 0)?.state)
            session.focusObjectMedia(hudId, 0)
            assertEquals(MediaPlaybackState.LOADING, session.mediaImplFor(hudId, 0)?.state)
            assertEquals(0, httpCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test fun evaluateMediaTapEnforcesPermsInteractAcrossActorRelations() {
        val permNoneManual = MediaEntry(homeUrl = "https://example.invalid/none", firstClickInteract = false, permsInteract = 0)
        val permNoneFirstClick = MediaEntry(homeUrl = "https://example.invalid/none-fc", firstClickInteract = true, permsInteract = 0)
        val permOwnerManual = MediaEntry(homeUrl = "https://example.invalid/owner", firstClickInteract = false, permsInteract = ObjectMediaPlayback.PERM_OWNER)
        val permOwnerFirstClick = MediaEntry(homeUrl = "https://example.invalid/owner-fc", firstClickInteract = true, permsInteract = ObjectMediaPlayback.PERM_OWNER)
        val permGroupManual = MediaEntry(homeUrl = "https://example.invalid/group", firstClickInteract = false, permsInteract = ObjectMediaPlayback.PERM_GROUP)
        val objId = UUID.randomUUID()
        val obj = SimObject(
            localId = 301L,
            fullId = objId,
            mediaEntries = listOf(permNoneManual, permNoneFirstClick, permOwnerManual, permOwnerFirstClick, permGroupManual),
        )
        val focusedNone = ObjectMediaPlayback.focus(ObjectMediaPlayback.newImpl(objId, 0, UUID.randomUUID(), permNoneManual))
        val focusedOwner = ObjectMediaPlayback.focus(ObjectMediaPlayback.newImpl(objId, 2, UUID.randomUUID(), permOwnerManual))

        // PERM_NONE always falls through even for owner + group member and even when focused or firstClickInteract=true.
        assertEquals(
            ObjectMediaPlayback.MediaTapDecision.Fallthrough,
            ObjectMediaPlayback.evaluateMediaTap(obj, 0, mediaImpl = null, mediaEnabled = true, isOwner = true, isGroupMember = true),
        )
        assertEquals(
            ObjectMediaPlayback.MediaTapDecision.Fallthrough,
            ObjectMediaPlayback.evaluateMediaTap(obj, 0, mediaImpl = focusedNone, mediaEnabled = true, isOwner = true, isGroupMember = true),
        )
        assertEquals(
            ObjectMediaPlayback.MediaTapDecision.Fallthrough,
            ObjectMediaPlayback.evaluateMediaTap(obj, 1, mediaImpl = null, mediaEnabled = true, isOwner = true, isGroupMember = true),
        )
        assertNull(ObjectMediaPlayback.shouldOpenSharedMediaOnFirstClick(obj, 1, null, settingAllows = true, isOwner = true, isGroupMember = true))
        assertNull(ObjectMediaPlayback.shouldFocusSharedMediaOnFirstClick(obj, 0, null, settingAllows = true, isOwner = true, isGroupMember = true))

        // PERM_OWNER: owner can focus and open; non-owner (even group member) falls through.
        assertTrue(
            ObjectMediaPlayback.evaluateMediaTap(obj, 2, mediaImpl = null, mediaEnabled = true, isOwner = true, isGroupMember = false)
                is ObjectMediaPlayback.MediaTapDecision.FocusFace,
        )
        assertTrue(
            ObjectMediaPlayback.evaluateMediaTap(obj, 2, mediaImpl = focusedOwner, mediaEnabled = true, isOwner = true, isGroupMember = false)
                is ObjectMediaPlayback.MediaTapDecision.OpenSheet,
        )
        assertTrue(
            ObjectMediaPlayback.evaluateMediaTap(obj, 3, mediaImpl = null, mediaEnabled = true, isOwner = true, isGroupMember = false)
                is ObjectMediaPlayback.MediaTapDecision.OpenSheet,
        )
        assertEquals(
            ObjectMediaPlayback.MediaTapDecision.Fallthrough,
            ObjectMediaPlayback.evaluateMediaTap(obj, 2, mediaImpl = null, mediaEnabled = true, isOwner = false, isGroupMember = true),
        )
        assertEquals(
            ObjectMediaPlayback.MediaTapDecision.Fallthrough,
            ObjectMediaPlayback.evaluateMediaTap(obj, 3, mediaImpl = null, mediaEnabled = true, isOwner = false, isGroupMember = true),
        )

        // PERM_GROUP: group member can focus; non-member falls through.
        assertTrue(
            ObjectMediaPlayback.evaluateMediaTap(obj, 4, mediaImpl = null, mediaEnabled = true, isOwner = false, isGroupMember = true)
                is ObjectMediaPlayback.MediaTapDecision.FocusFace,
        )
        assertEquals(
            ObjectMediaPlayback.MediaTapDecision.Fallthrough,
            ObjectMediaPlayback.evaluateMediaTap(obj, 4, mediaImpl = null, mediaEnabled = true, isOwner = true, isGroupMember = false),
        )
    }

    @Test fun mediaActorRelationForTreatsWornHudAsOwnerUnlessOtherOwnerReported() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val dummyHttp = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))
                override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))
            }
            val session = createTestViewerSession(http = dummyHttp, scope = scope)
            val otherOwnerId = UUID.randomUUID()
            val hudWithoutOwner = SimObject(localId = 401L, fullId = UUID.randomUUID())
            val hudWithOtherOwner = SimObject(localId = 402L, fullId = UUID.randomUUID(), ownerId = otherOwnerId)
            val worldWithoutOwner = SimObject(localId = 403L, fullId = UUID.randomUUID())

            assertEquals(true to false, session.mediaActorRelationFor(hudWithoutOwner, assumeWornHudOwner = true))
            assertEquals(false to false, session.mediaActorRelationFor(hudWithOtherOwner, assumeWornHudOwner = true))
            assertEquals(false to false, session.mediaActorRelationFor(worldWithoutOwner, assumeWornHudOwner = false))
        } finally {
            scope.cancel()
        }
    }

    @Test fun autoScalePreservedInNewImplAndUpdatedOnEntryArrived() {
        val scaledEntry = entry.copy(autoScale = true, widthPx = 1000, heightPx = 500)
        val initial = ObjectMediaPlayback.newImpl(objectId, 0, textureId, scaledEntry)
        assertTrue(initial.autoScale)
        assertEquals(1000, initial.widthPx)
        assertEquals(500, initial.heightPx)
        assertEquals(1024, initial.textureWidth)
        assertEquals(512, initial.textureHeight)

        val created = ObjectMediaPlayback.onTextureCreated(initial)
        assertFalse(created.needsNewTexture)

        // Toggling autoScale preserves the flag without needing a new backing texture when dimensions are unchanged.
        val toggledOff = ObjectMediaPlayback.onEntryArrived(
            state = created,
            entry = scaledEntry.copy(autoScale = false),
            wasLoaded = true,
            updateFromSelf = false,
            parcelMediaAutoPlayEnabled = true,
            tentativeAutoPlay = true,
        )!!
        assertFalse(toggledOff.autoScale)
        assertFalse(toggledOff.needsNewTexture)

        // Changing logical content dimensions within the same PoT bucket must still trigger needsNewTexture
        // so the cleared padding area is reset when the sub-rect shrinks or grows.
        val resizedContent = ObjectMediaPlayback.onEntryArrived(
            state = created,
            entry = scaledEntry.copy(widthPx = 800, heightPx = 400),
            wasLoaded = true,
            updateFromSelf = false,
            parcelMediaAutoPlayEnabled = true,
            tentativeAutoPlay = true,
        )!!
        assertTrue(resizedContent.autoScale)
        assertEquals(800, resizedContent.widthPx)
        assertEquals(400, resizedContent.heightPx)
        assertEquals(1024, resizedContent.textureWidth)
        assertEquals(512, resizedContent.textureHeight)
        assertTrue(resizedContent.needsNewTexture)
    }

    @Test fun resolveSurfaceDimensionsPreservesNonPotContentAndProportionalScaling() {
        // Non-PoT logical dimensions stay intact inside PoT backing texture.
        val nonPot = ObjectMediaPlayback.resolveSurfaceDimensions(1000, 500, 0, 0, lowPriority = false)
        assertEquals(1000, nonPot.contentWidth)
        assertEquals(500, nonPot.contentHeight)
        assertEquals(1024, nonPot.textureWidth)
        assertEquals(512, nonPot.textureHeight)

        // PoT logical dimensions match backing texture 1:1.
        val pot = ObjectMediaPlayback.resolveSurfaceDimensions(512, 256, 0, 0, lowPriority = false)
        assertEquals(512, pot.contentWidth)
        assertEquals(256, pot.contentHeight)
        assertEquals(512, pot.textureWidth)
        assertEquals(256, pot.textureHeight)

        // 0x0 falls back to natural dimensions, then default 1024x1024.
        val fromNatural = ObjectMediaPlayback.resolveSurfaceDimensions(0, 0, 640, 360, lowPriority = false)
        assertEquals(640, fromNatural.contentWidth)
        assertEquals(360, fromNatural.contentHeight)
        assertEquals(1024, fromNatural.textureWidth)
        assertEquals(512, fromNatural.textureHeight)

        val fallback = ObjectMediaPlayback.resolveSurfaceDimensions(0, 0, 0, 0, lowPriority = false)
        assertEquals(1024, fallback.contentWidth)
        assertEquals(1024, fallback.contentHeight)
        assertEquals(1024, fallback.textureWidth)
        assertEquals(1024, fallback.textureHeight)

        // Single-axis 0 falls back only on that axis.
        val singleAxis = ObjectMediaPlayback.resolveSurfaceDimensions(800, 0, 0, 0, lowPriority = false)
        assertEquals(800, singleAxis.contentWidth)
        assertEquals(1024, singleAxis.contentHeight)
        assertEquals(1024, singleAxis.textureWidth)
        assertEquals(1024, singleAxis.textureHeight)

        // lowPriority scales proportionally into LOW_PRIORITY_MAX_SIZE (256).
        val lowPrio = ObjectMediaPlayback.resolveSurfaceDimensions(1000, 600, 0, 0, lowPriority = true)
        assertEquals(256, lowPrio.contentWidth)
        assertEquals(154, lowPrio.contentHeight)
        assertEquals(256, lowPrio.textureWidth)
        assertEquals(256, lowPrio.textureHeight)

        // Tier cap scales proportionally rather than squashing aspect ratio.
        val cappedPot = ObjectMediaPlayback.resolveSurfaceDimensions(2048, 1024, 0, 0, lowPriority = false, maxTextureDimension = 1024)
        assertEquals(1024, cappedPot.contentWidth)
        assertEquals(512, cappedPot.contentHeight)
        assertEquals(1024, cappedPot.textureWidth)
        assertEquals(512, cappedPot.textureHeight)

        val cappedNonPot = ObjectMediaPlayback.resolveSurfaceDimensions(1000, 500, 0, 0, lowPriority = false, maxTextureDimension = 256)
        assertEquals(256, cappedNonPot.contentWidth)
        assertEquals(128, cappedNonPot.contentHeight)
        assertEquals(256, cappedNonPot.textureWidth)
        assertEquals(128, cappedNonPot.textureHeight)
    }

    @Test fun autoScaleUvRatiosAndComposeTransformHandleFlipVAndPbrComposition() {
        assertEquals(1f to 1f, ObjectMediaPlayback.resolveAutoScaleUvRatios(autoScale = false, widthPx = 1000, heightPx = 500, textureWidth = 1024, textureHeight = 512))
        assertEquals(1f to 1f, ObjectMediaPlayback.resolveAutoScaleUvRatios(autoScale = true, widthPx = 512, heightPx = 256, textureWidth = 512, textureHeight = 256))

        val (scaleU, scaleV) = ObjectMediaPlayback.resolveAutoScaleUvRatios(autoScale = true, widthPx = 1000, heightPx = 500, textureWidth = 1024, textureHeight = 512)
        assertEquals(1000f / 1024f, scaleU, 1e-6f)
        assertEquals(500f / 512f, scaleV, 1e-6f)

        // Filament path (flipV = false): offsetV = 0 so v in [0, 1] maps to [0, scaleV].
        val filamentTransform = ObjectMediaPlayback.composeMediaAutoScaleTransform(
            baseTransform = null,
            scaleU = scaleU,
            scaleV = scaleV,
            flipV = false,
        )
        assertNotNull(filamentTransform)
        assertEquals(0f, filamentTransform!!.offsetU, 1e-6f)
        assertEquals(0f, filamentTransform.offsetV, 1e-6f)
        assertEquals(1000f / 1024f, filamentTransform.scaleU, 1e-6f)
        assertEquals(500f / 512f, filamentTransform.scaleV, 1e-6f)

        // GLES top-down path (flipV = true): offsetV = 1 - scaleV so 1 - (v * scaleV + offsetV) maps [1..0] -> [0..scaleV].
        val glesTransform = ObjectMediaPlayback.composeMediaAutoScaleTransform(
            baseTransform = null,
            scaleU = scaleU,
            scaleV = scaleV,
            flipV = true,
        )
        assertNotNull(glesTransform)
        assertEquals(0f, glesTransform!!.offsetU, 1e-6f)
        assertEquals(1f - 500f / 512f, glesTransform.offsetV, 1e-6f)
        assertEquals(1000f / 1024f, glesTransform.scaleU, 1e-6f)
        assertEquals(500f / 512f, glesTransform.scaleV, 1e-6f)

        // Composing with an existing PBR TextureTransform preserves rotation and scales both offset and scale.
        val pbrBase = TextureTransform(offsetU = 0.1f, offsetV = 0.2f, scaleU = 0.5f, scaleV = 0.5f, rotation = 0.25f)
        val composed = ObjectMediaPlayback.composeMediaAutoScaleTransform(
            baseTransform = pbrBase,
            scaleU = scaleU,
            scaleV = scaleV,
            flipV = false,
        )
        assertNotNull(composed)
        assertEquals(0.1f * (1000f / 1024f), composed!!.offsetU, 1e-6f)
        assertEquals(0.2f * (500f / 512f), composed.offsetV, 1e-6f)
        assertEquals(0.5f * (1000f / 1024f), composed.scaleU, 1e-6f)
        assertEquals(0.5f * (500f / 512f), composed.scaleV, 1e-6f)
        assertEquals(0.25f, composed.rotation, 1e-6f)

        // Identity ratios (e.g., autoScale disabled or PoT) return baseTransform untouched.
        assertEquals(
            pbrBase,
            ObjectMediaPlayback.composeMediaAutoScaleTransform(
                baseTransform = pbrBase,
                scaleU = 1f,
                scaleV = 1f,
                flipV = true,
            ),
        )
    }
}
