package app.linkpoint.core.net

import app.linkpoint.core.model.AvatarClassifiedDetail
import app.linkpoint.core.model.AvatarClassifiedSummary
import app.linkpoint.core.model.AvatarPickDetail
import app.linkpoint.core.model.AvatarPickSummary
import app.linkpoint.core.model.EstateCovenantInfo
import app.linkpoint.core.model.EventDirectoryInfo
import app.linkpoint.core.model.GroupAccountDetailEntry
import app.linkpoint.core.model.GroupAccountDetails
import app.linkpoint.core.model.GroupAccountSummary
import app.linkpoint.core.model.GroupAccountTransaction
import app.linkpoint.core.model.GroupAccountTransactions
import app.linkpoint.core.model.GroupMember
import app.linkpoint.core.model.GroupNoticeSummary
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.GroupRoleData
import app.linkpoint.core.model.GroupRoleMemberPair
import app.linkpoint.core.model.GroupTitle
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.LandStatEntry
import app.linkpoint.core.model.LandStatReportType
import app.linkpoint.core.model.MeanCollisionEntry
import app.linkpoint.core.model.MeanCollisionType
import app.linkpoint.core.model.ParcelDirectoryInfo
import app.linkpoint.core.model.TelehubState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.Vec4
import java.util.UUID

