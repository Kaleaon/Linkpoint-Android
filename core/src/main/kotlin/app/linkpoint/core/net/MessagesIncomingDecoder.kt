package app.linkpoint.core.net

import app.linkpoint.core.model.AvatarGroupEntry
import app.linkpoint.core.model.DirClassifiedResult
import app.linkpoint.core.model.DirEventResult
import app.linkpoint.core.model.DirGroupResult
import app.linkpoint.core.model.DirLandResult
import app.linkpoint.core.model.DirPeopleResult
import app.linkpoint.core.model.DirPlaceResult
import app.linkpoint.core.model.EstateOwnerReply
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupParcelInfo
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ParcelAccessEntry
import app.linkpoint.core.model.ParcelObjectOwner
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import java.util.UUID

interface IncomingMessageDecoders {
    /** Decode a received message. Returns null for a start-ping/ack that the circuit handles itself. */
    fun parse(id: Int, body: ByteArray): Incoming = try {
        Messages.parseOrThrow(id, body)
    } catch (e: IllegalArgumentException) {
        Incoming.Unhandled(id)
    }

    fun parseGotoUrlPayload(message: String, binaryBucket: ByteArray): Pair<String, String> {
        val bucketUrl = binaryBucket.toString(Charsets.UTF_8).trimEnd('\u0000').trim()
        if (bucketUrl.isNotEmpty()) {
            return message.trim() to bucketUrl
        }
        val urlRegex = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
        val match = urlRegex.find(message)
        if (match != null) {
            val extracted = match.value.trimEnd('.', ',', ';', ')')
            val prompt = message.removeRange(match.range).trim()
            return prompt to extracted
        }
        return message.trim() to ""
    }

    /**
     * Decodes the payload of an incoming `EstateOwnerMessage` (Low 260) reply into a typed
     * [EstateOwnerReply] for `estateupdateinfo`, `setaccess`, `setmanagers`, `setallowedgroups`,
     * and `setbanned`.
     */
    fun decodeEstateOwnerReply(method: String, params: List<String>): EstateOwnerReply = decodeEstateOwnerReplyPayload(method, params)
}

internal fun Messages.parseOrThrow(id: Int, body: ByteArray): Incoming {
    val r = WireReader(body)
    return parseIncomingPrimaryOrNull(id, r)
        ?: parseIncomingSecondaryOrNull(id, r)
        ?: Incoming.Unhandled(id)
}

