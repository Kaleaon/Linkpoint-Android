package app.linkpoint.core.chat

import java.util.Locale

/**
 * Curated emoji categories matching Firestorm's emoji picker groups and Linkpoint's chat picker tabs.
 */
enum class EmojiCategory(val id: String) {
    SMILEYS("smileys"),
    GESTURES("gestures"),
    HEARTS("hearts"),
    ANIMALS("animals"),
    OBJECTS("objects"),
}

/**
 * A single Unicode emoji entry with its canonical shortcode, optional aliases, and search keywords.
 */
data class EmojiEntry(
    val glyph: String,
    val shortcode: String,
    val category: EmojiCategory,
    val aliases: List<String> = emptyList(),
    val keywords: List<String> = emptyList(),
) {
    val formattedShortcode: String
        get() = ":$shortcode:"
}

/**
 * Curated, Firestorm-aligned emoji dictionary with canonical shortcodes, aliases, categories,
 * and ranked search modeled on `LLEmojiDictionary` (`llemojidictionary.cpp`).
 */
object EmojiDictionary {
    const val DEFAULT_MAX_RESULTS: Int = 8

    val entries: List<EmojiEntry> = listOf(
        // Smileys
        EmojiEntry("😄", "smile", EmojiCategory.SMILEYS, aliases = listOf("happy"), keywords = listOf("face", "grin", "joy")),
        EmojiEntry("😊", "blush", EmojiCategory.SMILEYS, aliases = listOf("smiling"), keywords = listOf("face", "happy", "warm", "shy")),
        EmojiEntry("😏", "smirk", EmojiCategory.SMILEYS, keywords = listOf("face", "smug", "sly")),
        EmojiEntry("😀", "grinning", EmojiCategory.SMILEYS, keywords = listOf("face", "smile", "happy")),
        EmojiEntry("😃", "smiley", EmojiCategory.SMILEYS, keywords = listOf("face", "smile", "happy")),
        EmojiEntry("😁", "grin", EmojiCategory.SMILEYS, keywords = listOf("face", "beaming", "smile")),
        EmojiEntry("😆", "laughing", EmojiCategory.SMILEYS, aliases = listOf("satisfied", "haha"), keywords = listOf("face", "laugh", "lol")),
        EmojiEntry("😅", "sweat_smile", EmojiCategory.SMILEYS, keywords = listOf("face", "relief", "nervous")),
        EmojiEntry("😂", "joy", EmojiCategory.SMILEYS, aliases = listOf("lol", "tears_of_joy"), keywords = listOf("face", "laugh", "cry")),
        EmojiEntry("🤣", "rofl", EmojiCategory.SMILEYS, keywords = listOf("face", "laugh", "floor")),
        EmojiEntry("😉", "wink", EmojiCategory.SMILEYS, keywords = listOf("face", "flirt")),
        EmojiEntry("😇", "innocent", EmojiCategory.SMILEYS, aliases = listOf("angel"), keywords = listOf("face", "halo")),
        EmojiEntry("🥰", "smiling_face_with_3_hearts", EmojiCategory.SMILEYS, aliases = listOf("in_love", "adore"), keywords = listOf("face", "love", "hearts")),
        EmojiEntry("😍", "heart_eyes", EmojiCategory.SMILEYS, keywords = listOf("face", "love", "crush")),
        EmojiEntry("🤩", "star_struck", EmojiCategory.SMILEYS, aliases = listOf("star_eyes"), keywords = listOf("face", "excited", "wow")),
        EmojiEntry("😘", "kissing_heart", EmojiCategory.SMILEYS, aliases = listOf("kiss"), keywords = listOf("face", "love", "muah")),
        EmojiEntry("😋", "yum", EmojiCategory.SMILEYS, keywords = listOf("face", "delicious", "tongue")),
        EmojiEntry("😎", "sunglasses", EmojiCategory.SMILEYS, aliases = listOf("cool"), keywords = listOf("face", "shades")),
        EmojiEntry("🥳", "partying_face", EmojiCategory.SMILEYS, aliases = listOf("party_face"), keywords = listOf("face", "celebrate", "birthday")),
        EmojiEntry("🤔", "thinking", EmojiCategory.SMILEYS, aliases = listOf("hmm"), keywords = listOf("face", "ponder", "wonder")),
        EmojiEntry("🤗", "hugging", EmojiCategory.SMILEYS, aliases = listOf("hug", "hugs"), keywords = listOf("face", "embrace")),
        EmojiEntry("🙂", "slightly_smiling_face", EmojiCategory.SMILEYS, keywords = listOf("face", "smile")),
        EmojiEntry("😐", "neutral_face", EmojiCategory.SMILEYS, aliases = listOf("meh"), keywords = listOf("face", "blank")),
        EmojiEntry("🙄", "roll_eyes", EmojiCategory.SMILEYS, keywords = listOf("face", "eyeroll", "sarcasm")),
        EmojiEntry("😴", "sleeping", EmojiCategory.SMILEYS, aliases = listOf("zzz"), keywords = listOf("face", "tired", "sleep")),
        EmojiEntry("😮", "open_mouth", EmojiCategory.SMILEYS, aliases = listOf("wow", "surprised"), keywords = listOf("face", "gasp")),
        EmojiEntry("😢", "cry", EmojiCategory.SMILEYS, aliases = listOf("sad"), keywords = listOf("face", "tear")),
        EmojiEntry("😭", "sob", EmojiCategory.SMILEYS, keywords = listOf("face", "crying", "tears")),
        EmojiEntry("😤", "triumph", EmojiCategory.SMILEYS, keywords = listOf("face", "huff", "steam")),
        EmojiEntry("😠", "angry", EmojiCategory.SMILEYS, aliases = listOf("mad"), keywords = listOf("face", "grumpy")),
        EmojiEntry("😱", "scream", EmojiCategory.SMILEYS, keywords = listOf("face", "shock", "scared")),
        EmojiEntry("😳", "flushed", EmojiCategory.SMILEYS, keywords = listOf("face", "embarrassed", "shy")),
        EmojiEntry("🥺", "pleading_face", EmojiCategory.SMILEYS, aliases = listOf("puppy_eyes"), keywords = listOf("face", "please", "cute")),
        EmojiEntry("😈", "smiling_imp", EmojiCategory.SMILEYS, aliases = listOf("devil"), keywords = listOf("face", "mischief")),
        EmojiEntry("👻", "ghost", EmojiCategory.SMILEYS, keywords = listOf("spooky", "halloween")),
        // Gestures
        EmojiEntry("👋", "wave", EmojiCategory.GESTURES, aliases = listOf("hello", "hi", "bye"), keywords = listOf("hand", "greeting")),
        EmojiEntry("👍", "thumbsup", EmojiCategory.GESTURES, aliases = listOf("+1", "yes", "like"), keywords = listOf("hand", "approve", "good")),
        EmojiEntry("👎", "thumbsdown", EmojiCategory.GESTURES, aliases = listOf("-1", "no", "dislike"), keywords = listOf("hand", "reject")),
        EmojiEntry("🙌", "raised_hands", EmojiCategory.GESTURES, aliases = listOf("hooray", "yay"), keywords = listOf("hand", "celebrate")),
        EmojiEntry("👏", "clap", EmojiCategory.GESTURES, aliases = listOf("applause"), keywords = listOf("hand", "bravo")),
        EmojiEntry("🙏", "pray", EmojiCategory.GESTURES, aliases = listOf("please", "thanks", "namaste"), keywords = listOf("hand", "grateful")),
        EmojiEntry("👌", "ok_hand", EmojiCategory.GESTURES, aliases = listOf("okay"), keywords = listOf("hand", "perfect")),
        EmojiEntry("✌️", "v", EmojiCategory.GESTURES, aliases = listOf("peace"), keywords = listOf("hand", "victory")),
        EmojiEntry("🤞", "crossed_fingers", EmojiCategory.GESTURES, aliases = listOf("luck"), keywords = listOf("hand", "hope")),
        EmojiEntry("🤝", "handshake", EmojiCategory.GESTURES, aliases = listOf("deal"), keywords = listOf("hand", "greet", "agree")),
        EmojiEntry("💪", "muscle", EmojiCategory.GESTURES, aliases = listOf("strong", "flex"), keywords = listOf("arm", "power")),
        EmojiEntry("🫶", "heart_hands", EmojiCategory.GESTURES, keywords = listOf("hand", "love", "care")),
        EmojiEntry("🎉", "tada", EmojiCategory.GESTURES, aliases = listOf("party", "congrats"), keywords = listOf("celebrate", "confetti")),
        EmojiEntry("💃", "dancer", EmojiCategory.GESTURES, aliases = listOf("dance"), keywords = listOf("party", "music")),
        // Hearts
        EmojiEntry("❤️", "heart", EmojiCategory.HEARTS, aliases = listOf("red_heart", "love"), keywords = listOf("romance", "like")),
        EmojiEntry("🧡", "orange_heart", EmojiCategory.HEARTS, keywords = listOf("love", "warm")),
        EmojiEntry("💛", "yellow_heart", EmojiCategory.HEARTS, keywords = listOf("love", "friendship")),
        EmojiEntry("💚", "green_heart", EmojiCategory.HEARTS, keywords = listOf("love", "nature")),
        EmojiEntry("💙", "blue_heart", EmojiCategory.HEARTS, keywords = listOf("love", "trust")),
        EmojiEntry("💜", "purple_heart", EmojiCategory.HEARTS, keywords = listOf("love", "magic")),
        EmojiEntry("🖤", "black_heart", EmojiCategory.HEARTS, keywords = listOf("love", "dark", "goth")),
        EmojiEntry("🤍", "white_heart", EmojiCategory.HEARTS, keywords = listOf("love", "pure")),
        EmojiEntry("💔", "broken_heart", EmojiCategory.HEARTS, keywords = listOf("sad", "heartbreak")),
        EmojiEntry("💖", "sparkling_heart", EmojiCategory.HEARTS, keywords = listOf("love", "shine")),
        EmojiEntry("💕", "two_hearts", EmojiCategory.HEARTS, keywords = listOf("love", "affection")),
        EmojiEntry("💞", "revolving_hearts", EmojiCategory.HEARTS, keywords = listOf("love", "cute")),
        EmojiEntry("💓", "heartbeat", EmojiCategory.HEARTS, keywords = listOf("love", "pulse")),
        EmojiEntry("💋", "kiss_mark", EmojiCategory.HEARTS, aliases = listOf("lips"), keywords = listOf("love", "romance")),
        // Animals
        EmojiEntry("🐱", "cat", EmojiCategory.ANIMALS, aliases = listOf("kitty", "neko"), keywords = listOf("pet", "meow")),
        EmojiEntry("🐶", "dog", EmojiCategory.ANIMALS, aliases = listOf("puppy"), keywords = listOf("pet", "woof")),
        EmojiEntry("🦊", "fox", EmojiCategory.ANIMALS, keywords = listOf("animal", "kitsune")),
        EmojiEntry("🐺", "wolf", EmojiCategory.ANIMALS, keywords = listOf("animal", "howl")),
        EmojiEntry("🐻", "bear", EmojiCategory.ANIMALS, keywords = listOf("animal", "cub")),
        EmojiEntry("🐼", "panda_face", EmojiCategory.ANIMALS, aliases = listOf("panda"), keywords = listOf("animal", "cute")),
        EmojiEntry("🐰", "rabbit", EmojiCategory.ANIMALS, aliases = listOf("bunny"), keywords = listOf("animal", "cute")),
        EmojiEntry("🦁", "lion", EmojiCategory.ANIMALS, keywords = listOf("animal", "roar")),
        EmojiEntry("🐉", "dragon", EmojiCategory.ANIMALS, keywords = listOf("fantasy", "fire")),
        EmojiEntry("🦄", "unicorn", EmojiCategory.ANIMALS, keywords = listOf("fantasy", "magic")),
        EmojiEntry("🦋", "butterfly", EmojiCategory.ANIMALS, keywords = listOf("nature", "wings")),
        EmojiEntry("🦉", "owl", EmojiCategory.ANIMALS, keywords = listOf("bird", "night")),
        EmojiEntry("🐦", "bird", EmojiCategory.ANIMALS, keywords = listOf("fly", "chirp")),
        EmojiEntry("🌹", "rose", EmojiCategory.ANIMALS, keywords = listOf("flower", "romance")),
        // Objects
        EmojiEntry("✨", "sparkles", EmojiCategory.OBJECTS, aliases = listOf("sparkle", "magic"), keywords = listOf("shine", "stars")),
        EmojiEntry("🔥", "fire", EmojiCategory.OBJECTS, aliases = listOf("lit", "flame"), keywords = listOf("hot", "burn")),
        EmojiEntry("⭐", "star", EmojiCategory.OBJECTS, keywords = listOf("favorite", "shine")),
        EmojiEntry("🌟", "star2", EmojiCategory.OBJECTS, aliases = listOf("glowing_star"), keywords = listOf("shine", "sparkle")),
        EmojiEntry("☀️", "sunny", EmojiCategory.OBJECTS, aliases = listOf("sun"), keywords = listOf("weather", "day")),
        EmojiEntry("🌙", "crescent_moon", EmojiCategory.OBJECTS, aliases = listOf("moon"), keywords = listOf("night", "sky")),
        EmojiEntry("☕", "coffee", EmojiCategory.OBJECTS, aliases = listOf("cafe"), keywords = listOf("drink", "morning")),
        EmojiEntry("🎂", "birthday", EmojiCategory.OBJECTS, aliases = listOf("cake"), keywords = listOf("celebrate", "party")),
        EmojiEntry("🎁", "gift", EmojiCategory.OBJECTS, aliases = listOf("present"), keywords = listOf("birthday", "box")),
        EmojiEntry("🎵", "musical_note", EmojiCategory.OBJECTS, aliases = listOf("music"), keywords = listOf("song", "sound")),
        EmojiEntry("📷", "camera", EmojiCategory.OBJECTS, aliases = listOf("photo", "snapshot"), keywords = listOf("picture", "lens")),
        EmojiEntry("👑", "crown", EmojiCategory.OBJECTS, keywords = listOf("royal", "king", "queen")),
        EmojiEntry("💎", "gem", EmojiCategory.OBJECTS, aliases = listOf("diamond"), keywords = listOf("jewel", "linden")),
        EmojiEntry("🚀", "rocket", EmojiCategory.OBJECTS, keywords = listOf("space", "launch", "fast")),
        EmojiEntry("💯", "100", EmojiCategory.OBJECTS, aliases = listOf("hundred"), keywords = listOf("perfect", "score")),
        EmojiEntry("✅", "white_check_mark", EmojiCategory.OBJECTS, aliases = listOf("check", "done"), keywords = listOf("yes", "ok")),
        EmojiEntry("❌", "x", EmojiCategory.OBJECTS, aliases = listOf("cross"), keywords = listOf("no", "cancel")),
        EmojiEntry("⚠️", "warning", EmojiCategory.OBJECTS, aliases = listOf("alert"), keywords = listOf("caution", "danger")),
    )

