package app.linkpoint.core.inventory

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AisClientTest {

    @Test
    fun testTransportThrowsCapabilityUnavailableOn405And501() = runBlocking {
        val transport405 = OkHttpAisTransport { method, _, _, _ ->
            AisHttpResponse(405, "Method Not Allowed")
        }
        val transport501 = OkHttpAisTransport { method, _, _, _ ->
            AisHttpResponse(501, "Not Implemented")
        }

        try {
            transport405.execute("MOVE", "http://grid.example/ais/category/123")
            fail("Expected AisCapabilityUnavailableException for HTTP 405")
        } catch (e: AisCapabilityUnavailableException) {
            assertEquals(405, e.statusCode)
            assertTrue(e.message!!.contains("MOVE"))
        }

        try {
            transport501.execute("COPY", "http://grid.example/ais/category/123")
            fail("Expected AisCapabilityUnavailableException for HTTP 501")
        } catch (e: AisCapabilityUnavailableException) {
            assertEquals(501, e.statusCode)
            assertTrue(e.message!!.contains("COPY"))
        }
    }

    @Test
    fun testAisClientThrowsCapabilityUnavailableExceptionOnWebDavVerbError() = runBlocking {
        val transport = OkHttpAisTransport { _, _, _, _ ->
            AisHttpResponse(405, "Method Not Allowed")
        }
        val aisClient = AisClient(transport, "http://grid.example/ais")

        try {
            aisClient.copyCategory("folder-1", "folder-2")
            fail("Expected AisCapabilityUnavailableException")
        } catch (e: AisCapabilityUnavailableException) {
            assertEquals(405, e.statusCode)
        }

        try {
            aisClient.moveCategory("folder-1", "folder-2")
            fail("Expected AisCapabilityUnavailableException")
        } catch (e: AisCapabilityUnavailableException) {
            assertEquals(405, e.statusCode)
        }
    }

    @Test
    fun testPostInventoryDeserializesEmbeddedPayloadUsingTypedModels() = runBlocking {
        val jsonResponseBody = """
            {
              "_embedded": {
                "items": [
                  {
                    "item_id": "item-uuid-9999",
                    "name": "New Item",
                    "asset_id": "asset-uuid-8888"
                  }
                ]
              }
            }
        """.trimIndent()

        val transport = OkHttpAisTransport { _, _, _, _ ->
            AisHttpResponse(200, jsonResponseBody)
        }
        val aisClient = AisClient(transport, "http://grid.example/ais")

        val resultId = aisClient.postInventory("folder-1", """{"name":"New Item"}""")
        assertEquals("item-uuid-9999", resultId)
    }

    @Test
    fun testPostInventoryDeserializesEmbeddedLinkUsingTypedModels() = runBlocking {
        val jsonResponseBody = """
            {
              "_embedded": {
                "links": [
                  {
                    "item_id": "link-item-uuid-7777",
                    "target_id": "target-uuid-6666"
                  }
                ]
              }
            }
        """.trimIndent()

        val transport = OkHttpAisTransport { _, _, _, _ ->
            AisHttpResponse(200, jsonResponseBody)
        }
        val aisClient = AisClient(transport, "http://grid.example/ais")

        val resultId = aisClient.postInventory("folder-1", """{"target":"6666"}""")
        assertEquals("link-item-uuid-7777", resultId)
    }

    @Test
    fun testPostInventoryHandlesCustomVendorMapFormatFallback() = runBlocking {
        val jsonResponseBody = """
            {
              "_embedded": {
                "custom_item_key": [
                  {
                    "item_id": "custom-vendor-id-1234"
                  }
                ]
              }
            }
        """.trimIndent()

        val transport = OkHttpAisTransport { _, _, _, _ ->
            AisHttpResponse(200, jsonResponseBody)
        }
        val aisClient = AisClient(transport, "http://grid.example/ais")

        val resultId = aisClient.postInventory("folder-1", """{"name":"Custom"}""")
        assertEquals("custom-vendor-id-1234", resultId)
    }

    @Test
    fun testRenameMovePurgeAndEscapedFolderCreation() = runBlocking {
        val calls = mutableListOf<Triple<String, String, String?>>()
        val headersSeen = mutableListOf<Map<String, String>>()
        val transport = OkHttpAisTransport { method, url, body, headers ->
            calls += Triple(method, url, body)
            headersSeen += headers
            when {
                method == "POST" -> AisHttpResponse(
                    201,
                    """{"_embedded":{"categories":[{"category_id":"created-cat-001","name":"Quotes \" & \\ Folder"}]}}""",
                )
                else -> AisHttpResponse(200, """{"id":"ok-id"}""")
            }
        }
        val aisClient = AisClient(transport, "http://grid.example/ais/")

        val createdId = aisClient.createFolder("parent-1", """Quotes " & \ Folder""", -1)
        assertEquals("created-cat-001", createdId)
        assertEquals("POST", calls[0].first)
        assertEquals("http://grid.example/ais/category/parent-1", calls[0].second)
        assertTrue(calls[0].third!!.contains("""Quotes \" & \\ Folder"""))

        aisClient.renameFolder("created-cat-001", "Renamed Folder")
        assertEquals("PATCH", calls[1].first)
        assertEquals("http://grid.example/ais/category/created-cat-001", calls[1].second)
        assertEquals("""{"name":"Renamed Folder"}""", calls[1].third)

        aisClient.renameItem("item-42", "Renamed Notecard")
        assertEquals("PATCH", calls[2].first)
        assertEquals("http://grid.example/ais/item/item-42", calls[2].second)
        assertEquals("""{"name":"Renamed Notecard"}""", calls[2].third)

        aisClient.moveItem("item-42", "target-folder-9")
        assertEquals("MOVE", calls[3].first)
        assertEquals("http://grid.example/ais/item/item-42", calls[3].second)
        assertEquals("http://grid.example/ais/category/target-folder-9", headersSeen[3]["Destination"])

        assertTrue(aisClient.purgeFolder("trash-folder-14"))
        assertEquals("DELETE", calls[4].first)
        assertEquals("http://grid.example/ais/category/trash-folder-14/children", calls[4].second)
    }

    @Test
    fun createFolderRejectsResponsesWithoutANewFolderId() = runBlocking {
        val responses = mutableListOf(
            AisHttpResponse(201, ""),
            AisHttpResponse(201, """{"category_id":"parent-1"}"""),
        )
        val client = AisClient(
            OkHttpAisTransport { _, _, _, _ -> responses.removeAt(0) },
            "http://grid.example/ais",
        )

        repeat(2) {
            try {
                client.createFolder("parent-1", "New Folder")
                fail("A successful create response must identify the new folder.")
            } catch (e: AisHttpException) {
                assertEquals(201, e.statusCode)
                assertTrue(e.message!!.contains("new folder ID"))
            }
        }
    }

    @Test
    fun testCreateFolderExtractsCategoryIdFromLlsdXmlResponse() = runBlocking {
        val llsdXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <llsd>
              <map>
                <key>_embedded</key>
                <map>
                  <key>categories</key>
                  <map>
                    <key>11111111-2222-3333-4444-555555555555</key>
                    <map>
                      <key>category_id</key>
                      <uuid>11111111-2222-3333-4444-555555555555</uuid>
                      <key>name</key>
                      <string>SL Subfolder</string>
                    </map>
                  </map>
                </map>
              </map>
            </llsd>
        """.trimIndent()
        val transport = OkHttpAisTransport { _, _, _, _ -> AisHttpResponse(200, llsdXml) }
        val aisClient = AisClient(transport, "https://sim.agni.lindenlab.com:12043/cap/ais")
        val id = aisClient.createFolder("00000000-0000-0000-0000-000000000001", "SL Subfolder")
        assertEquals("11111111-2222-3333-4444-555555555555", id)
    }

    @Test
    fun testUrlConnectionHttpSupportsPatchAndMoveOverLoopbackSocket() = runBlocking {
        java.net.ServerSocket(0, 8, java.net.InetAddress.getByName("127.0.0.1")).use { server ->
            val seenRequestLines = java.util.concurrent.CopyOnWriteArrayList<String>()
            val seenDestinations = java.util.concurrent.CopyOnWriteArrayList<String>()
            val worker = Thread {
                repeat(2) {
                    server.accept().use { client ->
                        val reader = client.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                        val reqLine = reader.readLine().orEmpty()
                        seenRequestLines += reqLine
                        var contentLength = 0
                        while (true) {
                            val header = reader.readLine() ?: break
                            if (header.isEmpty()) break
                            if (header.startsWith("Content-Length:", ignoreCase = true)) {
                                contentLength = header.substringAfter(':').trim().toIntOrNull() ?: 0
                            }
                            if (header.startsWith("Destination:", ignoreCase = true)) {
                                seenDestinations += header.substringAfter(':').trim()
                            }
                        }
                        if (contentLength > 0) {
                            val chars = CharArray(contentLength)
                            reader.read(chars)
                        }
                        val respBody = """{"id":"loopback-ok"}""".toByteArray(Charsets.UTF_8)
                        val out = client.getOutputStream()
                        out.write(
                            ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${respBody.size}\r\nConnection: close\r\n\r\n")
                                .toByteArray(Charsets.ISO_8859_1),
                        )
                        out.write(respBody)
                        out.flush()
                    }
                }
            }.apply { isDaemon = true; start() }

            val http = app.linkpoint.core.net.UrlConnectionHttp()
            val base = "http://127.0.0.1:${server.localPort}/ais"
            val ais = AisClient(HttpAisTransport(http), base)

            assertEquals("loopback-ok", ais.renameFolder("cat-1", "Updated"))
            assertEquals("loopback-ok", ais.moveItem("item-9", "cat-2"))
            worker.join(3000)

            assertEquals("PATCH /ais/category/cat-1 HTTP/1.1", seenRequestLines[0])
            assertEquals("MOVE /ais/item/item-9 HTTP/1.1", seenRequestLines[1])
            assertEquals("$base/category/cat-2", seenDestinations[0])
        }
    }

    @Test
    fun testCopyItemSendsHttpCopyAndExtractsNewItemId() = runBlocking {
        val calls = mutableListOf<Triple<String, String, Map<String, String>>>()
        val transport = OkHttpAisTransport { method, url, _, headers ->
            calls += Triple(method, url, headers)
            AisHttpResponse(
                200,
                """{"_embedded":{"items":[{"item_id":"copied-item-5555","name":"Denim Jacket"}]}}""",
            )
        }
        val aisClient = AisClient(transport, "http://grid.example/ais/")

        val copiedId = aisClient.copyItem("item-42", "target-folder-9")
        assertEquals("copied-item-5555", copiedId)
        assertEquals(1, calls.size)
        assertEquals("COPY", calls[0].first)
        assertEquals("http://grid.example/ais/item/item-42", calls[0].second)
        assertEquals("http://grid.example/ais/category/target-folder-9", calls[0].third["Destination"])
    }

    @Test
    fun testCopyItemThrowsCapabilityUnavailableOn405() = runBlocking {
        val transport = OkHttpAisTransport { _, _, _, _ ->
            AisHttpResponse(405, "Method Not Allowed")
        }
        val aisClient = AisClient(transport, "http://grid.example/ais")

        try {
            aisClient.copyItem("item-42", "target-folder-9")
            fail("Expected AisCapabilityUnavailableException for COPY HTTP 405")
        } catch (e: AisCapabilityUnavailableException) {
            assertEquals(405, e.statusCode)
        }
    }

    @Test
    fun testCreateLinksBatchesIntoSinglePostAndMatchesOutOfOrderJsonLinks() = runBlocking {
        val calls = mutableListOf<Triple<String, String, String?>>()
        val transport = OkHttpAisTransport { method, url, body, _ ->
            calls += Triple(method, url, body)
            // Return links out of order, mixing target_id and linked_id
            AisHttpResponse(
                201,
                """
                {
                  "_embedded": {
                    "links": [
                      {"item_id": "link-3", "linked_id": "target-3"},
                      {"item_id": "link-1", "target_id": "target-1"},
                      {"id": "link-2", "linked_id": "target-2"}
                    ]
                  }
                }
                """.trimIndent(),
            )
        }
        val aisClient = AisClient(transport, "http://grid.example/ais/")
        val requests = listOf(
            AisLinkRequest(targetId = "target-1", assetType = 24, invType = 18, name = "Shirt", description = "Blue"),
            AisLinkRequest(targetId = "target-2", assetType = 24, invType = 6, name = "Ring"),
            AisLinkRequest(targetId = "target-3", assetType = 25, invType = 8, name = "Base Outfit"),
        )

        val ids = aisClient.createLinks("cof-1", requests)
        assertEquals(listOf("link-1", "link-2", "link-3"), ids)
        assertEquals(1, calls.size)
        assertEquals("POST", calls[0].first)
        assertEquals("http://grid.example/ais/category/cof-1", calls[0].second)
        val payload = calls[0].third!!
        assertTrue(payload.contains("\"linked_id\":\"target-1\""))
        assertTrue(payload.contains("\"linked_id\":\"target-2\""))
        assertTrue(payload.contains("\"linked_id\":\"target-3\""))
        assertTrue(payload.contains("\"type\":25"))
    }

    @Test
    fun testCreateLinksMatchesLlsdXmlAndFallsBackPositionallyOrToNull() = runBlocking {
        val llsdXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <llsd>
              <map>
                <key>_embedded</key>
                <map>
                  <key>links</key>
                  <map>
                    <key>aaaa0000-0000-4000-8000-000000000002</key>
                    <map>
                      <key>item_id</key>
                      <uuid>aaaa0000-0000-4000-8000-000000000002</uuid>
                      <key>linked_id</key>
                      <uuid>11110000-0000-4000-8000-000000000002</uuid>
                    </map>
                    <key>aaaa0000-0000-4000-8000-000000000001</key>
                    <map>
                      <key>item_id</key>
                      <uuid>aaaa0000-0000-4000-8000-000000000001</uuid>
                      <key>target_id</key>
                      <uuid>11110000-0000-4000-8000-000000000001</uuid>
                    </map>
                  </map>
                </map>
              </map>
            </llsd>
        """.trimIndent()
        val transport = OkHttpAisTransport { _, _, _, _ -> AisHttpResponse(201, llsdXml) }
        val aisClient = AisClient(transport, "http://grid.example/ais")
        val ids = aisClient.createLinks(
            "cof-1",
            listOf(
                AisLinkRequest("11110000-0000-4000-8000-000000000001", name = "Item 1"),
                AisLinkRequest("11110000-0000-4000-8000-000000000002", name = "Item 2"),
                AisLinkRequest("11110000-0000-4000-8000-000000000003", name = "Item 3"),
            ),
        )
        assertEquals(
            listOf(
                "aaaa0000-0000-4000-8000-000000000001",
                "aaaa0000-0000-4000-8000-000000000002",
                null, // never fall back to targetId when omitted
            ),
            ids,
        )

        // Positional fallback when server omits target_id / linked_id
        val posTransport = OkHttpAisTransport { _, _, _, _ ->
            AisHttpResponse(201, """{"_embedded":{"links":[{"item_id":"pos-1"},{"item_id":"pos-2"}]}}""")
        }
        val posClient = AisClient(posTransport, "http://grid.example/ais")
        assertEquals(
            listOf("pos-1", "pos-2"),
            posClient.createLinks(
                "cof-1",
                listOf(
                    AisLinkRequest("t-1", name = "A"),
                    AisLinkRequest("t-2", name = "B"),
                ),
            ),
        )
    }

    @Test
    fun testCreateLinksChunksOversizedBatchesAndSkipsEmptyList() = runBlocking {
        var postCount = 0
        val transport = OkHttpAisTransport { method, _, _, _ ->
            assertEquals("POST", method)
            postCount++
            AisHttpResponse(201, "")
        }
        val aisClient = AisClient(transport, "http://grid.example/ais", maxLinksPerBatch = 50)

        assertTrue(aisClient.createLinks("cof-1", emptyList()).isEmpty())
        assertEquals(0, postCount)

        val requests = (1..120).map { i -> AisLinkRequest(targetId = "target-$i", name = "Item $i") }
        val ids = aisClient.createLinks("cof-1", requests)
        assertEquals(120, ids.size)
        assertEquals(3, postCount) // ceil(120 / 50) = 3
        assertTrue(ids.all { it == null })
    }

    @Test
    fun createLinkExtractsNewLinkIdAndRejectsBlankOrTargetIdResponses() = runBlocking {
        val targetId = "11111111-2222-3333-4444-555555555555"
        val serverLinkId = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"
        val responses = mutableListOf(
            AisHttpResponse(201, """{"_embedded":{"links":[{"item_id":"$serverLinkId","target_id":"$targetId"}]}}"""),
            AisHttpResponse(201, ""),
            AisHttpResponse(200, "{}"),
            AisHttpResponse(200, """{"item_id":"$targetId"}"""),
        )
        val client = AisClient(
            OkHttpAisTransport { _, _, _, _ -> responses.removeAt(0) },
            "http://grid.example/ais",
        )

        val created = client.createLink("cof-folder-1", targetId, name = "Red Shirt")
        assertEquals(serverLinkId, created)

        val expectedStatuses = listOf(201, 200, 200)
        for (expectedStatus in expectedStatuses) {
            try {
                client.createLink("cof-folder-1", targetId, name = "Red Shirt")
                fail("createLink must reject responses that omit a distinct new link ID")
            } catch (e: AisHttpException) {
                assertEquals(expectedStatus, e.statusCode)
                assertTrue(e.message!!.contains("new link ID"))
            }
        }
    }
}
