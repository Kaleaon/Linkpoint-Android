package app.linkpoint.core.lsl

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class LslPreprocessorTest {
    private val agentId = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val assetId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
    private val fixedContext = LslPreprocessorContext(
        scriptName = "DoorController.lsl",
        assetId = assetId,
        agentId = agentId,
        agentName = "Ada Lovelace",
        unixTimeSeconds = 1_700_000_000L,
    )

    @Test
    fun `unprocessed block codec round-trips Firestorm golden fixtures including nested comments`() {
        val original = """
            #include "door_config.lsl"
            #define ANGLE 90.0
            /* comment with */ and *\/ and *\\/ inside */
            default {
                state_entry() {
                    llSay(0, "Hello */ world");
                }
            }
        """.trimIndent()
        val preprocessed = """
            float DOOR_OPEN_ANGLE = 90.0;
            default { state_entry() { llSay(0, "Hello */ world"); } }
        """.trimIndent()

        val encoded = LslUnprocessedBlockCodec.encode(original, preprocessed)
        assertTrue(encoded.startsWith("//start_unprocessed_text\n/*"))
        assertTrue(encoded.contains("\n//end_unprocessed_text\n//nfo_preprocessor_version 0\n//program_start\n"))
        assertTrue(encoded.endsWith(preprocessed))
        // Ensure no unescaped */ breaks out of the header block comment prematurely
        val header = encoded.substringBefore("//end_unprocessed_text")
        val firstClose = header.indexOf("*/")
        assertEquals(header.lastIndexOf("*/"), firstClose)

        val decoded = LslUnprocessedBlockCodec.decode(encoded)
        assertTrue(decoded.hasUnprocessedBlock)
        assertEquals(original, decoded.unprocessedSource)
    }

    @Test
    fun `unprocessed block codec decodes Firestorm line-comment format`() {
        val firestormLineStyle = """
            //start_unprocessed_text
            //*#define FOO 1
            //*default { state_entry() {} }
            //end_unprocessed_text
            //nfo_preprocessor_version 0
            //program_start
            default { state_entry() {} }
        """.trimIndent()

        val decoded = LslUnprocessedBlockCodec.decode(firestormLineStyle)
        assertTrue(decoded.hasUnprocessedBlock)
        assertEquals("#define FOO 1\ndefault { state_entry() {} }", decoded.unprocessedSource)
    }

    @Test
    fun `include resolution caches fetched inventory scripts and detects cycles`() = runTest {
        val rootId = UUID.randomUUID()
        val libFolderId = UUID.randomUUID()
        val configAssetId = UUID.randomUUID()
        val configItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = libFolderId,
            name = "door_config.lsl",
            assetId = configAssetId,
            assetType = 10,
            invType = 10,
            description = "",
        )
        val inventory = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8, version = 1),
                libFolderId to InventoryFolder(id = libFolderId, parentId = rootId, name = "libs", typeDefault = -1, version = 1),
            ),
            items = mapOf(libFolderId to listOf(configItem)),
            loaded = setOf(rootId, libFolderId),
        )
        var fetchCalls = 0
        val resolver = InventoryLslIncludeResolver(
            inventoryProvider = { inventory },
            fetchAssetText = { id ->
                fetchCalls++
                assertEquals(configAssetId, id)
                "float DOOR_OPEN_ANGLE = 90.0;"
            },
        )

        val source = """
            #include "libs/door_config.lsl"
            #include "door_config"
            default { state_entry() { llOwnerSay((string)DOOR_OPEN_ANGLE); } }
        """.trimIndent()

        val result = LslPreprocessor.preprocess(
            source = source,
            config = LslPreprocessorConfig(enabled = true),
            context = fixedContext,
            includeResolver = resolver,
        )

        assertFalse(result.hasErrors)
        assertEquals(1, fetchCalls)
        assertTrue(result.preprocessedCode.contains("float DOOR_OPEN_ANGLE = 90.0;"))
        assertEquals(listOf("Inventory: door_config.lsl"), result.resolvedIncludes)
    }

    @Test
    fun `include resolution refuses sentinel asset ids without fetching`() = runTest {
        val rootId = UUID.randomUUID()
        for (sentinel in listOf(
            UUID(0L, 0L),
            UUID.fromString("5748decc-f629-461c-9a36-a35a221fe21f"),
            UUID.fromString("38b86f85-2575-52a9-a531-23108d8da837"),
            UUID.fromString("8dcd4a48-2d37-4909-9f78-f7a9eb4ef903"),
            UUID.fromString("5a9f4a74-30f2-821c-b88d-70499d3e7183"),
            UUID.fromString("c228d1cf-4b5d-4ba8-84f4-899a0796aa97"),
        )) {
            val item = InventoryItem(
                id = UUID.randomUUID(),
                parentId = rootId,
                name = "masked.lsl",
                assetId = sentinel,
                assetType = 10,
                invType = 10,
                description = "",
            )
            val inventory = InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8, version = 1),
                ),
                items = mapOf(rootId to listOf(item)),
                loaded = setOf(rootId),
            )
            var fetchCalls = 0
            val resolver = InventoryLslIncludeResolver(
                inventoryProvider = { inventory },
                fetchAssetText = {
                    fetchCalls++
                    "integer X = 1;"
                },
            )
            val result = resolver.resolveInclude("masked.lsl")
            assertTrue(result is LslIncludeResult.Error)
            assertEquals(0, fetchCalls)
        }
    }

    @Test
    fun `circular include is detected and reported with diagnostic`() = runTest {
        val files = mapOf(
            "a.lsl" to "#include \"b.lsl\"\ninteger A = 1;",
            "b.lsl" to "#include \"a.lsl\"\ninteger B = 2;",
        )
        val resolver = LslIncludeResolver { name ->
            files[name]?.let { LslIncludeResult.Found(it, "Inventory: $name") } ?: LslIncludeResult.NotFound()
        }

        val result = LslPreprocessor.preprocess(
            source = "#include \"a.lsl\"\ndefault { state_entry() {} }",
            config = LslPreprocessorConfig(enabled = true),
            context = fixedContext,
            includeResolver = resolver,
        )

        assertTrue(result.hasErrors)
        assertTrue(result.errors.any { it.message.contains("Circular #include", ignoreCase = true) })
    }

    @Test
    fun `macros conditionals warnings errors and predefined Firestorm macros expand accurately`() = runTest {
        val source = """
            #define SCALE 2
            #define MUL(a, b) ((a) * (b))
            #define STR(x) #x
            #define JOIN(a, b) a##b
            #ifdef SCALE
            #if defined(SCALE) && (SCALE == 2)
            integer JOIN(g_, val) = MUL(SCALE, 21);
            #elif SCALE == 3
            integer g_val = 99;
            #else
            integer g_val = 0;
            #endif
            #endif
            #undef SCALE
            #ifndef SCALE
            string g_tag = STR(ok);
            #endif
            #warning Deprecated macro style
            default {
                state_entry() {
                    string agent = __AGENTID__;
                    string name = __AGENTNAME__;
                    string asset = __ASSETID__;
                    string shortFile = __SHORTFILE__;
                    string curFile = __FILE__;
                    integer ts = __UNIXTIME__;
                    integer ln = __LINE__;
                }
            }
        """.trimIndent()

        val result = LslPreprocessor.preprocess(
            source = source,
            config = LslPreprocessorConfig(enabled = true),
            context = fixedContext,
        )

        assertFalse("Unexpected errors: ${result.errors}", result.hasErrors)
        assertEquals(1, result.warnings.size)
        assertTrue(result.warnings.first().message.contains("Deprecated macro style"))
        assertTrue(result.preprocessedCode.contains("integer g_val = ((2) * (21));"))
        assertTrue(result.preprocessedCode.contains("string g_tag = \"ok\";"))
        assertTrue(result.preprocessedCode.contains("string agent = \"$agentId\";"))
        assertTrue(result.preprocessedCode.contains("string name = \"Ada Lovelace\";"))
        assertTrue(result.preprocessedCode.contains("string asset = \"$assetId\";"))
        assertTrue(result.preprocessedCode.contains("string shortFile = \"DoorController.lsl\";"))
        assertTrue(result.preprocessedCode.contains("string curFile = \"DoorController.lsl\";"))
        assertTrue(result.preprocessedCode.contains("integer ts = 1700000000;"))
        assertTrue(result.preprocessedCode.contains("integer ln = 27;"))
    }

    @Test
    fun `hash error directive fails preprocessing with source line`() = runTest {
        val source = """
            integer x = 1;
            #error Unsupported grid configuration
            default { state_entry() {} }
        """.trimIndent()

        val result = LslPreprocessor.preprocess(
            source = source,
            config = LslPreprocessorConfig(enabled = true),
            context = fixedContext,
        )

        assertTrue(result.hasErrors)
        val err = result.errors.single()
        assertEquals(2, err.line)
        assertTrue(err.formatForCompilerBanner().startsWith("(2, 1) : Preprocessor error"))
    }

    @Test
    fun `switch statement lowering handles cases grouped cases and default`() = runTest {
        val source = """
            integer gState = 0;
            default {
                touch_start(integer n) {
                    switch (gState) {
                        case 0:
                            llSay(0, "open");
                            gState = 1;
                            break;
                        case 1:
                        case 2:
                            llSay(0, "close");
                            gState = 0;
                            break;
                        default:
                            gState = 0;
                            break;
                    }
                }
            }
        """.trimIndent()

        val result = LslPreprocessor.preprocess(
            source = source,
            config = LslPreprocessorConfig(enabled = true, switchStatementEnabled = true),
            context = fixedContext,
        )

        assertFalse(result.hasErrors)
        assertFalse(result.preprocessedCode.contains("switch"))
        assertTrue(result.preprocessedCode.contains("list __lsl_sw_val_0 = [(gState)];"))
        assertTrue(result.preprocessedCode.contains("if (llListFindList(__lsl_sw_val_0, [(0)]) != -1)"))
        assertTrue(
            result.preprocessedCode.contains(
                "else if (llListFindList(__lsl_sw_val_0, [(1)]) != -1 || llListFindList(__lsl_sw_val_0, [(2)]) != -1)",
            ),
        )
        assertTrue(result.preprocessedCode.contains("else {"))
    }

    @Test
    fun `lazy list lowering transforms writes typed reads and bare reads`() = runTest {
        val source = """
            list gItems = ["a", "b"];
            default {
                state_entry() {
                    gItems[1] = "updated";
                    string s = (string)gItems[1];
                    integer n = (integer)gItems[0];
                    list sub = gItems[0];
                }
            }
        """.trimIndent()

        val result = LslPreprocessor.preprocess(
            source = source,
            config = LslPreprocessorConfig(enabled = true, lazyListsEnabled = true),
            context = fixedContext,
        )

        assertFalse(result.hasErrors)
        assertTrue(result.preprocessedCode.contains("list lazy_list_get(list L, integer i)"))
        assertTrue(result.preprocessedCode.contains("list lazy_list_set(list L, integer i, list v)"))
        assertTrue(result.preprocessedCode.contains("gItems = lazy_list_set(gItems, 1, [\"updated\"]);"))
        assertTrue(result.preprocessedCode.contains("string s = llList2String(gItems, 1);"))
        assertTrue(result.preprocessedCode.contains("integer n = llList2Integer(gItems, 0);"))
        assertTrue(result.preprocessedCode.contains("list sub = lazy_list_get(gItems, 0);"))
    }

    @Test
    fun `dead code optimizer removes unused globals and functions while keeping transitive deps`() = runTest {
        val source = """
            integer UNUSED_CONST = 42;
            integer USED_CONST = 7;
            integer helperUsed() {
                return USED_CONST;
            }
            integer helperDead() {
                return UNUSED_CONST;
            }
            default {
                state_entry() {
                    llSay(0, (string)helperUsed());
                }
            }
        """.trimIndent()

        val result = LslPreprocessor.preprocess(
            source = source,
            config = LslPreprocessorConfig(enabled = true, optimizerEnabled = true),
            context = fixedContext,
        )

        assertFalse(result.hasErrors)
        assertEquals(2, result.strippedDeclarationsCount)
        assertFalse(result.preprocessedCode.contains("UNUSED_CONST"))
        assertFalse(result.preprocessedCode.contains("helperDead"))
        assertTrue(result.preprocessedCode.contains("USED_CONST"))
        assertTrue(result.preprocessedCode.contains("helperUsed"))
    }

    @Test
    fun `oversized output beyond 64 KiB budget emits clear error diagnostic`() = runTest {
        val bigPayload = "default { state_entry() { string s = \"" + "x".repeat(40_000) + "\"; } }"
        val result = LslPreprocessor.preprocess(
            source = bigPayload,
            config = LslPreprocessorConfig(enabled = true, maxOutputBytes = 65_536),
            context = fixedContext,
        )

        // Encoded output wraps both unprocessed + preprocessed (~80 KB > 64 KiB)
        assertTrue(result.hasErrors)
        val sizeErr = result.errors.firstOrNull { it.message.contains("64 KiB") }
        assertNotNull(sizeErr)
    }

    @Test
    fun `non-cyclic 10-level and 20-level define macro DAGs abort early within budget`() = runTest {
        for (levels in listOf(10, 20)) {
            val macroSource = buildString {
                appendLine("#define M0 x")
                for (level in 1..levels) {
                    val prev = "M${level - 1}"
                    appendLine("#define M$level $prev $prev $prev $prev")
                }
                appendLine("default { state_entry() { integer i = M$levels; } }")
            }

            val result = LslPreprocessor.preprocess(
                source = macroSource,
                config = LslPreprocessorConfig(enabled = true, maxOutputBytes = 65_536),
                context = fixedContext,
            )

            assertTrue("Expected error for $levels-level macro DAG", result.hasErrors)
            assertTrue(
                "Expected bounded output for $levels-level macro DAG",
                result.preprocessedCode.toByteArray(Charsets.UTF_8).size <= 65_536 * 2,
            )
            val err = result.errors.first()
            assertEquals(levels + 2, err.line)
            assertEquals(fixedContext.scriptName, err.file)
        }
    }

    @Test
    fun `function-like macro expansion bomb including stringification and token pasting aborts early`() = runTest {
        val fnSource = buildString {
            appendLine("#define CHUNK \"${"a".repeat(256)}\"")
            appendLine("#define DUP4(x) x x x x")
            appendLine("#define STR_DUP(x) #x #x #x #x")
            appendLine("#define PASTE4(x) x##x##x##x")
            appendLine("default {")
            appendLine("    state_entry() {")
            appendLine("        string s = DUP4(DUP4(DUP4(DUP4(CHUNK))));")
            appendLine("        string t = STR_DUP(PASTE4(PASTE4(abcd)));")
            appendLine("    }")
            appendLine("}")
        }

        val result = LslPreprocessor.preprocess(
            source = fnSource,
            config = LslPreprocessorConfig(enabled = true, maxOutputBytes = 65_536),
            context = fixedContext,
        )

        assertTrue(result.hasErrors)
        assertTrue(result.preprocessedCode.toByteArray(Charsets.UTF_8).size <= 65_536 * 2)
        val err = result.errors.first()
        assertEquals(7, err.line)
        assertEquals(fixedContext.scriptName, err.file)

        // Also exercise token-pasting (##) amplification with very few macro expansion steps
        val pasteBomb = buildString {
            appendLine("#define P1(x) x##x##x##x")
            appendLine("#define P2(x) P1(x##x##x##x)")
            appendLine("#define P3(x) P2(x##x##x##x)")
            appendLine("#define P4(x) P3(x##x##x##x)")
            appendLine("#define P5(x) P4(x##x##x##x)")
            appendLine("#define P6(x) P5(x##x##x##x)")
            appendLine("#define P7(x) P6(x##x##x##x)")
            appendLine("default { state_entry() { integer i = P7(${"a".repeat(32)}); } }")
        }
        val pasteResult = LslPreprocessor.preprocess(
            source = pasteBomb,
            config = LslPreprocessorConfig(enabled = true, maxOutputBytes = 65_536),
            context = fixedContext,
        )
        assertTrue(pasteResult.hasErrors)
        assertTrue(pasteResult.preprocessedCode.toByteArray(Charsets.UTF_8).size <= 65_536 * 2)
        assertEquals(8, pasteResult.errors.first().line)

        // Also exercise stringification (#) amplification
        val strBomb = buildString {
            appendLine("#define S1(x) #x #x #x #x")
            appendLine("#define S2(x) S1(x) S1(x) S1(x) S1(x)")
            appendLine("#define S3(x) S2(x) S2(x) S2(x) S2(x)")
            appendLine("#define S4(x) S3(x) S3(x) S3(x) S3(x)")
            appendLine("#define S5(x) S4(x) S4(x) S4(x) S4(x)")
            appendLine("#define S6(x) S5(x) S5(x) S5(x) S5(x)")
            appendLine("default { state_entry() { string s = S6(${"a".repeat(64)}); } }")
        }
        val strResult = LslPreprocessor.preprocess(
            source = strBomb,
            config = LslPreprocessorConfig(enabled = true, maxOutputBytes = 65_536),
            context = fixedContext,
        )
        assertTrue(strResult.hasErrors)
        assertTrue(strResult.preprocessedCode.toByteArray(Charsets.UTF_8).size <= 65_536 * 2)
        assertEquals(7, strResult.errors.first().line)
    }

    @Test
    fun `hash if directive macro DAG aborts early with directive line diagnostic`() = runTest {
        val ifDagSource = buildString {
            appendLine("#define C0 1")
            for (level in 1..10) {
                val prev = "C${level - 1}"
                appendLine("#define C$level ($prev + $prev + $prev + $prev)")
            }
            appendLine("#if C10")
            appendLine("default { state_entry() {} }")
            appendLine("#endif")
        }

        val result = LslPreprocessor.preprocess(
            source = ifDagSource,
            config = LslPreprocessorConfig(enabled = true, maxOutputBytes = 65_536),
            context = fixedContext,
        )

        assertTrue(result.hasErrors)
        assertTrue(result.preprocessedCode.toByteArray(Charsets.UTF_8).size <= 65_536 * 2)
        val err = result.errors.first()
        assertEquals(12, err.line)
        assertEquals(fixedContext.scriptName, err.file)
    }

    @Test
    fun `non-cyclic 10-level include DAG aborts early within include budget`() = runTest {
        val files = HashMap<String, String>()
        for (level in 0 until 10) {
            val next = "inc_${level + 1}.lsl"
            files["inc_$level.lsl"] = "#include \"$next\"\n#include \"$next\""
        }
        files["inc_10.lsl"] = "integer LEAF = 1;"
        val resolver = LslIncludeResolver { name ->
            files[name]?.let { LslIncludeResult.Found(it, "Inventory: $name") } ?: LslIncludeResult.NotFound()
        }

        val result = LslPreprocessor.preprocess(
            source = "#include \"inc_0.lsl\"\ndefault { state_entry() {} }",
            config = LslPreprocessorConfig(enabled = true, maxOutputBytes = 65_536),
            context = fixedContext,
            includeResolver = resolver,
        )

        assertTrue(result.hasErrors)
        assertTrue(result.preprocessedCode.toByteArray(Charsets.UTF_8).size <= 65_536 * 2)
        assertTrue(result.errors.any { it.message.contains("#include", ignoreCase = true) })
    }

    @Test
    fun `dead code optimizer preserves headroom for legitimate libraries larger than 64 KiB`() = runTest {
        val library = buildString {
            appendLine("integer usedHelper() { return 7; }")
            for (i in 0 until 900) {
                appendLine("string unusedHelper_$i() { return \"${"p".repeat(60)}\"; }")
            }
        }
        assertTrue("Library should exceed 64 KiB before dead-code stripping", library.toByteArray(Charsets.UTF_8).size > 65_536)
        val resolver = LslIncludeResolver { name ->
            if (name == "big_lib.lsl") {
                LslIncludeResult.Found(library, "Inventory: big_lib.lsl")
            } else {
                LslIncludeResult.NotFound()
            }
        }

        val source = """
            #include "big_lib.lsl"
            default { state_entry() { llOwnerSay((string)usedHelper()); } }
        """.trimIndent()

        val result = LslPreprocessor.preprocess(
            source = source,
            config = LslPreprocessorConfig(
                enabled = true,
                optimizerEnabled = true,
                maxOutputBytes = 65_536,
            ),
            context = fixedContext,
            includeResolver = resolver,
        )

        assertFalse("Unexpected errors: ${result.errors}", result.hasErrors)
        assertEquals(900, result.strippedDeclarationsCount)
        assertTrue(result.preprocessedCode.contains("integer usedHelper()"))
        assertTrue(result.outputBytes <= 65_536)
    }

    @Test
    fun `preprocessor diagnostics carry typed codes and structured args across all categories`() = runTest {
        val resolver = LslIncludeResolver { name ->
            when (name) {
                "missing_loc.lsl" -> LslIncludeResult.NotFound(listOf("Inventory", "Local"))
                "broken.lsl" -> LslIncludeResult.Error("IO timeout")
                else -> LslIncludeResult.NotFound()
            }
        }
        val source = """
            #ifdef
            #endif
            #ifndef
            #endif
            #if 1
            #else
            #else
            #elif 1
            #endif
            #undef
            #warning Custom warning text
            #warning
            #error Custom error text
            #error
            #bogus
            #define 123
            #define F(a, b
            #define G(1) 2
            #define H(a, b) a + b
            #include bad
            #include "missing.lsl"
            #include "missing_loc.lsl"
            #include "broken.lsl"
            #if
            #endif
            #if 1 / 0
            #endif
            #if 1 % 0
            #endif
            #if (1 + 2
            #endif
            #if 1 ? 2
            #endif
            #if 1 2
            #endif
            #if 0x
            #endif
            #if 999999999999999999999999999
            #endif
            #if +
            #endif
            #if 1
            integer x = H(1);
            default { state_entry() {} }
        """.trimIndent()

        val result = LslPreprocessor.preprocess(
            source = source,
            config = LslPreprocessorConfig(enabled = true),
            context = fixedContext,
            includeResolver = resolver,
        )

        val byCode = result.diagnostics.groupBy { it.code }
        assertTrue(LslPreprocessorDiagnosticCode.EXPECTED_MACRO_NAME_AFTER_IFDEF in byCode)
        assertTrue(LslPreprocessorDiagnosticCode.EXPECTED_MACRO_NAME_AFTER_IFNDEF in byCode)
        assertTrue(LslPreprocessorDiagnosticCode.ELIF_AFTER_ELSE in byCode)
        assertTrue(LslPreprocessorDiagnosticCode.DUPLICATE_ELSE in byCode)
        assertTrue(LslPreprocessorDiagnosticCode.UNTERMINATED_CONDITIONAL in byCode)
        assertTrue(LslPreprocessorDiagnosticCode.EXPECTED_MACRO_NAME_AFTER_UNDEF in byCode)
        assertEquals(listOf("bogus"), byCode.getValue(LslPreprocessorDiagnosticCode.UNKNOWN_DIRECTIVE).single().args)
        assertTrue(LslPreprocessorDiagnosticCode.INVALID_DEFINE_DIRECTIVE in byCode)
        assertEquals(listOf("F"), byCode.getValue(LslPreprocessorDiagnosticCode.UNTERMINATED_MACRO_PARAM_LIST).single().args)
        assertEquals(listOf("G"), byCode.getValue(LslPreprocessorDiagnosticCode.INVALID_MACRO_PARAM).single().args)
        assertEquals(listOf("H", "2", "1"), byCode.getValue(LslPreprocessorDiagnosticCode.MACRO_ARG_COUNT_MISMATCH).single().args)
        assertTrue(LslPreprocessorDiagnosticCode.INVALID_INCLUDE_SYNTAX in byCode)
        assertEquals(listOf("missing.lsl"), byCode.getValue(LslPreprocessorDiagnosticCode.INCLUDE_NOT_FOUND).single().args)
        assertEquals(
            listOf("missing_loc.lsl", "Inventory, Local"),
            byCode.getValue(LslPreprocessorDiagnosticCode.INCLUDE_NOT_FOUND_WITH_LOCATIONS).single().args,
        )
        assertEquals(
            listOf("broken.lsl", "IO timeout"),
            byCode.getValue(LslPreprocessorDiagnosticCode.INCLUDE_LOAD_FAILED).single().args,
        )
        assertTrue(LslPreprocessorDiagnosticCode.EMPTY_IF_EXPRESSION in byCode)
        assertTrue(LslPreprocessorDiagnosticCode.IF_EXPR_DIVISION_BY_ZERO in byCode)
        assertTrue(LslPreprocessorDiagnosticCode.IF_EXPR_MODULO_BY_ZERO in byCode)
        assertTrue(LslPreprocessorDiagnosticCode.IF_EXPR_MISSING_CLOSING_PAREN in byCode)
        assertTrue(LslPreprocessorDiagnosticCode.IF_EXPR_EXPECTED_TERNARY_COLON in byCode)
        assertEquals(listOf("2"), byCode.getValue(LslPreprocessorDiagnosticCode.IF_EXPR_UNEXPECTED_TOKEN).single().args)
        assertEquals(listOf(""), byCode.getValue(LslPreprocessorDiagnosticCode.IF_EXPR_INVALID_HEX_LITERAL).single().args)
        assertEquals(
            listOf("999999999999999999999999999"),
            byCode.getValue(LslPreprocessorDiagnosticCode.IF_EXPR_INVALID_INT_LITERAL).single().args,
        )
        assertTrue(LslPreprocessorDiagnosticCode.IF_EXPR_EXPECTED_EXPRESSION in byCode)

        val warnings = byCode.getValue(LslPreprocessorDiagnosticCode.WARNING_DIRECTIVE)
        assertEquals(listOf(listOf("Custom warning text"), emptyList()), warnings.map { it.args })
        val errors = byCode.getValue(LslPreprocessorDiagnosticCode.ERROR_DIRECTIVE)
        assertEquals(listOf(listOf("Custom error text"), emptyList()), errors.map { it.args })

        // Verify top-level #elif/#else/#endif without matching #if
        val orphanResult = LslPreprocessor.preprocess(
            source = "#elif 1\n#else\n#endif\ndefault { state_entry() {} }",
            config = LslPreprocessorConfig(enabled = true),
            context = fixedContext,
        )
        val orphanCodes = orphanResult.errors.map { it.code }.toSet()
        assertTrue(LslPreprocessorDiagnosticCode.UNEXPECTED_ELIF in orphanCodes)
        assertTrue(LslPreprocessorDiagnosticCode.UNEXPECTED_ELSE in orphanCodes)
        assertTrue(LslPreprocessorDiagnosticCode.UNEXPECTED_ENDIF in orphanCodes)

        // Verify switch lowering diagnostic codes
        val switchSnippets = listOf(
            "switch (x" to LslPreprocessorDiagnosticCode.SWITCH_UNTERMINATED_EXPRESSION,
            "switch (x) y;" to LslPreprocessorDiagnosticCode.SWITCH_EXPECTED_OPEN_BRACE,
            "switch (x) { case 1: break;" to LslPreprocessorDiagnosticCode.SWITCH_UNTERMINATED_BLOCK,
            "switch (x) { default: break; default: break; }" to LslPreprocessorDiagnosticCode.SWITCH_DUPLICATE_DEFAULT,
        )
        for ((snippet, expectedCode) in switchSnippets) {
            val switchResult = LslPreprocessor.preprocess(
                source = snippet,
                config = LslPreprocessorConfig(enabled = true, switchStatementEnabled = true),
                context = fixedContext,
            )
            assertTrue(
                "Expected $expectedCode for snippet '$snippet', got ${switchResult.errors.map { it.code }}",
                switchResult.errors.any { it.code == expectedCode },
            )
        }
    }

    @Test
    fun `function-like macro calls expand with quoted strings and inline block comments while preserving literals`() = runTest {
        val source = """
            #define SAY(msg) llSay(0, msg)
            #define ADD(a, b) ((a) + (b))
            #define SECRET 999
            default {
                state_entry() {
                    SAY("hello");
                    SAY("hello, \"world\" /* SECRET */");
                    integer x = ADD(1, /* SECRET, ) */ 2);
                    string untouched = "SAY(\"no\") SECRET";
                    // SAY("commented") SECRET
                    /* SAY("block") SECRET */
                }
            }
        """.trimIndent()

        val result = LslPreprocessor.preprocess(
            source = source,
            config = LslPreprocessorConfig(enabled = true),
            context = fixedContext,
        )

        assertFalse("Unexpected errors: ${result.errors}", result.hasErrors)
        assertTrue(result.preprocessedCode.contains("llSay(0, \"hello\");"))
        assertTrue(result.preprocessedCode.contains("llSay(0, \"hello, \\\"world\\\" /* SECRET */\");"))
        assertTrue(result.preprocessedCode.contains("integer x = ((1) + (/* SECRET, ) */ 2));"))
        assertTrue(result.preprocessedCode.contains("string untouched = \"SAY(\\\"no\\\") SECRET\";"))
        assertTrue(result.preprocessedCode.contains("// SAY(\"commented\") SECRET"))
        assertTrue(result.preprocessedCode.contains("/* SAY(\"block\") SECRET */"))
    }

    @Test
    fun `if expressions short-circuit logical and ternary branches without division or modulo by zero`() = runTest {
        val source = """
            #define N 0
            #if N != 0 && 10 / N > 1
            integer BAD_AND = 1;
            #else
            integer GOOD_AND = 1;
            #endif
            #if N == 0 || 10 % N == 0
            integer GOOD_OR = 1;
            #else
            integer BAD_OR = 1;
            #endif
            #if (N != 0 ? (10 / N) : 5) == 5
            integer GOOD_TERNARY_FALSE = 1;
            #endif
            #if (N == 0 ? 7 : (10 % N)) == 7
            integer GOOD_TERNARY_TRUE = 1;
            #endif
            default { state_entry() {} }
        """.trimIndent()

        val result = LslPreprocessor.preprocess(
            source = source,
            config = LslPreprocessorConfig(enabled = true),
            context = fixedContext,
        )

        assertFalse("Unexpected errors: ${result.errors}", result.hasErrors)
        assertFalse(result.preprocessedCode.contains("BAD_AND"))
        assertTrue(result.preprocessedCode.contains("integer GOOD_AND = 1;"))
        assertTrue(result.preprocessedCode.contains("integer GOOD_OR = 1;"))
        assertFalse(result.preprocessedCode.contains("BAD_OR"))
        assertTrue(result.preprocessedCode.contains("integer GOOD_TERNARY_FALSE = 1;"))
        assertTrue(result.preprocessedCode.contains("integer GOOD_TERNARY_TRUE = 1;"))

        // Skipped branch still validates syntax
        val syntaxErr = LslPreprocessor.preprocess(
            source = "#if 0 && (1 + 2\n#endif\ndefault { state_entry() {} }",
            config = LslPreprocessorConfig(enabled = true),
            context = fixedContext,
        )
        assertTrue(syntaxErr.errors.any { it.code == LslPreprocessorDiagnosticCode.IF_EXPR_MISSING_CLOSING_PAREN })
    }

    @Test
    fun `nested fallthrough switches emit unique labels and bindings without collisions`() = runTest {
        val source = """
            default {
                state_entry() {
                    switch (outer) {
                        case 0:
                            switch (inner) {
                                case 10:
                                    llSay(0, "inner10");
                                case 11:
                                    llSay(0, "inner11");
                                    break;
                            }
                        case 1:
                            llSay(0, "outer1");
                            break;
                    }
                }
            }
        """.trimIndent()

        val result = LslPreprocessor.preprocess(
            source = source,
            config = LslPreprocessorConfig(enabled = true, switchStatementEnabled = true),
            context = fixedContext,
        )

        assertFalse("Unexpected errors: ${result.errors}", result.hasErrors)
        assertTrue(result.preprocessedCode.contains("list __lsl_sw_val_0 = [(outer)];"))
        assertTrue(result.preprocessedCode.contains("list __lsl_sw_val_1 = [(inner)];"))
        assertTrue(result.preprocessedCode.contains("@__lsl_sw_0_0;"))
        assertTrue(result.preprocessedCode.contains("@__lsl_sw_end_0;"))
        assertTrue(result.preprocessedCode.contains("@__lsl_sw_1_0;"))
        assertTrue(result.preprocessedCode.contains("@__lsl_sw_end_1;"))
        assertEquals(1, Regex("@__lsl_sw_0_0;").findAll(result.preprocessedCode).count())
        assertEquals(1, Regex("@__lsl_sw_end_0;").findAll(result.preprocessedCode).count())
        assertEquals(1, Regex("@__lsl_sw_1_0;").findAll(result.preprocessedCode).count())
        assertEquals(1, Regex("@__lsl_sw_end_1;").findAll(result.preprocessedCode).count())
    }

    @Test
    fun `switch lowering binds expression once preserves precedence handles comments early breaks and inner loops`() = runTest {
        val source = """
            default {
                state_entry() {
                    switch (nextVal() & 1) {
                        case 0:
                            work();break;
                        case 1:
                            if (abortNow) break;
                            while (i < 5) {
                                if (i == 3) break;
                                i++;
                            }
                            llSay(0, "done");
                            break; // trailing comment
                        default:
                            break;
                    }
                }
            }
        """.trimIndent()

        val result = LslPreprocessor.preprocess(
            source = source,
            config = LslPreprocessorConfig(enabled = true, switchStatementEnabled = true),
            context = fixedContext,
        )

        assertFalse("Unexpected errors: ${result.errors}", result.hasErrors)
        // switchExpr evaluated exactly once and parenthesized
        assertEquals(1, Regex("nextVal\\(\\) & 1").findAll(result.preprocessedCode).count())
        assertTrue(result.preprocessedCode.contains("list __lsl_sw_val_0 = [(nextVal() & 1)];"))
        assertTrue(result.preprocessedCode.contains("if (llListFindList(__lsl_sw_val_0, [(0)]) != -1)"))
        assertTrue(result.preprocessedCode.contains("else if (llListFindList(__lsl_sw_val_0, [(1)]) != -1)"))
        // Adjacent semicolon preserved in work();break;
        assertTrue(result.preprocessedCode.contains("work();"))
        // Early conditional break rewritten to jump __lsl_sw_end_0; and end label emitted
        assertTrue(result.preprocessedCode.contains("if (abortNow) jump __lsl_sw_end_0;"))
        assertTrue(result.preprocessedCode.contains("@__lsl_sw_end_0;"))
        // Inner loop break preserved untouched
        assertTrue(result.preprocessedCode.contains("if (i == 3) break;"))
        // Trailing break with comment stripped cleanly without leaving raw break;
        assertTrue(result.preprocessedCode.contains("// trailing comment"))
        assertEquals(1, Regex("""\bbreak\s*;""").findAll(result.preprocessedCode).count())
    }

    @Test
    fun `lazy list lowering evaluates index once and accepts whitespace before brackets and newlines before equals`() = runTest {
        val source = """
            list gItems = ["a", "b", "c"];
            default {
                state_entry() {
                    integer i = 0;
                    list first = gItems [i++];
                    list second = (list) gItems [i++];
                    string label = (string) gItems [i++];
                    gItems [0]
                        = gItems [1];
                }
            }
        """.trimIndent()

        val result = LslPreprocessor.preprocess(
            source = source,
            config = LslPreprocessorConfig(enabled = true, lazyListsEnabled = true),
            context = fixedContext,
        )

        assertFalse("Unexpected errors: ${result.errors}", result.hasErrors)
        // Helper injected exactly once at top level (not inside nested expressions)
        assertEquals(1, Regex("""list lazy_list_get\(list L, integer i\)""").findAll(result.preprocessedCode).count())
        assertEquals(1, Regex("""list lazy_list_set\(list L, integer i, list v\)""").findAll(result.preprocessedCode).count())
        assertTrue(result.preprocessedCode.contains("list first = lazy_list_get(gItems, i++);"))
        assertTrue(result.preprocessedCode.contains("list second = lazy_list_get(gItems, i++);"))
        assertTrue(result.preprocessedCode.contains("string label = llList2String(gItems, i++);"))
        assertTrue(result.preprocessedCode.contains("gItems = lazy_list_set(gItems, 0, [lazy_list_get(gItems, 1)]);"))
        // Ensure no double-evaluation llList2List(gItems, i++, i++)
        assertFalse(result.preprocessedCode.contains("llList2List(gItems, i++, i++)"))
    }
}
