package com.nuvio.tv.iguani

import com.nuvio.tv.core.locale.SpanishApp

/** iGuani's own pages (Live TV, Sports) write their words in the code: [english], or [spanish] in an app in Spanish. */
internal fun es(english: String, spanish: String): String = if (SpanishApp.isOn) spanish else english

/** A label those pages also use as an id: compared in English, shown in the app's language. */
internal fun String.inAppLanguage(): String = if (SpanishApp.isOn) LABELS[this] ?: this else this

private val LABELS = mapOf(
    "Live now" to "En vivo ahora", "★ My teams" to "★ Mis equipos", "All" to "Todos", "Soccer" to "Por liga",
    "Later today" to "Más tarde", "Starting soon" to "Por empezar", "Final" to "Terminados", "Other" to "Otros",
    "▶  Switch to game" to "▶  Ir al partido", "Later" to "Después", "Mute alerts" to "Silenciar avisos",
    "Recent" to "Recientes", "★ Favorites" to "★ Favoritos",
    "Tuning in…" to "Sintonizando…", "Checking the best link…" to "Buscando el mejor enlace…",
    "Starting the picture…" to "Iniciando la imagen…", "Trying a backup link…" to "Probando otro enlace…", "Almost there…" to "Ya casi…"
)
