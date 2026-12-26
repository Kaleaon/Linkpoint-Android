package app.linkpoint.core.scene

import java.security.MessageDigest
import java.util.UUID

/**
 * Static manifest of bundled Second Life built-in binary `.anim` assets, packed into the
 * single resource `core/src/main/resources/avatar/anims.pack` (regenerate with
 * `tools/avatar/generate_bundled_anims.py` / `tools/avatar/pack_bundled_anims.py`) so
 * individual `.anim` files do not count against the 999-file minimal import-build budget
 * (docs/IMPORT-BUILD.md), plus a direct registry of built-in `ANIM_AGENT_EXPRESS_*` facial
 * emote UUIDs synthesized into lightweight [KeyframeAnim] clips for [AvatarExpressionPoses].
 *
 * Built-in animation UUIDs are decoded or synthesized locally so avatars playing standard
 * Second Life locomotion, posture, typing, presence, social Library gestures, dances, and
 * facial emotes blend through [AnimationPlayer] with zero `ViewerAsset` HTTP 404 requests.
 */
object BundledAnims {
    private const val PACK_RESOURCE_PATH = "/avatar/anims.pack"
    private const val PACK_MAGIC = "LINKPOINT-ANIMS-PACK-1"

    /** Envelope specification for a built-in Second Life facial emote (`ANIM_AGENT_EXPRESS_*`). */
    data class EmoteSpec(
        val emoteName: String,
        val duration: Float = 2.0f,
        val easeInDuration: Float = 0.25f,
        val easeOutDuration: Float = 0.25f,
        val basePriority: Int = 4,
    )

