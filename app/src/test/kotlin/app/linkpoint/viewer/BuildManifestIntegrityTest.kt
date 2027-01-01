package app.linkpoint.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import java.nio.file.Files
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Build-manifest integrity guard (mirror cycle 450; origin: the macOS
 * pbxproj duplicate-ID defect — a build manifest silently referencing the
 * same ID twice, dropping one file from the build).
 *
 * This is an honest text-level guard, NOT a Gradle/aapt run: it pins the
 * invariants a duplicate/dangling manifest entry would break, reading the
 * same files Gradle and aapt read:
 *  - settings.gradle.kts includes each module once, and every included
 *    module has its build.gradle.kts;
 *  - every libs.* alias referenced from a Gradle script is defined in
 *    gradle/libs.versions.toml, catalog keys are not duplicated, and no
 *    defined alias is left unreferenced;
 *  - AndroidManifest.xml declares no permission, feature, or component
 *    twice; every ".Component" it names exists as a source file; every
 *    @type/name resource it references resolves in res/;
 *  - no Gradle script excludes sources from a source set (the one
 *    packaging resources.excludes is not a source exclusion), and every
 *    .kt/.java file in the repo lives under a src/<set>/ tree where a
 *    source set compiles it — nothing on disk is silently uncompiled;
 *  - files the build scripts name directly (lint baseline, git hook,
 *    MockGrid entry points) exist, and no debug.keystore
 *    is committed to the repo;
 *  - version/release metadata has one canonical source (cycle 452):
 *    publish.yml stamps versionName 2.((run-102)/1000).((run-102)%1000)
 *    (2.0.999 rolls to 2.1.0), versionCode
 *    1000 + <run>, tag v2.0.0.<run> without pushing README commits to
 *    main; README.md links permanently to /releases/latest; local-build
 *    defaults and the ViewerIdentity fallback agree and pin no release number;
 *  - no-R8 build policy (Dec 15, 2026 directive): no Gradle script enables
 *    R8 minification/resource shrinking/postprocessing or declares ProGuard
 *    files/getDefaultProguardFile, no gradle.properties sets android.enableR8*,
 *    no *.pro files exist in the repository, and no workflow references
 *    audit_r8_outputs.py, minifiedDebug, mapping.txt, mapping.zip, or retrace.
 */