private fun Messages.parseIncomingPrimaryOrNull(id: Int, r: WireReader): Incoming? = when (id) {
    Msg.ChatFromSimulator -> Incoming.ChatFromSimulator(
        r.str1(),
        r.uuid(),
        r.uuid(),
        r.u8(),
        r.u8(),
        r.u8(),
        r.vec3(),
        r.str2(),
    )

    Msg.ImprovedInstantMessage -> {
        val sender = r.uuid()
        r.uuid() // AgentData: the sender's agent id, then session id
        Incoming.InstantMessage(
            fromGroup = r.bool(), toAgentId = r.uuid(),
            regionId = r.run {
                u32()
                uuid()
            },
            position = r.vec3(), offline = r.u8(), dialog = r.u8(), sessionId = r.uuid(),
            timestamp = r.u32(), fromName = r.str1(), message = r.str2(), binaryBucket = r.bin2(),
            fromAgentId = sender,
        )
    }

    Msg.RegionHandshake -> {
        val flags = r.u32()
        val access = r.u8()
        val name = r.str1()
        val simOwner = r.uuid().takeIf { it != NULL_UUID }
        val isEstateManager = r.bool()
        val water = r.f32()
        // The terrain block is optional for our purposes: a short message still names the region.
        try {
            val _ = r.f32()
            val _ = r.uuid() // billable factor, cache id
            repeat(4) { val _ = r.uuid() } // terrain base textures (unused)
            val detail = List(4) { textureIdOrNull(r.uuid()) }
            val starts = floatArrayOf(r.f32(), r.f32(), r.f32(), r.f32())
            val ranges = floatArrayOf(r.f32(), r.f32(), r.f32(), r.f32())
            var regionId: UUID? = null
            var regionFlagsExtended = 0L
            var materialIds: List<UUID?> = emptyList()
            var materialTransforms: List<TextureTransform> = emptyList()
            try {
                if (r.remaining >= 16) {
                    // RegionInfo2 (Single): RegionID
                    regionId = r.uuid().takeIf { it != NULL_UUID }
                }
                if (r.remaining >= 8) {
                    // RegionInfo3 (Single): CPUClassID, CPURatio, ColoName, ProductSKU, ProductName
                    val _ = r.s32()
                    val _ = r.s32()
                    val _ = r.str1()
                    val _ = r.str1()
                    val _ = r.str1()
                }
                if (r.remaining >= 1) {
                    // RegionInfo4 (Variable): RegionFlagsExtended, RegionProtocols
                    val info4Count = r.u8()
                    repeat(info4Count) { idx ->
                        val extFlags = r.u64()
                        val _ = r.u64()
                        if (idx == 0) regionFlagsExtended = extFlags
                    }
                }
                if (r.remaining >= 1) {
                    // Optional trailing PBR terrain block (Variable): 4 material UUIDs + optional 4 TextureTransforms.
                    val pbrCount = r.u8()
                    if (pbrCount > 0 && r.remaining >= 64) {
                        materialIds = List(4) { r.uuid().takeIf { id -> id != NULL_UUID && !AvatarTextureSlots.isBomSentinel(id) } }
                        if (r.remaining >= 80) {
                            materialTransforms = List(4) {
                                val offsetU = r.f32().takeIf { it.isFinite() } ?: 0f
                                val offsetV = r.f32().takeIf { it.isFinite() } ?: 0f
                                val scaleU = r.f32().takeIf { it.isFinite() } ?: 1f
                                val scaleV = r.f32().takeIf { it.isFinite() } ?: 1f
                                val rotation = r.f32().takeIf { it.isFinite() } ?: 0f
                                TextureTransform(
                                    offsetU = offsetU,
                                    offsetV = offsetV,
                                    scaleU = scaleU,
                                    scaleV = scaleV,
                                    rotation = rotation,
                                )
                            }
                        }
                    }
                }
            } catch (_: IllegalArgumentException) {
                // Trailing RegionInfo2-4 / PBR blocks are optional; preserve parsed RegionInfo fields.
            }
            Incoming.RegionHandshake(
                regionName = name,
                simAccess = access,
                regionFlags = flags,
                waterHeight = water,
                regionId = regionId,
                terrainDetail = detail,
                terrainStartHeights = starts,
                terrainHeightRanges = ranges,
                simOwner = simOwner,
                isEstateManager = isEstateManager,
                terrainMaterialIds = materialIds,
                terrainMaterialTransforms = materialTransforms,
                regionFlagsExtended = regionFlagsExtended,
            )
        } catch (_: IllegalArgumentException) {
            Incoming.RegionHandshake(name, access, flags, water, null, simOwner = simOwner, isEstateManager = isEstateManager)
        }
    }

    Msg.AgentMovementComplete -> {
        r.uuid()
        r.uuid()
        Incoming.AgentMovementComplete(r.vec3(), r.vec3(), r.u64())
    }

    Msg.OnlineNotification, Msg.OfflineNotification -> {
        val n = r.u8()
        Incoming.OnlineStatus(List(n) { r.uuid() }, id == Msg.OnlineNotification)
    }

    Msg.FindAgent -> {
        val hunterId = r.uuid()
        val preyId = r.uuid()
        r.bytes(4) // SpaceIP (IPADDR)
        val count = if (r.remaining > 0) r.u8() else 0
        var globalX = 0.0
        var globalY = 0.0
        if (count > 0) {
            globalX = r.f64()
            globalY = r.f64()
        }
        Incoming.FindAgent(hunterId, preyId, globalX, globalY)
    }

    Msg.UUIDNameReply -> {
        val n = r.u8()
        Incoming.UuidNames(List(n) { Triple(r.uuid(), r.str1(), r.str1()) })
    }

    Msg.UUIDGroupNameReply -> {
        val n = r.u8()
        Incoming.UuidGroupNames(List(n) { r.uuid() to r.str1() })
    }

    Msg.AgentGroupDataUpdate -> {
        val agent = r.uuid()
        val n = r.u8()
        val groups = ArrayList<GroupInfo>(n)
        repeat(n) {
            val gid = r.uuid()
            val powers = r.u64() // GroupPowers
            val acceptNotices = r.bool()
            r.uuid() // GroupInsigniaID
            val contribution = r.s32()
            val name = r.str1()
            if (gid != NULL_UUID) {
                groups += GroupInfo(
                    id = gid,
                    name = name,
                    acceptNotices = acceptNotices,
                    powers = powers,
                    contribution = contribution,
                )
            }
        }
        Incoming.AgentGroupData(agent, groups)
    }

    Msg.CoarseLocationUpdate -> {
        val n = r.u8()
        val locs = List(n) { intArrayOf(r.u8(), r.u8(), r.u8()) }
        val you = r.s16()
        r.s16()
        val count = r.u8()
        Incoming.CoarseLocations(locs, you, List(count) { r.uuid() })
    }

    Msg.MoneyBalanceReply -> {
        r.uuid() // AgentID
        val txId = r.uuid()
        val ok = r.bool()
        val bal = r.s32()
        val sqMetersCredit = r.s32()
        val sqMetersCommitted = r.s32()
        val desc = r.str1()
        if (r.remaining >= 43) {
            val txType = r.s32()
            val sourceId = r.uuid()
            r.bool() // IsSourceGroup
            val destId = r.uuid()
            r.bool() // IsDestGroup
            val amt = r.s32()
            val itemDesc = r.str1()
            Incoming.MoneyBalance(
                balance = bal,
                success = ok,
                description = desc,
                transactionId = txId,
                transactionType = txType,
                sourceId = sourceId,
                destId = destId,
                amount = amt,
                itemDescription = itemDesc,
                squareMetersCredit = sqMetersCredit,
                squareMetersCommitted = sqMetersCommitted,
            )
        } else {
            Incoming.MoneyBalance(
                balance = bal,
                success = ok,
                description = desc,
                transactionId = txId,
                squareMetersCredit = sqMetersCredit,
                squareMetersCommitted = sqMetersCommitted,
            )
        }
    }

    Msg.PayPriceReply -> {
        val objectId = r.uuid()
        val defaultPrice = r.s32()
        val buttonCount = if (r.remaining >= 1) r.u8() else 0
        val buttons = ArrayList<Int>(buttonCount)
        repeat(buttonCount) {
            if (r.remaining >= 4) buttons += r.s32()
        }
        Incoming.PayPriceReply(objectId, defaultPrice, buttons)
    }

    Msg.ObjectPropertiesFamily -> {
        val reqFlags = r.u32()
        val objectId = r.uuid()
        val ownerId = r.uuid()
        val groupId = r.uuid()
        val baseMask = r.u32()
        val ownerMask = r.u32()
        val groupMask = r.u32()
        val everyoneMask = r.u32()
        val nextOwnerMask = r.u32()
        r.s32() // OwnershipCost
        val saleType = r.u8()
        val salePrice = r.s32()
        r.u32() // Category
        val lastOwnerId = r.uuid()
        val name = r.str1()
        val desc = r.str1()
        Incoming.ObjectPropertiesFamily(
            requestFlags = reqFlags,
            objectId = objectId,
            ownerId = ownerId,
            groupId = groupId,
            name = name,
            description = desc,
            baseMask = baseMask,
            ownerMask = ownerMask,
            groupMask = groupMask,
            everyoneMask = everyoneMask,
            nextOwnerMask = nextOwnerMask,
            saleType = saleType,
            salePrice = salePrice,
            lastOwnerId = lastOwnerId,
        )
    }

    Msg.TeleportStart -> Incoming.TeleportStart(r.u32())

    Msg.TeleportProgress -> {
        r.uuid()
        Incoming.TeleportProgress(r.u32(), r.str1())
    }

    Msg.TeleportFinish -> {
        r.uuid() // AgentID
        r.u32() // LocationID
        val ip = r.ipv4()
        val port = r.port()
        val handle = r.u64()
        val seed = r.str2()
        val simAccess = r.u8()
        val flags = r.u32()
        Incoming.TeleportFinish(ip, port, handle, seed, simAccess, flags)
    }

    Msg.TeleportFailed -> {
        r.uuid()
        val rawReason = r.str1().trim()
        val alertMessage = if (r.remaining > 0) {
            val alertCount = r.u8()
            var firstMessage = ""
            repeat(alertCount) {
                if (r.remaining > 0) {
                    val msg = r.str1().trim()
                    if (r.remaining > 0) {
                        val _ = r.str1() // ExtraParams
                    }
                    if (firstMessage.isEmpty() && msg.isNotEmpty()) {
                        firstMessage = msg
                    }
                }
            }
            firstMessage
        } else {
            ""
        }
        Incoming.TeleportFailed(rawReason.ifEmpty { alertMessage })
    }

    Msg.TeleportLocal -> {
        r.uuid()
        r.u32()
        Incoming.TeleportLocal(r.vec3(), r.vec3(), r.u32())
    }

    Msg.CrossedRegion -> {
        r.uuid()
        r.uuid()
        val ip = r.ipv4()
        val port = r.port()
        val handle = r.u64()
        val seed = r.str2()
        val pos = r.vec3()
        val lookAt = r.vec3()
        Incoming.CrossedRegion(ip, port, handle, seed, pos, lookAt)
    }

    Msg.AvatarSitResponse -> {
        val targetId = r.uuid()
        val autoPilot = r.bool()
        val sp = r.vec3()
        val sr = r.vec3()
        val eye = r.vec3()
        val at = r.vec3()
        val forceMouselook = r.bool()
        Incoming.AvatarSitResponse(
            targetId = targetId,
            autoPilot = autoPilot,
            sitPosition = Vec3(sp[0], sp[1], sp[2]),
            sitRotation = Quat.fromPacked(sr[0], sr[1], sr[2]),
            cameraEyeOffset = Vec3(eye[0], eye[1], eye[2]),
            cameraAtOffset = Vec3(at[0], at[1], at[2]),
            forceMouselook = forceMouselook,
        )
    }

    Msg.SoundTrigger -> Incoming.SoundTrigger(r.uuid(), r.uuid(), r.uuid(), r.uuid(), r.u64(), r.vec3(), r.f32())

    Msg.AttachedSound -> Incoming.AttachedSound(r.uuid(), r.uuid(), r.uuid(), r.f32(), r.u8())

    Msg.AttachedSoundGainChange -> Incoming.AttachedSoundGainChange(r.uuid(), r.f32())

    Msg.PreloadSound -> Incoming.PreloadSound(List(r.u8()) { Triple(r.uuid(), r.uuid(), r.uuid()) })

    Msg.ViewerEffect -> {
        if (r.remaining < 33) {
            Incoming.ViewerEffect(NULL_UUID, NULL_UUID, emptyList())
        } else {
            val agentId = r.uuid()
            val sessionId = r.uuid()
            val count = r.u8()
            val effects = ArrayList<ViewerEffectEntry>(count.coerceAtMost(16))
            for (i in 0 until count) {
                // Minimum per-block size: ID(16) + AgentID(16) + Type(1) + Duration(4) + Color(4) + TypeDataLen(1) = 42 bytes
                if (r.remaining < 42) break
                val effectId = r.uuid()
                val effectAgentId = r.uuid()
                val type = r.u8()
                val duration = r.f32()
                val cr = r.u8()
                val cg = r.u8()
                val cb = r.u8()
                val ca = r.u8()
                val colorArgb = (ca shl 24) or (cr shl 16) or (cg shl 8) or cb
                val typeDataLen = r.u8()
                if (r.remaining < typeDataLen) break
                val typeData = if (typeDataLen > 0) r.bytes(typeDataLen) else ByteArray(0)
                val lookAt = if (type == ViewerEffectType.LOOK_AT && typeData.size >= LOOK_AT_TYPE_DATA_BYTES) {
                    val td = WireReader(typeData)
                    val sourceId = td.uuid()
                    val targetId = td.uuid()
                    val offset = td.vec3d()
                    val lookAtType = td.u8()
                    ViewerEffectLookAtData(
                        sourceId = sourceId,
                        targetId = targetId,
                        targetOffsetX = offset[0],
                        targetOffsetY = offset[1],
                        targetOffsetZ = offset[2],
                        lookAtType = lookAtType,
                    )
                } else {
                    null
                }
                val pointAt = if (type == ViewerEffectType.POINT_AT && typeData.size >= POINT_AT_TYPE_DATA_BYTES) {
                    val td = WireReader(typeData)
                    val sourceId = td.uuid()
                    val targetId = td.uuid()
                    val offset = td.vec3d()
                    val pointAtType = td.u8()
                    ViewerEffectPointAtData(
                        sourceId = sourceId,
                        targetId = targetId,
                        targetOffsetX = offset[0],
                        targetOffsetY = offset[1],
                        targetOffsetZ = offset[2],
                        pointAtType = pointAtType,
                    )
                } else {
                    null
                }
                effects += ViewerEffectEntry(
                    effectId = effectId,
                    agentId = effectAgentId,
                    type = type,
                    duration = duration,
                    colorArgb = colorArgb,
                    typeData = typeData,
                    lookAt = lookAt,
                    pointAt = pointAt,
                )
            }
            Incoming.ViewerEffect(agentId = agentId, sessionId = sessionId, effects = effects)
        }
    }

    Msg.ParcelMediaUpdate -> {
        val url = r.str1()
        val id = textureIdOrNull(r.uuid())
        val auto = r.u8() != 0
        // The extended block is missing from older simulators.
        if (r.remaining >= 2) {
            Incoming.ParcelMediaUpdate(url, id, auto, r.str1(), r.str1(), r.s32(), r.s32(), r.u8() != 0)
        } else {
            Incoming.ParcelMediaUpdate(url, id, auto, "", "", 0, 0, false)
        }
    }

    Msg.ParcelMediaCommandMessage -> Incoming.ParcelMediaCommand(r.u32(), r.u32(), r.f32())

    Msg.ParcelOverlay -> {
        val sequenceId = if (r.remaining >= 4) r.s32() else 0
        val declaredLen = if (r.remaining >= 2) r.u16() else 0
        val safeLen = declaredLen.coerceIn(0, minOf(r.remaining, MAX_PARCEL_OVERLAY_CHUNK_BYTES))
        val data = if (safeLen > 0) r.bytes(safeLen) else ByteArray(0)
        Incoming.ParcelOverlay(sequenceId = sequenceId, data = data)
    }

    Msg.ScriptDialog -> {
        // Data block, then the variable Buttons block (one Variable 1 label each).
        val objectId = r.uuid()
        val first = r.str1()
        val last = r.str1()
        val objectName = r.str1()
        val message = r.str2()
        val channel = r.s32()
        val imageId = textureIdOrNull(r.uuid())
        val buttons = List(r.u8()) { r.str1() }
        // Newer templates append an OwnerData block (one owner id per entry, in
        // practice one). Older simulators end after the buttons; both are accepted.
        val ownerId = if (r.remaining > 0) {
            val n = r.u8()
            if (n > 0) r.uuid().also { repeat(n - 1) { r.uuid() } } else null
        } else {
            null
        }
        Incoming.ScriptDialog(objectId, first, last, objectName, message, channel, imageId, buttons, ownerId)
    }

    Msg.ScriptQuestion -> {
        val taskId = r.uuid()
        val itemId = r.uuid()
        val objectName = r.str1()
        val objectOwner = r.str1()
        val questions = r.s32()
        // Second Life appends a trailing Experience Single block (ExperienceID LLUUID).
        // Older simulators and OpenSim may omit it; a nil UUID denotes a standard script prompt.
        val experienceId = if (r.remaining >= 16) {
            r.uuid().takeIf { it != Messages.NULL_UUID }
        } else {
            null
        }
        Incoming.ScriptQuestion(
            taskId = taskId,
            itemId = itemId,
            objectName = objectName,
            objectOwner = objectOwner,
            questions = questions,
            experienceId = experienceId,
        )
    }

    Msg.ScriptControlChange -> {
        val count = r.u8()
        Incoming.ScriptControlChange(
            entries = List(count) {
                Incoming.ScriptControlChangeEntry(
                    takeControls = r.u8() != 0,
                    controls = r.u32(),
                    passToAgent = r.u8() != 0,
                )
            },
        )
    }

    Msg.SimulatorViewerTime -> Incoming.SimulatorViewerTime(
        // Single TimeInfo block, no AgentData (message_template.msg:3440-3453).
        r.u64(),
        r.u32(),
        r.u32(),
        r.vec3(),
        r.f32(),
        r.vec3(),
    )

    Msg.SimStats -> {
        val regionX = r.u32()
        val regionY = r.u32()
        val regionFlags = r.u32()
        val objectCapacity = r.u32()
        val statCount = if (r.remaining > 0) r.u8() else 0
        val stats = LinkedHashMap<Int, Float>(statCount)
        repeat(statCount) {
            if (r.remaining >= 8) {
                val statId = r.u32().toInt()
                val statValue = r.f32()
                if (statValue.isFinite()) {
                    stats[statId] = statValue
                }
            }
        }
        Incoming.SimStats(
            regionX = regionX,
            regionY = regionY,
            regionFlags = regionFlags,
            objectCapacity = objectCapacity,
            stats = stats,
        )
    }

    Msg.MapBlockReply -> {
        r.uuid()
        r.u32()
        val n = r.u8()
        Incoming.MapBlocks(
            List(n) {
                MapBlockInfo(r.u16(), r.u16(), r.str1(), r.u8(), r.u32(), r.u8(), r.u8(), textureIdOrNull(r.uuid()))
            },
        )
    }

    Msg.MapItemReply -> {
        r.uuid() // AgentID
        val flags = r.u32()
        val itemType = r.u32().toInt()
        val n = r.u8()
        Incoming.MapItems(
            flags = flags,
            itemType = itemType,
            items = List(n) {
                MapItemInfo(
                    itemType = itemType,
                    globalX = r.u32(),
                    globalY = r.u32(),
                    id = r.uuid(),
                    extra = r.s32(),
                    extra2 = r.s32(),
                    name = r.str1(),
                )
            },
        )
    }

    Msg.KickUser -> {
        r.bytes(6)
        r.uuid()
        r.uuid()
        Incoming.KickUser(r.str2())
    }

    Msg.AvatarPropertiesReply -> {
        r.uuid()
        val avatar = r.uuid()
        val image = textureIdOrNull(r.uuid())
        val flImage = textureIdOrNull(r.uuid())
        val partner = r.uuid()
        val about = r.str2()
        val flAbout = r.str1()
        val born = r.str1()
        val url = r.str1()
        r.bin1()
        Incoming.AvatarProperties(avatar, image, partner, about, born, url, r.u32(), flImage, flAbout)
    }

    Msg.UserInfoReply -> {
        val agentId = r.uuid()
        val imViaEmail = r.bool()
        val directoryVisibility = r.str1()
        val email = r.str2()
        Incoming.UserInfoReply(
            agentId = agentId,
            imViaEmail = imViaEmail,
            directoryVisibility = directoryVisibility,
            email = email,
        )
    }

    Msg.AvatarGroupsReply -> {
        r.uuid() // AgentID
        val avatar = r.uuid()
        val count = r.u8()
        val entries = ArrayList<AvatarGroupEntry>(count)
        repeat(count) {
            val powers = r.u64()
            val acceptNotices = r.bool()
            val groupTitle = r.str1()
            val groupId = r.uuid()
            val groupName = r.str1()
            val insignia = r.uuid()
            if (groupId != NULL_UUID) {
                entries += AvatarGroupEntry(
                    groupId = groupId,
                    groupName = groupName,
                    groupTitle = groupTitle,
                    insigniaId = insignia.takeUnless { it == NULL_UUID || AvatarTextureSlots.isBomSentinel(it) },
                    groupPowers = powers,
                    acceptNotices = acceptNotices,
                )
            }
        }
        val listInProfile = if (r.remaining >= 1) r.bool() else true
        Incoming.AvatarGroupsReply(avatar, entries, listInProfile)
    }

    Msg.AvatarAppearance -> {
        val avatar = r.uuid()
        val isTrial = r.bool()
        val te = r.bin2()
        val paramCount = if (r.remaining >= 1) r.u8() else 0
        val actualParams = minOf(paramCount, r.remaining)
        val params = ByteArray(actualParams) { r.u8().toByte() }
        var appVer = 0
        var cofVer = 0
        var truncated = false
        if (r.remaining >= 1) {
            val dataCount = r.u8()
            for (i in 0 until dataCount) {
                if (r.remaining < 9) {
                    truncated = true
                    break
                }
                val v = r.u8()
                val c = r.s32()
                r.u32()
                if (i == 0) {
                    appVer = v
                    cofVer = c
                }
            }
        }
        var hover = Vec3.ZERO
        var hasHoverHeight = false
        if (!truncated && r.remaining >= 1) {
            val hoverCount = r.u8()
            for (i in 0 until hoverCount) {
                if (r.remaining < 12) {
                    truncated = true
                    break
                }
                val h = r.vec3()
                if (i == 0) {
                    hover = Vec3(h[0], h[1], h[2])
                    hasHoverHeight = true
                }
            }
        }
        val attachments = ArrayList<Pair<UUID, Int>>()
        var hasAttachmentBlock = false
        if (!truncated && r.remaining >= 1) {
            val attachCount = r.u8()
            for (i in 0 until attachCount) {
                if (r.remaining < 17) {
                    truncated = true
                    break
                }
                val id = r.uuid()
                val point = r.u8()
                attachments += id to point
            }
            hasAttachmentBlock = !truncated
        }
        Incoming.AvatarAppearance(
            avatar,
            isTrial,
            te,
            params,
            appVer,
            cofVer,
            hover,
            attachments,
            hasHoverHeight,
            hasAttachmentBlock,
        )
    }

    Msg.AvatarAnimation -> {
        val avatar = r.uuid()
        val n = r.u8()
        val anims = ArrayList<UUID>(n)
        val animSeqs = ArrayList<Pair<UUID, Int>>(n)
        repeat(n) {
            val animId = r.uuid()
            val seqId = r.s32() // AnimSequenceID
            anims += animId
            animSeqs += animId to seqId
        }
        val sources = ArrayList<UUID>()
        var sourcesComplete = false
        if (r.remaining >= 1) {
            val sourceCount = r.u8()
            for (i in 0 until sourceCount) {
                if (r.remaining < 16) break
                sources += r.uuid()
            }
            sourcesComplete = sources.size == sourceCount
        }
        Incoming.AvatarAnimation(avatar, anims, sources, animSeqs, sourcesComplete)
    }

    Msg.ObjectAnimation -> {
        val objectId = r.uuid()
        val n = r.u8()
        val anims = ArrayList<UUID>(n)
        val animSeqs = ArrayList<Pair<UUID, Int>>(n)
        repeat(n) {
            if (r.remaining < 20) return@repeat
            val animId = r.uuid()
            val seqId = r.s32() // AnimSequenceID
            anims += animId
            animSeqs += animId to seqId
        }
        Incoming.ObjectAnimation(objectId, anims, animSeqs)
    }

    Msg.LayerData -> {
        val t = r.u8()
        Incoming.TerrainLayer(t, r.bin2())
    }

    Msg.GenericStreamingMessage -> Incoming.GenericStreaming(r.u16(), r.bin2())

    Msg.PlacesReply -> {
        r.uuid() // AgentID
        val queryId = r.uuid()
        val transactionId = r.uuid()
        val n = if (r.remaining >= 1) r.u8() else 0
        val parcels = ArrayList<GroupParcelInfo>(n)
        var hasMore = false
        repeat(n) {
            if (r.remaining < 16) return@repeat
            val ownerId = r.uuid()
            val name = r.str1()
            val desc = r.str1()
            val actualArea = r.s32()
            val billableArea = r.s32()
            val flags = r.u8()
            val globalX = r.f32()
            val globalY = r.f32()
            val globalZ = r.f32()
            val simName = r.str1()
            val snapshotId = r.uuid()
            val dwell = r.f32()
            val price = r.s32()
            val productSku = if (r.remaining >= 1) r.str1() else ""
            if (ownerId == NULL_UUID && name.isBlank() && actualArea == 0) {
                if (parcels.isNotEmpty()) hasMore = true
            } else {
                parcels += GroupParcelInfo(
                    ownerId = ownerId,
                    name = name,
                    description = desc,
                    actualArea = actualArea,
                    billableArea = billableArea,
                    flags = flags,
                    globalX = globalX,
                    globalY = globalY,
                    globalZ = globalZ,
                    simName = simName,
                    snapshotId = textureIdOrNull(snapshotId),
                    dwell = dwell,
                    price = price,
                    productSku = productSku,
                )
            }
        }
        Incoming.PlacesReply(
            queryId = queryId,
            transactionId = transactionId,
            parcels = parcels,
            hasMore = hasMore,
        )
    }

    Msg.DirPlacesReply -> {
        r.uuid() // AgentID
        val qCount = r.u8()
        var qid = NULL_UUID
        repeat(qCount) { i ->
            val id0 = r.uuid()
            if (i == 0) qid = id0
        }
        val n = r.u8()
        val out = ArrayList<DirPlaceResult>(n)
        var hasMore = false
        repeat(n) {
            val pid = r.uuid()
            val name = r.str1()
            val forSale = r.bool()
            val auction = r.bool()
            val dwell = r.f32()
            if (pid != NULL_UUID && name.isNotBlank()) {
                out += DirPlaceResult(pid, name, forSale, auction, dwell)
            } else if (pid == NULL_UUID && out.isNotEmpty()) {
                hasMore = true
            }
        }
        Incoming.DirPlacesReply(qid, out, hasMore)
    }

    Msg.DirLandReply -> {
        r.uuid() // AgentID
        val qid = r.uuid()
        val n = r.u8()
        val out = ArrayList<DirLandResult>(n)
        var hasMore = false
        repeat(n) {
            val pid = r.uuid()
            val name = r.str1()
            val auction = r.bool()
            val forSale = r.bool()
            val salePrice = r.s32()
            val actualArea = r.s32()
            if (pid != NULL_UUID && name.isNotBlank()) {
                out += DirLandResult(pid, name, auction, forSale, salePrice, actualArea)
            } else if (pid == NULL_UUID && out.isNotEmpty()) {
                hasMore = true
            }
        }
        Incoming.DirLandReply(qid, out, hasMore)
    }

    Msg.DirPeopleReply -> {
        r.uuid() // AgentID
        val qid = r.uuid()
        val n = r.u8()
        val out = ArrayList<DirPeopleResult>(n)
        var hasMore = false
        repeat(n) {
            val aid = r.uuid()
            val first = r.str1()
            val last = r.str1()
            r.str1() // Group
            val online = r.bool()
            r.s32() // Reputation
            if (aid != NULL_UUID) {
                out += DirPeopleResult(aid, first, last, online)
            } else if (out.isNotEmpty()) {
                hasMore = true
            }
        }
        Incoming.DirPeopleReply(qid, out, hasMore)
    }

    Msg.DirEventsReply -> {
        r.uuid() // AgentID
        val qid = r.uuid()
        val n = r.u8()
        val out = ArrayList<DirEventResult>(n)
        var hasMore = false
        repeat(n) {
            val owner = r.uuid()
            val name = r.str1()
            val eventId = r.u32()
            val date = r.str1()
            val unixTime = r.u32()
            val flags = r.u32()
            if (name.isNotBlank()) {
                out += DirEventResult(owner, name, eventId, date, unixTime, flags)
            } else if (owner == NULL_UUID && eventId == 0L && out.isNotEmpty()) {
                hasMore = true
            }
        }
        Incoming.DirEventsReply(qid, out, hasMore)
    }

    Msg.DirGroupsReply -> {
        r.uuid() // AgentID
        val qid = r.uuid()
        val n = r.u8()
        val out = ArrayList<DirGroupResult>(n)
        var hasMore = false
        repeat(n) {
            val gid = r.uuid()
            val gname = r.str1()
            val members = r.s32()
            val order = r.f32()
            if (gid != NULL_UUID && gname.isNotBlank()) {
                out += DirGroupResult(gid, gname, members, order)
            } else if (gid == NULL_UUID && out.isNotEmpty()) {
                hasMore = true
            }
        }
        Incoming.DirGroupsReply(qid, out, hasMore)
    }

    Msg.DirClassifiedReply -> {
        r.uuid() // AgentID
        val qid = r.uuid()
        val n = r.u8()
        val out = ArrayList<DirClassifiedResult>(n)
        var hasMore = false
        repeat(n) {
            val cid = r.uuid()
            val name = r.str1()
            val classifiedFlags = r.u8()
            val created = r.u32()
            val expires = r.u32()
            val price = r.s32()
            if (cid != NULL_UUID && name.isNotBlank()) {
                out += DirClassifiedResult(cid, name, created, expires, price, classifiedFlags)
            } else if (cid == NULL_UUID && out.isNotEmpty()) {
                hasMore = true
            }
        }
        Incoming.DirClassifiedReply(qid, out, hasMore)
    }

    Msg.ParcelAccessListReply -> {
        r.uuid() // AgentID
        r.s32() // SequenceID
        val flags = r.u32()
        val localId = r.s32()
        val n = r.u8()
        val entries = List(n) { ParcelAccessEntry(r.uuid(), r.s32(), r.u32()) }
        Incoming.ParcelAccessListReply(localId, flags, entries)
    }

    Msg.ParcelObjectOwnersReply -> {
        val n = if (r.remaining >= 1) r.u8() else 0
        val owners = ArrayList<ParcelObjectOwner>(n)
        repeat(n) {
            if (r.remaining < 22) return@repeat
            val ownerId = r.uuid()
            val isGroupOwned = r.bool()
            val count = r.s32()
            val onlineStatus = r.bool()
            owners += ParcelObjectOwner(
                ownerId = ownerId,
                isGroupOwned = isGroupOwned,
                count = count,
                onlineStatus = onlineStatus,
            )
        }
        // DataExtended block (TimeStamp U32 per owner) is optional; OpenSim grids may omit it.
        if (r.remaining >= 1) {
            val extCount = r.u8()
            for (i in 0 until extCount) {
                if (r.remaining < 4) break
                val ts = r.u32()
                if (i < owners.size) {
                    owners[i] = owners[i].copy(timestamp = ts)
                }
            }
        }
        Incoming.ParcelObjectOwnersReply(owners)
    }

    Msg.ForceObjectSelect -> {
        val resetList = if (r.remaining >= 1) r.bool() else true
        val n = if (r.remaining >= 1) r.u8() else 0
        val ids = ArrayList<Long>(n)
        repeat(n) {
            if (r.remaining < 4) return@repeat
            val localId = r.u32()
            if (localId > 0L) {
                ids += localId
            }
        }
        Incoming.ForceObjectSelect(resetList = resetList, objectLocalIds = ids)
    }

    Msg.ParcelDwellReply -> {
        r.uuid() // AgentID
        val localId = r.s32()
        val parcelId = r.uuid()
        val dwell = r.f32()
        Incoming.ParcelDwellReply(localId, parcelId, dwell)
    }

    Msg.MuteListUpdate -> Incoming.MuteListUpdate(r.uuid(), r.str1())

    Msg.UseCachedMuteList -> Incoming.UseCachedMuteList(r.uuid())

    Msg.GenericMessage -> {
        val aid = r.uuid()
        val sid = r.uuid()
        val tid = r.uuid()
        val method = r.str1()
        val invoice = r.uuid()
        val paramCount = r.u8()
        val params = List(paramCount) { r.str1() }
        Incoming.GenericMessage(aid, sid, tid, method, invoice, params)
    }

    Msg.RequestXfer -> Incoming.RequestXfer(
        xferId = r.u64(),
        filename = r.str1(),
        filePath = r.u8(),
        deleteOnCompletion = r.bool(),
        useBigPackets = r.bool(),
        vFileId = r.uuid(),
        vFileType = r.s16(),
    )

    Msg.ConfirmXferPacket -> Incoming.ConfirmXferPacket(
        xferId = r.u64(),
        packet = r.u32(),
    )

    Msg.SendXferPacket -> Incoming.SendXferPacket(r.u64(), r.u32(), r.bin2())

    Msg.AbortXfer -> Incoming.AbortXfer(r.u64(), r.s32())

    Msg.InitiateDownload -> Incoming.InitiateDownload(
        agentId = r.uuid(),
        simFilename = r.str1(),
        viewerFilename = r.str1(),
    )

    Msg.ObjectProperties -> {
        val n = r.u8()
        val items = ArrayList<ObjectInspectInfo>(n)
        repeat(n) {
            val objectId = r.uuid()
            val creatorId = r.uuid().takeIf { it != NULL_UUID }
            val ownerId = r.uuid().takeIf { it != NULL_UUID }
            val groupId = r.uuid().takeIf { it != NULL_UUID }
            val creationDate = r.u64() // CreationDate
            val baseMask = r.u32()
            val ownerMask = r.u32()
            val groupMask = r.u32()
            val everyoneMask = r.u32()
            val nextOwnerMask = r.u32()
            r.s32() // OwnershipCost
            val saleType = r.u8()
            val salePrice = r.s32()
            r.u8()
            r.u8()
            r.u8() // AggregatePerms, AggregatePermTextures, AggregatePermTexturesOwner
            r.u32() // Category
            r.s16() // InventorySerial
            r.uuid()
            r.uuid()
            r.uuid() // ItemID, FolderID, FromTaskID
            val lastOwnerId = r.uuid().takeIf { it != NULL_UUID }
            val name = r.str1()
            val description = r.str1()
            val touchName = r.str1()
            val sitName = r.str1()
            r.bin1() // TextureID
            if (objectId != NULL_UUID) {
                items += ObjectInspectInfo(
                    objectId = objectId,
                    creatorId = creatorId,
                    ownerId = ownerId,
                    groupId = groupId,
                    lastOwnerId = lastOwnerId,
                    baseMask = baseMask,
                    ownerMask = ownerMask,
                    groupMask = groupMask,
                    everyoneMask = everyoneMask,
                    nextOwnerMask = nextOwnerMask,
                    saleType = saleType,
                    salePrice = salePrice,
                    name = name,
                    description = description,
                    touchName = touchName,
                    sitName = sitName,
                    creationDate = creationDate,
                )
            }
        }
        Incoming.ObjectProperties(items)
    }

    else -> null
}