    /** Maps canonical built-in Second Life animation UUIDs to bundled `.anim` filenames. */
    val MANIFEST: Map<UUID, String> = mapOf(
        // Stands
        UUID.fromString("2408fe9e-df1d-1d7d-f4ff-1384fa7b350f") to "stand.anim", // ANIM_AGENT_STAND
        UUID.fromString("15468e00-3400-bb66-cecc-646d7c14458e") to "stand_1.anim", // ANIM_AGENT_STAND_1
        UUID.fromString("370f3a20-6ca6-9971-848c-9a01bc42ed3c") to "stand_2.anim", // ANIM_AGENT_STAND_2 (legacy alias)
        UUID.fromString("370f3a20-6ca6-9971-848c-9a01bc42ae3c") to "stand_2.anim", // ANIM_AGENT_STAND_2
        UUID.fromString("42b46214-4b44-79ae-deb8-0df61424ff4b") to "stand_3.anim", // ANIM_AGENT_STAND_3
        UUID.fromString("f22fed8b-a5ed-2c93-64d5-bdd8b93c889f") to "stand_4.anim", // ANIM_AGENT_STAND_4
        UUID.fromString("3da1d753-028a-5446-24f3-9c9b856d9422") to "standup.anim", // ANIM_AGENT_STANDUP
        // Walks & runs
        UUID.fromString("6ed24bd8-91aa-4b12-ccc7-c97c857ab4e0") to "walk.anim", // ANIM_AGENT_WALK
        UUID.fromString("f5fc7433-043d-e819-8298-f519a119b688") to "walk.anim", // ANIM_AGENT_FEMALE_WALK
        UUID.fromString("d60c41d2-7c24-7074-d3fa-6101cea22a51") to "walk.anim", // ANIM_AGENT_FEMALE_WALK_NEW
        UUID.fromString("3147d815-6338-b932-f011-16b56d9ac18b") to "walk.anim", // ANIM_AGENT_WALK_ADJUST / AIM_HANDGUN_R
        UUID.fromString("05ddbff8-aaa9-92a1-2b74-8fe77a29b445") to "run.anim", // ANIM_AGENT_RUN
        UUID.fromString("1ab1b236-cd08-21e6-0cbc-0d923fc6eca2") to "run.anim", // ANIM_AGENT_RUN_NEW
        UUID.fromString("33339176-7ddc-9397-94a4-bf3403cbc8f5") to "run.anim", // ANIM_AGENT_WALK_NEW / FEMALE_RUN_NEW alias
        UUID.fromString("85995026-eade-5d78-d364-94a64512cb66") to "run.anim", // ANIM_AGENT_FEMALE_RUN_NEW
        UUID.fromString("1cb562b0-ba21-2202-efb3-30f82cdf9595") to "stride.anim", // ANIM_AGENT_STRIDE
        // Sits
        UUID.fromString("1a5fe8ac-a804-8a5d-7cbd-56bd83184568") to "sit.anim", // ANIM_AGENT_SIT
        UUID.fromString("b1709c8d-ecd3-54a1-4f28-d55ac0840782") to "sit.anim", // ANIM_AGENT_SIT_FEMALE
        UUID.fromString("245f3c54-f1c0-bf2e-811f-4d8eed254016") to "sit.anim", // ANIM_AGENT_SIT_GENERIC (legacy alias)
        UUID.fromString("245f3c54-f1c0-bf2e-811f-46d8eeb386e7") to "sit.anim", // ANIM_AGENT_SIT_GENERIC
        UUID.fromString("1c7600d6-661f-b87b-efe2-d7421eb93c86") to "sit_ground.anim", // ANIM_AGENT_SIT_GROUND
        UUID.fromString("a2e76fcd-9360-4f6d-a924-000000000003") to "sit_ground.anim", // ANIM_AGENT_SIT_GROUND_CONSTRAINED (legacy)
        UUID.fromString("1a2bd58e-87ff-0df8-0b4c-53e047b0bb6e") to "sit_ground.anim", // ANIM_AGENT_SIT_GROUND_CONSTRAINED
        UUID.fromString("a8dee56f-2eae-9e7a-05a2-6fb92b97e21e") to "sit_to_stand.anim", // ANIM_AGENT_SIT_TO_STAND
        UUID.fromString("08464f78-3a8e-2944-cba5-0c94aff3af29") to "motorcycle_sit.anim", // ANIM_AGENT_MOTORCYCLE_SIT
        // Flight & hover
        UUID.fromString("aec4610c-757f-bc4e-c092-c6e9caf18daf") to "fly.anim", // ANIM_AGENT_FLY
        UUID.fromString("2b5a38b2-5e00-3a97-a495-4c826bc443e6") to "flyslow.anim", // ANIM_AGENT_FLYSLOW
        UUID.fromString("4ae8016b-31b9-03bb-c401-b1ea941db41d") to "hover.anim", // ANIM_AGENT_HOVER
        UUID.fromString("62c5de58-cb33-5743-3d07-9e4cd4352864") to "hover_up.anim", // ANIM_AGENT_HOVER_UP
        UUID.fromString("20f063ea-8306-2562-0b07-5c853b37b31e") to "hover_down.anim", // ANIM_AGENT_HOVER_DOWN
        // Crouch, fall, jump, land
        UUID.fromString("201f3fdf-cb1f-dbec-201f-7333e328ae7c") to "crouch.anim", // ANIM_AGENT_CROUCH
        UUID.fromString("47f5f6fb-22e5-ae44-f871-73aaaf4a6022") to "crouchwalk.anim", // ANIM_AGENT_CROUCHWALK
        UUID.fromString("666307d9-a860-572d-6fd4-c3ab8865c094") to "falldown.anim", // ANIM_AGENT_FALLDOWN
        UUID.fromString("7a4e87fe-de39-6fcb-6223-024b00893244") to "pre_jump.anim", // ANIM_AGENT_PRE_JUMP
        UUID.fromString("2305bd75-1ca9-b03b-1faa-b176b8a8c49e") to "jump.anim", // ANIM_AGENT_JUMP
        UUID.fromString("7a17b059-12b2-41b1-570a-186368b6aa6f") to "land.anim", // ANIM_AGENT_LAND
        UUID.fromString("f4f00d6e-b9fe-9292-f4cb-0ae06ea58d57") to "soft_land.anim", // ANIM_AGENT_MEDIUM_LAND
        // Turns, typing, presence, viewer utility
        UUID.fromString("56e0ba0d-4a9f-7f27-6117-32f2ebbf6135") to "turn_left.anim", // ANIM_AGENT_TURNLEFT
        UUID.fromString("2d6daa51-3192-6794-8e2e-a15f8338ec30") to "turn_right.anim", // ANIM_AGENT_TURNRIGHT
        UUID.fromString("038fcec9-5ebd-8a8e-0e2e-6e71a0a1ac53") to "turn_180.anim", // ANIM_AGENT_CUSTOMIZE
        UUID.fromString("6883a61a-b27b-5914-a61e-dda118a9ee2c") to "turnback_180.anim", // ANIM_AGENT_CUSTOMIZE_DONE
        UUID.fromString("83ff59fe-2346-f236-9009-4e3608af64c1") to "tryon_shirt.anim", // ANIM_AGENT_TRYON_SHIRT
        UUID.fromString("eae8905b-271a-99e2-4c0e-31106afd100c") to "snapshot.anim", // ANIM_AGENT_SNAPSHOT
        UUID.fromString("c541c47f-e0c0-058b-ad1a-d6ae3a4584d9") to "type.anim", // ANIM_AGENT_TYPE
        UUID.fromString("fd037134-85d4-f241-72c6-4f42164fedee") to "away.anim", // ANIM_AGENT_AWAY
        UUID.fromString("efcf670c-2d18-8128-973a-034ebc806b67") to "busy.anim", // ANIM_AGENT_BUSY / DO_NOT_DISTURB
        // Dances 1..8
        UUID.fromString("b68a3d7c-de9e-fc87-eec8-543d787e5b0d") to "dance1.anim", // ANIM_AGENT_DANCE1
        UUID.fromString("928cae18-e31d-76fd-9cc9-2f55160ff818") to "dance2.anim", // ANIM_AGENT_DANCE2
        UUID.fromString("30047778-10ea-1af7-6881-4db7a3a5a114") to "dance3.anim", // ANIM_AGENT_DANCE3
        UUID.fromString("951469f4-c7b2-c818-9dee-ad7eea8c30b7") to "dance4.anim", // ANIM_AGENT_DANCE4
        UUID.fromString("4bd69a1d-1114-a0b4-625f-84e0a5237155") to "dance5.anim", // ANIM_AGENT_DANCE5
        UUID.fromString("cd28b69b-9c95-bb78-3f94-8d605ff1bb12") to "dance6.anim", // ANIM_AGENT_DANCE6
        UUID.fromString("a54d8ee2-28bb-80a9-7f0c-7afbbe24a5d6") to "dance7.anim", // ANIM_AGENT_DANCE7
        UUID.fromString("b0dc417c-1f11-af36-2e80-7e7489fa7cdc") to "dance8.anim", // ANIM_AGENT_DANCE8
        // Social Library gestures & expressive body animations
        UUID.fromString("9b29cd61-c45b-5689-ded2-91756b8d76a9") to "hello.anim", // ANIM_AGENT_HELLO
        UUID.fromString("9b0c1c4e-8ac7-7969-1494-28c874c4f668") to "clap.anim", // ANIM_AGENT_CLAP
        UUID.fromString("82e99230-c906-1403-4d9c-3889dd98daba") to "bow.anim", // ANIM_AGENT_BOW
        UUID.fromString("9ba1c942-08be-e43a-fb29-16ad440efc50") to "courtbow.anim", // ANIM_AGENT_COURTBOW
        UUID.fromString("db84829b-462c-ee83-1e27-9bbee66bd624") to "blowkiss.anim", // ANIM_AGENT_BLOW_KISS
        UUID.fromString("cd7668a6-7011-d7e2-ead8-fc69eff1a104") to "salute.anim", // ANIM_AGENT_SALUTE
        UUID.fromString("b312b10e-65ab-a0a4-8b3c-1326ea8e3ed9") to "peace.anim", // ANIM_AGENT_PEACE
        UUID.fromString("7db00ccd-f380-f3ee-439d-61968ec69c8a") to "fist_pump.anim", // ANIM_AGENT_FIST_PUMP
        UUID.fromString("709ea28e-1573-c023-8bf8-520c8bc637fa") to "jumpforjoy.anim", // ANIM_AGENT_JUMP_FOR_JOY
        UUID.fromString("c4ca6188-9127-4f31-0158-23c4e2f93304") to "backflip.anim", // ANIM_AGENT_BACKFLIP
        UUID.fromString("15dd911d-be82-2856-26db-27659b142875") to "yes_head.anim", // ANIM_AGENT_YES
        UUID.fromString("b8c8b2a3-9008-1771-3bfc-90924955ab2d") to "yes_happy.anim", // ANIM_AGENT_YES_HAPPY
        UUID.fromString("5a977ed9-7f72-44e9-4c4c-6e913df8ae74") to "no_head.anim", // ANIM_AGENT_NO
        UUID.fromString("d83fa0e5-97ed-7eb2-e798-7bd006215cb4") to "no_unhappy.anim", // ANIM_AGENT_NO_UNHAPPY
        UUID.fromString("17c024cc-eef2-f6a0-3527-9869876d7752") to "point_me.anim", // ANIM_AGENT_POINT_ME
        UUID.fromString("ec952cca-61ef-aa3b-2789-4d1344f016de") to "point_you.anim", // ANIM_AGENT_POINT_YOU
        UUID.fromString("c1bc7f36-3ba0-d844-f93c-93be945d644f") to "angry_fingerwag.anim", // ANIM_AGENT_FINGER_WAG
        UUID.fromString("11000694-3f41-adc2-606b-eee1d66f3724") to "angry_tantrum.anim", // ANIM_AGENT_TANTRUM
        UUID.fromString("6bd01860-4ebd-127a-bb3d-d1427e8e0c42") to "shout.anim", // ANIM_AGENT_SHOUT
        UUID.fromString("5c682a95-6da4-a463-0bf6-0f5b7be129d1") to "talk.anim", // ANIM_AGENT_TALK
        UUID.fromString("7693f268-06c7-ea71-fa21-2b30d6533f8f") to "whisper.anim", // ANIM_AGENT_WHISPER
        UUID.fromString("b1ed7982-c68e-a982-7561-52a88a5298c0") to "whistle.anim", // ANIM_AGENT_WHISTLE
        UUID.fromString("ca5b3f14-3194-7a2b-c894-aa699b718d1f") to "laugh_short.anim", // ANIM_AGENT_LAUGH_SHORT
        UUID.fromString("c0c4030f-c02b-49de-24ba-2331f43fe41c") to "wink_hollywood.anim", // ANIM_AGENT_WINK_HOLLYWOOD
        UUID.fromString("5ea3991f-c293-392e-6860-91dfa01278a3") to "impatient.anim", // ANIM_AGENT_IMPATIENT
        UUID.fromString("315c3a41-a5f3-0ba4-27da-f893f769e69b") to "musclebeach.anim", // ANIM_AGENT_MUSCLE_BEACH
        UUID.fromString("19999406-3a3a-d58c-a2ac-d72e555dcf51") to "kissmybutt.anim", // ANIM_AGENT_KISS_MY_BUTT
        UUID.fromString("f061723d-0a18-754f-66ee-29a44795a32f") to "nyanya.anim", // ANIM_AGENT_NYAH_NYAH
        UUID.fromString("0f86e355-dd31-a61c-fdb0-3a96b9aad05f") to "drink.anim", // ANIM_AGENT_DRINK
        UUID.fromString("349a3801-54f9-bf2c-3bd0-1ac89772af01") to "brush.anim", // ANIM_AGENT_BRUSH
        UUID.fromString("80700431-74ec-a008-14f8-77575e73693f") to "stretch.anim", // ANIM_AGENT_STRETCH
        UUID.fromString("f2bed5f9-9d44-39af-b0cd-257b2a17fe40") to "sleep.anim", // ANIM_AGENT_SLEEP
        UUID.fromString("57abaae6-1d17-7b1b-5f98-6d11a6411276") to "dead.anim", // ANIM_AGENT_DEAD
        UUID.fromString("41426836-7437-7e89-025d-0aa4d10f1d69") to "surf.anim", // ANIM_AGENT_SURF
        UUID.fromString("42ecd00b-9947-a97c-400a-bbc9174c7aeb") to "yoga_float.anim", // ANIM_AGENT_YOGA_FLOAT
        // Expressive body + facial emotion gestures
        UUID.fromString("6b61c8e8-4747-0d75-12d7-e49ff207a4ca") to "express_afraid.anim", // ANIM_AGENT_AFRAID
        UUID.fromString("5747a48e-073e-c331-f6f3-7c2149613d3e") to "express_anger.anim", // ANIM_AGENT_ANGRY
        UUID.fromString("18b3a4b5-b463-bd48-e4b6-71eaac76c515") to "express_laugh.anim", // ANIM_AGENT_BELLY_LAUGH
        UUID.fromString("b906c4ba-703b-1940-32a3-0c7f7d791510") to "express_bored.anim", // ANIM_AGENT_BORED
        UUID.fromString("92624d3e-1068-f1aa-a5ec-8244585193ed") to "express_cry.anim", // ANIM_AGENT_CRY
        UUID.fromString("514af488-9051-044a-b3fc-d4dbf76377c6") to "express_embarrased.anim", // ANIM_AGENT_EMBARRASSED
        UUID.fromString("36f81a92-f076-5893-dc4b-7c3795e487cf") to "express_repulsed.anim", // ANIM_AGENT_REPULSED
        UUID.fromString("0eb702e2-cc5a-9a88-56a5-661a55c0676a") to "express_sad.anim", // ANIM_AGENT_SAD
        UUID.fromString("70ea714f-3a97-d742-1b01-590a8fcd1db5") to "express_shrug.anim", // ANIM_AGENT_SHRUG
        UUID.fromString("313b9881-4302-73c0-c7d0-0e7a36b6c224") to "express_surprise.anim", // ANIM_AGENT_SURPRISE
        UUID.fromString("869ecdad-a44b-671e-3266-56aef2e3ac2e") to "express_wink.anim", // ANIM_AGENT_WINK
        UUID.fromString("9f496bd2-589a-709f-16cc-69bf7df1d36c") to "express_worry.anim", // ANIM_AGENT_WORRY
        // Rock-paper-scissors
        UUID.fromString("35db4f7e-28c2-6679-cea9-3ee108f7fc7f") to "rps_countdown.anim", // ANIM_AGENT_RPS_COUNTDOWN
        UUID.fromString("0836b67f-7f7b-f37b-c00a-460dc1521f5a") to "rps_paper.anim", // ANIM_AGENT_RPS_PAPER
        UUID.fromString("42dd95d5-0bc6-6392-f650-777304946c0f") to "rps_rock.anim", // ANIM_AGENT_RPS_ROCK
        UUID.fromString("16803a9f-5140-e042-4d7b-d28ba247c325") to "rps_scissors.anim", // ANIM_AGENT_RPS_SCISSORS
        // Combat, hold, aim, smoke
        UUID.fromString("f3300ad9-3462-1d07-2044-0fef80062da0") to "punch_l.anim", // ANIM_AGENT_PUNCH_LEFT
        UUID.fromString("c8e42d32-7310-6906-c903-cab5d4a34656") to "punch_r.anim", // ANIM_AGENT_PUNCH_RIGHT
        UUID.fromString("eefc79be-daae-a239-8c04-890f5d23654a") to "punch_onetwo.anim", // ANIM_AGENT_ONETWO_PUNCH
        UUID.fromString("49aea43b-5ac3-8a44-b595-96100af0beda") to "kick_roundhouse_r.anim", // ANIM_AGENT_ROUNDHOUSE_KICK
        UUID.fromString("85428680-6bf9-3e64-b489-6f81087c24bd") to "sword_strike_r.anim", // ANIM_AGENT_SWORD_STRIKE
        UUID.fromString("aa134404-7dac-7aca-2cba-435f9db875ca") to "throw_r.anim", // ANIM_AGENT_THROW_R
        UUID.fromString("b5b4a67d-0aee-30d2-72cd-77b333e932ef") to "aim_r_bazooka.anim", // ANIM_AGENT_AIM_BAZOOKA_R
        UUID.fromString("46bb4359-de38-4ed8-6a22-f1f52fe8f506") to "aim_l_bow.anim", // ANIM_AGENT_AIM_BOW_L
        UUID.fromString("ea633413-8006-180a-c3ba-96dd1d756720") to "aim_r_rifle.anim", // ANIM_AGENT_AIM_RIFLE_R
        UUID.fromString("e04d450d-fdb5-0432-fd68-818aaf5935f8") to "shoot_l_bow.anim", // ANIM_AGENT_SHOOT_BOW_L
        UUID.fromString("ef62d355-c815-4816-2474-b1acc21094a6") to "hold_r_bazooka.anim", // ANIM_AGENT_HOLD_BAZOOKA_R
        UUID.fromString("8b102617-bcba-037b-86c1-b76219f90c88") to "hold_l_bow.anim", // ANIM_AGENT_HOLD_BOW_L
        UUID.fromString("efdc1727-8b8a-c800-4077-975fc27ee2f2") to "hold_r_handgun.anim", // ANIM_AGENT_HOLD_HANDGUN_R
        UUID.fromString("3d94bad0-c55b-7dcc-8763-033c59405d33") to "hold_r_rifle.anim", // ANIM_AGENT_HOLD_RIFLE_R
        UUID.fromString("7570c7b5-1f22-56dd-56ef-a9168241bbb6") to "hold_throw_r.anim", // ANIM_AGENT_HOLD_THROW_R
        UUID.fromString("d2f2ee58-8ad1-06c9-d8d3-3827ba31567a") to "smoke_idle.anim", // ANIM_AGENT_SMOKE_IDLE
        UUID.fromString("6802d553-49da-0778-9f85-1599a2266526") to "smoke_inhale.anim", // ANIM_AGENT_SMOKE_INHALE
        UUID.fromString("0a9fb970-8b44-9114-d3a9-bf69cfe804d6") to "smoke_throw_down.anim", // ANIM_AGENT_SMOKE_THROW_DOWN
    )

