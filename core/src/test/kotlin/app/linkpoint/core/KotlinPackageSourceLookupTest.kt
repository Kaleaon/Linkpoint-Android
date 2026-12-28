package app.linkpoint.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class KotlinPackageSourceLookupTest {

    @Test
    fun `readPackageSource reads all files in package directory regardless of filename splits`() {
        val root = Files.createTempDirectory("pkg_lookup_test").toFile()
        try {
            File(root, "settings.gradle.kts").writeText("// root\n")
            val pkgDir = File(root, "app/src/main/kotlin/app/linkpoint/sample")
            assertTrue(pkgDir.mkdirs())
            File(pkgDir, "PartA.kt").writeText("package app.linkpoint.sample\nfun alpha() = 1\n")
            File(pkgDir, "PartB.kt").writeText("package app.linkpoint.sample\nfun beta() = 2\n")

            KotlinPackageSourceLookup.clearCache()
            val combined = KotlinPackageSourceLookup.readPackageSource(
                moduleDir = "app",
                packageName = "app.linkpoint.sample",
                repoRoot = root,
            )
            assertTrue(combined.contains("fun alpha() = 1"))
            assertTrue(combined.contains("fun beta() = 2"))
        } finally {
            KotlinPackageSourceLookup.clearCache()
            val _ = root.deleteRecursively()
        }
    }

    @Test
    fun `readSymbolSource and readDeclarationBlock locate symbols across split files and ignore comments`() {
        val root = Files.createTempDirectory("sym_lookup_test").toFile()
        try {
            File(root, "settings.gradle.kts").writeText("// root\n")
            val pkgDir = File(root, "app/src/main/kotlin/app/linkpoint/sample")
            assertTrue(pkgDir.mkdirs())
            File(pkgDir, "Noise.kt").writeText(
                """
                package app.linkpoint.sample
                // fun TargetWidget() { not real }
                val doc = "fun TargetWidget() { inside string }"
                fun OtherWidget() {
                    val x = 1
                }
                """.trimIndent(),
            )
            File(pkgDir, "Extracted.kt").writeText(
                """
                package app.linkpoint.sample
                fun TargetWidget(flag: Boolean) {
                    val braceInString = "}"
                    if (flag) {
                        println("ok")
                    }
                }
                fun NeighborWidget() {
                    println("neighbor")
                }
                """.trimIndent(),
            )

            KotlinPackageSourceLookup.clearCache()
            val symbolFile = KotlinPackageSourceLookup.readSymbolSource(
                moduleDir = "app",
                packageName = "app.linkpoint.sample",
                symbolName = "TargetWidget",
                repoRoot = root,
            )
            assertTrue(symbolFile.contains("fun TargetWidget(flag: Boolean)"))
            assertFalse(symbolFile.contains("fun OtherWidget()"))

            val block = KotlinPackageSourceLookup.readDeclarationBlock(
                moduleDir = "app",
                packageName = "app.linkpoint.sample",
                symbolName = "TargetWidget",
                repoRoot = root,
            )
            assertTrue(block.contains("println(\"ok\")"))
            assertFalse(block.contains("NeighborWidget"))
        } finally {
            KotlinPackageSourceLookup.clearCache()
            val _ = root.deleteRecursively()
        }
    }

    @Test
    fun `readSymbolSource does not match extension receiver declarations`() {
        val root = Files.createTempDirectory("ext_lookup_test").toFile()
        try {
            File(root, "settings.gradle.kts").writeText("// root\n")
            val pkgDir = File(root, "viewer-data/src/main/kotlin/app/linkpoint/sample")
            assertTrue(pkgDir.mkdirs())
            File(pkgDir, "SampleHolder.kt").writeText("package app.linkpoint.sample\nclass SampleHolder\n")
            File(pkgDir, "SampleHolderExtensions.kt").writeText(
                """
                package app.linkpoint.sample
                var SampleHolder.extraFlag: Boolean
                    get() = false
                    set(_) = Unit
                """.trimIndent(),
            )

            KotlinPackageSourceLookup.clearCache()
            val holderSource = KotlinPackageSourceLookup.readSymbolSource(
                moduleDir = "viewer-data",
                packageName = "app.linkpoint.sample",
                symbolName = "SampleHolder",
                repoRoot = root,
            )
            assertTrue(holderSource.contains("class SampleHolder"))
            assertFalse(holderSource.contains("extraFlag"))
        } finally {
            KotlinPackageSourceLookup.clearCache()
            val _ = root.deleteRecursively()
        }
    }

    @Test
    fun `readPackageSource caches the joined source until clearCache`() {
        val root = Files.createTempDirectory("pkg_cache_test").toFile()
        try {
            File(root, "settings.gradle.kts").writeText("// root\n")
            val pkgDir = File(root, "app/src/main/kotlin/app/linkpoint/sample")
            assertTrue(pkgDir.mkdirs())
            val part = File(pkgDir, "PartA.kt")
            part.writeText("package app.linkpoint.sample\nfun alpha() = 1\n")

            KotlinPackageSourceLookup.clearCache()
            val first = KotlinPackageSourceLookup.readPackageSource(
                moduleDir = "app",
                packageName = "app.linkpoint.sample",
                repoRoot = root,
            )
            val second = KotlinPackageSourceLookup.readPackageSource(
                moduleDir = "app",
                packageName = "app.linkpoint.sample",
                repoRoot = root,
            )
            // Same instance: the joined package string is cached, not
            // re-allocated on every contract-test call.
            assertSame(first, second)

            part.writeText("package app.linkpoint.sample\nfun alpha() = 2\n")
            KotlinPackageSourceLookup.clearCache()
            val refreshed = KotlinPackageSourceLookup.readPackageSource(
                moduleDir = "app",
                packageName = "app.linkpoint.sample",
                repoRoot = root,
            )
            assertTrue(refreshed.contains("fun alpha() = 2"))
        } finally {
            KotlinPackageSourceLookup.clearCache()
            val _ = root.deleteRecursively()
        }
    }
}
