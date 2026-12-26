package com.nuvio.tv.ui.screens.search

import com.nuvio.tv.domain.model.MetaPreview
import java.text.Normalizer

private val ACCENTS = Regex("\\p{Mn}+")
private val NOT_PLAIN = Regex("[^a-z0-9]+")

/** Lowercase without accents: a remote keyboard makes "rubi" easier to type than "Rubí". */
internal fun String.searchFold(): String =
    Normalizer.normalize(lowercase(), Normalizer.Form.NFD).replace(ACCENTS, "")

/** [searchFold] with punctuation as spaces: "Yo soy Betty, la fea" holds "betty la fea". */
internal fun String.searchWords(): String = searchFold().replace(NOT_PLAIN, " ").trim()

/** iGuani: inside a row, exact title matches first, then titles starting with the search, then the rest. */
internal fun rankForQuery(items: List<MetaPreview>, query: String): List<MetaPreview> {
    fun norm(s: String) = s.searchWords().removePrefix("the ")
    val q = norm(query)
    if (q.isEmpty()) return items
    // Same match: the ones with a poster first, then the order they came in.
    return items.sortedBy { it.poster.isNullOrBlank() }.sortedBy { item ->
        val n = norm(item.name)
        when {
            n == q -> 0
            n.startsWith(q) -> 1
            n.contains(q) -> 2
            else -> 3
        }
    }
}
