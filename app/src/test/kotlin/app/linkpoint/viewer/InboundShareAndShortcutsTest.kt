package app.linkpoint.viewer

import app.linkpoint.core.model.InventoryItem
import app.linkpoint.viewer.data.SavedAccountProfile
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.UUID
import javax.xml.parsers.DocumentBuilderFactory

class InboundShareAndShortcutsTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun resolveAppFile(relativePath: String): File = listOf(File(relativePath), File("app/$relativePath"), File("viewer-host/$relativePath"), File("../viewer-host/$relativePath")).firstOrNull { it.exists() } ?: File("app/$relativePath")

    // ---- InboundShareParser: SLURL extraction --------------------------------------------------

    @Test
    fun extractsSecondLifeSlurlFromChatMessage() {
        val text = "Meet me here! secondlife://Ahern/128/128/30. Bring snacks!"
        val result = InboundShareParser.parseSend(
            mimeType = "text/plain",
            streamUriString = null,
            sharedText = text,
        )
        assertTrue(result is InboundShareResult.SharedSlurl)
        assertEquals("secondlife://Ahern/128/128/30", (result as InboundShareResult.SharedSlurl).slurl)
    }

    @Test
    fun extractsSlAndHopSchemesFromSharedText() {
        val slResult = InboundShareParser.parseSend(
            mimeType = "text/plain",
            streamUriString = null,
            sharedText = "Check out sl://Sandbox%20Cordova/64/64/25!",
        )
        assertEquals(
            "sl://Sandbox%20Cordova/64/64/25",
            (slResult as InboundShareResult.SharedSlurl).slurl,
        )

        val hopResult = InboundShareParser.parseSend(
            mimeType = "text/plain",
            streamUriString = null,
            sharedText = "OpenSim party at hop://hg.osgrid.org:80/Wright%20Plaza/128/128/25)",
        )
        assertEquals(
            "hop://hg.osgrid.org:80/Wright%20Plaza/128/128/25",
            (hopResult as InboundShareResult.SharedSlurl).slurl,
        )
    }

    @Test
    fun extractsMapsSecondLifeUrlAndIgnoresUnrelatedWebLinksFirst() {
        val text = "Look at https://example.com/info and teleport via https://maps.secondlife.com/secondlife/Help%20Island/128/128/24."
        val result = InboundShareParser.parseSend(
            mimeType = "text/plain",
            streamUriString = null,
            sharedText = text,
        )
        assertTrue(result is InboundShareResult.SharedSlurl)
        assertEquals(
            "https://maps.secondlife.com/secondlife/Help%20Island/128/128/24",
            (result as InboundShareResult.SharedSlurl).slurl,
        )
    }

    @Test
    fun extractsBareMapsSecondLifeSlurlWithoutScheme() {
        val text = "Come visit maps.secondlife.com/secondlife/Ahern/128/128/30!"
        val extracted = InboundShareParser.extractFirstSlurl(text)
        assertEquals("https://maps.secondlife.com/secondlife/Ahern/128/128/30", extracted)
    }

    @Test
    fun fallsBackToSharedTextWhenNoSlurlPresent() {
        val result = InboundShareParser.parseSend(
            mimeType = "text/plain",
            streamUriString = null,
            sharedText = "Build checklist: align prims and bake lighting.",
            sharedSubject = "Build Notes",
        )
        assertTrue(result is InboundShareResult.SharedText)
        val shared = result as InboundShareResult.SharedText
        assertEquals("Build checklist: align prims and bake lighting.", shared.text)
        assertEquals("Build Notes", shared.subject)
    }

    // ---- InboundShareParser: Image URI validation ----------------------------------------------

    @Test
    fun acceptsExternalContentImageUrisAndRejectsFileUris() {
        val contentResult = InboundShareParser.parseSend(
            mimeType = "image/jpeg",
            streamUriString = "content://media/external/images/media/42",
            sharedText = null,
            ownPackageName = "app.linkpoint.viewer",
        )
        assertTrue(contentResult is InboundShareResult.SharedImage)
        assertEquals(
            "content://media/external/images/media/42",
            (contentResult as InboundShareResult.SharedImage).uriString,
        )

        val upperSchemeResult = InboundShareParser.parseSend(
            mimeType = "image/png",
            streamUriString = "CONTENT://com.google.android.apps.photos.contentprovider/0/1/content",
            sharedText = null,
            ownPackageName = "app.linkpoint.viewer",
        )
        assertTrue(upperSchemeResult is InboundShareResult.SharedImage)

        val similarPrefixExternalResult = InboundShareParser.parseSend(
            mimeType = "image/png",
            streamUriString = "content://app.linkpoint.viewer2.files/shared/photo.png",
            sharedText = null,
            ownPackageName = "app.linkpoint.viewer",
        )
        assertTrue(similarPrefixExternalResult is InboundShareResult.SharedImage)

        val fileResult = InboundShareParser.parseSend(
            mimeType = "image/png",
            streamUriString = "file:///storage/emulated/0/Pictures/sunset.png",
            sharedText = null,
            ownPackageName = "app.linkpoint.viewer",
        )
        assertTrue(fileResult is InboundShareResult.InvalidUri)

        val upperFileResult = InboundShareParser.parseSend(
            mimeType = "image/png",
            streamUriString = "FILE:///data/data/app.linkpoint.viewer/files/secret.png",
            sharedText = null,
            ownPackageName = "app.linkpoint.viewer",
        )
        assertTrue(upperFileResult is InboundShareResult.InvalidUri)
    }

    @Test
    fun rejectsInvalidOrUnsupportedImageUris() {
        val missing = InboundShareParser.parseSend(
            mimeType = "image/png",
            streamUriString = null,
            sharedText = null,
        )
        assertTrue(missing is InboundShareResult.InvalidUri)

        val blank = InboundShareParser.parseSend(
            mimeType = "image/webp",
            streamUriString = "   ",
            sharedText = null,
        )
        assertTrue(blank is InboundShareResult.InvalidUri)

        val httpUri = InboundShareParser.parseSend(
            mimeType = "image/jpeg",
            streamUriString = "https://example.com/photo.jpg",
            sharedText = null,
        )
        assertTrue(httpUri is InboundShareResult.InvalidUri)

        val jsUri = InboundShareParser.parseSend(
            mimeType = "image/*",
            streamUriString = "javascript:alert(1)",
            sharedText = null,
        )
        assertTrue(jsUri is InboundShareResult.InvalidUri)

        val missingAuthority = InboundShareParser.parseSend(
            mimeType = "image/png",
            streamUriString = "content:///data/data/app.linkpoint.viewer/files/secret.png",
            sharedText = null,
            ownPackageName = "app.linkpoint.viewer",
        )
        assertTrue(missingAuthority is InboundShareResult.InvalidUri)

        val blankAuthority = InboundShareParser.parseSend(
            mimeType = "image/png",
            streamUriString = "content://   /secret.png",
            sharedText = null,
            ownPackageName = "app.linkpoint.viewer",
        )
        assertTrue(blankAuthority is InboundShareResult.InvalidUri)

        val userInfoOnlyAuthority = InboundShareParser.parseSend(
            mimeType = "image/png",
            streamUriString = "content://0@/secret.png",
            sharedText = null,
            ownPackageName = "app.linkpoint.viewer",
        )
        assertTrue(userInfoOnlyAuthority is InboundShareResult.InvalidUri)

        val ownFileProvider = InboundShareParser.parseSend(
            mimeType = "image/png",
            streamUriString = "content://app.linkpoint.viewer.files/shared/secret.png",
            sharedText = null,
            ownPackageName = "app.linkpoint.viewer",
        )
        assertTrue(ownFileProvider is InboundShareResult.InvalidUri)

        val ownFileProviderUpper = InboundShareParser.parseSend(
            mimeType = "image/png",
            streamUriString = "content://APP.LINKPOINT.VIEWER.FILES/shared/secret.png",
            sharedText = null,
            ownPackageName = "app.linkpoint.viewer",
        )
        assertTrue(ownFileProviderUpper is InboundShareResult.InvalidUri)

        val ownFileProviderWithUserId = InboundShareParser.parseSend(
            mimeType = "image/png",
            streamUriString = "content://0@app.linkpoint.viewer.files/shared/secret.png",
            sharedText = null,
            ownPackageName = "app.linkpoint.viewer",
        )
        assertTrue(ownFileProviderWithUserId is InboundShareResult.InvalidUri)

        val ownPackageExactAuthority = InboundShareParser.parseSend(
            mimeType = "image/png",
            streamUriString = "content://app.linkpoint.viewer/private/file",
            sharedText = null,
            ownPackageName = "app.linkpoint.viewer",
        )
        assertTrue(ownPackageExactAuthority is InboundShareResult.InvalidUri)
    }

    // ---- InboundShareStager: copy & size limit -------------------------------------------------

    @Test
    fun stagesImageBytesWithinLimitAndRejectsOversizedStreams() {
        val okFile = File(tempFolder.root, "ok.png")
        val okBytes = ByteArray(1024) { 0x5A }
        val okResult = InboundShareStager.stageStream(
            input = ByteArrayInputStream(okBytes),
            targetFile = okFile,
            displayName = "sunset_skybox.png",
            maxBytes = 2048L,
        )
        assertTrue(okResult is StagedShareImageResult.Ready)
        assertEquals(1024L, (okResult as StagedShareImageResult.Ready).byteSize)
        assertTrue(okFile.exists())

        val tooLargeFile = File(tempFolder.root, "too_large.png")
        val oversizedBytes = ByteArray(4096) { 0x11 }
        val tooLargeResult = InboundShareStager.stageStream(
            input = ByteArrayInputStream(oversizedBytes),
            targetFile = tooLargeFile,
            displayName = "huge.png",
            maxBytes = 2048L,
        )
        assertTrue(tooLargeResult is StagedShareImageResult.TooLarge)
        assertFalse("Oversized staged file must be deleted", tooLargeFile.exists())

        val emptyFile = File(tempFolder.root, "empty.png")
        val emptyResult = InboundShareStager.stageStream(
            input = ByteArrayInputStream(ByteArray(0)),
            targetFile = emptyFile,
            displayName = "empty.png",
            maxBytes = 2048L,
        )
        assertTrue(emptyResult is StagedShareImageResult.Error)
        assertFalse("Empty staged file must be deleted", emptyFile.exists())
    }

    @Test
    fun cleanupStaleFilesRemovesOrphansAndPreservesActivePendingShare() {
        val cacheDir = tempFolder.newFolder("inbound_cache")
        val stagingDir = File(cacheDir, "inbound_shares").apply { val _ = mkdirs() }
        val stale1 = File(stagingDir, "shared_100.jpg").apply { writeBytes(ByteArray(64) { 1 }) }
        val stale2 = File(stagingDir, "shared_200.png").apply { writeBytes(ByteArray(128) { 2 }) }
        val active = File(stagingDir, "shared_300.webp").apply { writeBytes(ByteArray(96) { 3 }) }

        val deletedKeepingActive = InboundShareStager.cleanupStaleFiles(cacheDir, keepFilePath = active.absolutePath)
        assertEquals(2, deletedKeepingActive)
        assertFalse("Stale inbound share 1 must be deleted", stale1.exists())
        assertFalse("Stale inbound share 2 must be deleted", stale2.exists())
        assertTrue("Active pending inbound share must be preserved", active.exists())

        val deletedRemaining = InboundShareStager.cleanupStaleFiles(cacheDir, keepFilePath = null)
        assertEquals(1, deletedRemaining)
        assertFalse("Previously active share must be deleted when no longer pending", active.exists())
    }

    @Test
    fun readAndDeleteStagedFileReadsBytesAndDeletesConsumedFile() {
        val stagedFile = File(tempFolder.root, "consumed_share.jpg")
        val expected = byteArrayOf(10, 20, 30, 40, 50)
        stagedFile.writeBytes(expected)
        assertTrue(stagedFile.exists())

        val read = InboundShareStager.readAndDeleteStagedFile(stagedFile)
        assertEquals(expected.toList(), read.toList())
        assertFalse("Consumed staged inbound share file must be deleted after reading", stagedFile.exists())
    }

    // ---- LauncherShortcutPlanner: 4-shortcut cap, ordering & credential safety -----------------

    @Test
    fun capsTotalShortcutsAtFourAndOrdersAccountBeforeLandmark() {
        val olderAccount = SavedAccountProfile(
            gridKey = "agni",
            gridLabel = "Second Life",
            residentName = "Older Alt",
            lastLoginMs = 1_000L,
        )
        val newestAccount = SavedAccountProfile(
            gridKey = "osgrid",
            gridLabel = "OSGrid",
            residentName = "Recent Resident",
            lastLoginMs = 5_000L,
        )
        val lm1Asset = UUID.randomUUID()
        val lm2Asset = UUID.randomUUID()
        val landmarks = listOf(
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = UUID.randomUUID(),
                name = "Top Favorite Plaza",
                assetId = lm1Asset,
                assetType = 3,
                invType = 3,
                description = "",
            ),
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = UUID.randomUUID(),
                name = "Second Landmark",
                assetId = lm2Asset,
                assetType = 3,
                invType = 3,
                description = "",
            ),
        )

        val dynamic = LauncherShortcutPlanner.planDynamicShortcuts(
            savedAccounts = listOf(olderAccount, newestAccount),
            favoriteLandmarks = landmarks,
            maxTotalShortcuts = 10,
        )

        assertEquals(2, dynamic.size)
        assertTrue(
            LauncherShortcutPlanner.STATIC_SHORTCUT_COUNT + dynamic.size <= LauncherShortcutPlanner.MAX_TOTAL_SHORTCUTS,
        )

        val first = dynamic[0]
        assertEquals(LauncherShortcutActions.ID_DYNAMIC_SAVED_ACCOUNT, first.id)
        assertEquals(LauncherShortcutActions.ACTION_SWITCH_ACCOUNT, first.action)
        assertEquals("Recent Resident", first.shortLabel)
        assertEquals(0, first.rank)
        assertEquals(
            setOf(LauncherShortcutActions.EXTRA_GRID_KEY, LauncherShortcutActions.EXTRA_RESIDENT_NAME),
            first.extras.keys,
        )
        assertEquals("osgrid", first.extras[LauncherShortcutActions.EXTRA_GRID_KEY])
        assertEquals("Recent Resident", first.extras[LauncherShortcutActions.EXTRA_RESIDENT_NAME])

        val second = dynamic[1]
        assertEquals(LauncherShortcutActions.ID_DYNAMIC_FAVORITE_LANDMARK, second.id)
        assertEquals(LauncherShortcutActions.ACTION_TELEPORT_LANDMARK, second.action)
        assertEquals("Top Favorite Plaza", second.shortLabel)
        assertEquals(1, second.rank)
        assertEquals(lm1Asset.toString(), second.extras[LauncherShortcutActions.EXTRA_LANDMARK_ASSET_ID])
    }

    @Test
    fun respectsTighterLauncherCapAndParsesShortcutActions() {
        val account = SavedAccountProfile(
            gridKey = "agni",
            gridLabel = "Second Life",
            residentName = "Kalea Resident",
            lastLoginMs = 2_000L,
        )
        val landmark = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Home Dock",
            assetId = UUID.randomUUID(),
            assetType = 3,
            invType = 3,
            description = "",
        )

        val cappedAtThree = LauncherShortcutPlanner.planDynamicShortcuts(
            savedAccounts = listOf(account),
            favoriteLandmarks = listOf(landmark),
            maxTotalShortcuts = 3,
        )
        assertEquals(1, cappedAtThree.size)
        assertEquals(LauncherShortcutActions.ID_DYNAMIC_SAVED_ACCOUNT, cappedAtThree[0].id)

        val cappedAtTwo = LauncherShortcutPlanner.planDynamicShortcuts(
            savedAccounts = listOf(account),
            favoriteLandmarks = listOf(landmark),
            maxTotalShortcuts = 2,
        )
        assertTrue(cappedAtTwo.isEmpty())

        assertEquals(
            LauncherShortcutAction.TeleportHome,
            LauncherShortcutPlanner.parseShortcutAction(LauncherShortcutActions.ACTION_TELEPORT_HOME),
        )
        assertEquals(
            LauncherShortcutAction.UploadTexture,
            LauncherShortcutPlanner.parseShortcutAction(LauncherShortcutActions.ACTION_UPLOAD_TEXTURE),
        )
        assertEquals(
            LauncherShortcutAction.SwitchAccount("agni", "Kalea Resident"),
            LauncherShortcutPlanner.parseShortcutAction(
                action = LauncherShortcutActions.ACTION_SWITCH_ACCOUNT,
                gridKey = "agni",
                residentName = "Kalea Resident",
            ),
        )
        assertNull(
            LauncherShortcutPlanner.parseShortcutAction(
                action = LauncherShortcutActions.ACTION_TELEPORT_LANDMARK,
                landmarkAssetId = "not-a-uuid",
                landmarkName = "Broken",
            ),
        )
    }

    @Test
    fun plansDynamicShortcutsWithLocalizedLongLabelFormattersAndTruncation() {
        val account = SavedAccountProfile(
            gridKey = "agni",
            gridLabel = "Second Life",
            residentName = "Kalea Resident",
            lastLoginMs = 3_000L,
        )
        val landmark = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Ahern Welcome Hub",
            assetId = UUID.randomUUID(),
            assetType = 3,
            invType = 3,
            description = "",
        )

        val localizedSpecs = LauncherShortcutPlanner.planDynamicShortcuts(
            savedAccounts = listOf(account),
            favoriteLandmarks = listOf(landmark),
            formatSwitchAccountLongLabel = { resident, grid -> "$resident（$grid）に切り替え" },
            formatTeleportLandmarkLongLabel = { name -> "$name へテレポート" },
        )

        assertEquals(2, localizedSpecs.size)
        assertEquals("Kalea Resident", localizedSpecs[0].shortLabel)
        assertEquals("Kalea Resident（Second Life）に切り替え", localizedSpecs[0].longLabel)
        assertEquals("Ahern Welcome Hub", localizedSpecs[1].shortLabel)
        assertEquals("Ahern Welcome Hub へテレポート", localizedSpecs[1].longLabel)

        val longNameLandmark = landmark.copy(
            name = "Very Long Favorite Landmark Name That Exceeds Maximum Shortcut Label Length",
        )
        val truncatedSpecs = LauncherShortcutPlanner.planDynamicShortcuts(
            savedAccounts = emptyList(),
            favoriteLandmarks = listOf(longNameLandmark),
            formatTeleportLandmarkLongLabel = { name -> "الانتقال إلى $name" },
        )
        assertEquals(1, truncatedSpecs.size)
        assertTrue(truncatedSpecs[0].longLabel.startsWith("الانتقال إلى "))
        assertTrue(truncatedSpecs[0].longLabel.endsWith("…"))
        assertTrue(truncatedSpecs[0].longLabel.length <= 48)
    }

    // ---- Manifest & shortcuts.xml integrity ----------------------------------------------------

    @Test
    fun manifestDeclaresActionSendFiltersAndShortcutsMetadata() {
        val manifestFile = resolveAppFile("src/main/AndroidManifest.xml")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(manifestFile)
        val activities = doc.getElementsByTagName("activity")
        var foundImageSend = false
        var foundImageSendMultiple = false
        var foundTextSend = false
        var foundShortcutsMeta = false

        for (i in 0 until activities.length) {
            val activity = activities.item(i)
            if (activity.attributes?.getNamedItem("android:name")?.nodeValue != ".MainActivity") continue
            val children = activity.childNodes
            for (j in 0 until children.length) {
                val child = children.item(j)
                when (child.nodeName) {
                    "intent-filter" -> {
                        var hasSend = false
                        var hasSendMultiple = false
                        var hasDefault = false
                        val mimeTypes = mutableSetOf<String>()
                        for (k in 0 until child.childNodes.length) {
                            val node = child.childNodes.item(k)
                            val attrs = node.attributes ?: continue
                            when (node.nodeName) {
                                "action" -> when (attrs.getNamedItem("android:name")?.nodeValue) {
                                    "android.intent.action.SEND" -> hasSend = true
                                    "android.intent.action.SEND_MULTIPLE" -> hasSendMultiple = true
                                }

                                "category" -> if (attrs.getNamedItem("android:name")?.nodeValue == "android.intent.category.DEFAULT") {
                                    hasDefault = true
                                }

                                "data" -> attrs.getNamedItem("android:mimeType")?.nodeValue?.let { mimeTypes += it }
                            }
                        }
                        if (hasSend && hasDefault) {
                            if ("image/*" in mimeTypes) foundImageSend = true
                            if ("text/plain" in mimeTypes) foundTextSend = true
                        }
                        if (hasSendMultiple && hasDefault) {
                            if ("image/*" in mimeTypes) foundImageSendMultiple = true
                        }
                    }

                    "meta-data" -> {
                        val attrs = child.attributes
                        val name = attrs?.getNamedItem("android:name")?.nodeValue
                        val resource = attrs?.getNamedItem("android:resource")?.nodeValue
                        if (name == "android.app.shortcuts" && resource == "@xml/shortcuts") {
                            foundShortcutsMeta = true
                        }
                    }
                }
            }
        }

        assertTrue("ACTION_SEND image/* filter must be declared", foundImageSend)
        assertTrue("ACTION_SEND_MULTIPLE image/* filter must be declared", foundImageSendMultiple)
        assertTrue("ACTION_SEND text/plain filter must be declared", foundTextSend)
        assertTrue("android.app.shortcuts meta-data must reference @xml/shortcuts", foundShortcutsMeta)

        val shortcutsFile = resolveAppFile("src/main/res/xml/shortcuts.xml")
        assertTrue("shortcuts.xml must exist", shortcutsFile.exists())
        val shortcutsDoc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(shortcutsFile)
        val shortcutNodes = shortcutsDoc.getElementsByTagName("shortcut")
        assertEquals(LauncherShortcutPlanner.STATIC_SHORTCUT_COUNT, shortcutNodes.length)
        val ids = (0 until shortcutNodes.length).mapNotNull { idx ->
            shortcutNodes.item(idx).attributes?.getNamedItem("android:shortcutId")?.nodeValue
        }.toSet()
        assertNotNull(ids)
        assertTrue(LauncherShortcutActions.ID_STATIC_TELEPORT_HOME in ids)
        assertTrue(LauncherShortcutActions.ID_STATIC_UPLOAD_TEXTURE in ids)
        for (idx in 0 until shortcutNodes.length) {
            val shortcutNode = shortcutNodes.item(idx)
            var foundTrampolineTarget = false
            var foundOpenAppFeatureBinding = false
            for (childIdx in 0 until shortcutNode.childNodes.length) {
                val child = shortcutNode.childNodes.item(childIdx)
                if (child.nodeName == "intent") {
                    assertEquals(
                        "Static shortcuts must target non-exported LauncherShortcutActivity",
                        "app.linkpoint.viewer.LauncherShortcutActivity",
                        child.attributes?.getNamedItem("android:targetClass")?.nodeValue,
                    )
                    foundTrampolineTarget = true
                } else if (child.nodeName == "capability-binding") {
                    if (child.attributes?.getNamedItem("android:key")?.nodeValue ==
                        LauncherShortcutActions.CAPABILITY_OPEN_APP_FEATURE
                    ) {
                        foundOpenAppFeatureBinding = true
                    }
                }
            }
            assertTrue("Each static shortcut must declare a target intent", foundTrampolineTarget)
            assertTrue(
                "Each static shortcut must bind actions.intent.OPEN_APP_FEATURE",
                foundOpenAppFeatureBinding,
            )
        }

        val capabilityNodes = shortcutsDoc.getElementsByTagName("capability")
        val capabilityNames = (0 until capabilityNodes.length).mapNotNull { idx ->
            capabilityNodes.item(idx).attributes?.getNamedItem("android:name")?.nodeValue
        }.toSet()
        assertTrue(
            "shortcuts.xml must declare actions.intent.OPEN_APP_FEATURE capability",
            LauncherShortcutActions.CAPABILITY_OPEN_APP_FEATURE in capabilityNames,
        )
        assertTrue(
            "shortcuts.xml must declare actions.intent.GET_THING capability",
            LauncherShortcutActions.CAPABILITY_GET_THING in capabilityNames,
        )
        for (idx in 0 until capabilityNodes.length) {
            val capNode = capabilityNodes.item(idx)
            var foundTrampolineIntent = false
            for (childIdx in 0 until capNode.childNodes.length) {
                val child = capNode.childNodes.item(childIdx)
                if (child.nodeName == "intent") {
                    assertEquals(
                        "App Actions capabilities must target non-exported LauncherShortcutActivity",
                        "app.linkpoint.viewer.LauncherShortcutActivity",
                        child.attributes?.getNamedItem("android:targetClass")?.nodeValue,
                    )
                    foundTrampolineIntent = true
                }
            }
            assertTrue("Each capability must declare a target intent", foundTrampolineIntent)
        }

        var shortcutTrampolineFound = false
        var shortcutTrampolineExported: String? = null
        for (idx in 0 until activities.length) {
            val attrs = activities.item(idx).attributes
            if (attrs?.getNamedItem("android:name")?.nodeValue == ".LauncherShortcutActivity") {
                shortcutTrampolineFound = true
                shortcutTrampolineExported = attrs.getNamedItem("android:exported")?.nodeValue
            }
        }
        assertTrue("LauncherShortcutActivity must be declared in AndroidManifest.xml", shortcutTrampolineFound)
        assertEquals("false", shortcutTrampolineExported)

        val shareTargetNodes = shortcutsDoc.getElementsByTagName("share-target")
        assertEquals("shortcuts.xml must declare a share-target for Direct Share", 1, shareTargetNodes.length)
        val targetNode = shareTargetNodes.item(0)
        assertEquals(
            "app.linkpoint.viewer.MainActivity",
            targetNode.attributes?.getNamedItem("android:targetClass")?.nodeValue,
        )
        var foundPlainTextMime = false
        var foundConversationCategory = false
        for (idx in 0 until targetNode.childNodes.length) {
            val child = targetNode.childNodes.item(idx)
            val attrs = child.attributes ?: continue
            when (child.nodeName) {
                "data" -> if (attrs.getNamedItem("android:mimeType")?.nodeValue == "text/plain") {
                    foundPlainTextMime = true
                }

                "category" -> if (attrs.getNamedItem("android:name")?.nodeValue == ConversationBubblePolicy.CATEGORY_CONVERSATION) {
                    foundConversationCategory = true
                }
            }
        }
        assertTrue("share-target must declare text/plain MIME type", foundPlainTextMime)
        assertTrue("share-target must match android.shortcut.conversation category", foundConversationCategory)
    }

    // ---- Direct Share shortcut ID parsing ------------------------------------------------------

    @Test
    fun parsesDirectShareConversationShortcutIdsAndRoutesSlurlToTargetChat() {
        val peerId = UUID.randomUUID()
        val groupId = UUID.randomUUID()

        assertEquals(
            DirectShareTarget.PrivateIm(peerId),
            InboundShareParser.parseDirectShareShortcutId("conv_im_$peerId"),
        )
        assertEquals(
            DirectShareTarget.GroupChat(groupId),
            InboundShareParser.parseDirectShareShortcutId("conv_group_$groupId"),
        )
        assertNull(InboundShareParser.parseDirectShareShortcutId("conv_im_not-a-uuid"))
        assertNull(InboundShareParser.parseDirectShareShortcutId("conv_group_"))
        assertNull(InboundShareParser.parseDirectShareShortcutId("dynamic_saved_account"))
        assertNull(InboundShareParser.parseDirectShareShortcutId(null))

        val directImResult = InboundShareParser.parseSend(
            mimeType = "text/plain",
            streamUriString = null,
            sharedText = "Meet at secondlife://Ahern/128/128/30!",
            shortcutId = "conv_im_$peerId",
        )
        assertTrue(directImResult is InboundShareResult.SharedText)
        val directShared = directImResult as InboundShareResult.SharedText
        assertEquals(DirectShareTarget.PrivateIm(peerId), directShared.directShareTarget)
        assertEquals("conv_im_$peerId", directShared.shortcutId)
        assertEquals("Meet at secondlife://Ahern/128/128/30!", directShared.text)
    }

    // ---- Multi-image ACTION_SEND_MULTIPLE parsing & batch staging cleanup ----------------------

    @Test
    fun parsesMultiImageBatchesFiltersInvalidSchemesAndCapsAtTen() {
        val mixedUris = listOf(
            "content://media/external/images/media/1",
            "https://evil.example/image.png",
            "file:///storage/emulated/0/DCIM/2.jpg",
            "content://app.linkpoint.viewer.files/shared/secret.png",
            "content:///missing/authority.png",
            "javascript:alert(1)",
            "   ",
            "content://media/external/images/media/3",
        )
        val mixedResult = InboundShareParser.parseSendMultiple(
            mimeType = "image/*",
            streamUriStrings = mixedUris,
            ownPackageName = "app.linkpoint.viewer",
        )
        assertTrue(mixedResult is InboundShareResult.SharedImageBatch)
        val batch = mixedResult as InboundShareResult.SharedImageBatch
        assertEquals(
            listOf(
                "content://media/external/images/media/1",
                "content://media/external/images/media/3",
            ),
            batch.uriStrings,
        )
        assertEquals(6, batch.skippedInvalidCount)
        assertEquals(0, batch.truncatedCount)

        val twelveValidUris = (1..12).map { idx -> "content://media/external/images/media/$idx" }
        val cappedResult = InboundShareParser.parseSendMultiple(
            mimeType = "image/jpeg",
            streamUriStrings = twelveValidUris,
            ownPackageName = "app.linkpoint.viewer",
        )
        assertTrue(cappedResult is InboundShareResult.SharedImageBatch)
        val capped = cappedResult as InboundShareResult.SharedImageBatch
        assertEquals(InboundShareParser.MAX_SHARED_IMAGE_BATCH_COUNT, capped.uriStrings.size)
        assertEquals(2, capped.truncatedCount)
        assertEquals(0, capped.skippedInvalidCount)

        val allInvalid = InboundShareParser.parseSendMultiple(
            mimeType = "image/*",
            streamUriStrings = listOf(
                "https://example.com/a.jpg",
                "file:///storage/emulated/0/DCIM/2.jpg",
                "content://app.linkpoint.viewer.files/shared/secret.png",
                "",
            ),
            ownPackageName = "app.linkpoint.viewer",
        )
        assertTrue(allInvalid is InboundShareResult.InvalidUri)

        val wrongMime = InboundShareParser.parseSendMultiple("text/plain", listOf("content://media/1"))
        assertTrue(wrongMime is InboundShareResult.Unsupported)
    }

    @Test
    fun cleanupStaleFilesPreservesActiveBatchDirectoryAndDeletesStaleBatches() {
        val cacheDir = tempFolder.newFolder("inbound_batch_cache")
        val stagingRoot = File(cacheDir, "inbound_shares").apply { val _ = mkdirs() }
        val staleBatch = File(stagingRoot, "batch_old").apply { val _ = mkdirs() }
        val staleFile = File(staleBatch, "item_0.jpg").apply { writeBytes(ByteArray(32) { 1 }) }
        val activeBatch = File(stagingRoot, "batch_active").apply { val _ = mkdirs() }
        val activeFile = File(activeBatch, "item_0.png").apply { writeBytes(ByteArray(64) { 2 }) }

        val deleted = InboundShareStager.cleanupStaleFiles(
            cacheDir = cacheDir,
            keepDirPath = activeBatch.absolutePath,
        )
        assertEquals(1, deleted)
        assertFalse("Stale batch file must be deleted", staleFile.exists())
        assertFalse("Stale batch directory must be deleted", staleBatch.exists())
        assertTrue("Active batch directory must be preserved", activeBatch.exists())
        assertTrue("Active batch file must be preserved", activeFile.exists())

        assertTrue(InboundShareStager.deleteBatchDirectory(activeBatch.absolutePath))
        assertFalse("Deleted batch directory must no longer exist", activeBatch.exists())
    }

    @Test
    fun stageBatchStreamsEnforcesCumulativeBatchByteCap() {
        val cacheDir = tempFolder.newFolder("inbound_batch_cap")
        val payload = ByteArray(1024) { 0x2A }
        val sources = (0 until 4).map { idx ->
            InboundShareStager.BatchStageSource(
                resolveDisplayName = { "photo_$idx.png" },
                openStream = { ByteArrayInputStream(payload) },
            )
        }

        val result = InboundShareStager.stageBatchStreams(
            cacheDir = cacheDir,
            sources = sources,
            maxBytes = 2048L,
            maxTotalBatchBytes = 2500L,
            minFreeSpaceBytes = 0L,
        )

        assertEquals(2, result.readyItems.size)
        assertEquals(2048L, result.totalStagedBytes)
        assertEquals(2, result.oversizedCount)
        assertEquals(0, result.errorCount)
        assertTrue("Batch directory with ready items must exist", result.batchDir.isDirectory)
        assertEquals(2, result.batchDir.listFiles().orEmpty().size)
    }

    @Test
    fun stageBatchStreamsRejectsWhenFreeSpaceFallsBelowThreshold() {
        val cacheDir = tempFolder.newFolder("inbound_batch_low_space")
        val payload = ByteArray(512) { 0x33 }
        val sources = (0 until 2).map { idx ->
            InboundShareStager.BatchStageSource(
                resolveDisplayName = { "img_$idx.jpg" },
                openStream = { ByteArrayInputStream(payload) },
            )
        }

        val allLowSpace = InboundShareStager.stageBatchStreams(
            cacheDir = cacheDir,
            sources = sources,
            maxBytes = 2048L,
            maxTotalBatchBytes = 4096L,
            minFreeSpaceBytes = 1024L,
            usableSpaceProvider = { 512L },
        )
        assertTrue(allLowSpace.readyItems.isEmpty())
        assertEquals(2, allLowSpace.skippedDueToLowSpaceCount)
        assertEquals(2, allLowSpace.errorCount)
        assertFalse("Empty batch directory must be deleted on low space", allLowSpace.batchDir.exists())

        var calls = 0
        val dropMidBatch = InboundShareStager.stageBatchStreams(
            cacheDir = cacheDir,
            sources = sources,
            maxBytes = 2048L,
            maxTotalBatchBytes = 4096L,
            minFreeSpaceBytes = 1024L,
            usableSpaceProvider = {
                calls++
                if (calls == 1) 4096L else 256L
            },
        )
        assertEquals(1, dropMidBatch.readyItems.size)
        assertEquals(512L, dropMidBatch.totalStagedBytes)
        assertEquals(1, dropMidBatch.skippedDueToLowSpaceCount)
        assertEquals(1, dropMidBatch.errorCount)
        assertTrue(dropMidBatch.batchDir.isDirectory)
    }

    @Test
    fun stageBatchStreamsPreCleansStaleBatchesWhileKeepingActiveUpload() {
        val cacheDir = tempFolder.newFolder("inbound_batch_preclean")
        val stagingRoot = File(cacheDir, "inbound_shares").apply { val _ = mkdirs() }
        val staleBatch = File(stagingRoot, "batch_stale").apply { val _ = mkdirs() }
        val staleBatchFile = File(staleBatch, "item_0.jpg").apply { writeBytes(ByteArray(64) { 1 }) }
        val staleSingle = File(stagingRoot, "shared_stale.png").apply { writeBytes(ByteArray(32) { 2 }) }
        val activeBatch = File(stagingRoot, "batch_active").apply { val _ = mkdirs() }
        val activeBatchFile = File(activeBatch, "item_0.png").apply { writeBytes(ByteArray(128) { 3 }) }

        val staged = InboundShareStager.stageBatchStreams(
            cacheDir = cacheDir,
            sources = listOf(
                InboundShareStager.BatchStageSource(
                    resolveDisplayName = { "fresh.png" },
                    openStream = { ByteArrayInputStream(ByteArray(256) { 4 }) },
                ),
            ),
            maxBytes = 2048L,
            maxTotalBatchBytes = 4096L,
            minFreeSpaceBytes = 0L,
            keepDirPath = activeBatch.absolutePath,
        )

        assertEquals(1, staged.readyItems.size)
        assertFalse("Stale batch file must be removed before staging", staleBatchFile.exists())
        assertFalse("Stale batch dir must be removed before staging", staleBatch.exists())
        assertFalse("Stale loose file must be removed before staging", staleSingle.exists())
        assertTrue("Active batch dir must be preserved during pre-cleanup", activeBatch.exists())
        assertTrue("Active batch file must be preserved during pre-cleanup", activeBatchFile.exists())
        assertTrue("New batch dir must exist", staged.batchDir.isDirectory)
    }

    @Test
    fun stageBatchStreamsDeletesPartialBatchDirectoryOnCancellation() {
        val cacheDir = tempFolder.newFolder("inbound_batch_cancel")
        val stagingRoot = File(cacheDir, "inbound_shares")
        var streamOpens = 0
        val sources = (0 until 3).map { idx ->
            InboundShareStager.BatchStageSource(
                resolveDisplayName = { "cancel_$idx.png" },
                openStream = {
                    streamOpens++
                    if (streamOpens == 2) {
                        object : InputStream() {
                            private var sent = false
                            override fun read(): Int {
                                if (!sent) {
                                    sent = true
                                    return 0x42
                                }
                                throw CancellationException("Coroutine cancelled mid-copy")
                            }
                        }
                    } else {
                        ByteArrayInputStream(ByteArray(256) { 0x55 })
                    }
                },
            )
        }

        try {
            val _ = InboundShareStager.stageBatchStreams(
                cacheDir = cacheDir,
                sources = sources,
                maxBytes = 2048L,
                maxTotalBatchBytes = 4096L,
                minFreeSpaceBytes = 0L,
            )
            fail("Expected CancellationException to be rethrown")
        } catch (_: CancellationException) {
            // Expected
        }

        val remainingEntries = stagingRoot.listFiles().orEmpty()
        assertTrue(
            "Partial batch directory must be deleted on cancellation, found: ${remainingEntries.map { it.name }}",
            remainingEntries.isEmpty(),
        )
    }

    @Test
    fun trimMemorySweepRemovesOrphansWithoutDeletingInFlightOrActiveBatch() {
        val cacheDir = tempFolder.newFolder("inbound_batch_trim_sweep")
        val stagingRoot = File(cacheDir, "inbound_shares").apply { val _ = mkdirs() }
        val orphanedBatch = File(stagingRoot, "batch_orphan").apply { val _ = mkdirs() }
        val orphanedFile = File(orphanedBatch, "item_0.jpg").apply { writeBytes(ByteArray(64) { 7 }) }
        val activeSingle = File(stagingRoot, "shared_active.png").apply { writeBytes(ByteArray(96) { 8 }) }

        var trimDeleted = -1
        val staged = InboundShareStager.stageBatchStreams(
            cacheDir = cacheDir,
            sources = listOf(
                InboundShareStager.BatchStageSource(
                    resolveDisplayName = { "inflight.png" },
                    openStream = {
                        // Simulate a concurrent trimMemory sweep firing while staging is in progress.
                        val laterOrphan = File(stagingRoot, "batch_mid_orphan").apply { val _ = mkdirs() }
                        File(laterOrphan, "item_0.png").writeBytes(ByteArray(32) { 9 })
                        trimDeleted = InboundShareStager.cleanupStaleFiles(
                            cacheDir = cacheDir,
                            keepFilePath = activeSingle.absolutePath,
                        )
                        ByteArrayInputStream(ByteArray(256) { 10 })
                    },
                ),
            ),
            maxBytes = 2048L,
            maxTotalBatchBytes = 4096L,
            minFreeSpaceBytes = 0L,
            keepFilePath = activeSingle.absolutePath,
        )

        assertFalse("Pre-existing orphaned batch file must be deleted", orphanedFile.exists())
        assertFalse("Pre-existing orphaned batch dir must be deleted", orphanedBatch.exists())
        assertEquals("Concurrent trim sweep should delete mid-orphan only", 1, trimDeleted)
        assertTrue("Active pending single share must be preserved", activeSingle.exists())
        assertEquals(1, staged.readyItems.size)
        assertTrue("In-flight batch dir must survive concurrent trimMemory sweep", staged.batchDir.isDirectory)
        assertTrue("In-flight staged file must exist", staged.readyItems.single().file.exists())
    }

    // ---- LauncherShortcutPublisher: non-destructive updates preserve conversation shortcuts ----

    private data class FakeShortcut(
        val id: String,
        val label: String,
        val rank: Int,
        val longLived: Boolean = false,
        val categories: Set<String> = emptySet(),
    )

    private class QuotaBoundedFakeShortcutManager(
        val maxShortcutCountPerActivity: Int = LauncherShortcutPlanner.MAX_TOTAL_SHORTCUTS,
        val staticShortcutCount: Int = LauncherShortcutPlanner.STATIC_SHORTCUT_COUNT,
    ) {
        private val dynamicLimit: Int = (maxShortcutCountPerActivity - staticShortcutCount).coerceAtLeast(0)
        private val dynamicStore = LinkedHashMap<String, FakeShortcut>()
        private val cachedStore = LinkedHashMap<String, FakeShortcut>()
        var removeLongLivedCallCount: Int = 0
            private set

        fun getDynamicShortcuts(): List<FakeShortcut> = dynamicStore.values.toList()

        fun getCachedShortcuts(): List<FakeShortcut> = cachedStore.values.toList()

        fun pushDynamicShortcut(shortcut: FakeShortcut) {
            if (dynamicLimit == 0) {
                throw IllegalArgumentException("Max number of dynamic shortcuts exceeded")
            }
            if (shortcut.id !in dynamicStore && dynamicStore.size >= dynamicLimit) {
                val victim = dynamicStore.values.maxByOrNull { it.rank }!!
                val _ = dynamicStore.remove(victim.id)
                if (victim.longLived) {
                    cachedStore[victim.id] = victim
                }
            }
            dynamicStore[shortcut.id] = shortcut
            if (shortcut.longLived) {
                cachedStore[shortcut.id] = shortcut
            }
        }

        fun removeDynamicShortcuts(ids: List<String>) {
            for (id in ids) {
                val removed = dynamicStore.remove(id)
                if (removed != null && removed.longLived) {
                    cachedStore[removed.id] = removed
                }
            }
        }

        fun removeLongLivedShortcuts(ids: List<String>) {
            removeLongLivedCallCount += 1
            for (id in ids) {
                val _ = dynamicStore.remove(id)
                val _ = cachedStore.remove(id)
            }
        }
    }

    @Test
    fun nonDestructiveLauncherShortcutUpdatePreservesConversationShortcuts() {
        val dynamicStore = linkedMapOf(
            "conv_im_${UUID.randomUUID()}" to "Aria Vance",
            "conv_group_${UUID.randomUUID()}" to "Builders Brewery",
            LauncherShortcutActions.ID_DYNAMIC_SAVED_ACCOUNT to "Old Account",
            LauncherShortcutActions.ID_DYNAMIC_FAVORITE_LANDMARK to "Old Landmark",
        )
        val initialConvIds = dynamicStore.keys.filter { it.startsWith("conv_") }.toSet()

        // Update with only saved account (landmark removed)
        LauncherShortcutPublisher.applyManagedDynamicShortcutUpdate(
            desiredIds = setOf(LauncherShortcutActions.ID_DYNAMIC_SAVED_ACCOUNT),
            shortcuts = listOf(LauncherShortcutActions.ID_DYNAMIC_SAVED_ACCOUNT to "New Account"),
            removeDynamicShortcuts = { ids -> ids.forEach { dynamicStore.remove(it) } },
            pushDynamicShortcut = { (id, label) -> dynamicStore[id] = label },
        )

        assertTrue("Conversation shortcuts must remain intact", dynamicStore.keys.containsAll(initialConvIds))
        assertEquals("New Account", dynamicStore[LauncherShortcutActions.ID_DYNAMIC_SAVED_ACCOUNT])
        assertFalse(
            "Stale favorite landmark shortcut should be removed",
            LauncherShortcutActions.ID_DYNAMIC_FAVORITE_LANDMARK in dynamicStore,
        )

        // Update with zero launcher shortcuts (both launcher IDs removed, conversation shortcuts still intact)
        LauncherShortcutPublisher.applyManagedDynamicShortcutUpdate(
            desiredIds = emptySet(),
            shortcuts = emptyList<Pair<String, String>>(),
            removeDynamicShortcuts = { ids -> ids.forEach { dynamicStore.remove(it) } },
            pushDynamicShortcut = { (id, label) -> dynamicStore[id] = label },
        )

        assertEquals(initialConvIds, dynamicStore.keys)
    }

    @Test
    fun quotaBoundedLauncherPublishesManagedShortcutsEvenAfterFourConversationPushes() {
        val fakeManager = QuotaBoundedFakeShortcutManager(
            maxShortcutCountPerActivity = 4,
            staticShortcutCount = LauncherShortcutPlanner.STATIC_SHORTCUT_COUNT,
        )
        val conversationIds = listOf(
            "conv_im_${UUID.randomUUID()}",
            "conv_group_${UUID.randomUUID()}",
            "conv_conf_${UUID.randomUUID()}",
            "conv_im_${UUID.randomUUID()}",
        )
        for ((index, convId) in conversationIds.withIndex()) {
            ConversationBubblePolicy.pushConversationShortcutWithSlotLimit(
                shortcutId = convId,
                shortcut = FakeShortcut(
                    id = convId,
                    label = "Chat $index",
                    rank = ConversationBubblePolicy.CONVERSATION_SHORTCUT_RANK,
                    longLived = true,
                    categories = setOf(ConversationBubblePolicy.CATEGORY_CONVERSATION),
                ),
                maxTotalShortcuts = fakeManager.maxShortcutCountPerActivity,
                staticShortcutCount = fakeManager.staticShortcutCount,
                managedShortcutIds = LauncherShortcutPublisher.MANAGED_DYNAMIC_SHORTCUT_IDS,
                getDynamicShortcuts = fakeManager::getDynamicShortcuts,
                shortcutIdOf = FakeShortcut::id,
                shortcutRankOf = FakeShortcut::rank,
                pushDynamicShortcut = fakeManager::pushDynamicShortcut,
                removeDynamicShortcuts = fakeManager::removeDynamicShortcuts,
            )
        }

        val specs = LauncherShortcutPlanner.planDynamicShortcuts(
            savedAccounts = listOf(
                SavedAccountProfile(
                    gridKey = "agni",
                    gridLabel = "Second Life",
                    residentName = "Alice Resident",
                    lastLoginMs = 5_000L,
                ),
            ),
            favoriteLandmarks = listOf(
                InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = UUID.randomUUID(),
                    name = "Ahern Plaza",
                    assetId = UUID.randomUUID(),
                    assetType = 3,
                    invType = 3,
                    description = "",
                ),
            ),
            maxTotalShortcuts = fakeManager.maxShortcutCountPerActivity,
        )
        assertEquals(2, specs.size)
        assertEquals(LauncherShortcutPlanner.RANK_DYNAMIC_SAVED_ACCOUNT, specs[0].rank)
        assertEquals(LauncherShortcutPlanner.RANK_DYNAMIC_FAVORITE_LANDMARK, specs[1].rank)

        val managedShortcuts = specs.map { spec ->
            FakeShortcut(id = spec.id, label = spec.shortLabel, rank = spec.rank)
        }
        LauncherShortcutPublisher.applyManagedDynamicShortcutUpdate(
            desiredIds = specs.mapTo(LinkedHashSet()) { it.id },
            shortcuts = managedShortcuts,
            removeDynamicShortcuts = fakeManager::removeDynamicShortcuts,
            pushDynamicShortcut = fakeManager::pushDynamicShortcut,
        )

        val dynamicIds = fakeManager.getDynamicShortcuts().map { it.id }.toSet()
        assertEquals(LauncherShortcutPublisher.MANAGED_DYNAMIC_SHORTCUT_IDS, dynamicIds)
        val cachedById = fakeManager.getCachedShortcuts().associateBy { it.id }
        assertTrue(
            "All displaced conversation shortcuts must remain cached as longLived",
            cachedById.keys.containsAll(conversationIds),
        )
        assertTrue(cachedById.values.all { it.longLived && ConversationBubblePolicy.CATEGORY_CONVERSATION in it.categories })
        assertEquals(0, fakeManager.removeLongLivedCallCount)
    }

    @Test
    fun quotaBoundedTenDistinctChatNotificationsKeepBothManagedShortcutsAndCacheConversations() {
        val fakeManager = QuotaBoundedFakeShortcutManager(
            maxShortcutCountPerActivity = 4,
            staticShortcutCount = LauncherShortcutPlanner.STATIC_SHORTCUT_COUNT,
        )
        val managedShortcuts = listOf(
            FakeShortcut(
                id = LauncherShortcutActions.ID_DYNAMIC_SAVED_ACCOUNT,
                label = "Alice Resident",
                rank = LauncherShortcutPlanner.RANK_DYNAMIC_SAVED_ACCOUNT,
            ),
            FakeShortcut(
                id = LauncherShortcutActions.ID_DYNAMIC_FAVORITE_LANDMARK,
                label = "Ahern Plaza",
                rank = LauncherShortcutPlanner.RANK_DYNAMIC_FAVORITE_LANDMARK,
            ),
        )
        LauncherShortcutPublisher.applyManagedDynamicShortcutUpdate(
            desiredIds = LauncherShortcutPublisher.MANAGED_DYNAMIC_SHORTCUT_IDS,
            shortcuts = managedShortcuts,
            removeDynamicShortcuts = fakeManager::removeDynamicShortcuts,
            pushDynamicShortcut = fakeManager::pushDynamicShortcut,
        )

        val pushedConvIds = mutableListOf<String>()
        for (i in 0 until 12) {
            val prefix = when (i % 3) {
                0 -> "conv_im_"
                1 -> "conv_group_"
                else -> "conv_conf_"
            }
            val convId = "$prefix${UUID.randomUUID()}"
            pushedConvIds += convId
            ConversationBubblePolicy.pushConversationShortcutWithSlotLimit(
                shortcutId = convId,
                shortcut = FakeShortcut(
                    id = convId,
                    label = "Conversation $i",
                    rank = ConversationBubblePolicy.CONVERSATION_SHORTCUT_RANK,
                    longLived = true,
                    categories = setOf(ConversationBubblePolicy.CATEGORY_CONVERSATION),
                ),
                maxTotalShortcuts = fakeManager.maxShortcutCountPerActivity,
                staticShortcutCount = fakeManager.staticShortcutCount,
                managedShortcutIds = LauncherShortcutPublisher.MANAGED_DYNAMIC_SHORTCUT_IDS,
                getDynamicShortcuts = fakeManager::getDynamicShortcuts,
                shortcutIdOf = FakeShortcut::id,
                shortcutRankOf = FakeShortcut::rank,
                pushDynamicShortcut = fakeManager::pushDynamicShortcut,
                removeDynamicShortcuts = fakeManager::removeDynamicShortcuts,
            )

            // After every single notification, both managed launcher shortcuts must remain present.
            val dynamicAfter = fakeManager.getDynamicShortcuts().associateBy { it.id }
            assertEquals(
                "Managed shortcuts must survive notification #$i",
                LauncherShortcutPublisher.MANAGED_DYNAMIC_SHORTCUT_IDS,
                dynamicAfter.keys,
            )
            assertEquals(0, dynamicAfter[LauncherShortcutActions.ID_DYNAMIC_SAVED_ACCOUNT]?.rank)
            assertEquals(1, dynamicAfter[LauncherShortcutActions.ID_DYNAMIC_FAVORITE_LANDMARK]?.rank)
        }

        // All 12 conversation shortcuts remain cached and longLived without calling removeLongLivedShortcuts.
        val cachedIds = fakeManager.getCachedShortcuts().map { it.id }.toSet()
        assertTrue(cachedIds.containsAll(pushedConvIds))
        assertEquals(0, fakeManager.removeLongLivedCallCount)
    }

    @Test
    fun quotaBoundedFiveSlotLauncherAllowsOneSpareConversationSlotAlongsideManagedShortcuts() {
        val fakeManager = QuotaBoundedFakeShortcutManager(
            maxShortcutCountPerActivity = 5,
            staticShortcutCount = LauncherShortcutPlanner.STATIC_SHORTCUT_COUNT,
        )
        val managedShortcuts = listOf(
            FakeShortcut(
                id = LauncherShortcutActions.ID_DYNAMIC_SAVED_ACCOUNT,
                label = "Alice Resident",
                rank = LauncherShortcutPlanner.RANK_DYNAMIC_SAVED_ACCOUNT,
            ),
            FakeShortcut(
                id = LauncherShortcutActions.ID_DYNAMIC_FAVORITE_LANDMARK,
                label = "Ahern Plaza",
                rank = LauncherShortcutPlanner.RANK_DYNAMIC_FAVORITE_LANDMARK,
            ),
        )
        LauncherShortcutPublisher.applyManagedDynamicShortcutUpdate(
            desiredIds = LauncherShortcutPublisher.MANAGED_DYNAMIC_SHORTCUT_IDS,
            shortcuts = managedShortcuts,
            removeDynamicShortcuts = fakeManager::removeDynamicShortcuts,
            pushDynamicShortcut = fakeManager::pushDynamicShortcut,
        )

        val conv1 = "conv_im_${UUID.randomUUID()}"
        val conv2 = "conv_group_${UUID.randomUUID()}"
        val conv3 = "conv_conf_${UUID.randomUUID()}"
        for (convId in listOf(conv1, conv2, conv3)) {
            ConversationBubblePolicy.pushConversationShortcutWithSlotLimit(
                shortcutId = convId,
                shortcut = FakeShortcut(
                    id = convId,
                    label = convId,
                    rank = ConversationBubblePolicy.CONVERSATION_SHORTCUT_RANK,
                    longLived = true,
                    categories = setOf(ConversationBubblePolicy.CATEGORY_CONVERSATION),
                ),
                maxTotalShortcuts = fakeManager.maxShortcutCountPerActivity,
                staticShortcutCount = fakeManager.staticShortcutCount,
                managedShortcutIds = LauncherShortcutPublisher.MANAGED_DYNAMIC_SHORTCUT_IDS,
                getDynamicShortcuts = fakeManager::getDynamicShortcuts,
                shortcutIdOf = FakeShortcut::id,
                shortcutRankOf = FakeShortcut::rank,
                pushDynamicShortcut = fakeManager::pushDynamicShortcut,
                removeDynamicShortcuts = fakeManager::removeDynamicShortcuts,
            )
        }

        val dynamicIds = fakeManager.getDynamicShortcuts().map { it.id }.toSet()
        assertEquals(
            setOf(
                LauncherShortcutActions.ID_DYNAMIC_SAVED_ACCOUNT,
                LauncherShortcutActions.ID_DYNAMIC_FAVORITE_LANDMARK,
                conv3,
            ),
            dynamicIds,
        )
        val cachedIds = fakeManager.getCachedShortcuts().map { it.id }.toSet()
        assertTrue(cachedIds.containsAll(listOf(conv1, conv2, conv3)))
        assertEquals(0, fakeManager.removeLongLivedCallCount)
    }

    @Test
    fun managedShortcutUpdatePropagatesFailuresAndPlannerKeepsFixedPriorityRanks() {
        val landmarkOnlySpecs = LauncherShortcutPlanner.planDynamicShortcuts(
            savedAccounts = emptyList(),
            favoriteLandmarks = listOf(
                InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = UUID.randomUUID(),
                    name = "Ahern Plaza",
                    assetId = UUID.randomUUID(),
                    assetType = 3,
                    invType = 3,
                    description = "",
                ),
            ),
        )
        assertEquals(1, landmarkOnlySpecs.size)
        assertEquals(LauncherShortcutActions.ID_DYNAMIC_FAVORITE_LANDMARK, landmarkOnlySpecs[0].id)
        assertEquals(LauncherShortcutPlanner.RANK_DYNAMIC_FAVORITE_LANDMARK, landmarkOnlySpecs[0].rank)
        assertTrue(
            "Conversation rank must be strictly lower priority (higher numeric value) than managed ranks",
            ConversationBubblePolicy.CONVERSATION_SHORTCUT_RANK > LauncherShortcutPlanner.RANK_DYNAMIC_FAVORITE_LANDMARK,
        )

        try {
            LauncherShortcutPublisher.applyManagedDynamicShortcutUpdate(
                desiredIds = setOf(LauncherShortcutActions.ID_DYNAMIC_SAVED_ACCOUNT),
                shortcuts = listOf(LauncherShortcutActions.ID_DYNAMIC_SAVED_ACCOUNT),
                removeDynamicShortcuts = {},
                pushDynamicShortcut = { throw IllegalStateException("ShortcutManager unavailable") },
            )
            fail("Expected ShortcutManager failure to propagate to caller")
        } catch (expected: IllegalStateException) {
            assertEquals("ShortcutManager unavailable", expected.message)
        }
    }

    @Test
    fun nilUuidIsNoIdentityForLauncherShortcuts() {
        val nil = "00000000-0000-0000-0000-000000000000"
        // Nil landmark asset falls back to the region location, never teleports by nil id.
        assertEquals(
            LauncherShortcutAction.TeleportLocation(
                regionName = "Ahern",
                x = 128,
                y = 128,
                z = 25,
                landmarkName = "Home",
            ),
            LauncherShortcutPlanner.parseShortcutAction(
                action = LauncherShortcutActions.ACTION_TELEPORT_LANDMARK,
                landmarkAssetId = nil,
                landmarkName = "Home",
                landmarkRegionName = "Ahern",
            ),
        )
        assertNull(
            LauncherShortcutPlanner.parseShortcutAction(
                action = LauncherShortcutActions.ACTION_TELEPORT_LANDMARK,
                landmarkAssetId = nil,
                landmarkName = "Home",
            ),
        )
        assertNull(
            LauncherShortcutPlanner.parseShortcutAction(
                action = LauncherShortcutActions.ACTION_EQUIP_OUTFIT,
                outfitFolderId = nil,
                outfitName = "Outfit",
            ),
        )
        assertNull(
            LauncherShortcutPlanner.parseShortcutAction(
                action = LauncherShortcutActions.ACTION_OPEN_FRIEND_IM,
                friendAgentId = nil,
                friendName = "Resident",
            ),
        )
        assertNull(
            LauncherShortcutPlanner.parseShortcutAction(
                action = LauncherShortcutActions.ACTION_OPEN_FRIEND_PROFILE,
                friendAgentId = nil,
                friendName = "Resident",
            ),
        )
        // Partial-zero is a real identity and is kept.
        val partialZero = UUID.fromString("00000000-0000-0000-0000-000000000001")
        assertEquals(
            LauncherShortcutAction.OpenFriendIm(partialZero, "Resident"),
            LauncherShortcutPlanner.parseShortcutAction(
                action = LauncherShortcutActions.ACTION_OPEN_FRIEND_IM,
                friendAgentId = partialZero.toString(),
                friendName = "Resident",
            ),
        )
        // Planner skips a nil-asset favorite and publishes the next real landmark.
        fun landmark(name: String, asset: UUID) = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = name,
            assetId = asset,
            assetType = 3,
            invType = 3,
            description = "",
        )
        val realAsset = UUID.randomUUID()
        val specs = LauncherShortcutPlanner.planDynamicShortcuts(
            savedAccounts = emptyList(),
            favoriteLandmarks = listOf(
                landmark("Nil Plaza", UUID.fromString(nil)),
                landmark("Real Plaza", realAsset),
            ),
        )
        assertEquals(1, specs.size)
        assertEquals("Real Plaza", specs[0].shortLabel)
        assertEquals(realAsset.toString(), specs[0].extras[LauncherShortcutActions.EXTRA_LANDMARK_ASSET_ID])
    }

    @Test
    fun plansAndParsesPinnedRoutineShortcutAndRejectsInvalidRoutineIds() {
        val routine = app.linkpoint.core.mcp.BuiltInRoutines.PHOTO_STUDIO
        val spec = LauncherShortcutPlanner.planPinnedRoutineShortcut(routine)
        assertNotNull(spec)
        assertEquals("pinned_routine_photo_studio", spec!!.id)
        assertEquals(LauncherShortcutActions.ACTION_RUN_ROUTINE, spec.action)
        assertEquals(ShortcutIconKind.ROUTINE, spec.iconKind)
        assertEquals("photo_studio", spec.extras[LauncherShortcutActions.EXTRA_ROUTINE_ID])
        assertEquals(routine.name, spec.extras[LauncherShortcutActions.EXTRA_ROUTINE_NAME])

        val parsed = LauncherShortcutPlanner.parseShortcutAction(
            action = LauncherShortcutActions.ACTION_RUN_ROUTINE,
            routineId = "photo_studio",
            routineName = "Photo Studio",
        )
        assertEquals(
            LauncherShortcutAction.RunRoutine(routineId = "photo_studio", routineName = "Photo Studio"),
            parsed,
        )

        // Invalid routine IDs must be rejected by both planner and parser.
        val badRoutine = routine.copy(id = "../evil/path")
        assertNull(LauncherShortcutPlanner.planPinnedRoutineShortcut(badRoutine))
        assertNull(
            LauncherShortcutPlanner.parseShortcutAction(
                action = LauncherShortcutActions.ACTION_RUN_ROUTINE,
                routineId = "bad?id=1",
                routineName = "Bad",
            ),
        )
        assertNull(
            LauncherShortcutPlanner.parseShortcutAction(
                action = LauncherShortcutActions.ACTION_RUN_ROUTINE,
                routineId = "",
            ),
        )
    }

    @Test
    fun plansRefreshedLocalizedLabelsForManagedDynamicAndPinnedShortcutsOnly() {
        val savedAccounts = listOf(
            SavedAccountProfile(
                gridKey = "agni",
                gridLabel = "Second Life",
                residentName = "Alice Resident",
                lastLoginMs = 5_000L,
            ),
        )

        // Dynamic account shortcut resolves gridLabel from saved accounts when matched.
        val refreshedAccount = LauncherShortcutPlanner.planRefreshedLocalizedShortcut(
            shortcutId = LauncherShortcutActions.ID_DYNAMIC_SAVED_ACCOUNT,
            action = LauncherShortcutActions.ACTION_SWITCH_ACCOUNT,
            extras = mapOf(
                LauncherShortcutActions.EXTRA_GRID_KEY to "agni",
                LauncherShortcutActions.EXTRA_RESIDENT_NAME to "Alice Resident",
            ),
            rank = 0,
            savedAccounts = savedAccounts,
            formatSwitchAccountLongLabel = { resident, grid -> "$resident（$grid）に切り替え" },
        )
        assertNotNull(refreshedAccount)
        assertEquals("Alice Resident", refreshedAccount!!.shortLabel)
        assertEquals("Alice Resident（Second Life）に切り替え", refreshedAccount.longLabel)
        assertEquals(0, refreshedAccount.rank)
        assertEquals(ShortcutIconKind.ACCOUNT, refreshedAccount.iconKind)

        // Dynamic account shortcut falls back to EXTRA_GRID_KEY when no saved account matches.
        val fallbackAccount = LauncherShortcutPlanner.planRefreshedLocalizedShortcut(
            shortcutId = LauncherShortcutActions.ID_DYNAMIC_SAVED_ACCOUNT,
            action = LauncherShortcutActions.ACTION_SWITCH_ACCOUNT,
            extras = mapOf(
                LauncherShortcutActions.EXTRA_GRID_KEY to "osgrid",
                LauncherShortcutActions.EXTRA_RESIDENT_NAME to "Unknown Alt",
            ),
            savedAccounts = savedAccounts,
            formatSwitchAccountLongLabel = { resident, grid -> "$resident ($grid) wechseln" },
        )
        assertNotNull(fallbackAccount)
        assertEquals("Unknown Alt (osgrid) wechseln", fallbackAccount!!.longLabel)

        // Dynamic favorite landmark shortcut preserves rank and localizes long label.
        val landmarkAssetId = UUID.randomUUID()
        val refreshedLandmark = LauncherShortcutPlanner.planRefreshedLocalizedShortcut(
            shortcutId = LauncherShortcutActions.ID_DYNAMIC_FAVORITE_LANDMARK,
            action = LauncherShortcutActions.ACTION_TELEPORT_LANDMARK,
            extras = mapOf(
                LauncherShortcutActions.EXTRA_LANDMARK_ASSET_ID to landmarkAssetId.toString(),
                LauncherShortcutActions.EXTRA_LANDMARK_NAME to "Ahern Plaza",
            ),
            rank = 1,
            formatTeleportLandmarkLongLabel = { name -> "$name へテレポート" },
        )
        assertNotNull(refreshedLandmark)
        assertEquals("Ahern Plaza", refreshedLandmark!!.shortLabel)
        assertEquals("Ahern Plaza へテレポート", refreshedLandmark.longLabel)
        assertEquals(1, refreshedLandmark.rank)
        assertEquals(landmarkAssetId.toString(), refreshedLandmark.extras[LauncherShortcutActions.EXTRA_LANDMARK_ASSET_ID])

        // Pinned routine shortcut localizes built-in routine name and long label.
        val refreshedRoutine = LauncherShortcutPlanner.planRefreshedLocalizedShortcut(
            shortcutId = LauncherShortcutPlanner.pinnedRoutineShortcutId("photo_studio"),
            action = LauncherShortcutActions.ACTION_RUN_ROUTINE,
            extras = mapOf(
                LauncherShortcutActions.EXTRA_ROUTINE_ID to "photo_studio",
                LauncherShortcutActions.EXTRA_ROUTINE_NAME to "Photo Studio",
            ),
            resolveRoutineDisplayName = { id, fallback -> if (id == "photo_studio") "フォトスタジオ" else fallback },
            formatRunRoutineLongLabel = { name -> "ルーチンを実行: $name" },
        )
        assertNotNull(refreshedRoutine)
        assertEquals("フォトスタジオ", refreshedRoutine!!.shortLabel)
        assertEquals("ルーチンを実行: フォトスタジオ", refreshedRoutine.longLabel)
        assertEquals("フォトスタジオ", refreshedRoutine.extras[LauncherShortcutActions.EXTRA_ROUTINE_NAME])
        assertEquals(ShortcutIconKind.ROUTINE, refreshedRoutine.iconKind)

        // Unmanaged shortcuts (such as conversation shortcuts) are left untouched.
        assertNull(
            LauncherShortcutPlanner.planRefreshedLocalizedShortcut(
                shortcutId = "im_conversation_1234",
                action = LauncherShortcutActions.ACTION_OPEN_FRIEND_IM,
                extras = mapOf(LauncherShortcutActions.EXTRA_FRIEND_NAME to "Maya"),
            ),
        )

        // Malformed managed shortcuts return null instead of crashing.
        assertNull(
            LauncherShortcutPlanner.planRefreshedLocalizedShortcut(
                shortcutId = LauncherShortcutActions.ID_DYNAMIC_FAVORITE_LANDMARK,
                action = LauncherShortcutActions.ACTION_TELEPORT_LANDMARK,
                extras = mapOf(
                    LauncherShortcutActions.EXTRA_LANDMARK_ASSET_ID to "not-a-uuid",
                    LauncherShortcutActions.EXTRA_LANDMARK_NAME to "Broken",
                ),
            ),
        )
    }
}
