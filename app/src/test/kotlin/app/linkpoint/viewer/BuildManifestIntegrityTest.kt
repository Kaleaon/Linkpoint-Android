package app.linkpoint.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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
 *    gradle/libs.versions.toml, catalog keys are not duplicated, and the
 *    only defined-but-unused alias is the pinned allowlist below;
 *  - AndroidManifest.xml declares no permission, feature, or component
 *    twice; every ".Component" it names exists as a source file; every
 *    @type/name resource it references resolves in res/;
 *  - no Gradle script excludes sources from a source set (the one
 *    packaging resources.excludes is not a source exclusion), and every
 *    .kt/.java file in the repo lives under a src/<set>/ tree where a
 *    source set compiles it — nothing on disk is silently uncompiled;
 *  - files the build scripts name directly (lint baseline, ProGuard
 *    rules, shared debug keystore, git hook, MockGrid entry points)
 *    exist;
 *  - version/release metadata has one canonical source (cycle 452):
 *    publish.yml stamps versionName 2.0.<run-102>, versionCode
 *    1000 + <run>, tag v2.0.0.<run>; the bot-rewritten README line is
 *    arithmetically consistent with that formula; local-build defaults
 *    and the ViewerIdentity fallback agree and pin no release number.
 */
class BuildManifestIntegrityTest {

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile &&
                File(dir, "gradle/libs.versions.toml").isFile
            ) return dir
            dir = dir.parentFile
        }
        error("repo root (settings.gradle.kts + gradle/libs.versions.toml) not found above user.dir")
    }

    private fun gradleScripts(root: File): List<File> =
        listOf(
            "settings.gradle.kts", "build.gradle.kts",
            "app/build.gradle.kts", "core/build.gradle.kts", "mockgrid/build.gradle.kts",
        ).map { File(root, it) }

    @Test
    fun settingsIncludesEachModuleOnceAndEveryModuleHasABuildScript() {
        val root = repoRoot()
        val settings = File(root, "settings.gradle.kts").readText()
        val included = Regex("""include\(([^)]*)\)""").findAll(settings)
            .flatMap { Regex(""""(:[\w-]+)"""").findAll(it.groupValues[1]).map { m -> m.groupValues[1] } }
            .toList()
        assertTrue("settings must include modules", included.isNotEmpty())
        assertEquals("duplicate module include", included.size, included.toSet().size)
        for (module in included) {
            val dir = File(root, module.removePrefix(":"))
            assertTrue("$module directory missing", dir.isDirectory)
            assertTrue("$module/build.gradle.kts missing", File(dir, "build.gradle.kts").isFile)
        }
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
            val alias = when (section) {
                "libraries" -> key.replace("-", ".")
                "plugins" -> "plugins." + key.replace("-", ".")
                else -> continue
            }
            assertTrue("duplicate catalog key $section.$key", defined.add(alias))
        }
        val referenced = gradleScripts(root)
            .flatMap { Regex("""libs\.([a-zA-Z0-9_.]+)""").findAll(it.readText()).map { m -> m.groupValues[1] } }
            .toSet()
        assertEquals(
            "libs.* references with no catalog definition",
            emptySet<String>(), referenced - defined,
        )
        // Pinned: the one defined-but-unused alias at cycle 450. Using it or
        // removing it must update this list deliberately, not drift silently.
        assertEquals(
            "defined-but-unused catalog aliases changed",
            setOf("androidx.lifecycle.viewmodel.compose"), defined - referenced,
        )
    }

    @Test
    fun manifestDeclaresNothingTwiceAndEveryReferenceResolves() {
        val root = repoRoot()
        val manifest = File(root, "app/src/main/AndroidManifest.xml").readText()
        for (tag in listOf("uses-permission", "uses-feature", "activity", "service", "provider")) {
            val names = Regex("""<$tag[^>]*android:name="([^"]+)"""")
                .findAll(manifest).map { it.groupValues[1] }.toList()
            assertEquals("duplicate <$tag> declaration", names.size, names.toSet().size)
            if (tag in listOf("activity", "service")) {
                for (name in names.filter { it.startsWith(".") }) {
                    val source = File(
                        root,
                        "app/src/main/kotlin/app/linkpoint/viewer/${name.removePrefix(".")}.kt",
                    )
                    assertTrue("manifest component $name has no source file", source.isFile)
                }
            }
        }
        // Resource definitions: file-based (res/<type>*/<name>.*) and
        // value-based (<string|color|style|plurals name="..."> in values*).
        val resDir = File(root, "app/src/main/res")
        val definedRes = mutableSetOf<String>()
        resDir.walkTopDown().filter { it.isFile }.forEach { file ->
            val type = file.parentFile.name.substringBefore("-")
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
        val referencedRes = Regex("""@(\w+)/([\w.]+)""").findAll(manifest)
            .map { "${it.groupValues[1]}/${it.groupValues[2]}" }.toSet()
        assertTrue("manifest must reference resources", referencedRes.isNotEmpty())
        assertEquals(
            "manifest resource references that do not resolve in res/",
            emptySet<String>(), referencedRes - definedRes,
        )
    }

    @Test
    fun noSourceSetExcludesAndEverySourceFileIsInACompiledTree() {
        val root = repoRoot()
        for (script in gradleScripts(root)) {
            val text = script.readText()
            // packaging { resources.excludes } drops META-INF licence files
            // from the APK; it is not a source exclusion and stays allowed.
            val withoutPackaging = text.replace(Regex("""resources\.excludes[^\n]*"""), "")
            assertTrue(
                "${script.name} must not exclude sources",
                !withoutPackaging.contains(".exclude") &&
                    !withoutPackaging.contains("exclude(") &&
                    !withoutPackaging.contains("setExcludes"),
            )
        }
        val skipDirs = setOf(".git", "build", ".gradle")
        val stray = mutableListOf<String>()
        val seenInSourceSet = mutableSetOf<String>()
        root.walkTopDown()
            .onEnter { it.name !in skipDirs }
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .forEach { file ->
                val rel = file.relativeTo(root).path.replace(File.separatorChar, '/')
                val inSourceSet = Regex("""^[\w-]+/src/(main|test|testFixtures)/(kotlin|java)/""")
                    .containsMatchIn(rel)
                if (!inSourceSet) {
                    stray += rel
                } else {
                    // Same package + same file name twice in one source set
                    // is the duplicate-ID shape: one of them shadows the
                    // other. Same name in different packages/modules is fine.
                    val pkg = Regex("""(?m)^package\s+([\w.]+)""")
                        .find(file.readText())?.groupValues?.get(1) ?: ""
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
        // Canonical source: the publish workflow's run-number formula.
        // Changing any leg of it must update the others (and this guard)
        // deliberately — the in-app updater parses the run back out of
        // the tag / versionCode (see UpdateInfo.installedRun).
        val publish = File(root, ".github/workflows/publish.yml").readText()
        assertTrue(
            "publish.yml versionCode formula changed",
            publish.contains("CODE=\$((1000 + RUN_NUMBER))"),
        )
        assertTrue(
            "publish.yml versionName formula changed",
            publish.contains("NAME=\"2.0.\$((RUN_NUMBER - 102))\""),
        )
        assertTrue(
            "publish.yml release tag formula changed",
            publish.contains("tag_name: v2.0.0.\${{ github.run_number }}"),
        )
        assertTrue(
            "publish.yml README updater tag formula changed",
            publish.contains("tag = \"v2.0.0.\" + os.environ[\"RUN_NUMBER\"]"),
        )
        // defaultConfig keeps static local defaults (run 0) so BuildConfig
        // stays cacheable; release builds inject per-run Gradle properties
        // lazily through androidComponents variant outputs.
        val appBuild = File(root, "app/build.gradle.kts").readText()
        assertTrue(
            "app defaultConfig versionCode default changed",
            appBuild.contains("versionCode = 1"),
        )
        assertTrue(
            "app defaultConfig versionName default changed",
            appBuild.contains("versionName = \"2.0.0\""),
        )
        assertTrue(
            "app releaseVersionCode lazy property wiring missing",
            appBuild.contains("providers.gradleProperty(\"linkpointVersionCode\")"),
        )
        assertTrue(
            "app releaseVersionName lazy property wiring missing",
            appBuild.contains("providers.gradleProperty(\"linkpointVersionName\")"),
        )
        assertTrue(
            "app androidComponents release manifest stamping missing",
            appBuild.contains("androidComponents") && appBuild.contains("SingleArtifact.MERGED_MANIFEST"),
        )
        // README is the one static file naming the current release (the
        // publish workflow rewrites it). Pin only the arithmetic, not the
        // number: display v2.0.N must link tag v2.0.0.(N + 102).
        val readme = File(root, "README.md").readText()
        assertTrue("README latest-release markers missing", readme.contains("<!-- LATEST-RELEASE:START -->"))
        assertTrue("README latest-release markers missing", readme.contains("<!-- LATEST-RELEASE:END -->"))
        val releaseLine = Regex(
            """\*\*Current release: \[v2\.0\.(\d+)]\(https://github\.com/Kaleaon/Linkpoint-Android/releases/tag/v2\.0\.0\.(\d+)\)\*\*""",
        ).find(readme)
        assertTrue("README current-release line missing or malformed", releaseLine != null)
        val displayPatch = releaseLine!!.groupValues[1].toInt()
        val tagRun = releaseLine.groupValues[2].toInt()
        assertEquals(
            "README display version and tag run disagree (tag run = display patch + 102)",
            displayPatch + 102, tagRun,
        )
        // No other static file pins a release number: the identity
        // fallback and the Stitch loop manifest carry the local-build
        // defaults, so they cannot go stale on the next publish (the
        // pre-452 2.0.0.27 / 1027 pins did, and screens displayed them).
        val identity = File(
            root, "core/src/main/kotlin/app/linkpoint/core/ViewerIdentity.kt",
        ).readText()
        assertTrue("ViewerIdentity fallback version changed", identity.contains("const val VERSION = BASE_VERSION"))
        assertTrue("ViewerIdentity fallback run changed", identity.contains("const val BUILD_RUN = 0"))
        assertTrue("ViewerIdentity fallback code changed", identity.contains("const val VERSION_CODE = 1"))
        assertTrue(
            "ViewerIdentity must not pin a release number",
            !Regex("""const val \w+ = "2\.0\.0\.\d""").containsMatchIn(identity),
        )
        val loopJson = File(root, ".stitch/loop.json").readText()
        assertTrue("loop.json versionName must be the local default", loopJson.contains("\"versionName\": \"2.0.0\""))
        assertTrue("loop.json versionCode must be the local default", loopJson.contains("\"versionCode\": 1"))
        // Release metadata lives on GitHub Releases (the updater reads
        // releases/latest); there is no update.json to keep in sync.
        assertTrue("unexpected update.json at repo root", !File(root, "update.json").exists())
    }

    @Test
    fun filesNamedDirectlyByBuildScriptsExist() {
        val root = repoRoot()
        for (rel in listOf(
            "app/lint-baseline.xml",
            "app/proguard-rules.pro",
            "debug.keystore",
            ".githooks/pre-commit",
            "mockgrid/src/main/kotlin/MockGridMain.kt",
            "mockgrid/src/main/kotlin/OarBuilderMain.kt",
        )) {
            assertTrue("$rel named by a build script but missing", File(root, rel).isFile)
        }
    }
}