    private val entriesByCategory: Map<EmojiCategory, List<EmojiEntry>> = entries.groupBy { it.category }

    private val indexByEntry: Map<String, Int> = entries.withIndex().associate { (index, entry) ->
        entry.shortcode to index
    }

    private val lookupByToken: Map<String, EmojiEntry> = buildMap {
        for (entry in EmojiDictionary.entries) {
            this[entry.shortcode.lowercase(Locale.ROOT)] = entry
        }
        for (entry in EmojiDictionary.entries) {
            for (alias in entry.aliases) {
                val key = alias.lowercase(Locale.ROOT)
                if (!containsKey(key)) {
                    this[key] = entry
                }
            }
        }
    }

    fun entriesForCategory(category: EmojiCategory): List<EmojiEntry> = entriesByCategory[category].orEmpty()

    /**
     * Resolves an exact canonical shortcode or alias (case-insensitive, with optional surrounding colons).
     */
    fun findByShortcode(rawShortcode: String): EmojiEntry? {
        val normalized = rawShortcode.trim().removePrefix(":").removeSuffix(":").lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return null
        return lookupByToken[normalized]
    }

    /**
     * Resolves persisted recent shortcodes into valid [EmojiEntry] objects, preserving order and
     * skipping unknown or duplicate entries.
     */
    fun resolveRecentEntries(recentShortcodes: List<String>): List<EmojiEntry> {
        if (recentShortcodes.isEmpty()) return emptyList()
        val seen = HashSet<String>(recentShortcodes.size)
        val resolved = ArrayList<EmojiEntry>(recentShortcodes.size)
        for (code in recentShortcodes) {
            val entry = findByShortcode(code) ?: continue
            if (seen.add(entry.shortcode)) {
                resolved.add(entry)
            }
        }
        return resolved
    }