    /** Maps canonical built-in Second Life `ANIM_AGENT_EXPRESS_*` UUIDs to direct emote synthesis specs. */
    val EMOTE_MANIFEST: Map<UUID, EmoteSpec> = mapOf(
        UUID.fromString("aa2df84d-cf8f-7218-527b-424a52de766e") to EmoteSpec("express_afraid_emote", duration = 2.0f), // ANIM_AGENT_EXPRESS_AFRAID
        UUID.fromString("1a03b575-9634-b62a-5767-3a679e81f4de") to EmoteSpec("express_anger_emote", duration = 2.0f), // ANIM_AGENT_EXPRESS_ANGER
        UUID.fromString("214aa6c1-ba6a-4578-f27c-ce7688f61d0d") to EmoteSpec("express_bored_emote", duration = 2.5f), // ANIM_AGENT_EXPRESS_BORED
        UUID.fromString("d535471b-85bf-3b4d-a542-93bea4f59d33") to EmoteSpec("express_cry_emote", duration = 2.5f), // ANIM_AGENT_EXPRESS_CRY
        UUID.fromString("d4416ff1-09d3-300f-4183-1b68a19b9fc1") to EmoteSpec("express_disdain", duration = 2.0f), // ANIM_AGENT_EXPRESS_DISDAIN
        UUID.fromString("0b8c8211-d78c-33e8-fa28-c51a9594e424") to EmoteSpec("express_embarrassed_emote", duration = 2.0f), // ANIM_AGENT_EXPRESS_EMBARRASSED
        UUID.fromString("fee3df48-fa3d-1015-1e26-a205810e3001") to EmoteSpec("express_frown", duration = 2.0f), // ANIM_AGENT_EXPRESS_FROWN
        UUID.fromString("1e8d90cc-a84e-e135-884c-7c82c8b03a14") to EmoteSpec("express_kiss", duration = 1.8f), // ANIM_AGENT_EXPRESS_KISS
        UUID.fromString("62570842-0950-96f8-341c-809e65110823") to EmoteSpec("express_laugh_emote", duration = 2.2f), // ANIM_AGENT_EXPRESS_LAUGH
        UUID.fromString("d63bc1f9-fc81-9625-a0c6-007176d82eb7") to EmoteSpec("express_open_mouth", duration = 1.8f), // ANIM_AGENT_EXPRESS_OPEN_MOUTH
        UUID.fromString("f76cda94-41d4-a229-2872-e0296e58afe1") to EmoteSpec("express_repulsed_emote", duration = 2.0f), // ANIM_AGENT_EXPRESS_REPULSED
        UUID.fromString("eb6ebfb2-a4b3-a19c-d388-4dd5c03823f7") to EmoteSpec("express_sad_emote", duration = 2.5f), // ANIM_AGENT_EXPRESS_SAD
        UUID.fromString("a351b1bc-cc94-aac2-7bea-a7e6ebad15ef") to EmoteSpec("express_shrug_emote", duration = 2.0f), // ANIM_AGENT_EXPRESS_SHRUG
        UUID.fromString("b7c7c833-e3d3-c4e3-9fc0-131237446312") to EmoteSpec("express_smile", duration = 2.0f), // ANIM_AGENT_EXPRESS_SMILE
        UUID.fromString("728646d9-cc79-08b2-32d6-937f0a835c24") to EmoteSpec("express_surprise_emote", duration = 1.8f), // ANIM_AGENT_EXPRESS_SURPRISE
        UUID.fromString("835965c6-7f2f-bda2-5deb-2478737f91bf") to EmoteSpec("express_tongue_out", duration = 2.0f), // ANIM_AGENT_EXPRESS_TONGUE_OUT
        UUID.fromString("b92ec1a5-e7ce-a76b-2b05-bcdb9311417e") to EmoteSpec("express_toothsmile", duration = 2.0f), // ANIM_AGENT_EXPRESS_TOOTHSMILE
        UUID.fromString("da020525-4d94-59d6-23d7-81fdebf33148") to EmoteSpec("express_wink_emote", duration = 1.6f), // ANIM_AGENT_EXPRESS_WINK
        UUID.fromString("9c05e5c7-6f07-6ca4-ed5a-b230390c3950") to EmoteSpec("express_worry_emote", duration = 2.2f), // ANIM_AGENT_EXPRESS_WORRY
    )