internal fun Messages.parseIncomingSecondaryOrNull(id: Int, r: WireReader): Incoming? = when (id) {
    Msg.GroupProfileReply -> {
        r.uuid() // AgentID
        val gid = r.uuid()
        val name = r.str1()
        val charter = r.str2()
        val showInList = r.bool() // ShowInList
        val memberTitle = r.str1()
        val powersMask = r.u64() // PowersMask
        val insigniaId = r.uuid()
        val founderId = r.uuid()
        val membershipFee = r.s32()
        val openEnrollment = r.bool()
        val money = r.s32()
        val memberCount = r.s32()
        val roleCount = r.s32()
        val allowPublish = r.bool()
        val maturePublish = r.bool()
        val ownerRole = if (r.remaining >= 16) r.uuid() else NULL_UUID // OwnerRole (optional on older OpenSim)
        Incoming.GroupProfileReply(
            GroupProfile(
                groupId = gid,
                name = name,
                charter = charter,
                memberTitle = memberTitle,
                founderId = founderId,
                insigniaId = textureIdOrNull(insigniaId),
                membershipFee = membershipFee,
                openEnrollment = openEnrollment,
                memberCount = memberCount,
                roleCount = roleCount,
                showInList = showInList,
                powersMask = powersMask,
                ownerRole = ownerRole,
                allowPublish = allowPublish,
                maturePublish = maturePublish,
                money = money,
            ),
        )
    }

    Msg.GroupAccountSummaryReply -> {
        r.uuid() // AgentID
        val gid = r.uuid()
        val requestId = r.uuid()
        val intervalDays = r.s32()
        val currentInterval = r.s32()
        val startDate = r.str1()
        val balance = r.s32()
        val totalCredits = r.s32()
        val totalDebits = r.s32()
        val objectTaxCurrent = r.s32()
        val lightTaxCurrent = r.s32()
        val landTaxCurrent = r.s32()
        val groupTaxCurrent = r.s32()
        val parcelDirFeeCurrent = r.s32()
        val objectTaxEstimate = r.s32()
        val lightTaxEstimate = r.s32()
        val landTaxEstimate = r.s32()
        val groupTaxEstimate = r.s32()
        val parcelDirFeeEstimate = r.s32()
        val nonExemptMembers = r.s32()
        val lastTaxDate = if (r.remaining >= 1) r.str1() else ""
        val taxDate = if (r.remaining >= 1) r.str1() else ""
        Incoming.GroupAccountSummaryReply(
            GroupAccountSummary(
                groupId = gid,
                requestId = requestId,
                intervalDays = intervalDays,
                currentInterval = currentInterval,
                startDate = startDate,
                balance = balance,
                totalCredits = totalCredits,
                totalDebits = totalDebits,
                objectTaxCurrent = objectTaxCurrent,
                lightTaxCurrent = lightTaxCurrent,
                landTaxCurrent = landTaxCurrent,
                groupTaxCurrent = groupTaxCurrent,
                parcelDirFeeCurrent = parcelDirFeeCurrent,
                objectTaxEstimate = objectTaxEstimate,
                lightTaxEstimate = lightTaxEstimate,
                landTaxEstimate = landTaxEstimate,
                groupTaxEstimate = groupTaxEstimate,
                parcelDirFeeEstimate = parcelDirFeeEstimate,
                nonExemptMembers = nonExemptMembers,
                lastTaxDate = lastTaxDate,
                taxDate = taxDate,
            ),
        )
    }

    Msg.GroupAccountDetailsReply -> {
        r.uuid() // AgentID
        val gid = r.uuid()
        val requestId = r.uuid()
        val intervalDays = r.s32()
        val currentInterval = r.s32()
        val startDate = r.str1()
        val n = if (r.remaining >= 1) r.u8() else 0
        val items = ArrayList<GroupAccountDetailEntry>(n)
        repeat(n) {
            if (r.remaining < 5) return@repeat
            val description = r.str1()
            val amount = r.s32()
            if (description.isNotBlank() || amount != 0) {
                items += GroupAccountDetailEntry(description = description, amount = amount)
            }
        }
        Incoming.GroupAccountDetailsReply(
            GroupAccountDetails(
                groupId = gid,
                requestId = requestId,
                intervalDays = intervalDays,
                currentInterval = currentInterval,
                startDate = startDate,
                items = items,
            ),
        )
    }

    Msg.GroupAccountTransactionsReply -> {
        r.uuid() // AgentID
        val gid = r.uuid()
        val requestId = r.uuid()
        val intervalDays = r.s32()
        val currentInterval = r.s32()
        val startDate = r.str1()
        val n = if (r.remaining >= 1) r.u8() else 0
        val items = ArrayList<GroupAccountTransaction>(n)
        repeat(n) {
            if (r.remaining < 10) return@repeat
            val time = r.str1()
            val user = r.str1()
            val type = r.s32()
            val item = r.str1()
            val amount = r.s32()
            if (time.isNotBlank() || user.isNotBlank() || item.isNotBlank() || amount != 0) {
                items += GroupAccountTransaction(
                    time = time,
                    user = user,
                    type = type,
                    item = item,
                    amount = amount,
                )
            }
        }
        Incoming.GroupAccountTransactionsReply(
            GroupAccountTransactions(
                groupId = gid,
                requestId = requestId,
                intervalDays = intervalDays,
                currentInterval = currentInterval,
                startDate = startDate,
                items = items,
            ),
        )
    }

    Msg.GroupNoticesListReply -> {
        r.uuid() // AgentID
        val gid = r.uuid()
        val n = r.u8()
        val notices = List(n) {
            GroupNoticeSummary(
                groupId = gid,
                noticeId = r.uuid(),
                timestamp = r.u32(),
                fromName = r.str2(),
                subject = r.str2(),
                hasAttachment = r.bool(),
                assetType = r.u8(),
            )
        }
        Incoming.GroupNoticesListReply(gid, notices)
    }

    Msg.JoinGroupReply -> {
        r.uuid() // AgentID
        Incoming.JoinGroupReply(groupId = r.uuid(), success = r.bool())
    }

    Msg.LeaveGroupReply -> {
        r.uuid() // AgentID
        Incoming.LeaveGroupReply(groupId = r.uuid(), success = r.bool())
    }

    Msg.GroupTitlesReply -> {
        r.uuid() // AgentID
        val gid = r.uuid()
        val reqId = r.uuid()
        val n = r.u8()
        val titles = List(n) {
            val title = r.str1()
            val roleId = r.uuid()
            val selected = r.bool()
            GroupTitle(roleId = roleId, title = title, selected = selected)
        }
        Incoming.GroupTitlesReply(groupId = gid, requestId = reqId, titles = titles)
    }

    Msg.GroupMembersReply -> {
        r.uuid() // AgentID
        val gid = r.uuid()
        val reqId = r.uuid()
        val totalCount = r.s32().coerceAtLeast(0)
        val n = r.u8()
        val members = ArrayList<GroupMember>(n)
        repeat(n) {
            val memberId = r.uuid()
            val contribution = r.s32()
            val onlineStatus = r.str1()
            val agentPowers = r.u64()
            val title = r.str1()
            val isOwner = r.bool()
            if (memberId != NULL_UUID) {
                members += GroupMember(
                    agentId = memberId,
                    contribution = contribution,
                    onlineStatus = onlineStatus,
                    agentPowers = agentPowers,
                    title = title,
                    isOwner = isOwner,
                )
            }
        }
        Incoming.GroupMembersReply(
            groupId = gid,
            requestId = reqId,
            totalMemberCount = totalCount,
            members = members,
        )
    }

    Msg.GroupRoleDataReply -> {
        r.uuid() // AgentID
        val gid = r.uuid()
        val reqId = r.uuid()
        val totalCount = r.s32().coerceAtLeast(0)
        val n = r.u8()
        val roles = List(n) {
            val roleId = r.uuid()
            val name = r.str1()
            val title = r.str1()
            val description = r.str1()
            val powers = r.u64()
            val memberCount = r.u32().toInt().coerceAtLeast(0)
            GroupRoleData(
                roleId = roleId,
                name = name,
                title = title,
                description = description,
                powers = powers,
                memberCount = memberCount,
            )
        }
        Incoming.GroupRoleDataReply(
            groupId = gid,
            requestId = reqId,
            totalRoleCount = totalCount,
            roles = roles,
        )
    }

    Msg.GroupRoleMembersReply -> {
        r.uuid() // AgentID
        val gid = r.uuid()
        val reqId = r.uuid()
        val totalPairs = r.u32().toInt().coerceAtLeast(0)
        val n = r.u8()
        val pairs = ArrayList<GroupRoleMemberPair>(n)
        repeat(n) {
            val roleId = r.uuid()
            val memberId = r.uuid()
            if (memberId != NULL_UUID) {
                val _ = pairs.add(GroupRoleMemberPair(roleId = roleId, memberId = memberId))
            }
        }
        Incoming.GroupRoleMembersReply(
            groupId = gid,
            requestId = reqId,
            totalPairs = totalPairs,
            pairs = pairs,
        )
    }

    Msg.CreateGroupReply -> {
        r.uuid() // AgentID
        val gid = r.uuid()
        val success = r.bool()
        val message = r.str1()
        Incoming.CreateGroupReply(
            groupId = gid,
            success = success,
            message = message,
        )
    }

    Msg.EjectGroupMemberReply -> {
        r.uuid() // AgentID
        val gid = r.uuid()
        val success = r.bool()
        Incoming.EjectGroupMemberReply(groupId = gid, success = success)
    }

    Msg.ParcelInfoReply -> {
        r.uuid() // AgentID
        val parcelId = r.uuid()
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
        val salePrice = r.s32()
        val auctionId = r.s32()
        Incoming.ParcelInfoReply(
            ParcelDirectoryInfo(
                parcelId = parcelId,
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
                salePrice = salePrice,
                auctionId = auctionId,
            ),
        )
    }

    Msg.EventInfoReply -> {
        r.uuid() // AgentID
        val eventId = r.u32()
        val creator = r.str1()
        val name = r.str1()
        val category = r.str1()
        val desc = r.str2()
        val date = r.str1()
        val dateUtc = r.u32()
        val duration = r.u32()
        val cover = r.u32()
        val amount = r.u32()
        val simName = r.str1()
        val globalPos = r.vec3d()
        val eventFlags = r.u32()
        Incoming.EventInfoReply(
            EventDirectoryInfo(
                eventId = eventId,
                creator = creator,
                name = name,
                category = category,
                description = desc,
                date = date,
                dateUtc = dateUtc,
                durationMinutes = duration,
                cover = cover,
                amount = amount,
                simName = simName,
                globalX = globalPos[0],
                globalY = globalPos[1],
                globalZ = globalPos[2],
                eventFlags = eventFlags,
            ),
        )
    }

    Msg.ReplyTaskInventory -> Incoming.ReplyTaskInventory(
        taskId = r.uuid(),
        serial = r.s16(),
        filename = r.str1(),
    )

    Msg.InventoryDescendents -> {
        val folderId = r.uuid()
        val ownerId = r.uuid()
        val version = r.s32()
        val descendents = r.s32()
        val folderCount = r.u8()
        val folders = buildList(folderCount) {
            repeat(folderCount) {
                val childId = r.uuid()
                val parentId = r.uuid()
                val type = r.s8()
                val name = r.str1()
                if (childId != NULL_UUID) {
                    add(
                        InventoryFolder(
                            id = childId,
                            parentId = parentId.takeIf { it != NULL_UUID } ?: folderId,
                            name = name,
                            typeDefault = type,
                            version = 0,
                        ),
                    )
                }
            }
        }
        val itemCount = r.u8()
        val items = buildList(itemCount) {
            repeat(itemCount) {
                val itemId = r.uuid()
                val itemFolderId = r.uuid()
                val creatorId = r.uuid()
                val itemOwnerId = r.uuid()
                val groupId = r.uuid()
                val baseMask = r.u32()
                val ownerMask = r.u32()
                val groupMask = r.u32()
                val everyoneMask = r.u32()
                val nextOwnerMask = r.u32()
                val groupOwned = r.bool()
                val assetId = r.uuid().takeIf { it != NULL_UUID }
                val assetType = r.s8()
                val invType = r.s8()
                val flags = r.u32().toInt()
                val saleType = r.u8()
                val salePrice = r.s32()
                val name = r.str1()
                val description = r.str1()
                val creationDate = r.s32()
                val crc = r.u32()
                if (itemId != NULL_UUID) {
                    add(
                        InventoryItem(
                            id = itemId,
                            parentId = itemFolderId.takeIf { it != NULL_UUID } ?: folderId,
                            name = name,
                            assetType = assetType,
                            invType = invType,
                            description = description,
                            assetId = assetId,
                            flags = flags,
                            creatorId = creatorId,
                            ownerId = itemOwnerId,
                            groupId = groupId,
                            groupOwned = groupOwned,
                            baseMask = baseMask,
                            ownerMask = ownerMask,
                            groupMask = groupMask,
                            everyoneMask = everyoneMask,
                            nextOwnerMask = nextOwnerMask,
                            saleType = saleType,
                            salePrice = salePrice,
                            creationDate = creationDate,
                            crc32 = crc,
                        ),
                    )
                }
            }
        }
        Incoming.InventoryDescendents(
            folderId = folderId,
            ownerId = ownerId,
            version = version,
            descendents = descendents,
            folders = folders,
            items = items,
        )
    }

    Msg.UpdateCreateInventoryItem -> {
        val agentId = r.uuid()
        val simApproved = r.bool()
        val transactionId = r.uuid()
        val count = if (r.remaining >= 1) r.u8() else 0
        val (items, callbackIds) = readInventoryItemBlocks(r, count, callbackBeforeFolder = false)
        Incoming.UpdateCreateInventoryItem(
            agentId = agentId,
            simApproved = simApproved,
            transactionId = transactionId,
            items = items,
            callbackIds = callbackIds,
        )
    }

    Msg.BulkUpdateInventory -> {
        val agentId = r.uuid()
        val transactionId = r.uuid()
        val folderCount = if (r.remaining >= 1) r.u8() else 0
        val folders = ArrayList<InventoryFolder>(folderCount)
        var foldersTruncated = false
        for (i in 0 until folderCount) {
            if (r.remaining <= 0) {
                foldersTruncated = true
                break
            }
            try {
                val folderId = r.uuid()
                val parentId = r.uuid()
                val type = r.s8()
                val name = r.str1()
                folders += InventoryFolder(
                    id = folderId,
                    parentId = parentId.takeIf { it != NULL_UUID },
                    name = name,
                    typeDefault = type,
                    version = 0,
                )
            } catch (_: IllegalArgumentException) {
                foldersTruncated = true
                break
            }
        }
        val itemCount = if (!foldersTruncated && r.remaining >= 1) r.u8() else 0
        val (items, callbackIds) = readInventoryItemBlocks(r, itemCount, callbackBeforeFolder = true)
        Incoming.BulkUpdateInventory(
            agentId = agentId,
            transactionId = transactionId,
            folders = folders,
            items = items,
            callbackIds = callbackIds,
        )
    }

    Msg.RemoveInventoryItem -> {
        val agentId = r.uuid()
        r.uuid() // SessionID
        val count = if (r.remaining >= 1) r.u8() else 0
        val itemIds = ArrayList<UUID>(count)
        for (i in 0 until count) {
            if (r.remaining < 16) break
            itemIds += r.uuid()
        }
        Incoming.RemoveInventoryItem(
            agentId = agentId,
            itemIds = itemIds,
        )
    }

    Msg.DeRezAck -> Incoming.DeRezAck(
        transactionId = r.uuid(),
        success = r.bool(),
    )

    // Second Life UDP Low 244 ends after Running. Some grids append the Mono flag from LLSD.
    Msg.ScriptRunningReply -> Incoming.ScriptRunningReply(
        objectId = r.uuid(),
        itemId = r.uuid(),
        running = r.bool(),
        mono = r.remaining > 0 && r.bool(),
    )

    Msg.AvatarNotesReply -> {
        r.uuid() // AgentID
        Incoming.AvatarNotesReply(targetId = r.uuid(), notes = r.str2())
    }

    Msg.AvatarPicksReply -> {
        r.uuid() // AgentID
        val targetId = r.uuid()
        val n = r.u8()
        Incoming.AvatarPicksReply(
            targetId = targetId,
            picks = List(n) { AvatarPickSummary(r.uuid(), r.str1()) },
        )
    }

    Msg.PickInfoReply -> {
        r.uuid() // AgentID
        val pickId = r.uuid()
        val creatorId = r.uuid()
        val topPick = r.bool()
        val parcelId = r.uuid()
        val name = r.str1()
        val desc = r.str2()
        val snapshotId = r.uuid()
        val userName = r.str1()
        val originalName = r.str1()
        val simName = r.str1()
        val pos = r.vec3d()
        val sortOrder = r.s32()
        val enabled = r.bool()
        Incoming.PickInfoReply(
            AvatarPickDetail(
                pickId = pickId,
                creatorId = creatorId,
                topPick = topPick,
                parcelId = parcelId,
                name = name,
                description = desc,
                snapshotId = textureIdOrNull(snapshotId),
                userName = userName,
                originalName = originalName,
                simName = simName,
                posGlobalX = pos[0],
                posGlobalY = pos[1],
                posGlobalZ = pos[2],
                sortOrder = sortOrder,
                enabled = enabled,
            ),
        )
    }

    Msg.AvatarClassifiedReply -> {
        r.uuid() // AgentID
        val targetId = r.uuid()
        val n = r.u8()
        Incoming.AvatarClassifiedReply(
            targetId = targetId,
            classifieds = List(n) { AvatarClassifiedSummary(r.uuid(), r.str1()) },
        )
    }

    Msg.ClassifiedInfoReply -> {
        r.uuid() // AgentID
        val classifiedId = r.uuid()
        val creatorId = r.uuid()
        val creationDate = r.u32()
        val expirationDate = r.u32()
        val category = r.u32().toInt()
        val name = r.str1()
        val desc = r.str2()
        val parcelId = r.uuid()
        val parentEstate = r.u32()
        val snapshotId = r.uuid()
        val simName = r.str1()
        val pos = r.vec3d()
        val parcelName = r.str1()
        val flags = r.u8()
        val priceForListing = r.s32()
        Incoming.ClassifiedInfoReply(
            AvatarClassifiedDetail(
                classifiedId = classifiedId,
                creatorId = creatorId,
                creationDate = creationDate,
                expirationDate = expirationDate,
                category = category,
                name = name,
                description = desc,
                parcelId = parcelId,
                parentEstate = parentEstate,
                snapshotId = textureIdOrNull(snapshotId),
                simName = simName,
                posGlobalX = pos[0],
                posGlobalY = pos[1],
                posGlobalZ = pos[2],
                parcelName = parcelName,
                flags = flags,
                priceForListing = priceForListing,
            ),
        )
    }

    Msg.RegionInfo -> {
        val _ = r.uuid() // AgentID
        val _ = r.uuid() // SessionID
        val simName = r.str1()
        val estateId = r.u32()
        val parentEstateId = r.u32()
        val regionFlags = r.u32()
        val simAccess = r.u8()
        val maxAgents = r.u8()
        val billableFactor = r.f32()
        val objectBonusFactor = r.f32()
        val waterHeight = r.f32()
        val terrainRaiseLimit = r.f32()
        val terrainLowerLimit = r.f32()
        val pricePerMeter = r.s32()
        val redirectGridX = r.s32()
        val redirectGridY = r.s32()
        val useEstateSun = r.bool()
        val sunHour = r.f32()
        var productSku = ""
        var productName = ""
        var maxAgents32 = 0
        var hardMaxAgents = 0
        var hardMaxObjects = 0
        var regionFlagsExtended = 0L
        try {
            if (r.remaining >= 2) {
                productSku = r.str1()
                productName = r.str1()
                if (r.remaining >= 12) {
                    maxAgents32 = r.u32().toInt().coerceAtLeast(0)
                    hardMaxAgents = r.u32().toInt().coerceAtLeast(0)
                    hardMaxObjects = r.u32().toInt().coerceAtLeast(0)
                }
            }
            if (r.remaining >= 1) {
                val info3Count = r.u8()
                repeat(info3Count) { idx ->
                    if (r.remaining >= 8) {
                        val ext = r.u64()
                        if (idx == 0) regionFlagsExtended = ext
                    }
                }
            }
        } catch (_: IllegalArgumentException) {
            // RegionInfo2 / RegionInfo3 trailing blocks are optional on older OpenSim simulators.
        }
        Incoming.RegionInfo(
            simName = simName,
            estateId = estateId,
            parentEstateId = parentEstateId,
            regionFlags = regionFlags,
            simAccess = simAccess,
            maxAgents = maxAgents,
            billableFactor = billableFactor,
            objectBonusFactor = objectBonusFactor,
            waterHeight = waterHeight,
            terrainRaiseLimit = terrainRaiseLimit,
            terrainLowerLimit = terrainLowerLimit,
            pricePerMeter = pricePerMeter,
            redirectGridX = redirectGridX,
            redirectGridY = redirectGridY,
            useEstateSun = useEstateSun,
            sunHour = sunHour,
            productSku = productSku,
            productName = productName,
            maxAgents32 = maxAgents32,
            hardMaxAgents = hardMaxAgents,
            hardMaxObjects = hardMaxObjects,
            regionFlagsExtended = regionFlagsExtended,
        )
    }

    Msg.EstateOwnerMessage -> {
        val agentId = r.uuid()
        val sessionId = r.uuid()
        val transactionId = r.uuid()
        val method = r.str1()
        val invoice = r.uuid()
        val count = if (r.remaining >= 1) r.u8() else 0
        val params = ArrayList<String>(count)
        for (i in 0 until count) {
            if (r.remaining < 1) break
            params += r.str1()
        }
        Incoming.EstateOwnerMessage(
            agentId = agentId,
            sessionId = sessionId,
            transactionId = transactionId,
            method = method,
            invoice = invoice,
            params = params,
            reply = decodeEstateOwnerReply(method, params),
        )
    }

    Msg.EstateCovenantReply -> Incoming.EstateCovenantReply(
        EstateCovenantInfo(
            covenantId = r.uuid(),
            timestamp = r.u32(),
            estateName = r.str1(),
            estateOwnerId = r.uuid(),
        ),
    )

    Msg.TelehubInfo -> {
        val objectId = r.uuid()
        val objectName = r.str1()
        val pos = Vec3(r.f32(), r.f32(), r.f32())
        val rot = Quat.fromPacked(r.f32(), r.f32(), r.f32())
        val count = if (r.remaining >= 1) r.u8() else 0
        val capped = count.coerceAtMost(TelehubState.MAX_SPAWNPOINTS)
        val spawnPoints = ArrayList<Vec3>(capped)
        for (i in 0 until capped) {
            if (r.remaining < 12) break
            spawnPoints += Vec3(r.f32(), r.f32(), r.f32())
        }
        Incoming.TelehubInfo(
            objectId = objectId,
            objectName = objectName,
            position = pos,
            rotation = rot,
            spawnPoints = spawnPoints,
        )
    }

    Msg.LandStatReply -> {
        val reportType = LandStatReportType.fromCode(r.u32())
        val requestFlags = r.u32()
        val totalObjectCount = r.u32().toInt().coerceAtLeast(0)
        val count = if (r.remaining >= 1) r.u8() else 0
        val rawEntries = ArrayList<LandStatEntry>(count)
        for (i in 0 until count) {
            if (r.remaining < 36) break
            val taskLocalId = r.u32()
            val taskId = r.uuid()
            val locX = r.f32()
            val locY = r.f32()
            val locZ = r.f32()
            val score = r.f32()
            val taskName = r.str1()
            val ownerName = r.str1()
            rawEntries += LandStatEntry(
                taskLocalId = taskLocalId,
                taskId = taskId,
                locationX = locX,
                locationY = locY,
                locationZ = locZ,
                score = score,
                taskName = taskName,
                ownerName = ownerName,
            )
        }
        val entries = if (r.remaining >= 1) {
            val extCount = r.u8()
            val merged = ArrayList(rawEntries)
            for (i in 0 until extCount) {
                if (r.remaining < 12) break
                val timeStamp = r.f32()
                val monoScore = r.f32()
                val publicUrls = r.s32()
                if (i < merged.size) {
                    merged[i] = merged[i].copy(
                        timeStamp = timeStamp,
                        monoScore = monoScore,
                        publicUrls = publicUrls,
                    )
                }
            }
            merged
        } else {
            rawEntries
        }
        Incoming.LandStatReply(
            reportType = reportType,
            requestFlags = requestFlags,
            totalObjectCount = totalObjectCount,
            entries = entries,
        )
    }

    Msg.TerminateFriendship -> {
        val aid = r.uuid()
        if (r.remaining >= 32) r.uuid() // SessionID
        val exId = r.uuid()
        Incoming.TerminateFriendship(aid, exId)
    }

    Msg.OfferCallingCard -> {
        val sourceId = r.uuid()
        if (r.remaining >= 48) {
            val _ = r.uuid() // SessionID
        }
        val destId = r.uuid()
        val transactionId = r.uuid()
        Incoming.OfferCallingCard(
            sourceId = sourceId,
            destId = destId,
            transactionId = transactionId,
        )
    }

    Msg.AcceptCallingCard -> {
        val aid = r.uuid()
        if (r.remaining >= 33) {
            val _ = r.uuid() // SessionID
        }
        val transactionId = r.uuid()
        val folderCount = if (r.remaining >= 1) r.u8() else 0
        val folderIds = ArrayList<UUID>(folderCount)
        for (i in 0 until folderCount) {
            if (r.remaining < 16) break
            folderIds.add(r.uuid())
        }
        Incoming.AcceptCallingCard(
            agentId = aid,
            transactionId = transactionId,
            folderIds = folderIds,
        )
    }

    Msg.DeclineCallingCard -> {
        val aid = r.uuid()
        if (r.remaining >= 32) {
            val _ = r.uuid() // SessionID
        }
        val transactionId = r.uuid()
        Incoming.DeclineCallingCard(
            agentId = aid,
            transactionId = transactionId,
        )
    }

    Msg.ChangeUserRights -> {
        val aid = r.uuid()
        val n = r.u8()
        val list = List(n) { r.uuid() to r.s32() }
        Incoming.ChangeUserRights(aid, list)
    }

    Msg.AgentWearablesUpdate -> {
        val aid = r.uuid()
        val sid = r.uuid()
        val serial = r.u32()
        val count = if (r.remaining >= 1) r.u8() else 0
        val wearables = ArrayList<WornWearable>(count)
        for (i in 0 until count) {
            if (r.remaining < 33) break
            val itemId = r.uuid()
            val assetId = r.uuid()
            val typeCode = r.u8()
            val wType = WearableType.fromCode(typeCode)
            if (wType != null) {
                wearables.add(WornWearable(wearableType = wType, itemId = itemId, assetId = assetId))
            }
        }
        Incoming.AgentWearablesUpdate(aid, sid, serial, wearables)
    }

    Msg.AssetUploadComplete -> Incoming.AssetUploadComplete(
        assetId = r.uuid(),
        assetType = r.s8(),
        success = r.bool(),
    )

    Msg.TransferInfo -> Incoming.TransferInfo(
        transferId = r.uuid(),
        channelType = r.s32(),
        targetType = r.s32(),
        status = r.s32(),
        size = r.s32(),
        params = r.bin2(),
    )

    Msg.TransferPacket -> Incoming.TransferPacket(
        transferId = r.uuid(),
        channelType = r.s32(),
        packet = r.s32(),
        status = r.s32(),
        data = r.bin2(),
    )

    Msg.TransferAbort -> Incoming.TransferAbort(
        transferId = r.uuid(),
        channelType = r.s32(),
    )

    Msg.ImageData -> Incoming.ImageData(
        imageId = r.uuid(),
        codec = r.u8(),
        size = r.u32(),
        packets = r.u16(),
        data = r.bin2(),
    )

    Msg.ImagePacket -> Incoming.ImagePacket(
        imageId = r.uuid(),
        packet = r.u16(),
        data = r.bin2(),
    )

    Msg.ImageNotInDatabase -> Incoming.ImageNotInDatabase(
        imageId = r.uuid(),
    )

    Msg.RebakeAvatarTextures -> {
        Incoming.RebakeAvatarTextures(textureId = r.uuid())
    }

    Msg.AgentCachedTextureResponse -> {
        val aid = r.uuid()
        val sid = r.uuid()
        val serial = r.s32()
        val count = if (r.remaining >= 1) r.u8() else 0
        val entries = ArrayList<Incoming.CachedTextureEntry>(count)
        for (i in 0 until count) {
            if (r.remaining < 17) break
            val textureId = r.uuid()
            val textureIndex = r.u8()
            val hostName = if (r.remaining >= 1) runCatching { r.str1() }.getOrDefault("") else ""
            entries.add(Incoming.CachedTextureEntry(textureIndex = textureIndex, textureId = textureId, hostName = hostName))
        }
        Incoming.AgentCachedTextureResponse(aid, sid, serial, entries)
    }

    Msg.AlertMessage -> {
        val message = r.str1()
        val extras = ArrayList<Pair<String, String>>()
        if (r.remaining > 0) {
            val count = r.u8()
            repeat(count) {
                if (r.remaining > 0) {
                    val k = r.str1()
                    val v = if (r.remaining > 0) r.str1() else ""
                    extras += k to v
                }
            }
        }
        Incoming.AlertMessage(message = message, extraParams = extras)
    }

    Msg.AgentAlertMessage -> Incoming.AgentAlertMessage(
        agentId = r.uuid(),
        modal = r.bool(),
        message = r.str1(),
    )

    Msg.MeanCollisionAlert -> {
        if (r.remaining < 1) {
            Incoming.MeanCollisionAlert(emptyList())
        } else {
            val count = r.u8()
            val entries = ArrayList<MeanCollisionEntry>(minOf(count, r.remaining / 25))
            for (i in 0 until count) {
                if (r.remaining < 25) break
                val perpetratorId = r.uuid()
                val timeSeconds = r.u32()
                val rawMag = r.f32()
                val magnitude = if (rawMag.isFinite()) rawMag else 0f
                val rawType = r.u8()
                entries += MeanCollisionEntry(
                    perpetratorId = perpetratorId,
                    timeSeconds = timeSeconds,
                    magnitude = magnitude,
                    type = MeanCollisionType.fromCode(rawType),
                    rawType = rawType,
                )
            }
            Incoming.MeanCollisionAlert(entries)
        }
    }

    Msg.HealthMessage -> {
        if (r.remaining < 4) {
            Incoming.Unhandled(id)
        } else {
            val rawHealth = r.f32()
            if (!rawHealth.isFinite()) {
                Incoming.Unhandled(id)
            } else {
                Incoming.HealthMessage(health = rawHealth.coerceIn(0f, 100f))
            }
        }
    }

    Msg.LoadURL -> Incoming.LoadURL(
        objectName = r.str1(),
        objectId = r.uuid(),
        ownerId = r.uuid(),
        ownerIsGroup = r.bool(),
        message = r.str1(),
        url = r.str1(),
    )

    Msg.ScriptTeleportRequest -> {
        val objectName = r.str1()
        val simName = r.str1()
        if (r.remaining < 24) {
            Incoming.Unhandled(id)
        } else {
            Incoming.ScriptTeleportRequest(
                objectName = objectName,
                simName = simName,
                simPosition = r.vec3(),
                lookAt = r.vec3(),
            )
        }
    }

    Msg.SetFollowCamProperties -> {
        if (r.remaining < 17) {
            Incoming.Unhandled(id)
        } else {
            val objectId = r.uuid()
            val count = r.u8()
            if (r.remaining < count * 8) {
                Incoming.Unhandled(id)
            } else {
                val properties = ArrayList<Incoming.FollowCamProperty>(count)
                for (i in 0 until count) {
                    val propType = r.s32()
                    val rawValue = r.f32()
                    if (rawValue.isFinite()) {
                        properties += Incoming.FollowCamProperty(type = propType, value = rawValue)
                    }
                }
                Incoming.SetFollowCamProperties(objectId = objectId, properties = properties)
            }
        }
    }

    Msg.ClearFollowCamProperties -> {
        if (r.remaining < 16) {
            Incoming.Unhandled(id)
        } else {
            Incoming.ClearFollowCamProperties(objectId = r.uuid())
        }
    }

    Msg.CameraConstraint -> {
        if (r.remaining < 16) {
            Incoming.Unhandled(id)
        } else {
            val v = r.vec4()
            if (v[0].isFinite() && v[1].isFinite() && v[2].isFinite() && v[3].isFinite()) {
                Incoming.CameraConstraint(Vec4(v[0], v[1], v[2], v[3]))
            } else {
                Incoming.Unhandled(id)
            }
        }
    }

    Msg.LogoutReply -> Incoming.LogoutReply

    else -> null
}

