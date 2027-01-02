import java.util.Locale
import java.util.UUID

internal fun buildTerseMotionScript(terseUpdateIntervalMs: Long): ByteArray {
    val intervalSec = "%.3f".format(Locale.ROOT, terseUpdateIntervalMs.coerceAtLeast(50L) / 1000.0)
    val lsl =
        """
        integer gStep = 0;
        default
        {
            state_entry()
            {
                llSetTimerEvent($intervalSec);
            }

            on_rez(integer start_param)
            {
                llSetTimerEvent($intervalSec);
            }

            timer()
            {
                gStep = (gStep + 1) % 360;
                llSetLinkPrimitiveParamsFast(LINK_THIS, [PRIM_ROT_LOCAL, llEuler2Rot(<0.0, 0.0, (float)gStep * 0.0872665>)]);
            }
        }
        """.trimIndent() + "\n"
    return lsl.toByteArray(Charsets.UTF_8)
}

internal fun buildTaskInventoryScriptXml(
    primUuid: UUID,
    scriptAssetId: UUID,
    scriptItemId: UUID,
    ownerId: UUID,
    creationDateSeconds: Long,
): String {
    val nullGuid = "<Guid>${UUID(0, 0)}</Guid>"
    val ownerGuid = "<Guid>$ownerId</Guid>"
    val primGuid = "<Guid>$primUuid</Guid>"
    val itemGuid = "<Guid>$scriptItemId</Guid>"
    return buildString {
        append("<TaskInventory><TaskInventoryItem>")
        append("<AssetID><Guid>$scriptAssetId</Guid></AssetID>")
        append("<BasePermissions>2147483647</BasePermissions>")
        append("<CreationDate>$creationDateSeconds</CreationDate>")
        append("<CreatorID>$ownerGuid</CreatorID>")
        append("<Description>Deterministic terse-update motion driver</Description>")
        append("<EveryonePermissions>2147483647</EveryonePermissions>")
        append("<Flags>0</Flags>")
        append("<GroupID>$nullGuid</GroupID>")
        append("<GroupPermissions>0</GroupPermissions>")
        append("<InvType>10</InvType>")
        append("<ItemID>$itemGuid</ItemID>")
        append("<OldItemID>$itemGuid</OldItemID>")
        append("<LastOwnerID>$ownerGuid</LastOwnerID>")
        append("<Name>terse_motion_driver</Name>")
        append("<NextPermissions>2147483647</NextPermissions>")
        append("<OwnerID>$ownerGuid</OwnerID>")
        append("<CurrentPermissions>2147483647</CurrentPermissions>")
        append("<ParentID>$primGuid</ParentID>")
        append("<ParentPartID>$primGuid</ParentPartID>")
        append("<PermsGranter>$nullGuid</PermsGranter>")
        append("<PermsMask>0</PermsMask>")
        append("<Type>10</Type>")
        append("<OwnerChanged>false</OwnerChanged>")
        append("</TaskInventoryItem></TaskInventory>")
    }
}

internal fun applyCanonicalTerseMotion(
    spec: WorkloadSpec,
    terseUpdateIntervalMs: Long,
): WorkloadSpec {
    if (terseUpdateIntervalMs <= 0L || spec.prims.isEmpty()) return spec
    val scriptAssetId =
        UUID.nameUUIDFromBytes("${spec.uuidNamespace}-terse-motion-script-$terseUpdateIntervalMs".toByteArray(Charsets.UTF_8))
    val updatedAssets = LinkedHashMap(spec.assets)
    updatedAssets["assets/${scriptAssetId}_script.lsl"] = buildTerseMotionScript(terseUpdateIntervalMs)

    val motionCandidateIndices =
        spec.prims.indices
            .filter { idx -> !spec.prims[idx].isAnimesh }
            .take(2)
            .ifEmpty { listOf(0) }
            .toSet()

    val updatedPrims =
        spec.prims.mapIndexed { idx, prim ->
            if (idx in motionCandidateIndices) {
                val omegaZ = if (idx % 2 == 0) 0.5f else -0.5f
                prim.withDeterministicMotion(
                    angularVelocity = Triple(0f, 0f, omegaZ),
                    motionScriptAssetId = scriptAssetId,
                )
            } else {
                prim
            }
        }
    return spec.copy(prims = updatedPrims, assets = updatedAssets)
}
