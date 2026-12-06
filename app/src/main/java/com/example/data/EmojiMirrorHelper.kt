package com.example.data

object EmojiMirrorHelper {

    private val SYSTEM_MEDIA_PLACEHOLDER_PREFIXES = listOf(
        "\uD83D\uDC9F", // 💟 WhatsApp sticker icon
        "\uD83D\uDCF7", // 📷 Photo
        "\uD83C\uDFA5", // 🎥 Video
        "\uD83C\uDFB5", // 🎵 Audio
        "\uD83D\uDC7E", // 👾 GIF
    )

    private val STICKER_PLACEHOLDER_LABELS = setOf(
        "sticker",
        "stika",
        "[sticker / picha]",
    )

    fun isEmojiCodePoint(cp: Int): Boolean =
        cp in 0x1F300..0x1FAFF ||
            cp in 0x2600..0x27BF ||
            cp in 0x2300..0x23FF ||
            cp in 0x2B00..0x2BFF ||
            cp == 0x203C ||
            cp == 0x2049 ||
            cp == 0x2122 ||
            cp == 0x2139 ||
            cp in 0x2194..0x21AA ||
            cp == 0x2934 ||
            cp == 0x2935 ||
            cp == 0x3030 ||
            cp == 0x303D ||
            cp == 0x3297 ||
            cp == 0x3299 ||
            cp == 0xFE0F ||
            cp == 0x20E3

    fun isStickerPlaceholderText(text: String): Boolean {
        val trimmed = text.trim()
        val stripped = trimmed
            .removePrefix("\uD83D\uDC9F")
            .trim()
            .lowercase()
        return stripped in STICKER_PLACEHOLDER_LABELS
    }

    /**
     * Checks whether the actual user message contains emojis (ignoring system media prefix icons
     * such as WhatsApp's "💟 Sticker" label when the sender sent a sticker without typed text).
     */
    fun hasUserTypedEmoji(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        if (isStickerPlaceholderText(trimmed)) return false

        var cleaned = trimmed
        for (prefix in SYSTEM_MEDIA_PLACEHOLDER_PREFIXES) {
            if (cleaned.startsWith(prefix)) {
                val remainder = cleaned.removePrefix(prefix).trim().lowercase()
                if (remainder == "sticker" || remainder == "photo" || remainder == "gif" || remainder == "video") {
                    return false
                }
            }
        }
        return containsEmoji(cleaned)
    }

    fun containsEmoji(text: String): Boolean {
        var index = 0
        while (index < text.length) {
            val cp = text.codePointAt(index)
            if (isEmojiCodePoint(cp)) return true
            index += Character.charCount(cp)
        }
        return false
    }

    fun extractEmojis(text: String, maxCount: Int = 5): String {
        val sb = StringBuilder()
        var count = 0
        var index = 0
        while (index < text.length && count < maxCount) {
            val cp = text.codePointAt(index)
            if (isEmojiCodePoint(cp) && cp != 0xFE0F) {
                sb.appendCodePoint(cp)
                count++
            }
            index += Character.charCount(cp)
        }
        return sb.toString()
    }

    /**
     * Removes emojis cleanly when the sender did not include any emoji in their message.
     */
    fun stripEmojis(text: String): String {
        if (!containsEmoji(text)) return text
        val sb = StringBuilder(text.length)
        var index = 0
        while (index < text.length) {
            val cp = text.codePointAt(index)
            if (!isEmojiCodePoint(cp) && cp != 0x200D) {
                sb.appendCodePoint(cp)
            }
            index += Character.charCount(cp)
        }
        return sb.toString()
            .replace(Regex(" {2,}"), " ")
            .replace(Regex(" \\n"), "\n")
            .trim()
    }

    fun enforceEmojiMirror(reply: String, allowEmojis: Boolean): String {
        val trimmed = reply.trim()
        return if (allowEmojis) trimmed else stripEmojis(trimmed)
    }
}