    fun contains(id: UUID): Boolean = id in MANIFEST || id in EMOTE_MANIFEST

    /** Raw `.anim` bytes by bundled filename, parsed and SHA-256-verified once from the pack. */
    private val packEntries: Map<String, ByteArray> by lazy { loadPack() }

    /**
     * Loads and decodes a bundled built-in animation via [AnimDecoder.decode], or synthesizes a
     * lightweight emote-only [KeyframeAnim] for direct `ANIM_AGENT_EXPRESS_*` UUIDs so
     * [KeyframeAnim.resolvedEmotePose] binds to [AvatarExpressionPoses]. Returns `null` if unknown.
     */
    fun decode(id: UUID): KeyframeAnim? {
        MANIFEST[id]?.let { fileName ->
            val bytes = packEntries[fileName] ?: return null
            return AnimDecoder.decode(bytes)
        }
        EMOTE_MANIFEST[id]?.let { spec ->
            return KeyframeAnim(
                version = 1,
                subVersion = 0,
                basePriority = spec.basePriority,
                duration = spec.duration,
                emoteName = spec.emoteName,
                loopInPoint = 0f,
                loopOutPoint = spec.duration,
                loop = false,
                easeInDuration = spec.easeInDuration,
                easeOutDuration = spec.easeOutDuration,
                handPose = 0,
                joints = emptyList(),
            )
        }
        return null
    }

