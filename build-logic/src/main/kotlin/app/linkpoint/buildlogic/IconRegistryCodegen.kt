package app.linkpoint.buildlogic

import groovy.json.JsonSlurper
import org.gradle.api.GradleException
import java.io.File

object IconRegistryCodegen {
    data class ParsedIcon(
        val key: String,
        val semanticRole: String,
        val objectName: String,
        val propertyName: String,
        val materialFamily: String,
        val materialName: String,
        val mirrorInRtl: Boolean,
        val autoMirrored: Boolean,
    )

    private val roleObjectNames =
        mapOf(
            "action" to "Action",
            "avatar" to "Avatar",
            "communication" to "Comms",
            "inventory" to "Inventory",
            "layout" to "Layout",
            "media" to "Media",
            "navigation" to "Nav",
            "status" to "Status",
            "system" to "System",
            "world" to "World",
        )

    private val allowedFamilies = setOf("Filled", "AutoMirrored.Filled")

    private val coreAutoMirroredFilledIcons =
        setOf(
            "ArrowBack",
            "ArrowForward",
            "ExitToApp",
            "KeyboardArrowLeft",
            "KeyboardArrowRight",
            "List",
            "Send",
        )

    private val coreFilledIcons =
        setOf(
            "AccountBox",
            "AccountCircle",
            "Add",
            "AddCircle",
            "ArrowBack",
            "ArrowDropDown",
            "ArrowForward",
            "Build",
            "Call",
            "Check",
            "CheckCircle",
            "Clear",
            "Close",
            "Create",
            "DateRange",
            "Delete",
            "Done",
            "Edit",
            "Email",
            "ExitToApp",
            "Face",
            "Favorite",
            "FavoriteBorder",
            "Home",
            "Info",
            "KeyboardArrowDown",
            "KeyboardArrowLeft",
            "KeyboardArrowRight",
            "KeyboardArrowUp",
            "List",
            "LocationOn",
            "Lock",
            "MailOutline",
            "Menu",
            "MoreVert",
            "Notifications",
            "Person",
            "Phone",
            "Place",
            "PlayArrow",
            "Refresh",
            "Search",
            "Send",
            "Settings",
            "Share",
            "ShoppingCart",
            "Star",
            "ThumbUp",
            "Warning",
        )

    private val gitShaRegex = Regex("^[0-9a-f]{40}$")
    private val contentHashRegex = Regex("^sha256:[0-9a-f]{64}$")

    @Suppress("UNCHECKED_CAST")
    fun verifyProvenance(
        iconRegistryFile: File,
        upstreamDesignRepoDir: File? = null,
        verifyUpstreamRemote: Boolean = false,
        requireDesignHead: Boolean = false,
    ) {
        if (!iconRegistryFile.isFile) {
            throw GradleException(
                "Missing required icon-registry.v1.json at ${iconRegistryFile.path}. " +
                    "Sync docs/icon-registry.v1.json from linkpoint-design.",
            )
        }
        val parsed =
            try {
                JsonSlurper().parse(iconRegistryFile) as? Map<String, Any?>
            } catch (e: Exception) {
                throw GradleException(
                    "Failed to parse icon-registry.v1.json at ${iconRegistryFile.path}: ${e.message}",
                    e,
                )
            }
                ?: throw GradleException("icon-registry.v1.json root must be a JSON object.")

        val errors = mutableListOf<String>()
        val sourceCommit = parsed["sourceCommit"] as? String
        if (sourceCommit == null || !gitShaRegex.matches(sourceCommit)) {
            errors += "sourceCommit must be a 40-character lowercase hex Git SHA (found '$sourceCommit')"
        }

        val declaredHash = parsed["contentHash"] as? String
        val declaredSourceHash = parsed["sourceContentHash"] as? String
        val expectedHash = SkinContractsVerifier.computeContentHash(parsed)

        if (declaredHash == null || !contentHashRegex.matches(declaredHash)) {
            errors += "contentHash must match 'sha256:<64 hex chars>' (found '$declaredHash')"
        } else if (declaredHash != expectedHash) {
            errors +=
                "contentHash mismatch: declared '$declaredHash' does not match computed '$expectedHash'. " +
                "Do not hand-edit icon-registry.v1.json without updating linkpoint-design/docs/icon-registry.v1.json first " +
                "and re-syncing sourceCommit, contentHash, and sourceContentHash."
        }

        if (declaredSourceHash == null || !contentHashRegex.matches(declaredSourceHash)) {
            errors += "sourceContentHash must match 'sha256:<64 hex chars>' (found '$declaredSourceHash')"
        } else if (declaredSourceHash != expectedHash) {
            errors +=
                "sourceContentHash mismatch: declared '$declaredSourceHash' does not match computed payload '$expectedHash'. " +
                "Update linkpoint-design/docs/icon-registry.v1.json first and re-sync sourceCommit, contentHash, and sourceContentHash."
        }

        if (
            (upstreamDesignRepoDir != null || verifyUpstreamRemote) &&
            sourceCommit != null &&
            gitShaRegex.matches(sourceCommit) &&
            declaredSourceHash != null &&
            contentHashRegex.matches(declaredSourceHash)
        ) {
            SkinContractsVerifier.verifyUpstreamDesignProvenance(
                repoRelativePath = "docs/icon-registry.v1.json",
                sourceCommit = sourceCommit,
                declaredSourceHash = declaredSourceHash,
                upstreamDesignRepoDir = upstreamDesignRepoDir,
                verifyUpstreamRemote = verifyUpstreamRemote,
                requireDesignHead = requireDesignHead,
                errors = errors,
            )
        }

        if (errors.isNotEmpty()) {
            throw GradleException(
                "icon-registry.v1.json provenance verification failed:\n" +
                    errors.joinToString("\n") { " - $it" } +
                    "\nSync docs/icon-registry.v1.json from linkpoint-design.",
            )
        }
    }

