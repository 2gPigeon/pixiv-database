package com.example.pixiv_database

object ShareTextParser {
    fun extractFirstUrl(input: String): String? {
        return Regex("""https?://[^\s]+""")
            .find(input)
            ?.value
            ?.trimEnd('。', '、', '.', ',', ')', '）', ']', '】', '"', '\'')
    }

    fun extractArtworkId(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.matches(Regex("""\d+"""))) {
            return trimmed
        }

        return Regex("""(?:artworks/|illust_id=)(\d+)""")
            .find(trimmed)
            ?.groupValues
            ?.getOrNull(1)
    }
}
