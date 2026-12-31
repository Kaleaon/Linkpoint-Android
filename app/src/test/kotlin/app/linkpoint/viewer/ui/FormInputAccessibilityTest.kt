package app.linkpoint.viewer.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.SemanticsModifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.viewer.ui.components.linkpointAutofill
import app.linkpoint.viewer.ui.components.linkpointFieldError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.ZoneOffset
import java.util.UUID

class FormInputAccessibilityTest {

    @Test
    fun loginCredentialAutofillSemanticsAndKeyboardOptionsMeetSc135() {
        val usernameCfg = (Modifier.linkpointAutofill(ContentType.Username) as SemanticsModifier).semanticsConfiguration
        assertEquals(ContentType.Username, usernameCfg[SemanticsProperties.ContentType])

        val passwordCfg = (Modifier.linkpointAutofill(ContentType.Password) as SemanticsModifier).semanticsConfiguration
        assertEquals(ContentType.Password, passwordCfg[SemanticsProperties.ContentType])

        val otpCfg = (Modifier.linkpointAutofill(ContentType.SmsOtpCode) as SemanticsModifier).semanticsConfiguration
        assertEquals(ContentType.SmsOtpCode, otpCfg[SemanticsProperties.ContentType])

        assertEquals(ImeAction.Next, LoginCredentialInputDefaults.usernameKeyboardOptions.imeAction)
        assertEquals(false, LoginCredentialInputDefaults.usernameKeyboardOptions.autoCorrectEnabled)

        val passwordWithMfa = LoginCredentialInputDefaults.passwordKeyboardOptions(hasMfaField = true)
        assertEquals(KeyboardType.Password, passwordWithMfa.keyboardType)
        assertEquals(false, passwordWithMfa.autoCorrectEnabled)
        assertEquals(ImeAction.Next, passwordWithMfa.imeAction)

        val passwordWithoutMfa = LoginCredentialInputDefaults.passwordKeyboardOptions(hasMfaField = false)
        assertEquals(KeyboardType.Password, passwordWithoutMfa.keyboardType)
        assertEquals(false, passwordWithoutMfa.autoCorrectEnabled)
        assertEquals(ImeAction.Done, passwordWithoutMfa.imeAction)

        assertEquals(KeyboardType.NumberPassword, LoginCredentialInputDefaults.mfaKeyboardOptions.keyboardType)
        assertEquals(false, LoginCredentialInputDefaults.mfaKeyboardOptions.autoCorrectEnabled)
        assertEquals(ImeAction.Done, LoginCredentialInputDefaults.mfaKeyboardOptions.imeAction)
    }

    @Test
    fun loginScreenWiresAutofillContentTypesAndCustomGridFieldErrors() {
        val src = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui") +
            "\n" + KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        listOf(
            ".linkpointAutofill(ContentType.Username)",
            ".linkpointAutofill(ContentType.Password)",
        ).forEach { marker -> assertTrue(src.contains(marker)) }
        assertTrue(src.contains(".linkpointAutofill(ContentType.SmsOtpCode)"))
        assertTrue(src.contains("LoginCredentialInputDefaults.usernameKeyboardOptions"))
        assertTrue(src.contains("LoginCredentialInputDefaults.passwordKeyboardOptions(showMfaField)"))
        assertTrue(src.contains("LoginCredentialInputDefaults.mfaKeyboardOptions"))
        assertTrue(src.contains(".linkpointFieldError(mfaError)"))
        assertTrue(src.contains(".linkpointFieldError(customStartError)"))
        assertTrue(src.contains(".linkpointFieldError(errorMessage)"))
    }