    /**
     * Parses pack format v1: a [PACK_MAGIC] line, then per entry (sorted by filename) a
     * `<filename> <byte-length> <sha256-hex>` header line, the raw `.anim` bytes, and one
     * LF separator. Fails closed with an empty map on any structural or digest mismatch.
     */
    private fun loadPack(): Map<String, ByteArray> {
        val stream = BundledAnims::class.java.getResourceAsStream(PACK_RESOURCE_PATH) ?: return emptyMap()
        val blob = stream.use { it.readBytes() }
        var pos = 0

        fun readLine(): String? {
            var newline = -1
            for (i in pos until blob.size) {
                if (blob[i] == '\n'.code.toByte()) {
                    newline = i
                    break
                }
            }
            if (newline < 0) return null
            val line = String(blob, pos, newline - pos, Charsets.US_ASCII)
            pos = newline + 1
            return line
        }

        if (readLine() != PACK_MAGIC) return emptyMap()
        val entries = mutableMapOf<String, ByteArray>()
        while (pos < blob.size) {
            val header = readLine()?.split(" ") ?: return emptyMap()
            if (header.size != 3) return emptyMap()
            val (fileName, lengthText, expectedDigest) = header
            val length = lengthText.toIntOrNull() ?: return emptyMap()
            val end = pos + length
            if (length < 0 || end >= blob.size || blob[end] != '\n'.code.toByte()) return emptyMap()
            val data = blob.copyOfRange(pos, end)
            val digest = MessageDigest.getInstance("SHA-256").digest(data).toHexString()
            if (digest != expectedDigest) return emptyMap()
            entries[fileName] = data
            pos = end + 1
        }
        return entries
    }
}