    private fun toPascalCase(slug: String): String = slug
        .split('_')
        .filter { it.isNotEmpty() }
        .joinToString("") { part ->
            part.replaceFirstChar { ch -> ch.uppercaseChar() }
        }

    @Suppress("UNCHECKED_CAST")
    fun validateAndParse(iconRegistryFile: File): List<ParsedIcon> {
        if (!iconRegistryFile.isFile) {
            throw GradleException(
                "Missing icon registry snapshot '${iconRegistryFile.path}'.",
            )
        }
        val parsed =
            JsonSlurper().parse(iconRegistryFile) as? Map<String, Any?>
                ?: throw GradleException(
                    "Invalid JSON root in '${iconRegistryFile.path}' (expected object).",
                )
        val rawSchemaVersion = parsed["schemaVersion"]
        val schemaVersion =
            when (rawSchemaVersion) {
                is Int -> rawSchemaVersion
                is Long -> rawSchemaVersion.toInt()
                else -> null
            }
        if (schemaVersion != 1) {
            throw GradleException(
                "Unsupported icon-registry.v1.json schemaVersion '$rawSchemaVersion' (expected 1).",
            )
        }
        val rawIcons =
            parsed["icons"] as? List<Map<String, Any?>>
                ?: throw GradleException(
                    "Missing or invalid 'icons' array in icon-registry.v1.json.",
                )
        if (rawIcons.isEmpty()) {
            throw GradleException("icon-registry.v1.json 'icons' array must not be empty.")
        }

        val errors = mutableListOf<String>()
        val seenKeys = mutableSetOf<String>()
        val seenProperties = mutableMapOf<Pair<String, String>, String>()
        val result = mutableListOf<ParsedIcon>()

        for ((index, entry) in rawIcons.withIndex()) {
            val key = (entry["key"] as? String)?.trim().orEmpty()
            if (key.isEmpty() || '.' !in key) {
                errors += "icons[$index]: missing or malformed 'key' ('$key')"
                continue
            }
            if (!seenKeys.add(key)) {
                errors += "icons[$index]: duplicate icon key '$key'"
                continue
            }
            val role = (entry["semanticRole"] as? String)?.trim().orEmpty()
            val objectName = roleObjectNames[role]
            if (objectName == null) {
                errors += "icons[$index] ('$key'): unknown semanticRole '$role' (allowed: ${roleObjectNames.keys.sorted()})"
                continue
            }
            val slug = key.substringAfter('.')
            val propertyName = toPascalCase(slug)
            if (propertyName.isEmpty() || !propertyName[0].isLetter()) {
                errors += "icons[$index] ('$key'): derived Kotlin property name '$propertyName' is invalid"
                continue
            }
            val priorKey = seenProperties.put(objectName to propertyName, key)
            if (priorKey != null) {
                errors += "icons[$index] ('$key'): collides with '$priorKey' at LinkpointIcons.$objectName.$propertyName"
                continue
            }

            val strokeGuidance = entry["strokeGuidance"] as? Map<String, Any?>
            val mirrorInRtl = strokeGuidance?.get("mirrorInRtl") as? Boolean
            if (mirrorInRtl == null) {
                errors += "icons[$index] ('$key'): missing boolean strokeGuidance.mirrorInRtl"
                continue
            }

            val androidMaterial = entry["androidMaterial"] as? Map<String, Any?>
            val materialFamily = (androidMaterial?.get("family") as? String)?.trim().orEmpty()
            val materialName = (androidMaterial?.get("name") as? String)?.trim().orEmpty()
            val autoMirrored = androidMaterial?.get("autoMirrored") as? Boolean
            if (materialFamily !in allowedFamilies) {
                errors += "icons[$index] ('$key'): unsupported androidMaterial.family '$materialFamily' (allowed: $allowedFamilies)"
                continue
            }
            if (materialName.isEmpty() || !materialName[0].isLetter()) {
                errors += "icons[$index] ('$key'): missing or invalid androidMaterial.name '$materialName'"
                continue
            }
            if (autoMirrored == null) {
                errors += "icons[$index] ('$key'): missing boolean androidMaterial.autoMirrored"
                continue
            }
            if (mirrorInRtl && (!autoMirrored || materialFamily != "AutoMirrored.Filled")) {
                errors +=
                    "icons[$index] ('$key'): strokeGuidance.mirrorInRtl=true requires " +
                    "androidMaterial.family='AutoMirrored.Filled' and autoMirrored=true " +
                    "(got family='$materialFamily', autoMirrored=$autoMirrored, name='$materialName')"
                continue
            }
            if (!mirrorInRtl && (autoMirrored || materialFamily == "AutoMirrored.Filled")) {
                errors +=
                    "icons[$index] ('$key'): strokeGuidance.mirrorInRtl=false conflicts with " +
                    "androidMaterial.family='$materialFamily', autoMirrored=$autoMirrored"
                continue
            }

            result +=
                ParsedIcon(
                    key = key,
                    semanticRole = role,
                    objectName = objectName,
                    propertyName = propertyName,
                    materialFamily = materialFamily,
                    materialName = materialName,
                    mirrorInRtl = mirrorInRtl,
                    autoMirrored = autoMirrored,
                )
        }

        if (errors.isNotEmpty()) {
            throw GradleException(
                "icon-registry.v1.json validation failed:\n" + errors.joinToString("\n") { " - $it" },
            )
        }
        return result
    }