    @Test
    fun worldChatBarRetainsChannelLabelAndDescriptionBeforeAndDuringTyping() {
        // Before typing (empty input)
        assertEquals("Ch 0", resolveWorldChatChannelLabel("", LocalChatRange.SAY))
        assertEquals(
            "Local chat message on channel 0 (Say)",
            resolveWorldChatInputDescription("", LocalChatRange.SAY),
        )
        assertEquals("Ch 0", resolveWorldChatChannelLabel("", LocalChatRange.SHOUT))
        assertEquals(
            "Local chat message on channel 0 (Shout)",
            resolveWorldChatInputDescription("", LocalChatRange.SHOUT),
        )

        // While typing plain text
        assertEquals("Ch 0", resolveWorldChatChannelLabel("Hello world", LocalChatRange.WHISPER))
        assertEquals(
            "Local chat message on channel 0 (Whisper)",
            resolveWorldChatInputDescription("Hello world", LocalChatRange.WHISPER),
        )

        // While typing channel-prefixed messages
        assertEquals("Ch 1", resolveWorldChatChannelLabel("/1 dance", LocalChatRange.SAY))
        assertEquals(
            "Local chat message on channel 1 (Say)",
            resolveWorldChatInputDescription("/1 dance", LocalChatRange.SAY),
        )
        assertEquals("Ch -42", resolveWorldChatChannelLabel("/-42 reset", LocalChatRange.SHOUT))
        assertEquals(
            "Local chat message on channel -42 (Shout)",
            resolveWorldChatInputDescription("/-42 reset", LocalChatRange.SHOUT),
        )

        // Slash range overrides and non-numeric slash commands
        assertEquals("Ch 0", resolveWorldChatChannelLabel("/tp 128 128 30", LocalChatRange.SAY))
        assertEquals(
            "Local chat message on channel 0 (Say)",
            resolveWorldChatInputDescription("/tp 128 128 30", LocalChatRange.SAY),
        )
        assertEquals(
            "Local chat message on channel 0 (Shout)",
            resolveWorldChatInputDescription("/shout hi", LocalChatRange.SAY),
        )
        assertEquals(
            "Local chat message on channel 0 (Whisper)",
            resolveWorldChatInputDescription("/whisper psst", LocalChatRange.SAY),
        )
        assertEquals(
            "Local chat message on channel 0 (Say)",
            resolveWorldChatInputDescription("/say hi", LocalChatRange.SHOUT),
        )
        assertEquals(Int.MIN_VALUE, resolveActiveChatChannel("/-2147483648 reset"))
        assertEquals("Ch -2147483648", resolveWorldChatChannelLabel("/-2147483648 reset", LocalChatRange.SAY))
        assertEquals(
            "Local chat message on channel -2147483648 (Say)",
            resolveWorldChatInputDescription("/-2147483648 reset", LocalChatRange.SAY),
        )

        // Malformed slash command errors
        assertNotNull(validateSlashCommandError("/tp"))
        assertNotNull(validateSlashCommandError("/follow"))
        assertNotNull(validateSlashCommandError("/1"))
        assertNotNull(validateSlashCommandError("/shout"))
        assertNull(validateSlashCommandError("Hello world"))
        assertNull(validateSlashCommandError("/tp 128 128 30"))
        assertNull(validateSlashCommandError("/1 dance"))

        val chatBarSrc = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        assertTrue(chatBarSrc.contains("world_chat_channel_label"))
        assertTrue(chatBarSrc.contains("contentDescription = activeInputDescription"))
        assertTrue(chatBarSrc.contains("commandError?.let { error(it) }"))
    }

    @Test
    fun fieldErrorSemanticsModifierExposesSemanticsPropertiesError() {
        val invalidMod = Modifier.linkpointFieldError("Enter an event title.") as SemanticsModifier
        val cfg = invalidMod.semanticsConfiguration
        assertEquals("Enter an event title.", cfg[SemanticsProperties.Error])

        val validMod = Modifier.linkpointFieldError(null)
        assertFalse(validMod is SemanticsModifier)
        val blankMod = Modifier.linkpointFieldError("   ")
        assertFalse(blankMod is SemanticsModifier)
    }

    @Test
    fun parcelAdminValidationIdentifiesExactInvalidFieldAndExposesErrorSemantics() {
        val noSelection = validateParcelAccessInput(
            selectedResident = null,
            showUuidFallback = false,
            uuidText = "",
        )
        assertNull(noSelection.agentId)
        assertNotNull(noSelection.searchError)
        assertNull(noSelection.uuidError)
        assertTrue(noSelection.searchError is UiText.StringResource)

        val badUuid = validateParcelAccessInput(
            selectedResident = null,
            showUuidFallback = true,
            uuidText = "not-a-uuid",
        )
        assertNull(badUuid.agentId)
        assertNull(badUuid.searchError)
        assertNotNull(badUuid.uuidError)
        assertTrue(badUuid.uuidError is UiText.StringResource)

        val validId = UUID.randomUUID()
        val validUuid = validateParcelAccessInput(
            selectedResident = null,
            showUuidFallback = true,
            uuidText = validId.toString(),
        )
        assertEquals(validId, validUuid.agentId)
        assertNull(validUuid.searchError)
        assertNull(validUuid.uuidError)

        val src = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        assertTrue(src.contains(".linkpointFieldError(residentSearchError)"))
        assertTrue(src.contains(".linkpointFieldError(addUuidError)"))
        assertTrue(src.contains("parcel_resident_uuid_input"))
    }

