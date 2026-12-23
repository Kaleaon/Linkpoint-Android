package app.linkpoint.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaDomainFilterTest {

    @Test
    fun normalizeHostLowercasesStripsTrailingDotsAndExtractsFromUrl() {
        assertEquals("stream.somafm.com", MediaDomainPolicy.normalizeHost("  Stream.SomaFM.COM... "))
        assertEquals("stream.somafm.com", MediaDomainPolicy.normalizeHost("https://Stream.SomaFM.com:8000/groovesalad?x=1"))
        assertEquals("example.org", MediaDomainPolicy.normalizeHost("example.org/path"))
        assertEquals("1.1.1.1", MediaDomainPolicy.normalizeHost("1.1.1.1"))
    }

    @Test
    fun normalizeHostRejectsInvalidAndLocalOrPrivateHosts() {
        assertNull(MediaDomainPolicy.normalizeHost(""))
        assertNull(MediaDomainPolicy.normalizeHost("   "))
        assertNull(MediaDomainPolicy.normalizeHost("localhost"))
        assertNull(MediaDomainPolicy.normalizeHost("sub.localhost"))
        assertNull(MediaDomainPolicy.normalizeHost("printer.local"))
        assertNull(MediaDomainPolicy.normalizeHost("127.0.0.1"))
        assertNull(MediaDomainPolicy.normalizeHost("10.0.0.1"))
        assertNull(MediaDomainPolicy.normalizeHost("192.168.1.1"))
        assertNull(MediaDomainPolicy.normalizeHost("169.254.169.254"))
        assertNull(MediaDomainPolicy.normalizeHost("[::1]"))
        assertNull(MediaDomainPolicy.normalizeHost("*.somafm.com"))
        assertNull(MediaDomainPolicy.normalizeHost("bad host.com"))
        assertNull(MediaDomainPolicy.normalizeHost("intranet"))
        assertNull(MediaDomainPolicy.normalizeHost("-bad.example.com"))
        assertNull(MediaDomainPolicy.normalizeHost("a..b.com"))
    }

    @Test
    fun matchesDomainRuleSupportsExactAndParentSuffixOnly() {
        assertTrue(MediaDomainPolicy.matchesDomainRule("stream.somafm.com", "stream.somafm.com"))
        assertTrue(MediaDomainPolicy.matchesDomainRule("stream.somafm.com", "somafm.com"))
        assertTrue(MediaDomainPolicy.matchesDomainRule("ice1.stream.somafm.com", "somafm.com"))
        assertFalse(MediaDomainPolicy.matchesDomainRule("evilsomafm.com", "somafm.com"))
        assertFalse(MediaDomainPolicy.matchesDomainRule("somafm.com", "stream.somafm.com"))
        assertFalse(MediaDomainPolicy.matchesDomainRule("1.1.1.2", "1.1.1.1"))
    }

    @Test
    fun ssrfAlwaysTakesPrecedenceOverUserAllowlists() {
        val allowed = setOf("localhost", "127.0.0.1", "10.0.0.1", "169.254.169.254", "::1", "local", "evil.local")
        val ssrfUrls = listOf(
            "http://localhost:8000/stream.mp3",
            "http://127.0.0.1:8080/live",
            "https://10.0.0.1/media",
            "http://169.254.169.254/latest/meta-data/",
            "http://[::1]:8000/stream",
            "https://printer.local/stream",
            "http://user:pass@stream.somafm.com/live",
            "file:///etc/passwd",
        )
        for (url in ssrfUrls) {
            assertEquals(
                "SSRF URL must be INVALID_HOST when filter enabled: $url",
                MediaDomainEvaluation.INVALID_HOST,
                MediaDomainPolicy.evaluate(url, filterEnabled = true, allowedDomains = allowed, blockedDomains = emptySet()),
            )
            assertEquals(
                "SSRF URL must be INVALID_HOST even when filter disabled: $url",
                MediaDomainEvaluation.INVALID_HOST,
                MediaDomainPolicy.evaluate(url, filterEnabled = false, allowedDomains = allowed, blockedDomains = emptySet()),
            )
        }
    }

    @Test
    fun evaluateAppliesFilterToggleAndSpecificityPrecedence() {
        val url = "https://ice1.somafm.com/groovesalad"
        assertEquals(
            MediaDomainEvaluation.ALLOWED,
            MediaDomainPolicy.evaluate(url, filterEnabled = false, allowedDomains = emptySet(), blockedDomains = setOf("somafm.com")),
        )
        assertEquals(
            MediaDomainEvaluation.PROMPT_REQUIRED,
            MediaDomainPolicy.evaluate(url, filterEnabled = true, allowedDomains = emptySet(), blockedDomains = emptySet()),
        )
        assertEquals(
            MediaDomainEvaluation.ALLOWED,
            MediaDomainPolicy.evaluate(url, filterEnabled = true, allowedDomains = setOf("somafm.com"), blockedDomains = emptySet()),
        )
        assertEquals(
            MediaDomainEvaluation.BLOCKED,
            MediaDomainPolicy.evaluate(url, filterEnabled = true, allowedDomains = emptySet(), blockedDomains = setOf("somafm.com")),
        )
        // More specific subdomain rule overrides parent domain rule
        assertEquals(
            MediaDomainEvaluation.ALLOWED,
            MediaDomainPolicy.evaluate(url, filterEnabled = true, allowedDomains = setOf("ice1.somafm.com"), blockedDomains = setOf("somafm.com")),
        )
        assertEquals(
            MediaDomainEvaluation.BLOCKED,
            MediaDomainPolicy.evaluate(url, filterEnabled = true, allowedDomains = setOf("somafm.com"), blockedDomains = setOf("ice1.somafm.com")),
        )
        // Equal specificity: block wins over allow
        assertEquals(
            MediaDomainEvaluation.BLOCKED,
            MediaDomainPolicy.evaluate(url, filterEnabled = true, allowedDomains = setOf("somafm.com"), blockedDomains = setOf("somafm.com")),
        )
    }

    @Test
    fun storeDeduplicatesPromptsAndExpiresStaleParcelPromptsOnTeleport() {
        val store = MediaDomainFilterStore()
        val first = store.requestPrompt("https://Stream.SomaFM.com/a", MediaFilterSource.PARCEL_MUSIC, parcelKey = "RegionA:1")
        val dup = store.requestPrompt("https://stream.somafm.com/b", MediaFilterSource.PARCEL_MUSIC, parcelKey = "RegionA:1")
        val shared = store.requestPrompt("https://media.example.org/page", MediaFilterSource.SHARED_MEDIA, parcelKey = null)

        assertNotNull(first)
        assertEquals(first, dup)
        assertNotNull(shared)
        assertEquals(2, store.state.value.pendingPrompts.size)
        assertEquals("stream.somafm.com", store.state.value.activePrompt?.domain)

        // Teleporting to RegionB:2 expires parcel prompt but preserves non-parcel Shared Media prompt
        store.expireParcelPrompts("RegionB:2")
        assertEquals(1, store.state.value.pendingPrompts.size)
        assertEquals("media.example.org", store.state.value.activePrompt?.domain)
    }

    @Test
    fun storeHandlesSessionAndPersistentDecisions() {
        val store = MediaDomainFilterStore()
        val url = "https://stream.somafm.com/groovesalad"

        // Allow Once
        val _ = store.requestPrompt(url, MediaFilterSource.PARCEL_MUSIC, parcelKey = "R:1")
        assertNull(store.resolvePrompt("stream.somafm.com", MediaDomainDecision.ALLOW_ONCE))
        assertEquals(MediaDomainEvaluation.ALLOWED, store.evaluateUrl(url, filterEnabled = true))
        assertTrue(store.state.value.allowedDomains.isEmpty())
        assertTrue(store.state.value.hasSessionDecisions)

        // Clear session decisions restores prompt
        store.clearSessionDecisions()
        assertEquals(MediaDomainEvaluation.PROMPT_REQUIRED, store.evaluateUrl(url, filterEnabled = true))
        assertFalse(store.state.value.hasSessionDecisions)

        // Deny Once
        assertNull(store.resolvePrompt("stream.somafm.com", MediaDomainDecision.DENY_ONCE))
        assertEquals(MediaDomainEvaluation.BLOCKED, store.evaluateUrl(url, filterEnabled = true))

        // Always Allow persists and overrides session deny
        val allowedRules = store.resolvePrompt("stream.somafm.com", MediaDomainDecision.ALWAYS_ALLOW)
        assertNotNull(allowedRules)
        assertEquals(listOf("stream.somafm.com"), allowedRules?.allowedDomains)
        assertEquals(MediaDomainEvaluation.ALLOWED, store.evaluateUrl(url, filterEnabled = true))

        // Always Block moves domain out of allowed into blocked
        val blockedRules = store.resolvePrompt("stream.somafm.com", MediaDomainDecision.ALWAYS_BLOCK)
        assertNotNull(blockedRules)
        assertTrue(blockedRules?.allowedDomains.orEmpty().isEmpty())
        assertEquals(listOf("stream.somafm.com"), blockedRules?.blockedDomains)
        assertEquals(MediaDomainEvaluation.BLOCKED, store.evaluateUrl(url, filterEnabled = true))
    }

    @Test
    fun codecRoundTripsAndSanitizesInvalidEntries() {
        val encoded = MediaFilterRulesCodec.encode(
            MediaFilterRules(
                allowedDomains = listOf("Stream.SomaFM.com.", "127.0.0.1", "radio.example.org"),
                blockedDomains = listOf("ads.example.net", "localhost", "stream.somafm.com"),
            ),
        )
        val decoded = MediaFilterRulesCodec.decode(encoded)
        // stream.somafm.com was in both -> blocked takes precedence; localhost & 127.0.0.1 stripped
        assertEquals(listOf("radio.example.org"), decoded.allowedDomains)
        assertEquals(listOf("ads.example.net", "stream.somafm.com"), decoded.blockedDomains)
    }

    @Test
    fun clearAllEmptiesPersistentRulesSessionDecisionsAndPendingPromptsIdempotently() {
        val store = MediaDomainFilterStore(
            MediaFilterRules(
                allowedDomains = listOf("stream.somafm.com"),
                blockedDomains = listOf("ads.example.net"),
            ),
        )
        val _ = store.resolvePrompt("once-allow.example.org", MediaDomainDecision.ALLOW_ONCE)
        val _ = store.resolvePrompt("once-deny.example.org", MediaDomainDecision.DENY_ONCE)
        val _ = store.requestPrompt("https://pending.example.com/stream", MediaFilterSource.PARCEL_MUSIC, parcelKey = "Region:1")

        val populated = store.state.value
        assertTrue(populated.allowedDomains.isNotEmpty())
        assertTrue(populated.blockedDomains.isNotEmpty())
        assertTrue(populated.sessionAllowedDomains.isNotEmpty())
        assertTrue(populated.sessionDeniedDomains.isNotEmpty())
        assertTrue(populated.pendingPrompts.isNotEmpty())

        store.clearAll()

        assertEquals(MediaFilterSnapshot.EMPTY, store.state.value)
        assertTrue(store.state.value.allowedDomains.isEmpty())
        assertTrue(store.state.value.blockedDomains.isEmpty())
        assertTrue(store.state.value.sessionAllowedDomains.isEmpty())
        assertTrue(store.state.value.sessionDeniedDomains.isEmpty())
        assertTrue(store.state.value.pendingPrompts.isEmpty())
        assertFalse(store.state.value.hasSessionDecisions)
        assertNull(store.state.value.activePrompt)
        assertEquals(
            MediaDomainEvaluation.PROMPT_REQUIRED,
            store.evaluateUrl("https://stream.somafm.com/live", filterEnabled = true),
        )

        // Calling clearAll() again when already empty is a no-op and remains empty.
        store.clearAll()
        assertEquals(MediaFilterSnapshot.EMPTY, store.state.value)
    }
}
