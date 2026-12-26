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

/** How well a title's name fits, lower being better: the same, starts with it, holds it, or none of these. */
private fun nameRank(name: String, query: String): Int {
    fun norm(s: String) = s.replace("&", " and ").searchWords().removePrefix("the ")
    val n = norm(name)
    val q = norm(query)
    return when {
        // "walle" is WALL-E and "mash" is M*A*S*H
        n == q || n.replace(" ", "") == q.replace(" ", "") -> 0
        n.startsWith(q) -> 1
        n.contains(q) -> 2
        else -> 3
    }
}

/**
 * iGuani: inside a row, exact title matches first, then titles starting with the search, then the rest. Within the
 * same fit the ones with a poster come first, then the order they came in.
 */
internal fun rankForQuery(items: List<MetaPreview>, query: String): List<MetaPreview> =
    if (query.searchWords().isEmpty()) items
    else items.sortedBy { it.poster.isNullOrBlank() }.sortedBy { nameRank(it.name, query) }

/**
 * One row from both sources: up to two exact titles, the backup's best guesses, then everything else. Many obscure
 * films share a famous name, so more exact ones would bury the title meant.
 */
internal fun mergeSearch(main: List<MetaPreview>, backup: List<MetaPreview>, query: String): List<MetaPreview> {
    val ranked = rankForQuery(main, query)
    val exact = ranked.filter { nameRank(it.name, query) == 0 && !it.poster.isNullOrBlank() }.take(2)
    return (exact + backup.take(3) + ranked + backup.drop(3)).distinctBy { it.id }
}