    @Test
    fun calendarScreenValidationIdentifiesInvalidFieldsAndExposesErrorSemantics() {
        val allInvalid = validateCalendarForm(
            title = "   ",
            start = "not-a-date",
            minutes = "0",
            zoneId = ZoneOffset.UTC,
        )
        assertFalse(allInvalid.isValid)
        assertTrue(allInvalid.titleError is UiText.StringResource)
        assertTrue(allInvalid.startError is UiText.StringResource)
        assertTrue(allInvalid.minutesError is UiText.StringResource)

        val valid = validateCalendarForm(
            title = "Grid Meetup",
            start = "2026-11-05 19:30",
            minutes = "60",
            zoneId = ZoneOffset.UTC,
        )
        assertTrue(valid.isValid)
        assertNull(valid.titleError)
        assertNull(valid.startError)
        assertNull(valid.minutesError)
        assertEquals(60L, valid.durationMinutes)

        val moreSrc = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui") +
            "\n" + KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        assertTrue(moreSrc.contains(".linkpointFieldError(titleError)"))
        assertTrue(moreSrc.contains(".linkpointFieldError(startError)"))
        assertTrue(moreSrc.contains(".linkpointFieldError(minutesError)"))
        assertTrue(moreSrc.contains(".linkpointFieldError(nameError)"))
        assertTrue(moreSrc.contains(".linkpointFieldError(uuidError)"))
    }

    @Test
    fun secondaryFormsBindSupportingTextAndFieldErrorSemantics() {
        val mapSrc = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        assertTrue(mapSrc.contains(".linkpointFieldError(destinationError)"))
        assertTrue(mapSrc.contains("supportingText ="))

        val paySrc = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        assertTrue(paySrc.contains(".linkpointFieldError(customAmountError)"))
        // Custom amount is a keypad-trigger surface, not a text field, so it has
        // no supportingText slot: the error is exposed via linkpointFieldError
        // semantics plus an assertive-alert error Text below the surface.
        assertTrue("payment_custom_amount_input" in paySrc)
        assertTrue(".linkpointAssertiveAlert()" in paySrc)
        assertTrue("payment_validation_error" in paySrc)

        val profileSrc = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        assertTrue(profileSrc.contains(".linkpointFieldError(slImageUuidError)"))
        assertTrue(profileSrc.contains(".linkpointFieldError(flImageUuidError)"))
        assertTrue(profileSrc.contains(".linkpointFieldError(adFeeError)"))

        val chatSrc = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui") + "\n" + KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        assertTrue(chatSrc.contains(".linkpointFieldError(errorMessage)"))

        val lslSrc = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        assertTrue(lslSrc.contains("contentDescription = lslSourceCd"))
    }

    @Test
    fun allProductionPasswordFieldsConfigureExplicitSecureKeyboardOptions() {
        val unprotectedSample = """
            ThemedTextField(
                value = secret,
                onValueChange = { secret = it },
                visualTransformation = PasswordVisualTransformation(),
            )
        """.trimIndent()
        assertEquals(
            1,
            findPasswordFieldCallsMissingSecureKeyboardOptions(unprotectedSample).size,
        )

        val protectedSample = """
            ThemedTextField(
                value = secret,
                onValueChange = { secret = it },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    autoCorrectEnabled = false,
                ),
            )
        """.trimIndent()
        assertTrue(findPasswordFieldCallsMissingSecureKeyboardOptions(protectedSample).isEmpty())

        val repoRoot = KotlinPackageSourceLookup.findRepoRoot()
        val modulesToScan = (KotlinPackageSourceLookup.DEFAULT_ANDROID_MODULES + "wear").distinct()
        val violations = mutableListOf<String>()
        var auditedPasswordFields = 0

        for (moduleDir in modulesToScan) {
            val mainKotlinDir = File(repoRoot, "$moduleDir/src/main/kotlin")
            if (!mainKotlinDir.isDirectory) continue
            val ktFiles = mainKotlinDir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .sortedBy { it.relativeTo(repoRoot).invariantSeparatorsPath }
                .toList()
            for (file in ktFiles) {
                if (file.name == "ThemedTextFields.kt") continue
                val source = file.readText()
                if (!source.contains("PasswordVisualTransformation")) continue
                val calls = extractPasswordTextFieldCalls(source)
                auditedPasswordFields += calls.size
                for (call in calls) {
                    if (!hasSecurePasswordKeyboardOptions(call.arguments)) {
                        val relPath = file.relativeTo(repoRoot).invariantSeparatorsPath
                        violations += "$relPath:${call.lineNumber}"
                    }
                }
            }
        }

        assertTrue(
            "Expected at least 6 audited masked password fields across production modules, found $auditedPasswordFields",
            auditedPasswordFields >= 6,
        )
        assertTrue(
            "Masked password fields missing explicit secure KeyboardOptions: ${violations.joinToString()}",
            violations.isEmpty(),
        )

        val flickrSrc = KotlinPackageSourceLookup.readSymbolSource(
            "app",
            "app.linkpoint.viewer.ui",
            "SnapshotPreviewFlickrSection",
        )
        val flickrKeyBlock = extractTextFieldCallContaining(flickrSrc, "snapshot_preview_flickr_api_key")
        assertNotNull("Expected snapshot_preview_flickr_api_key text field", flickrKeyBlock)
        assertTrue(
            "Expected snapshot_preview_flickr_api_key to disable autocorrect",
            flickrKeyBlock!!.contains("autoCorrectEnabled = false"),
        )

        val firebaseSrc = KotlinPackageSourceLookup.readSymbolSource(
            "app",
            "app.linkpoint.viewer.ui",
            "FirebaseAccountSettingsPanel",
        )
        val firebaseEmailBlock = extractTextFieldCallContaining(firebaseSrc, "settings_firebase_account_email")
        assertNotNull("Expected settings_firebase_account_email text field", firebaseEmailBlock)
        assertTrue(
            "Expected settings_firebase_account_email to use KeyboardType.Email",
            firebaseEmailBlock!!.contains("KeyboardType.Email"),
        )
        assertTrue(
            "Expected settings_firebase_account_email to disable autocorrect",
            firebaseEmailBlock.contains("autoCorrectEnabled = false"),
        )

        val settingsPanelsSrc = KotlinPackageSourceLookup.readPackageSource("feature-settings", "app.linkpoint.viewer.ui")
        listOf("settings_lovense_http_port_field", "settings_lovense_https_port_field").forEach { tag ->
            val portBlock = extractTextFieldCallContaining(settingsPanelsSrc, tag)
            assertNotNull("Expected $tag text field", portBlock)
            assertTrue(
                "Expected $tag to use KeyboardType.Number",
                portBlock!!.contains("KeyboardType.Number"),
            )
        }
    }

