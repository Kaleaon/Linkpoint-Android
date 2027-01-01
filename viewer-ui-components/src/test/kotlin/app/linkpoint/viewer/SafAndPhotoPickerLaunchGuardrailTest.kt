package app.linkpoint.viewer

import app.linkpoint.core.SafAndPhotoPickerLaunchScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CI static guardrail preventing `:app` production code from introducing unguarded `.launch(...)`
 * calls on Storage Access Framework (SAF), `GetContent`, or Photo Picker launchers.
 *
 * Devices without a system document or photo picker (XR headsets, minimal AOSP builds, restricted
 * work profiles) throw `ActivityNotFoundException` on raw `.launch(...)`. Route all such launches
 * through `safeLaunch(...)` in `ActivityResultLauncherExt.kt`.
 */
class SafAndPhotoPickerLaunchGuardrailTest {

    @Test
    fun noUnguardedSafOrPhotoPickerLaunchCallsInAppMain() {
        val mainRoots = SafAndPhotoPickerLaunchScanner.resolveMainKotlinRoots()
        val violations = SafAndPhotoPickerLaunchScanner.scanDirectories(mainRoots)

        assertTrue(
            "Unguarded .launch(...) calls on SAF or Photo Picker launchers found in manifest src/main/kotlin/ roots. " +
                "Route picker launches through safeLaunch(...) in ActivityResultLauncherExt.kt:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun scannerRejectsUnguardedSafAndPhotoPickerLaunchesAndAcceptsSafeLaunch() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            class SampleScreen {
                fun test() {
                    val docPicker = rememberLauncherForActivityResult(
                        contract = ActivityResultContracts.OpenDocument(),
                    ) { }
                    val docCreator = rememberLauncherForActivityResult(
                        ActivityResultContracts.CreateDocument("text/plain"),
                    ) { }
                    val photoPicker = rememberLauncherForActivityResult(
                        contract = ActivityResultContracts.PickVisualMedia(),
                    ) { }
                    val contentPicker = registerForActivityResult(
                        ActivityResultContracts.GetContent(),
                    ) { }
                    val safePicker = rememberLauncherForActivityResult(
                        contract = ActivityResultContracts.OpenDocumentTree(),
                    ) { }

                    docPicker.launch(arrayOf("*/*"))
                    docCreator.launch("out.txt")
                    photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    contentPicker.launch("image/*")
                    safePicker.safeLaunch(null) { }

                    // docPicker.launch(arrayOf("*/*"))
                    val msg = "photoPicker.launch(req)"
                }
            }
            """.trimIndent()

        val violations = SafAndPhotoPickerLaunchScanner.scanSource("SampleScreen.kt", sample)
        assertEquals(4, violations.size)
        assertEquals(listOf("docPicker", "docCreator", "photoPicker", "contentPicker"), violations.map { it.launcherName })
    }

    @Test
    fun scannerDoesNotFlagPermissionOrGenericActivityLaunchers() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            class PermissionScreen {
                fun test() {
                    val permLauncher = rememberLauncherForActivityResult(
                        contract = ActivityResultContracts.RequestPermission(),
                    ) { }
                    permLauncher.launch(android.Manifest.permission.CAMERA)
                }
            }
            """.trimIndent()

        val violations = SafAndPhotoPickerLaunchScanner.scanSource("PermissionScreen.kt", sample)
        assertTrue(violations.isEmpty())
    }

    @Test
    fun noVolatileRememberModalHostFlagsForSafOrPhotoPickerSheetsInAppMain() {
        val mainRoots = SafAndPhotoPickerLaunchScanner.resolveMainKotlinRoots()
        val violations = SafAndPhotoPickerLaunchScanner.scanModalHostStateDirectories(mainRoots)

        assertTrue(
            "Volatile remember state flags hosting SAF or Photo Picker modals found in src/main/kotlin/ roots. " +
                "Persist modal host state with rememberSaveable so Activity Result delivery survives recreation:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun scannerRejectsVolatileRememberModalHostFlagsAndAcceptsRememberSaveable() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            @Composable
            fun SampleHost(host: ViewerHost, selectedId: Long) {
                var showLogs by remember { mutableStateOf(false) }
                var localMeshTarget by remember(selectedId) { mutableStateOf<Long?>(null) }
                var saveableLogs by rememberSaveable { mutableStateOf(false) }
                var saveableMeshTarget by rememberSaveable(selectedId) { mutableStateOf<Long?>(null) }

                if (showLogs) {
                    ChatLogHistorySheet(host = host, onDismiss = { showLogs = false })
                }
                localMeshTarget?.let { targetId ->
                    LocalMeshManagerSheet(host = host, initialTargetLocalId = targetId, onDismiss = { localMeshTarget = null })
                }
                if (saveableLogs) {
                    ChatLogHistorySheet(host = host, onDismiss = { saveableLogs = false })
                }
                saveableMeshTarget?.let { targetId ->
                    LocalMeshManagerSheet(host = host, initialTargetLocalId = targetId, onDismiss = { saveableMeshTarget = null })
                }
            }
            """.trimIndent()

        val violations = SafAndPhotoPickerLaunchScanner.scanModalHostStateSource("SampleHost.kt", sample)
        assertEquals(2, violations.size)
        assertEquals(listOf("showLogs", "localMeshTarget"), violations.map { it.stateName })
        assertEquals(listOf("ChatLogHistorySheet", "LocalMeshManagerSheet"), violations.map { it.modalName })
    }
}