class BuildManifestIntegrityTest {
    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile &&
                File(dir, "gradle/libs.versions.toml").isFile
            ) {
                return dir
            }
            dir = dir.parentFile
        }
        error("repo root (settings.gradle.kts + gradle/libs.versions.toml) not found above user.dir")
    }

    private fun includedModules(root: File): List<String> {
        val settings = File(root, "settings.gradle.kts").readText()
        return Regex("""include\(([^)]*)\)""")
            .findAll(settings)
            .flatMap { Regex(""""(:[\w-]+)"""").findAll(it.groupValues[1]).map { m -> m.groupValues[1] } }
            .toList()
    }

    private fun gradleScripts(root: File): List<File> = (
        listOf(
            "settings.gradle.kts",
            "build.gradle.kts",
            "build-logic/build.gradle.kts",
        ) + includedModules(root).map { "${it.removePrefix(":")}/build.gradle.kts" }
        ).distinct()
        .map { File(root, it) }
        .filter { it.isFile }

    private fun buildLogicSource(
        root: File,
        fileName: String,
    ): String {
        val file = File(root, "build-logic/src/main/kotlin/app/linkpoint/buildlogic/$fileName")
        assertTrue("build-logic helper $fileName must exist", file.isFile)
        return stripGradleComments(Files.readString(file.toPath()))
    }

    private fun scanFilesForNoR8Violations(
        root: File,
        files: List<File>,
        policyNote: String,
        scanner: (String, String, String) -> List<String>,
    ): List<String> = files.flatMap { file ->
        val rel = file.relativeTo(root).path.replace(File.separatorChar, '/')
        scanner(rel, Files.readString(file.toPath()), policyNote)
    }

    @Test
    fun settingsIncludesEachModuleOnceAndEveryModuleHasABuildScript() {
        val root = repoRoot()
        val included = includedModules(root)
        assertTrue("settings must include modules", included.isNotEmpty())
        assertEquals("duplicate module include", included.size, included.toSet().size)
        for (module in included) {
            if (module == ":wear") continue
            val dir = File(root, module.removePrefix(":"))
            assertTrue("$module directory missing", dir.isDirectory)
            assertTrue("$module/build.gradle.kts missing", File(dir, "build.gradle.kts").isFile)
        }
        if (":wear" in included) {
            Assume.assumeTrue(
                "Full repository checkout required for optional :wear module verification",
                !isExplicitSlimExport(root),
            )
            assertTrue(":wear/build.gradle.kts missing", File(root, "wear/build.gradle.kts").isFile)
        }
    }

    @Test
    fun gradleScriptsCoversAllIncludedModulesWithoutDuplicates() {
        val root = repoRoot()
        val scripts = gradleScripts(root)
        val relativePaths =
            scripts.map { it.relativeTo(root).path.replace(File.separatorChar, '/') }
        assertEquals(
            "gradleScripts(root) must not contain duplicate script paths",
            relativePaths.size,
            relativePaths.toSet().size,
        )
        val optionalSlimModules = setOf(":wear", ":mockgrid", ":macrobenchmark")
        val slimExport = isExplicitSlimExport(root)
        val expectedModuleScripts =
            includedModules(root)
                .filterNot {
                    slimExport &&
                        it in optionalSlimModules &&
                        !File(root, "${it.removePrefix(":")}/build.gradle.kts").isFile
                }.map { "${it.removePrefix(":")}/build.gradle.kts" }
                .toSet()
        assertTrue("expected non-empty module scripts", expectedModuleScripts.isNotEmpty())
        assertEquals(
            "gradleScripts(root) must cover every included module build script",
            emptySet<String>(),
            expectedModuleScripts - relativePaths.toSet(),
        )
    }

    @Test
    fun everyCatalogAliasReferencedIsDefinedAndKeysAreNotDuplicated() {
        val root = repoRoot()
        val catalog = File(root, "gradle/libs.versions.toml").readLines()
        val defined = mutableSetOf<String>()
        var section = ""
        for (raw in catalog) {
            val line = raw.trim()
            val header = Regex("""\[(\w+)]""").matchEntire(line)
            if (header != null) {
                section = header.groupValues[1]
                continue
            }
            if (line.isEmpty() || line.startsWith("#") || "=" !in line) continue
            val key = line.substringBefore("=").trim()
            val alias =
                when (section) {
                    "libraries" -> key.replace("-", ".")
                    "plugins" -> "plugins." + key.replace("-", ".")
                    "versions" -> "versions." + key.replace("-", ".")
                    else -> continue
                }
            assertTrue("duplicate catalog key $section.$key", defined.add(alias))
        }
        val referenced =
            gradleScripts(root)
                .flatMap {
                    Regex("""libs\.([a-zA-Z0-9_.]+)""")
                        .findAll(it.readText())
                        .map { m -> m.groupValues[1].removeSuffix(".get") }
                }.toSet()
        assertEquals(
            "libs.* references with no catalog definition",
            emptySet<String>(),
            referenced - defined,
        )
        Assume.assumeTrue(
            "Full repository checkout required for unused catalog alias check (wear/build.gradle.kts excluded from import-build)",
            !isExplicitSlimExport(root),
        )
        assertEquals(
            "defined-but-unused catalog aliases",
            emptySet<String>(),
            defined.filterNot { it.startsWith("versions.") }.toSet() - referenced,
        )
    }

    @Test
    fun manifestDeclaresNothingTwiceAndEveryReferenceResolves() {
        val root = repoRoot()
        val manifest = File(root, "app/src/main/AndroidManifest.xml").readText()
        for (tag in listOf("uses-permission", "uses-feature", "activity", "service", "provider")) {
            val names =
                Regex("""<$tag[^>]*android:name="([^"]+)"""")
                    .findAll(manifest)
                    .map { it.groupValues[1] }
                    .toList()
            assertEquals("duplicate <$tag> declaration", names.size, names.toSet().size)
            if (tag in listOf("activity", "service")) {
                for (name in names.filter { it.startsWith(".") }) {
                    val rel = "src/main/kotlin/app/linkpoint/viewer/${name.removePrefix(".")}.kt"
                    val source = listOf("app", "viewer-host").map { File(root, "$it/$rel") }.firstOrNull { it.isFile }
                    assertTrue("manifest component $name has no source file", source != null)
                }
            }
        }
        // Resource definitions: file-based (res/<type>*/<name>.*) and
        // value-based (<string|color|style|plurals name="..."> in values*).
        val resDir = File(root, "app/src/main/res")
        val definedRes = mutableSetOf<String>()
        resDir.walkTopDown().filter { it.isFile }.forEach { file ->
            val type = file.parentFile?.name?.substringBefore("-") ?: ""
            if (type == "values") {
                Regex("""<(?:string|color|style|plurals|dimen|bool|integer)\s+name="([^"]+)"""")
                    .findAll(file.readText())
                    .forEach { definedRes += "$type/${it.groupValues[1]}" }
                // Values resources are referenced by their element type, not
                // by "values"; record those forms too.
                Regex("""<(string|color|style|plurals|dimen|bool|integer)\s+name="([^"]+)"""")
                    .findAll(file.readText())
                    .forEach { definedRes += "${it.groupValues[1]}/${it.groupValues[2]}" }
            } else {
                definedRes += "$type/${file.name.substringBefore(".")}"
            }
        }
        val referencedRes =
            Regex("""@(\w+)/([\w.]+)""")
                .findAll(manifest)
                .map { "${it.groupValues[1]}/${it.groupValues[2]}" }
                .toSet()
        assertTrue("manifest must reference resources", referencedRes.isNotEmpty())
        assertEquals(
            "manifest resource references that do not resolve in res/",
            emptySet<String>(),
            referencedRes - definedRes,
        )
    }

    @Test
    fun manifestDeclaresLegacyBluetoothPermissionForApi30AndBelow() {
        val root = repoRoot()
        val document =
            DocumentBuilderFactory
                .newInstance()
                .newDocumentBuilder()
                .parse(File(root, "app/src/main/AndroidManifest.xml"))
        val nodes = document.getElementsByTagName("uses-permission")
        val bluetoothPermissions =
            (0 until nodes.length)
                .mapNotNull { nodes.item(it) as? Element }
                .filter { it.getAttribute("android:name") == "android.permission.BLUETOOTH" }
        assertEquals(
            "AndroidManifest.xml must declare android.permission.BLUETOOTH exactly once",
            1,
            bluetoothPermissions.size,
        )
        assertEquals(
            "android.permission.BLUETOOTH must be capped to API 30 via android:maxSdkVersion=\"30\"",
            "30",
            bluetoothPermissions.single().getAttribute("android:maxSdkVersion"),
        )
    }

    @Test
    fun manifestDeclaresCompleteConfigChangesForMainAndBubbleActivities() {
        val root = repoRoot()
        val document =
            DocumentBuilderFactory
                .newInstance()
                .newDocumentBuilder()
                .parse(File(root, "app/src/main/AndroidManifest.xml"))
        val activityNodes = document.getElementsByTagName("activity")
        val activitiesByName =
            (0 until activityNodes.length)
                .mapNotNull { activityNodes.item(it) as? Element }
                .associateBy { it.getAttribute("android:name") }

        val requiredFlags =
            setOf(
                "orientation",
                "screenSize",
                "keyboardHidden",
                "smallestScreenSize",
                "screenLayout",
                "uiMode",
                "density",
                "keyboard",
                "navigation",
                "fontScale",
                "colorMode",
            )
        val forbiddenFlags = setOf("locale", "layoutDirection")

        for (activityName in listOf(".MainActivity", ".BubbleChatActivity")) {
            val element = activitiesByName[activityName]
            assertTrue("AndroidManifest.xml must declare $activityName", element != null)
            val declaredFlags =
                element!!
                    .getAttribute("android:configChanges")
                    .split('|')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .toSet()
            assertEquals(
                "$activityName is missing required android:configChanges flags",
                emptySet<String>(),
                requiredFlags - declaredFlags,
            )
            assertEquals(
                "$activityName must not declare locale or layoutDirection in android:configChanges",
                emptySet<String>(),
                declaredFlags.intersect(forbiddenFlags),
            )
        }

        for (trampolineName in listOf(".VoiceCallAcceptActivity", ".LauncherShortcutActivity")) {
            val element = activitiesByName[trampolineName]
            assertTrue("AndroidManifest.xml must declare $trampolineName", element != null)
            assertEquals(
                "$trampolineName must remain a noHistory trampoline",
                "true",
                element!!.getAttribute("android:noHistory"),
            )
            assertEquals(
                "$trampolineName must not declare android:configChanges",
                "",
                element.getAttribute("android:configChanges"),
            )
        }
    }

    @Test
    fun noSourceSetExcludesAndEverySourceFileIsInACompiledTree() {
        val root = repoRoot()
        for (script in gradleScripts(root)) {
            val text = script.readText()
            // packaging excludes (resources { excludes += setOf(...) } and
            // variant.packaging.jniLibs.excludes.addAll(...)) drop META-INF
            // licence files / non-ARM native libs from the APK, and
            // test.exclude("**/*BenchmarkTest.class") filters opt-in
            // microbenchmarks out of default unit tests, and
            // exclude(group = ..., module = ...) drops a transitive
            // dependency (ML Kit language-id) from resolution. None of
            // these exclude any source files from compilation, so strip
            // exactly those packaging/test/dependency forms; every other
            // .exclude / exclude( / setExcludes (i.e. a source-set
            // exclusion) still fails below.
            val withoutNonSourceExcludes =
                text
                    .replace(
                        Regex("""resources\s*\{\s*excludes \+=\s*setOf\([^)]*\)\s*\}""", RegexOption.DOT_MATCHES_ALL),
                        "",
                    )
                    .replace(
                        Regex("""packaging\.jniLibs\.excludes\.addAll\([^)]*\)""", RegexOption.DOT_MATCHES_ALL),
                        "",
                    )
                    .replace(Regex("""test\.exclude\([^\n]*\)"""), "")
                    .replace(
                        Regex("""exclude\(group\s*=\s*"[^"]*"(?:\s*,\s*module\s*=\s*"[^"]*")?\)"""),
                        "",
                    )
            assertTrue(
                "${script.name} must not exclude sources",
                !withoutNonSourceExcludes.contains(".exclude") &&
                    !withoutNonSourceExcludes.contains("exclude(") &&
                    !withoutNonSourceExcludes.contains("setExcludes"),
            )
        }
        val coreBuild = stripGradleComments(Files.readString(File(root, "core/build.gradle.kts").toPath()))
        assertTrue(
            "core/build.gradle.kts must declare the mcpSchema compiled source set",
            """sourceSets.create("mcpSchema")""" in coreBuild,
        )
        val skipDirs = setOf(".git", "build", ".gradle")
        val stray = mutableListOf<String>()
        val seenInSourceSet = mutableSetOf<String>()
        root
            .walkTopDown()
            .onEnter { it.name !in skipDirs }
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .forEach { file ->
                val rel = file.relativeTo(root).path.replace(File.separatorChar, '/')
                val inSourceSet =
                    Regex("""^[\w-]+/src/(main|test|testFixtures|androidTest|benchmarkTest)/(kotlin|java)/""")
                        .containsMatchIn(rel) ||
                        Regex("""^core/src/(liveTest|settingsTest|mcpSchema)/(kotlin|java)/""")
                            .containsMatchIn(rel)
                if (!inSourceSet) {
                    stray += rel
                } else {
                    // Same package + same file name twice in one source set
                    // is the duplicate-ID shape: one of them shadows the
                    // other. Same name in different packages/modules is fine.
                    val pkg =
                        Regex("""(?m)^package\s+([\w.]+)""")
                            .find(file.readText())
                            ?.groupValues
                            ?.get(1) ?: ""
                    val sourceSet = rel.substringBefore("/kotlin/").substringBefore("/java/")
                    val key = "$sourceSet|$pkg|${file.name}"
                    assertTrue("duplicate source $key", seenInSourceSet.add(key))
                }
            }
        assertEquals("source files outside any compiled source set", emptyList<String>(), stray)
    }

    @Test
    fun versionMetadataHasOneCanonicalSource() {
        val root = repoRoot()
        // defaultConfig keeps static local defaults (run 0) so BuildConfig
        // stays cacheable; release builds inject per-run Gradle properties
        // lazily through androidComponents variant outputs.
        val appBuild = File(root, "app/build.gradle.kts").readText()
        assertTrue(
            "app defaultConfig versionCode default changed",
            "versionCode = 1" in appBuild,
        )
        assertTrue(
            "app defaultConfig versionName default changed",
            "versionName = \"2.0.0\"" in appBuild,
        )
        assertTrue(
            "app releaseVersionCode lazy property wiring missing",
            "providers.gradleProperty(\"linkpointVersionCode\")" in appBuild,
        )
        assertTrue(
            "app releaseVersionName lazy property wiring missing",
            "providers.gradleProperty(\"linkpointVersionName\")" in appBuild,
        )
        assertTrue(
            "app androidComponents release manifest stamping missing",
            "androidComponents" in appBuild && "SingleArtifact.MERGED_MANIFEST" in appBuild,
        )
        // No other static file pins a release number: the identity
        // fallback carries the local-build defaults, so it cannot go
        // stale on the next publish (the pre-452 2.0.0.27 / 1027 pins
        // did, and screens displayed them).
        val identity =
            File(
                root,
                "core/src/main/kotlin/app/linkpoint/core/ViewerIdentity.kt",
            ).readText()
        assertTrue("ViewerIdentity fallback version changed", identity.contains("const val VERSION = BASE_VERSION"))
        assertTrue("ViewerIdentity fallback run changed", identity.contains("const val BUILD_RUN = 0"))
        assertTrue("ViewerIdentity fallback code changed", identity.contains("const val VERSION_CODE = 1"))
        assertTrue(
            "ViewerIdentity must not pin a release number",
            !Regex("""const val \w+ = "2\.0\.0\.\d""").containsMatchIn(identity),
        )
        // Release metadata lives on GitHub Releases (the updater reads
        // releases/latest); there is no update.json to keep in sync.
        assertTrue("unexpected update.json at repo root", !File(root, "update.json").exists())

        // Full-repository files (excluded from slim import-build + tests-only overlays).
        val publishFile = File(root, ".github/workflows/publish.yml")
        val wearBuildFile = File(root, "wear/build.gradle.kts")
        val readmeFile = File(root, "README.md")
        val loopJsonFile = File(root, ".stitch/loop.json")
        Assume.assumeTrue(
            "Full repository checkout required for publish.yml, wear/build.gradle.kts, README.md, and .stitch/loop.json checks",
            !isExplicitSlimExport(root),
        )

        // Canonical source: the publish workflow's run-number formula.
        // Changing any leg of it must update the others (and this guard)
        // deliberately — the in-app updater parses the run back out of
        // the tag / versionCode (see UpdateInfo.installedRun).
        val publish = publishFile.readText()
        assertTrue(
            "publish.yml versionCode formula changed",
            "CODE=\$((1000 + RUN_NUMBER))" in publish,
        )
        assertTrue(
            "publish.yml Wear OS versionCode offset formula changed",
            "WEAR_CODE=\$((100000000 + 1000 + RUN_NUMBER))" in publish &&
                "WEAR_VERSION_CODE=\$((100000000 + 1000 + RUN_NUMBER))" in publish,
        )
        assertTrue(
            "publish.yml must pass LINKPOINT_WEAR_VERSION_CODE to :wear:assembleRelease",
            "LINKPOINT_WEAR_VERSION_CODE: \${{ steps.version.outputs.wear_code }}" in publish,
        )
        assertTrue(
            "publish.yml must enforce Google Play 2100000000 versionCode limit and phone/Wear distinctness",
            "MAX_PLAY_VERSION_CODE=2100000000" in publish &&
                "\"\$WEAR_CODE\" -eq \"\$PHONE_CODE\"" in publish &&
                "\"\$ACTUAL_WEAR_VERSION_CODE\" -eq \"\$PHONE_VERSION_CODE\"" in publish,
        )
        assertTrue(
            "publish.yml versionName formula changed",
            "NAME=\"2.\$((N / 1000)).\$((N % 1000))\"" in publish,
        )
        assertTrue(
            "publish.yml release tag formula changed",
            "RELEASE_TAG: v2.0.0.\${{ github.run_number }}" in publish,
        )
        assertTrue(
            "publish.yml must not push README commits directly to main",
            "update-readme" !in publish && "git push origin main" !in publish,
        )
        val wearBuild = wearBuildFile.readText()
        assertTrue(
            "wear defaultConfig must keep shared applicationId for Wearable Data Layer pairing",
            "applicationId = \"app.linkpoint.viewer\"" in wearBuild,
        )
        assertTrue(
            "wear defaultConfig versionCode default changed",
            "versionCode = 1" in wearBuild,
        )
        assertTrue(
            "wear releaseVersionCode must honor LINKPOINT_WEAR_VERSION_CODE / linkpointWearVersionCode",
            "environmentVariable(\"LINKPOINT_WEAR_VERSION_CODE\")" in wearBuild &&
                "gradleProperty(\"linkpointWearVersionCode\")" in wearBuild,
        )
        val manifestStampingTasks = buildLogicSource(root, "ManifestStampingTasks.kt")
        assertTrue(
            "wear releaseVersionCode must derive 100_000_000 offset from LINKPOINT_VERSION_CODE / linkpointVersionCode",
            "environmentVariable(\"LINKPOINT_VERSION_CODE\")" in wearBuild &&
                "gradleProperty(\"linkpointVersionCode\")" in wearBuild &&
                (
                    "100_000_000" in wearBuild ||
                        (
                            "StampReleaseManifestTask::deriveWearVersionCode" in wearBuild &&
                                "WEAR_VERSION_CODE_OFFSET = 100_000_000" in manifestStampingTasks &&
                                "fun deriveWearVersionCode(" in manifestStampingTasks &&
                                "+ WEAR_VERSION_CODE_OFFSET" in manifestStampingTasks
                            )
                    ),
        )
        assertTrue(
            "wear androidComponents release manifest stamping missing",
            "androidComponents" in wearBuild && "SingleArtifact.MERGED_MANIFEST" in wearBuild,
        )
        // README uses the live release badge and permanent /releases/latest
        // links rather than a bot-rewritten static release pin.
        val readme = readmeFile.readText()
        assertTrue(
            "README must not contain bot-rewritten LATEST-RELEASE markers",
            !readme.contains("<!-- LATEST-RELEASE:START -->") && !readme.contains("<!-- LATEST-RELEASE:END -->"),
        )
        assertTrue(
            "README must link to /releases/latest",
            readme.contains("https://github.com/Kaleaon/Linkpoint-Android/releases/latest"),
        )
        assertTrue(
            "README must not pin a static release tag",
            !Regex(
                """https://github\.com/Kaleaon/Linkpoint-Android/releases/tag/v2\.0\.0\.\d+""",
            ).containsMatchIn(readme),
        )
        val loopJson = loopJsonFile.readText()
        assertTrue("loop.json must reference Stitch Loop URL", loopJson.contains("https://stitch.google.com/loop/"))
        assertTrue("loop.json versionName must be the local default", loopJson.contains("\"versionName\": \"2.0.0\""))
        assertTrue("loop.json versionCode must be the local default", loopJson.contains("\"versionCode\": 1"))
        assertTrue("loop.json must reference Kaleaon/Linkpoint-Android", loopJson.contains("Kaleaon/Linkpoint-Android"))
    }

    @Test
    fun filesNamedDirectlyByBuildScriptsExist() {
        val root = repoRoot()
        for (rel in listOf(
            "mockgrid/src/main/kotlin/MockGridMain.kt",
            "mockgrid/src/main/kotlin/OarBuilderMain.kt",
        )) {
            assertTrue("$rel named by a build script but missing", File(root, rel).isFile)
        }
        val debugKeystoreTracked = File(root, ".git").exists() && runCatching {
            val process = ProcessBuilder("git", "ls-files", "--error-unmatch", "debug.keystore")
                .directory(root)
                .redirectErrorStream(true)
                .start()
            process.waitFor() == 0
        }.getOrDefault(false)
        assertTrue(
            "debug.keystore must not be committed to the repository",
            !debugKeystoreTracked,
        )
        val gitignore = File(root, ".gitignore").readText()
        assertTrue(
            ".gitignore must ignore *.keystore without a !debug.keystore exception",
            gitignore.lines().any { it.trim() == "*.keystore" } &&
                gitignore.lines().none { it.trim() == "!debug.keystore" },
        )

        Assume.assumeTrue(
            "Full repository checkout required for .githooks verification",
            !isExplicitSlimExport(root),
        )
        for (rel in listOf(
            ".githooks/pre-commit",
            ".githooks/pre-push",
        )) {
            assertTrue("$rel named by a build script but missing", File(root, rel).isFile)
        }
    }

    private fun stripGradleComments(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        val n = source.length
        while (i < n) {
            val ch = source[i]
            // Triple-quoted Kotlin/Groovy string literal
            if (source.startsWith("\"\"\"", i)) {
                out.append("\"\"\"")
                i += 3
                while (i < n) {
                    if (source.startsWith("\"\"\"", i)) {
                        while (i + 3 < n && source[i + 3] == '"') {
                            out.append(source[i])
                            i++
                        }
                        out.append("\"\"\"")
                        i += 3
                        break
                    }
                    out.append(source[i])
                    i++
                }
                continue
            }
            // Double-quoted or single-quoted string literal
            if (ch == '"' || ch == '\'') {
                val quote = ch
                out.append(ch)
                i++
                while (i < n) {
                    val c = source[i]
                    out.append(c)
                    i++
                    if (c == '\\' && i < n) {
                        out.append(source[i])
                        i++
                    } else if (c == quote) {
                        break
                    }
                }
                continue
            }
            // Line comment //
            if (ch == '/' && i + 1 < n && source[i + 1] == '/') {
                i += 2
                while (i < n && source[i] != '\n') {
                    i++
                }
                continue
            }
            // Block comment /* ... */ with Kotlin nesting depth tracking
            if (ch == '/' && i + 1 < n && source[i + 1] == '*') {
                var depth = 1
                i += 2
                out.append(' ')
                while (i < n && depth > 0) {
                    if (source[i] == '/' && i + 1 < n && source[i + 1] == '*') {
                        depth++
                        i += 2
                    } else if (source[i] == '*' && i + 1 < n && source[i + 1] == '/') {
                        depth--
                        i += 2
                    } else {
                        if (source[i] == '\n') {
                            out.append('\n')
                        }
                        i++
                    }
                }
                continue
            }
            out.append(ch)
            i++
        }
        return out.toString()
    }

    private fun lineNumberAt(text: String, offset: Int): Int {
        var line = 1
        val limit = offset.coerceAtMost(text.length)
        for (i in 0 until limit) {
            if (text[i] == '\n') {
                line++
            }
        }
        return line
    }

    private fun noR8GradleRules(): List<Pair<Regex, String>> = listOf(
        Regex("""\b(?:is)?[Mm]inifyEnabled\s*(?:=|\s)\s*true\b|\bsetMinifyEnabled\s*\(\s*true\s*\)""") to
            "enables R8 minification (isMinifyEnabled = true)",
        Regex("""\b(?:is)?[Ss]hrinkResources\s*(?:=|\s)\s*true\b|\bsetShrinkResources\s*\(\s*true\s*\)""") to
            "enables R8 resource shrinking (isShrinkResources = true)",
        Regex(
            """\b(?:isRemoveUnusedCode|removeUnusedCode|isObfuscate|obfuscate|isRemoveUnusedResources|removeUnusedResources|isOptimizeCode|optimizeCode)\s*(?:=|\s)\s*true\b|\bset(?:RemoveUnusedCode|Obfuscate|RemoveUnusedResources|OptimizeCode)\s*\(\s*true\s*\)""",
        ) to
            "enables AGP postprocessing R8 minification/obfuscation",
        Regex("""\b(?:proguardFiles?|consumerProguardFiles?)\b""") to
            "declares ProGuard configuration (proguardFiles)",
        Regex("""\btestProguardFiles?\b""") to
            "declares test ProGuard configuration (testProguardFile)",
        Regex("""\bgetDefaultProguardFile\s*\(""") to
            "references default ProGuard rules (getDefaultProguardFile)",
        Regex("""\bminifiedDebug\b""") to
            "references prohibited minifiedDebug build type",
    )

    private fun noR8WorkflowRules(): List<Pair<Regex, String>> = listOf(
        Regex("""\baudit_r8_outputs\.py\b""") to
            "invokes prohibited R8 audit script (audit_r8_outputs.py)",
        Regex("""\bminifiedDebug\b""") to
            "references prohibited minifiedDebug build type",
        Regex("""\bmapping\.txt\b""") to
            "references prohibited R8 mapping artifact (mapping.txt)",
        Regex("""\bmapping\.zip\b""") to
            "references prohibited R8 mapping archive (mapping.zip)",
        Regex("""\bretrace\b""", RegexOption.IGNORE_CASE) to
            "references prohibited R8 retrace tooling (retrace)",
    )

    private fun findWorkflowNoR8Violations(
        rel: String,
        raw: String,
        policyNote: String,
    ): List<String> {
        val workflowRules = noR8WorkflowRules()
        val violations = mutableListOf<String>()
        raw.lines().forEachIndexed { idx, line ->
            if (!line.trimStart().startsWith("#")) {
                for ((pattern, reason) in workflowRules) {
                    if (pattern.find(line) != null) {
                        violations += "$rel:${idx + 1}: $reason. $policyNote"
                    }
                }
            }
        }
        return violations
    }

    private fun findGradlePropertiesNoR8Violations(
        rel: String,
        raw: String,
        policyNote: String,
    ): List<String> {
        val r8PropertyPattern = Regex("""^android\.enableR8[^\s=:]*""")
        val violations = mutableListOf<String>()
        raw.lines().forEachIndexed { idx, line ->
            val trimmed = line.trimStart()
            if (trimmed.isNotEmpty() && !trimmed.startsWith("#") && !trimmed.startsWith("!")) {
                val match = r8PropertyPattern.find(trimmed)
                if (match != null) {
                    violations +=
                        "$rel:${idx + 1}: configures prohibited R8 Gradle property (${match.value}). $policyNote"
                }
            }
        }
        return violations
    }

    private fun findGradleNoR8Violations(
        rel: String,
        raw: String,
        policyNote: String,
    ): List<String> {
        val stripped = stripGradleComments(raw)
        val fileMatches = mutableListOf<Triple<Int, Int, String>>()
        noR8GradleRules().forEachIndexed { ruleIdx, (pattern, reason) ->
            var match = pattern.find(stripped)
            while (match != null) {
                val lineNo = lineNumberAt(stripped, match.range.first)
                fileMatches += Triple(lineNo, ruleIdx, reason)
                match = match.next()
            }
        }
        fileMatches.sortWith(compareBy<Triple<Int, Int, String>>({ it.first }, { it.second }))
        return fileMatches.map { (lineNo, _, reason) -> "$rel:$lineNo: $reason. $policyNote" }
    }

    private fun findProFileViolations(
        root: File,
        skipDirs: Set<String>,
        policyNote: String,
    ): List<String> {
        val proFiles = linkedSetOf<String>()
        root
            .walkTopDown()
            .onEnter { it.name !in skipDirs }
            .filter { it.isFile && it.extension == "pro" }
            .forEach { file ->
                proFiles += file.relativeTo(root).path.replace(File.separatorChar, '/')
            }
        if (File(root, ".git").exists()) {
            val trackedProFiles =
                runCatching {
                    val process =
                        ProcessBuilder("git", "ls-files", "--", "*.pro")
                            .directory(root)
                            .redirectErrorStream(false)
                            .start()
                    val out = String(process.inputStream.readAllBytes(), Charsets.UTF_8)
                    if (process.waitFor() == 0) {
                        out.lines().map { it.trim() }.filter { it.isNotEmpty() }
                    } else {
                        emptyList()
                    }
                }.getOrDefault(emptyList())
            proFiles += trackedProFiles
        }
        return proFiles.sorted().map { proRel ->
            "$proRel: ProGuard rule file is not allowed. $policyNote"
        }
    }

    private fun findBuildLogicNoR8SourceFiles(
        root: File,
        skipDirs: Set<String>,
    ): List<File> {
        val suffixes = listOf(".kt", ".kts", ".java", ".groovy")
        return listOf("build-logic/src", "buildSrc/src")
            .map { File(root, it) }
            .filter { it.isDirectory }
            .flatMap { sourceDir ->
                sourceDir
                    .walkTopDown()
                    .onEnter { it.name !in skipDirs }
                    .filter { file ->
                        file.isFile &&
                            suffixes.any { file.name.endsWith(it) } &&
                            !(file.name.endsWith(".gradle") || file.name.endsWith(".gradle.kts"))
                    }.toList()
            }.sortedBy { it.relativeTo(root).path.replace(File.separatorChar, '/') }
    }

    private fun findCompositeActionNoR8YamlFiles(
        root: File,
        skipDirs: Set<String>,
    ): List<File> {
        val actionsDir = File(root, ".github/actions")
        if (!actionsDir.isDirectory) return emptyList()
        return actionsDir
            .walkTopDown()
            .onEnter { it.name !in skipDirs }
            .filter { it.isFile && (it.name.endsWith(".yml") || it.name.endsWith(".yaml")) }
            .sortedBy { it.relativeTo(root).path.replace(File.separatorChar, '/') }
            .toList()
    }

    @Test
    fun noR8MinificationOrProguardRulesConfigured() {
        val root = repoRoot()
        val skipDirs = setOf(".git", "build", ".gradle", ".idea")
        val policyNote =
            "R8 minification and ProGuard rules are prohibited by the no-R8 build policy (Dec 15, 2026 directive)."
        val violations = mutableListOf<String>()

        val allGradleScripts =
            root
                .walkTopDown()
                .onEnter { it.name !in skipDirs }
                .filter { it.isFile && (it.name.endsWith(".gradle") || it.name.endsWith(".gradle.kts")) }
                .sortedBy { it.relativeTo(root).path.replace(File.separatorChar, '/') }
                .toList()
        assertTrue("Expected Gradle scripts to scan for no-R8 policy", allGradleScripts.isNotEmpty())

        violations += scanFilesForNoR8Violations(root, allGradleScripts, policyNote, ::findGradleNoR8Violations)

        val allBuildLogicSources = findBuildLogicNoR8SourceFiles(root, skipDirs)
        assertTrue(
            "Expected build-logic/src plugin source files to scan for no-R8 policy",
            allBuildLogicSources.any {
                it.relativeTo(root).path.replace(File.separatorChar, '/').startsWith("build-logic/src/")
            },
        )

        for (sourceFile in allBuildLogicSources) {
            val rel = sourceFile.relativeTo(root).path.replace(File.separatorChar, '/')
            violations += findGradleNoR8Violations(rel, Files.readString(sourceFile.toPath()), policyNote)
        }

        val allGradleProperties =
            root
                .walkTopDown()
                .onEnter { it.name !in skipDirs }
                .filter { it.isFile && it.name == "gradle.properties" }
                .sortedBy { it.relativeTo(root).path.replace(File.separatorChar, '/') }
                .toList()
        assertTrue("Expected gradle.properties to scan for no-R8 policy", allGradleProperties.isNotEmpty())

        for (propFile in allGradleProperties) {
            val rel = propFile.relativeTo(root).path.replace(File.separatorChar, '/')
            violations += findGradlePropertiesNoR8Violations(rel, Files.readString(propFile.toPath()), policyNote)
        }

        violations += findProFileViolations(root, skipDirs, policyNote)

        val workflowsDir = File(root, ".github/workflows")
        if (workflowsDir.isDirectory) {
            workflowsDir
                .listFiles { f -> f.isFile && (f.name.endsWith(".yml") || f.name.endsWith(".yaml")) }
                ?.sortedBy { it.name }
                ?.forEach { wf ->
                    val rel = wf.relativeTo(root).path.replace(File.separatorChar, '/')
                    violations += findWorkflowNoR8Violations(rel, Files.readString(wf.toPath()), policyNote)
                }
        }

        assertEquals(
            "No-R8 policy violations detected:\n${violations.joinToString("\n")}",
            emptyList<String>(),
            violations,
        )

        Assume.assumeTrue(
            "Full repository checkout required for .github/actions no-R8 scan",
            !isExplicitSlimExport(root),
        )
        val allCompositeActions = findCompositeActionNoR8YamlFiles(root, skipDirs)
        assertTrue(
            "Expected .github/actions composite action files to scan for no-R8 policy",
            allCompositeActions.isNotEmpty(),
        )

        val actionViolations = mutableListOf<String>()
        for (actionFile in allCompositeActions) {
            val rel = actionFile.relativeTo(root).path.replace(File.separatorChar, '/')
            actionViolations += findWorkflowNoR8Violations(rel, Files.readString(actionFile.toPath()), policyNote)
        }

        assertEquals(
            "No-R8 policy violations detected:\n${actionViolations.joinToString("\n")}",
            emptyList<String>(),
            actionViolations,
        )
    }

    @Test
    fun noR8ScannerCatchesMultilineAssignmentsAndConsumerProguardFiles() {
        val policyNote = "policy"
        val script =
            """
            android {
                buildTypes {
                    release {
                        isMinifyEnabled =
                            /* comment spanning line */
                            true
                        isShrinkResources
                            = true
                        setMinifyEnabled(
                            true
                        )
                        consumerProguardFiles("consumer-rules.txt")
                        consumerProguardFile("consumer-single.txt")
                    }
                }
            }
            """.trimIndent()

        val violations = findGradleNoR8Violations("app/build.gradle.kts", script, policyNote)
        assertEquals(
            listOf(
                "app/build.gradle.kts:4: enables R8 minification (isMinifyEnabled = true). $policyNote",
                "app/build.gradle.kts:7: enables R8 resource shrinking (isShrinkResources = true). $policyNote",
                "app/build.gradle.kts:9: enables R8 minification (isMinifyEnabled = true). $policyNote",
                "app/build.gradle.kts:12: declares ProGuard configuration (proguardFiles). $policyNote",
                "app/build.gradle.kts:13: declares ProGuard configuration (proguardFiles). $policyNote",
            ),
            violations,
        )
    }

    @Test
    fun noR8CommentStripperHandlesNestedCommentsStringsAndUnclosedBlocks() {
        val policyNote = "policy"
        val nestedOnly =
            """
            /* outer comment
               /* nested comment */
               still inside outer comment:
               isMinifyEnabled = true
               consumerProguardFiles("rules.txt")
            */
            val ok = "/* not a comment // also not */"
            val escaped = "escaped \" /* still string"
            val raw = ${"\"\"\""}
                /* inside triple-quoted string */
                // still inside triple-quoted string
            ${"\"\"\""}
            """.trimIndent()
        assertEquals(emptyList<String>(), findGradleNoR8Violations("app/build.gradle.kts", nestedOnly, policyNote))

        val afterStringsAndUnclosed =
            """
            val s1 = "escaped \" /* not a comment"
            val s2 = ${"\"\"\""}/* not a comment ${"\"\"\""}
            isMinifyEnabled = true
            /* unclosed comment with isShrinkResources = true
            """.trimIndent()
        assertEquals(
            listOf("app/build.gradle.kts:3: enables R8 minification (isMinifyEnabled = true). $policyNote"),
            findGradleNoR8Violations("app/build.gradle.kts", afterStringsAndUnclosed, policyNote),
        )
    }

    @Test
    fun noR8ProFileDiscoveryDetectsGitignoredProFiles() {
        val tempRoot = Files.createTempDirectory("linkpoint-no-r8-pro-test").toFile()
        try {
            val initProc =
                ProcessBuilder("git", "init")
                    .directory(tempRoot)
                    .redirectErrorStream(true)
                    .start()
            assertEquals(0, initProc.waitFor())

            Files.writeString(File(tempRoot, ".gitignore").toPath(), "*.pro\n")
            val ignoredPro = File(tempRoot, "app/local-ignored.pro")
            assertTrue(ignoredPro.parentFile?.mkdirs() == true)
            Files.writeString(ignoredPro.toPath(), "-keep class app.linkpoint.** { *; }\n")

            val violations =
                findProFileViolations(
                    tempRoot,
                    skipDirs = setOf(".git", "build", ".gradle", ".idea"),
                    policyNote = "policy",
                )
            assertEquals(
                listOf("app/local-ignored.pro: ProGuard rule file is not allowed. policy"),
                violations,
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun noR8DiscoveryCoversBuildLogicSourcesAndCompositeActionsAndSkipsExcludedDirs() {
        val tempRoot = Files.createTempDirectory("linkpoint-no-r8-build-logic-actions-test").toFile()
        val skipDirs = setOf(".git", "build", ".gradle", ".idea")
        val policyNote = "policy"
        try {
            fun writeTemp(
                relPath: String,
                content: String,
            ) {
                val target = File(tempRoot, relPath)
                target.parentFile?.mkdirs()
                Files.writeString(target.toPath(), content)
            }

            writeTemp(
                "build-logic/src/main/kotlin/app/linkpoint/buildlogic/AndroidLibraryConventionPlugin.kt",
                """
                package app.linkpoint.buildlogic
                class AndroidLibraryConventionPlugin {
                    fun configure() {
                        // Commented isMinifyEnabled = true
                        isMinifyEnabled = true
                        consumerProguardFiles("consumer-rules.txt")
                    }
                }
                """.trimIndent(),
            )
            writeTemp(
                "build-logic/src/main/java/app/linkpoint/buildlogic/Helper.java",
                "// Clean helper\nclass Helper {}\n",
            )
            writeTemp(
                "buildSrc/src/main/groovy/LegacyPlugin.groovy",
                "// Clean groovy plugin\nclass LegacyPlugin {}\n",
            )
            writeTemp(
                "build-logic/src/build/generated/Ignored.kt",
                "val bad = isMinifyEnabled = true\n",
            )
            writeTemp(
                ".github/actions/setup-gradle-config-cache/action.yml",
                """
                name: Setup
                runs:
                  using: composite
                  steps:
                    # Comment mentioning retrace and mapping.txt
                    - name: Bad step
                      run: retrace app/build/outputs/mapping/release/mapping.txt
                """.trimIndent(),
            )
            writeTemp(
                ".github/actions/nested/custom/action.yaml",
                "name: Clean\n",
            )
            writeTemp(
                ".github/actions/.gradle/ignored/action.yml",
                "run: retrace mapping.txt\n",
            )

            val discoveredBuildLogic =
                findBuildLogicNoR8SourceFiles(tempRoot, skipDirs)
                    .map { it.relativeTo(tempRoot).path.replace(File.separatorChar, '/') }
            assertEquals(
                listOf(
                    "build-logic/src/main/java/app/linkpoint/buildlogic/Helper.java",
                    "build-logic/src/main/kotlin/app/linkpoint/buildlogic/AndroidLibraryConventionPlugin.kt",
                    "buildSrc/src/main/groovy/LegacyPlugin.groovy",
                ),
                discoveredBuildLogic,
            )

            val buildLogicViolations =
                scanFilesForNoR8Violations(
                    tempRoot,
                    findBuildLogicNoR8SourceFiles(tempRoot, skipDirs),
                    policyNote,
                    ::findGradleNoR8Violations,
                )
            assertEquals(
                listOf(
                    "build-logic/src/main/kotlin/app/linkpoint/buildlogic/AndroidLibraryConventionPlugin.kt:5: " +
                        "enables R8 minification (isMinifyEnabled = true). $policyNote",
                    "build-logic/src/main/kotlin/app/linkpoint/buildlogic/AndroidLibraryConventionPlugin.kt:6: " +
                        "declares ProGuard configuration (proguardFiles). $policyNote",
                ),
                buildLogicViolations,
            )

            val discoveredActions =
                findCompositeActionNoR8YamlFiles(tempRoot, skipDirs)
                    .map { it.relativeTo(tempRoot).path.replace(File.separatorChar, '/') }
            assertEquals(
                listOf(
                    ".github/actions/nested/custom/action.yaml",
                    ".github/actions/setup-gradle-config-cache/action.yml",
                ),
                discoveredActions,
            )

            val actionViolations =
                scanFilesForNoR8Violations(
                    tempRoot,
                    findCompositeActionNoR8YamlFiles(tempRoot, skipDirs),
                    policyNote,
                    ::findWorkflowNoR8Violations,
                )
            assertEquals(
                listOf(
                    ".github/actions/setup-gradle-config-cache/action.yml:7: " +
                        "references prohibited R8 mapping artifact (mapping.txt). $policyNote",
                    ".github/actions/setup-gradle-config-cache/action.yml:7: " +
                        "references prohibited R8 retrace tooling (retrace). $policyNote",
                ),
                actionViolations,
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun noR8ScannerCatchesPostprocessingFlagsAndGetDefaultProguardFile() {
        val policyNote = "policy"
        val positiveScript =
            """
            android {
                buildTypes {
                    release {
                        postprocessing {
                            isRemoveUnusedCode = true
                            isObfuscate =
                                true
                            isRemoveUnusedResources
                                = true
                            isOptimizeCode = /* comment */ true
                            removeUnusedCode true
                            obfuscate true
                            removeUnusedResources true
                            optimizeCode true
                            setObfuscate(true)
                        }
                        val defaultRules = getDefaultProguardFile("proguard-android-optimize.txt")
                        val multilineRules = getDefaultProguardFile(
                            "proguard-android.txt"
                        )
                    }
                }
            }
            """.trimIndent()

        val violations = findGradleNoR8Violations("app/build.gradle.kts", positiveScript, policyNote)
        assertEquals(
            listOf(
                "app/build.gradle.kts:5: enables AGP postprocessing R8 minification/obfuscation. $policyNote",
                "app/build.gradle.kts:6: enables AGP postprocessing R8 minification/obfuscation. $policyNote",
                "app/build.gradle.kts:8: enables AGP postprocessing R8 minification/obfuscation. $policyNote",
                "app/build.gradle.kts:10: enables AGP postprocessing R8 minification/obfuscation. $policyNote",
                "app/build.gradle.kts:11: enables AGP postprocessing R8 minification/obfuscation. $policyNote",
                "app/build.gradle.kts:12: enables AGP postprocessing R8 minification/obfuscation. $policyNote",
                "app/build.gradle.kts:13: enables AGP postprocessing R8 minification/obfuscation. $policyNote",
                "app/build.gradle.kts:14: enables AGP postprocessing R8 minification/obfuscation. $policyNote",
                "app/build.gradle.kts:15: enables AGP postprocessing R8 minification/obfuscation. $policyNote",
                "app/build.gradle.kts:17: references default ProGuard rules (getDefaultProguardFile). $policyNote",
                "app/build.gradle.kts:18: references default ProGuard rules (getDefaultProguardFile). $policyNote",
            ),
            violations,
        )

        val negativeScript =
            """
            android {
                buildTypes {
                    release {
                        postprocessing {
                            isRemoveUnusedCode = false
                            isObfuscate = false
                            isRemoveUnusedResources = false
                            isOptimizeCode = false
                            removeUnusedCode false
                            obfuscate false
                            removeUnusedResources false
                            optimizeCode false
                            setObfuscate(false)
                        }
                        // Never call getDefaultProguardFile("proguard-android-optimize.txt")
                        /* isObfuscate = true; removeUnusedCode = true; getDefaultProguardFile("x.txt") */
                    }
                }
            }
            """.trimIndent()
        assertEquals(
            emptyList<String>(),
            findGradleNoR8Violations("app/build.gradle.kts", negativeScript, policyNote),
        )
    }

    @Test
    fun noR8WorkflowScannerCatchesMappingAndRetraceReferences() {
        val policyNote = "policy"
        val positiveWorkflow =
            """
            jobs:
              release:
                steps:
                  - name: Upload mapping text
                    run: cp app/build/outputs/mapping/release/mapping.txt dist/
                  - name: Upload mapping archive
                    run: zip -j mapping.zip dist/output
                  - name: Run retrace
                    run: retrace --help
                  - name: Run ReTrace tool
                    run: ReTrace.sh stacktrace.txt
            """.trimIndent()

        val violations =
            findWorkflowNoR8Violations(".github/workflows/publish.yml", positiveWorkflow, policyNote)
        assertEquals(
            listOf(
                ".github/workflows/publish.yml:5: references prohibited R8 mapping artifact (mapping.txt). $policyNote",
                ".github/workflows/publish.yml:7: references prohibited R8 mapping archive (mapping.zip). $policyNote",
                ".github/workflows/publish.yml:8: references prohibited R8 retrace tooling (retrace). $policyNote",
                ".github/workflows/publish.yml:9: references prohibited R8 retrace tooling (retrace). $policyNote",
                ".github/workflows/publish.yml:10: references prohibited R8 retrace tooling (retrace). $policyNote",
                ".github/workflows/publish.yml:11: references prohibited R8 retrace tooling (retrace). $policyNote",
            ),
            violations,
        )

        val negativeWorkflow =
            """
            jobs:
              release:
                steps:
                  # Do not upload mapping.txt, mapping.zip, or invoke retrace
                  - name: Check retraceable diagnostics
                    run: echo "retracing disabled for unminified builds"
            """.trimIndent()
        assertEquals(
            emptyList<String>(),
            findWorkflowNoR8Violations(".github/workflows/publish.yml", negativeWorkflow, policyNote),
        )
    }

    @Test
    fun noR8GradlePropertiesScannerCatchesEnableR8AndIgnoresComments() {
        val policyNote = "policy"
        val positiveProperties =
            """
            org.gradle.parallel=true
            android.enableR8=true
            android.enableR8.fullMode=true
              android.enableR8.optimizedResourceShrinking = true
            android.enableR8.fullMode: false
            """.trimIndent()

        val violations =
            findGradlePropertiesNoR8Violations("gradle.properties", positiveProperties, policyNote)
        assertEquals(
            listOf(
                "gradle.properties:2: configures prohibited R8 Gradle property (android.enableR8). $policyNote",
                "gradle.properties:3: configures prohibited R8 Gradle property (android.enableR8.fullMode). $policyNote",
                "gradle.properties:4: configures prohibited R8 Gradle property (android.enableR8.optimizedResourceShrinking). $policyNote",
                "gradle.properties:5: configures prohibited R8 Gradle property (android.enableR8.fullMode). $policyNote",
            ),
            violations,
        )

        val negativeProperties =
            """
            # android.enableR8.fullMode=true
              # android.enableR8=true
            ! android.enableR8.optimizedResourceShrinking=true
              !android.enableR8.fullMode=false
            org.gradle.parallel=true
            android.useAndroidX=true
            """.trimIndent()
        assertEquals(
            emptyList<String>(),
            findGradlePropertiesNoR8Violations("gradle.properties", negativeProperties, policyNote),
        )
    }

    private fun extractBalancedBlock(source: String, headerPattern: Regex): String? {
        val match = headerPattern.find(source) ?: return null
        val block = StringBuilder()
        var depth = 0
        var started = false
        for (i in match.range.last until source.length) {
            val ch = source[i]
            if (!started) {
                if (ch == '{') {
                    started = true
                    depth = 1
                }
                continue
            }
            when (ch) {
                '{' -> {
                    depth++
                    block.append(ch)
                }

                '}' -> {
                    depth--
                    if (depth == 0) {
                        return block.toString()
                    }
                    block.append(ch)
                }

                else -> block.append(ch)
            }
        }
        return null
    }

    @Test
    fun externalDebugKeystoreIsOptionalIsolatedFromReleaseAndOutsideRepo() {
        val root = repoRoot()
        val signingPluginSource = stripGradleComments(buildLogicSource(root, "AndroidSigningPlugin.kt"))
        val coreModulePaths = listOf("app/build.gradle.kts", "macrobenchmark/build.gradle.kts")
        val wearModulePath = "wear/build.gradle.kts"
        val scriptsByPath =
            coreModulePaths.associateWith { relPath ->
                val file = File(root, relPath)
                assertTrue("$relPath must exist", file.isFile)
                stripGradleComments(Files.readString(file.toPath()))
            }
        for (prop in listOf(
            "DEBUG_KEYSTORE_PATH",
            "DEBUG_KEYSTORE_PASSWORD",
            "DEBUG_KEY_ALIAS",
            "DEBUG_KEY_PASSWORD",
        )) {
            assertTrue(
                "AndroidSigningPlugin.kt must read optional $prop",
                Regex(Regex.escape("\"$prop\"")).find(signingPluginSource) != null,
            )
        }
        for (prop in listOf(
            "RELEASE_KEYSTORE_PATH",
            "RELEASE_STORE_PASSWORD",
            "RELEASE_KEY_ALIAS",
            "RELEASE_KEY_PASSWORD",
        )) {
            assertTrue(
                "AndroidSigningPlugin.kt must read optional $prop",
                Regex(Regex.escape("\"$prop\"")).find(signingPluginSource) != null,
            )
        }
        assertTrue(
            "AndroidSigningPlugin.kt must read debug signing via configuration-cache-safe providers",
            Regex("""providers\.gradleProperty""").find(signingPluginSource) != null &&
                Regex("""providers\.environmentVariable""").find(signingPluginSource) != null,
        )
        assertTrue(
            "AndroidSigningPlugin.kt must reject debug keystore paths inside the repository tree",
            Regex("""startsWith\(repoRootCanonical\)""").find(signingPluginSource) != null,
        )
        assertTrue(
            "AndroidSigningPlugin.kt must fail fast on partial debug signing configuration",
            Regex("""Partial external debug signing configuration""").find(signingPluginSource) != null,
        )
        assertTrue(
            "AndroidSigningPlugin.kt must enforce -PrequireReleaseSigning=true fail-closed validation",
            Regex("""requireReleaseSigning""").find(signingPluginSource) != null,
        )

        fun assertNoRepoLocalDebugKeystore(path: String, script: String) {
            assertTrue(
                "$path must not retain a repo-local debug.keystore fallback",
                Regex("""localDebugKeystore""").find(script) == null &&
                    Regex("""file\("debug\.keystore"\)""").find(script) == null &&
                    Regex(""""androiddebugkey"""").find(script) == null,
            )
        }

        fun assertModuleDebugSigningWiring(path: String, script: String) {
            assertTrue(
                "$path must apply linkpoint.android-signing convention plugin",
                Regex("""id\("linkpoint\.android-signing"\)""").find(script) != null,
            )
            assertTrue(
                "$path must wire shared DEBUG_KEYSTORE_* signingConfigs via linkpointSigning.debug",
                Regex("""linkpointSigning\.debug\?\.let""").find(script) != null &&
                    Regex("""getByName\("debug"\)""").find(script) != null,
            )
        }

        fun assertReleaseSigningIsolation(releaseModule: String, script: String) {
            assertTrue(
                "$releaseModule must conditionally wire release signingConfig only when linkpointSigning.release is set",
                Regex("""linkpointSigning\.release\?\.let""").find(script) != null &&
                    Regex("""create\("release"\)""").find(script) != null &&
                    Regex("""signingConfig\s*=\s*signingConfigs\.getByName\("release"\)""").find(script) != null,
            )
            val buildTypesBlock = extractBalancedBlock(script, Regex("""\bbuildTypes\s*\{"""))
            assertTrue("$releaseModule must declare a buildTypes block", buildTypesBlock != null)
            val releaseBlock = extractBalancedBlock(buildTypesBlock!!, Regex("""\brelease\s*\{"""))
            assertTrue("$releaseModule must declare a release buildType block", releaseBlock != null)
            assertTrue(
                "$releaseModule release buildType must never reference debug signingConfig",
                Regex("""signingConfigs\.getByName\("debug"\)""").find(releaseBlock!!) == null,
            )
            assertTrue(
                "$releaseModule release buildType must bind release signingConfig conditionally",
                Regex("""if\s*\(linkpointSigning\.hasReleaseSigning\)\s*\{\s*signingConfig\s*=\s*signingConfigs\.getByName\("release"\)""").find(releaseBlock) != null,
            )
        }

        assertNoRepoLocalDebugKeystore("AndroidSigningPlugin.kt", signingPluginSource)
        for ((path, script) in scriptsByPath) {
            assertNoRepoLocalDebugKeystore(path, script)
        }
        for (path in coreModulePaths) {
            assertModuleDebugSigningWiring(path, scriptsByPath.getValue(path))
        }
        assertReleaseSigningIsolation("app/build.gradle.kts", scriptsByPath.getValue("app/build.gradle.kts"))

        val wearBuildFile = File(root, wearModulePath)
        Assume.assumeTrue(
            "Full repository checkout required for wear/build.gradle.kts signing verification",
            !isExplicitSlimExport(root),
        )
        val wearScript = stripGradleComments(Files.readString(wearBuildFile.toPath()))
        assertNoRepoLocalDebugKeystore(wearModulePath, wearScript)
        assertModuleDebugSigningWiring(wearModulePath, wearScript)
        assertReleaseSigningIsolation(wearModulePath, wearScript)
    }

    @Test
    fun debugAbiFiltersAreConfigurableReleaseAbisStayArmAndCmakeGatesO3() {
        val root = repoRoot()
        val appBuild = stripGradleComments(Files.readString(File(root, "app/build.gradle.kts").toPath()))
        assertTrue(
            "app/build.gradle.kts must support linkpoint.debugAbis",
            Regex("""providers\.gradleProperty\("linkpoint\.debugAbis"\)""").find(appBuild) != null,
        )
        assertTrue(
            "app/build.gradle.kts must default debug abiFilters to single-ABI arm64-v8a",
            Regex("""val debugAbis =[\s\S]*?if \(injectedBuildAbi == null\) \{\s*listOf\("arm64-v8a"\)\s*\}""").find(appBuild) != null &&
                Regex("""abiFilters\s*\+=\s*debugAbis""").find(appBuild) != null,
        )
        assertTrue(
            "release buildType must keep arm64-v8a and armeabi-v7a ABI filters intact",
            Regex("""abiFilters \+= listOf\("arm64-v8a", "armeabi-v7a"\)""").find(appBuild) != null,
        )
        val cmake = Files.readString(File(root, "app/src/main/cpp/CMakeLists.txt").toPath())
        assertTrue(
            "CMakeLists.txt must gate -O3 behind Release/RelWithDebInfo generator expressions",
            Regex(Regex.escape("\$<\$<CONFIG:Release>:-O3>")).find(cmake) != null &&
                Regex(Regex.escape("\$<\$<CONFIG:Debug>:-O1>")).find(cmake) != null,
        )
        assertTrue(
            "CMakeLists.txt must not pass unconditional -O3 outside generator expressions",
            Regex("""(?<![:>])-O3\b""").find(cmake) == null,
        )
        val reusableVerifyFile = File(root, ".github/workflows/reusable-verify.yml")
        Assume.assumeTrue(
            "Full repository checkout required for .github/workflows/reusable-verify.yml verification",
            !isExplicitSlimExport(root),
        )
        val reusableVerify = Files.readString(reusableVerifyFile.toPath())
        assertTrue(
            "reusable-verify.yml app-instrumentation must scope debug ABIs to x86_64",
            Regex("""-Plinkpoint\.debugAbis=x86_64""").find(reusableVerify) != null,
        )
    }

    @Test
    fun testWorkerMaxParallelForksAreCapped() {
        val root = repoRoot()
        val testConfigHelpers = buildLogicSource(root, "TestConfigHelpers.kt")
        assertTrue(
            "build-logic TestConfigHelpers.kt must default globalProp to linkpoint.maxTestForks and cap via coerceIn(1, defaultCap)",
            Regex("""globalProp:\s*String\s*=\s*"linkpoint\.maxTestForks"""").find(testConfigHelpers) != null &&
                Regex("""coerceIn\(1, defaultCap\)""").find(testConfigHelpers) != null,
        )
        for (rel in listOf("app/build.gradle.kts", "core/build.gradle.kts", "mockgrid/build.gradle.kts")) {
            val script = stripGradleComments(Files.readString(File(root, rel).toPath()))
            val hasInlineCap =
                Regex(""""linkpoint\.maxTestForks"""").find(script) != null &&
                    Regex("""coerceIn\(1, defaultCap\)""").find(script) != null
            val usesBuildLogicCap =
                Regex("""resolveConfiguredMaxTestForks\(""").find(script) != null &&
                    Regex("""configureAdaptiveMaxParallelForks\(""").find(script) != null
            assertTrue(
                "$rel must cap maxParallelForks via linkpoint.maxTestForks",
                hasInlineCap || usesBuildLogicCap,
            )
        }
    }

    @Test
    fun debugBuildConfiguresAbiFiltersConditionalKeystoreAndBalancedJvmHeaps() {
        val root = repoRoot()
        val appBuild = Files.readString(File(root, "app/build.gradle.kts").toPath())
        assertTrue(
            "app/build.gradle.kts must support -Plinkpoint.debugAbis override for debug native CMake builds",
            Regex("""gradleProperty\("linkpoint\.debugAbis"\)""").find(appBuild) != null,
        )
        assertTrue(
            "app/build.gradle.kts must default debug abiFilters to single-ABI arm64-v8a",
            Regex("""val debugAbis =[\s\S]*?if \(injectedBuildAbi == null\) \{\s*listOf\("arm64-v8a"\)\s*\}""").find(appBuild) != null &&
                Regex("""abiFilters\s*\+=\s*debugAbis""").find(appBuild) != null,
        )
        assertTrue(
            "app/build.gradle.kts must preserve ARM release abiFilters",
            Regex("""abiFilters\s*\+=\s*listOf\("arm64-v8a",\s*"armeabi-v7a"\)""").find(appBuild) != null,
        )
        val appBuildStripped = stripGradleComments(appBuild)
        assertTrue(
            "app/build.gradle.kts must delegate signing to linkpoint.android-signing without any repo-local debug.keystore fallback",
            Regex("""id\("linkpoint\.android-signing"\)""").find(appBuildStripped) != null &&
                Regex("""localDebugKeystore""").find(appBuildStripped) == null &&
                Regex("""file\("debug\.keystore"\)""").find(appBuildStripped) == null &&
                Regex(""""androiddebugkey"""").find(appBuildStripped) == null,
        )

        val gradleProps = Files.readString(File(root, "gradle.properties").toPath())
        val gradleXmxMatch = Regex("""(?m)^org\.gradle\.jvmargs=.*?-Xmx(\d+)([mMgG])\b""").find(gradleProps)
        val kotlinXmxMatch = Regex("""(?m)^kotlin\.daemon\.jvmargs=.*?-Xmx(\d+)([mMgG])\b""").find(gradleProps)
        assertTrue("gradle.properties must configure org.gradle.jvmargs -Xmx", gradleXmxMatch != null)
        assertTrue("gradle.properties must configure kotlin.daemon.jvmargs -Xmx", kotlinXmxMatch != null)

        fun toMegabytes(match: MatchResult): Int {
            val amount = match.groupValues[1].toInt()
            return if (match.groupValues[2].equals("g", ignoreCase = true)) amount * 1024 else amount
        }

        val gradleMb = toMegabytes(gradleXmxMatch!!)
        val kotlinMb = toMegabytes(kotlinXmxMatch!!)
        assertTrue(
            "Kotlin daemon -Xmx ($kotlinMb MB) must be 4096 MB for bounded Kotlin daemon heap budget",
            kotlinMb == 4096,
        )

        val exportScriptFile = File(root, "tools/ci/export_sync_branches.py")
        Assume.assumeTrue(
            "Full repository checkout required for main >= 5120 MB heap and export_sync_branches.py verification",
            !isExplicitSlimExport(root),
        )
        assertTrue(
            "main Gradle daemon -Xmx ($gradleMb MB) must be >= 5120 MB so Android Lint does not OOM in CI",
            gradleMb >= 5120,
        )

        val exportScript = Files.readString(exportScriptFile.toPath())
        assertTrue(
            "tools/ci/export_sync_branches.py must tune import-build org.gradle.jvmargs down to -Xmx2560m",
            Regex("""IMPORT_BUILD_GRADLE_XMX\s*=\s*"-Xmx2560m"""").find(exportScript) != null &&
                Regex("""_tune_import_build_gradle_properties\(import_dir\)""").find(exportScript) != null,
        )
    }

    @Test
    fun appUnitTestTimeoutDefaultsToFifteenMinutesAndSupportsGradlePropertyOverride() {
        val root = repoRoot()
        val appBuild = stripGradleComments(Files.readString(File(root, "app/build.gradle.kts").toPath()))
        val testConfigHelpers = buildLogicSource(root, "TestConfigHelpers.kt")
        val hasInlineOverride =
            Regex("""providers\.gradleProperty\("linkpoint\.unitTestTimeoutMinutes"\)""").find(appBuild) != null
        val usesBuildLogicOverride =
            Regex("""resolveConfiguredUnitTestTimeoutMinutes\(""").find(appBuild) != null &&
                Regex("""providers\.gradleProperty\("linkpoint\.unitTestTimeoutMinutes"\)""").find(testConfigHelpers) != null
        assertTrue(
            "app/build.gradle.kts must support -Plinkpoint.unitTestTimeoutMinutes override",
            hasInlineOverride || usesBuildLogicOverride,
        )
        assertTrue(
            "app/build.gradle.kts must default unit test timeout to 15 minutes",
            (
                Regex("""defaultMinutes:\s*Long\s*=\s*15L""").find(appBuild) != null ||
                    Regex("""resolveConfiguredUnitTestTimeoutMinutes\(\s*providers\s*,\s*defaultMinutes\s*=\s*15L\s*\)""").find(appBuild) != null
                ) &&
                Regex("""test\.timeout\.set\(Duration\.ofMinutes\(appUnitTestTimeoutMinutes\)\)""").find(appBuild) != null,
        )
    }

    @Test
    fun coreUnitTestTimeoutDefaultsToFifteenMinutesAndSupportsGradlePropertyOverride() {
        val root = repoRoot()
        val coreBuild = stripGradleComments(Files.readString(File(root, "core/build.gradle.kts").toPath()))
        val testConfigHelpers = buildLogicSource(root, "TestConfigHelpers.kt")
        assertTrue(
            "core/build.gradle.kts must support -Plinkpoint.unitTestTimeoutMinutes override via build-logic",
            Regex("""resolveConfiguredUnitTestTimeoutMinutes\(""").find(coreBuild) != null &&
                Regex("""providers\.gradleProperty\("linkpoint\.unitTestTimeoutMinutes"\)""").find(testConfigHelpers) != null,
        )
        assertTrue(
            "core/build.gradle.kts must default unit test timeout to 15 minutes",
            Regex("""resolveConfiguredUnitTestTimeoutMinutes\(\s*providers\s*,\s*defaultMinutes\s*=\s*15L\s*\)""").find(coreBuild) != null &&
                Regex("""timeout\.set\(Duration\.ofMinutes\(coreUnitTestTimeoutMinutes\)\)""").find(coreBuild) != null,
        )
    }

    @Test
    fun worldAndMediaAudioOmitUnusedSerializationPlugin() {
        val root = repoRoot()
        val serializableAnnotation = "@" + "Serializable"
        val serializablePattern = Regex("""${Regex.escape(serializableAnnotation)}\b""")
        val serializationPluginPattern = Regex("""libs\.plugins\.kotlin\.serialization\b""")
        val serializationJsonDepPattern = Regex("""libs\.kotlinx\.serialization\.json\b""")

        for (module in listOf("world", "media-audio", "viewer-ui-state", "viewer-contracts", "viewer-host", "app")) {
            val srcDir = File(root, "$module/src")
            assertTrue("$module/src directory must exist", srcDir.isDirectory)
            val kotlinFiles = srcDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
            assertTrue("$module/src must contain Kotlin source files", kotlinFiles.isNotEmpty())
            val hasSerializableAnnotation =
                kotlinFiles.any { file ->
                    serializablePattern.find(stripGradleComments(Files.readString(file.toPath()))) != null
                }
            if (!hasSerializableAnnotation) {
                val buildScript = stripGradleComments(Files.readString(File(root, "$module/build.gradle.kts").toPath()))
                assertTrue(
                    "$module/build.gradle.kts must omit libs.plugins.kotlin.serialization while $module/src has no $serializableAnnotation annotations",
                    serializationPluginPattern.find(buildScript) == null,
                )
                assertTrue(
                    "$module/build.gradle.kts must omit redundant libs.kotlinx.serialization.json (already exposed via api(project(\":core\")))",
                    serializationJsonDepPattern.find(buildScript) == null,
                )
            }
        }
    }

    @Test
    fun emulatorSmokeApkWorkflowVerifiesAllFirstPartyNativeLibraries() {
        val root = repoRoot()
        Assume.assumeTrue(
            "Full repository checkout required for .github/workflows/emulator-smoke-apk.yml verification",
            !isExplicitSlimExport(root),
        )

        val cmakeFile = File(root, "app/src/main/cpp/CMakeLists.txt")
        assertTrue("app/src/main/cpp/CMakeLists.txt must exist", cmakeFile.isFile)
        val cmakeSource = Files.readString(cmakeFile.toPath())
        val expectedSharedLibs =
            Regex("""add_library\(\s*([A-Za-z0-9_]+)\s+SHARED\b""")
                .findAll(cmakeSource)
                .map { "lib${it.groupValues[1]}.so" }
                .toSet()

        assertTrue(
            "CMakeLists.txt must define liblinkpoint_occlusion.so among first-party shared libraries",
            "liblinkpoint_occlusion.so" in expectedSharedLibs,
        )
        assertTrue(
            "CMakeLists.txt must define all 6 expected first-party shared libraries (found $expectedSharedLibs)",
            expectedSharedLibs.size == 6,
        )

        val workflowFile = File(root, ".github/workflows/emulator-smoke-apk.yml")
        assertTrue(".github/workflows/emulator-smoke-apk.yml must exist", workflowFile.isFile)
        val workflowSource = Files.readString(workflowFile.toPath())
        val requiredBlockMatch =
            Regex("""required\s*=\s*\{([^}]*)\}""", RegexOption.DOT_MATCHES_ALL)
                .find(workflowSource)
        assertTrue(
            ".github/workflows/emulator-smoke-apk.yml must define a required x86_64 JNI library set",
            requiredBlockMatch != null,
        )
        val checkedLibs =
            Regex("""['"]([A-Za-z0-9_.-]+\.so)['"]""")
                .findAll(requiredBlockMatch!!.groupValues[1])
                .map { it.groupValues[1] }
                .toSet()

        val missing = (expectedSharedLibs - checkedLibs).sorted()
        assertTrue(
            ".github/workflows/emulator-smoke-apk.yml must verify all first-party CMake shared libraries, missing: $missing",
            missing.isEmpty(),
        )
    }
}