    fun render(iconRegistryFile: File): String {
        val icons = validateAndParse(iconRegistryFile)
        val imports = sortedSetOf<String>()
        imports += "androidx.compose.material.icons.Icons"
        imports += "androidx.compose.ui.graphics.vector.ImageVector"
        for (icon in icons) {
            val isCoreIcon =
                if (icon.materialFamily == "AutoMirrored.Filled") {
                    icon.materialName in coreAutoMirroredFilledIcons
                } else {
                    icon.materialName in coreFilledIcons
                }
            val basePkg =
                if (isCoreIcon) {
                    "androidx.compose.material.icons"
                } else {
                    "app.linkpoint.viewer.theme.icons"
                }
            val familyPkg =
                if (icon.materialFamily == "AutoMirrored.Filled") {
                    "automirrored.filled"
                } else {
                    "filled"
                }
            imports += "$basePkg.$familyPkg.${icon.materialName}"
        }

        val grouped =
            icons
                .groupBy { it.objectName }
                .toSortedMap()

        return buildString {
            appendLine(
                "// AUTO-GENERATED by :app:generateDesignTokens from " +
                    "app/src/main/design-tokens/icon-registry.v1.json.",
            )
            appendLine("// Do not edit by hand. Run `./gradlew :app:generateDesignTokens` to regenerate.")
            appendLine("package app.linkpoint.viewer.theme")
            appendLine()
            for (imp in imports) {
                appendLine("import $imp")
            }
            appendLine()
            appendLine(
                "/** Immutable canonical icon registry generated from linkpoint-design icon-registry.v1.json. */",
            )
            appendLine("object LinkpointIcons {")
            appendLine("    const val ICON_COUNT: Int = ${icons.size}")
            appendLine()
            val groupEntries = grouped.entries.toList()
            for ((groupIndex, entry) in groupEntries.withIndex()) {
                val (objectName, groupIcons) = entry
                appendLine("    object $objectName {")
                for (icon in groupIcons.sortedBy { it.propertyName }) {
                    appendLine("        val ${icon.propertyName}: ImageVector")
                    appendLine("            get() = Icons.${icon.materialFamily}.${icon.materialName}")
                }
                appendLine("    }")
                if (groupIndex < groupEntries.lastIndex) {
                    appendLine()
                }
            }
            appendLine("}")
        }
    }
}