    /**
     * Searches emojis by canonical shortcode, aliases, keywords, and category name.
     * Results are ranked by match specificity, then recency in [recentShortcodes], then shortcode length
     * and dictionary order.
     */
    fun search(
        query: String,
        recentShortcodes: List<String> = emptyList(),
        maxResults: Int = DEFAULT_MAX_RESULTS,
    ): List<EmojiEntry> {
        if (maxResults <= 0) return emptyList()
        val needle = query.trim().removePrefix(":").removeSuffix(":").lowercase(Locale.ROOT)
        if (needle.isEmpty()) {
            return entries.take(maxResults)
        }

        val recentRankByShortcode = HashMap<String, Int>(recentShortcodes.size)
        recentShortcodes.forEachIndexed { idx, raw ->
            val canonical = findByShortcode(raw)?.shortcode ?: return@forEachIndexed
            recentRankByShortcode.putIfAbsent(canonical, idx)
        }

        val ranked = ArrayList<RankedEmoji>()
        for (entry in entries) {
            val matchRank = computeMatchRank(entry, needle) ?: continue
            ranked.add(
                RankedEmoji(
                    entry = entry,
                    matchRank = matchRank,
                    recentRank = recentRankByShortcode[entry.shortcode] ?: Int.MAX_VALUE,
                    shortcodeLength = entry.shortcode.length,
                    dictionaryIndex = indexByEntry[entry.shortcode] ?: Int.MAX_VALUE,
                ),
            )
        }

        ranked.sortWith(
            compareBy<RankedEmoji>(
                { it.matchRank },
                { it.recentRank },
                { it.shortcodeLength },
                { it.dictionaryIndex },
            ),
        )
        return ranked.take(maxResults).map { it.entry }
    }

    private fun computeMatchRank(entry: EmojiEntry, needle: String): Int? {
        val code = entry.shortcode.lowercase(Locale.ROOT)
        if (code == needle) return 0
        if (entry.aliases.any { it.lowercase(Locale.ROOT) == needle }) return 1
        if (code.startsWith(needle)) return 2
        if (entry.aliases.any { it.lowercase(Locale.ROOT).startsWith(needle) }) return 3
        if (
            entry.keywords.any { it.lowercase(Locale.ROOT).startsWith(needle) } ||
            entry.category.id.startsWith(needle)
        ) {
            return 4
        }
        if (
            code.contains(needle) ||
            entry.aliases.any { it.lowercase(Locale.ROOT).contains(needle) } ||
            entry.keywords.any { it.lowercase(Locale.ROOT).contains(needle) }
        ) {
            return 5
        }
        return null
    }

    private data class RankedEmoji(
        val entry: EmojiEntry,
        val matchRank: Int,
        val recentRank: Int,
        val shortcodeLength: Int,
        val dictionaryIndex: Int,
    )
}
