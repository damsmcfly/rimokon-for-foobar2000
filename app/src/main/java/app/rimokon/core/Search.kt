package app.rimokon.core

import java.text.Normalizer

object Search {
    private const val FIELD = "%[^%\\s][^%]*%"
    private val field = Regex(FIELD)
    private val ignoreCase = RegexOption.IGNORE_CASE

    /** What can follow a field. "before", "last" and so on would be common words anywhere else. */
    private val comparison = Regex(
        "$FIELD\\s+(?:has|is|greater|less|equal|missing|present|before|after|since|during(?:\\s+last(?:\\s+\\d+)?\\s+[a-z]+)?)\\b", ignoreCase
    )

    /** Only in front of a field. Anywhere else these are part of the text which is searched. */
    private val logic = Regex("\\b(?:and|or|not)\\b(?=\\s*(?:not\\s*)?[(\\s]*$FIELD)", ignoreCase)
    private val sorting = Regex("\\bsort\\s+(?:(?:a|de)scending\\s+)?by\\b(?=\\s*$FIELD)", ignoreCase)

    /** foobar2000 only knows its commands in capitals. In a query with a field it is clear which words are meant as such. */
    fun query(text: String): String {
        if (!field.containsMatchIn(text)) return text
        val compared = comparison.replace(text) {
            val end = it.value.indexOf('%', 1) + 1
            it.value.substring(0, end) + it.value.substring(end).uppercase()
        }
        return sorting.replace(logic.replace(compared) { it.value.uppercase() }) { it.value.uppercase() }
    }

    private val accents = Regex("\\p{Mn}+")

    /** In lower case and without accents, so that "husker" finds "H\u00fcsker". */
    fun fold(text: String): String {
        val lower = text.lowercase()
        return if (lower.all { it.code < 0x80 }) lower else accents.replace(Normalizer.normalize(lower, Normalizer.Form.NFD), "")
    }
}