    private data class TextFieldCall(
        val lineNumber: Int,
        val arguments: String,
    )

    private fun findPasswordFieldCallsMissingSecureKeyboardOptions(source: String): List<TextFieldCall> = extractPasswordTextFieldCalls(source).filterNot { hasSecurePasswordKeyboardOptions(it.arguments) }

    private fun extractPasswordTextFieldCalls(source: String): List<TextFieldCall> = extractTextFieldCalls(source).filter { it.arguments.contains("PasswordVisualTransformation") }

    private fun extractTextFieldCallContaining(source: String, marker: String): String? = extractTextFieldCalls(source).firstOrNull { it.arguments.contains(marker) }?.arguments

    private fun hasSecurePasswordKeyboardOptions(arguments: String): Boolean {
        if (!arguments.contains("keyboardOptions")) return false
        if (arguments.contains("LoginCredentialInputDefaults.passwordKeyboardOptions")) return true
        val hasPasswordType = arguments.contains("KeyboardType.Password") ||
            arguments.contains("KeyboardType.NumberPassword")
        val disablesAutoCorrect = Regex("""autoCorrectEnabled\s*=\s*false""").containsMatchIn(arguments)
        return hasPasswordType && disablesAutoCorrect
    }

    private fun extractTextFieldCalls(source: String): List<TextFieldCall> {
        val callPattern = Regex("""\b(?:ThemedTextField|OutlinedTextField|BasicTextField|TextField)\s*\(""")
        val calls = mutableListOf<TextFieldCall>()
        for (match in callPattern.findAll(source)) {
            val openParen = match.range.last
            var depth = 1
            var i = openParen + 1
            while (i < source.length && depth > 0) {
                when {
                    source.startsWith("//", i) -> {
                        val nl = source.indexOf('\n', i + 2)
                        i = if (nl == -1) source.length else nl + 1
                    }

                    source.startsWith("/*", i) -> {
                        val end = source.indexOf("*/", i + 2)
                        i = if (end == -1) source.length else end + 2
                    }

                    source[i] == '"' -> {
                        i++
                        while (i < source.length) {
                            if (source[i] == '\\') {
                                i += 2
                            } else if (source[i] == '"') {
                                i++
                                break
                            } else {
                                i++
                            }
                        }
                    }

                    source[i] == '(' -> {
                        depth++
                        i++
                    }

                    source[i] == ')' -> {
                        depth--
                        i++
                    }

                    else -> i++
                }
            }
            if (depth == 0) {
                val lineNumber = source.substring(0, match.range.first).count { it == '\n' } + 1
                calls += TextFieldCall(
                    lineNumber = lineNumber,
                    arguments = source.substring(openParen + 1, i - 1),
                )
            }
        }
        return calls
    }
}