internal fun Messages.readInventoryItemBlocks(
    r: WireReader,
    count: Int,
    callbackBeforeFolder: Boolean,
): Pair<List<InventoryItem>, List<Long>> {
    val items = ArrayList<InventoryItem>(count)
    val callbackIds = ArrayList<Long>(count)
    for (i in 0 until count) {
        if (r.remaining <= 0) break
        try {
            val itemId = r.uuid()
            val folderId: UUID
            val callbackId: Long
            if (callbackBeforeFolder) {
                callbackId = r.u32() // CallbackID precedes FolderID in BulkUpdateInventory.ItemData
                folderId = r.uuid()
            } else {
                folderId = r.uuid()
                callbackId = r.u32()
            }
            val creatorId = r.uuid()
            val ownerId = r.uuid()
            val groupId = r.uuid()
            val baseMask = r.u32()
            val ownerMask = r.u32()
            val groupMask = r.u32()
            val everyoneMask = r.u32()
            val nextOwnerMask = r.u32()
            val groupOwned = r.bool()
            val assetId = r.uuid().takeIf { it != NULL_UUID }
            val assetType = r.s8()
            val invType = r.s8()
            val flags = r.u32().toInt()
            val saleType = r.u8()
            val salePrice = r.s32()
            val name = r.str1()
            val description = r.str1()
            val creationDate = r.s32()
            val crc = r.u32()
            items += InventoryItem(
                id = itemId,
                parentId = folderId,
                name = name,
                assetType = assetType,
                invType = invType,
                description = description,
                assetId = assetId,
                flags = flags,
                creatorId = creatorId,
                ownerId = ownerId,
                groupId = groupId,
                groupOwned = groupOwned,
                baseMask = baseMask,
                ownerMask = ownerMask,
                groupMask = groupMask,
                everyoneMask = everyoneMask,
                nextOwnerMask = nextOwnerMask,
                saleType = saleType,
                salePrice = salePrice,
                creationDate = creationDate,
                crc32 = crc,
            )
            callbackIds += callbackId
        } catch (_: IllegalArgumentException) {
            // Tolerate truncated trailing item blocks without crashing the UDP loop.
            break
        }
    }
    return items to callbackIds
}
