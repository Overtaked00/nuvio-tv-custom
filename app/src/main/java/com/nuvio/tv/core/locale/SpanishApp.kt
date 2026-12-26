package com.nuvio.tv.core.locale

import android.content.res.Resources
import com.nuvio.tv.LocaleCache

/**
 * iGuani: is the app shown in Spanish? Then it also prefers Spanish audio and shows the Spanish rows.
 * The app's own language wins; it is blank while the app follows the TV's language.
 */
object SpanishApp {
    val isOn: Boolean get() = isSpanish(LocaleCache.localeTag)

    fun isSpanish(appTag: String): Boolean = when (appTag) {
        LocaleCache.UNSET -> false
        "" -> Resources.getSystem().configuration.locales[0]?.language == "es"
        else -> appTag.substringBefore('-').substringBefore('_').equals("es", ignoreCase = true)
    }
}
