package com.nuvio.tv.iguani

import com.nuvio.tv.core.locale.SpanishApp

/** iGuani's own pages (Live TV, Sports) write their words in the code: [english], or [spanish] in an app in Spanish. */
internal fun es(english: String, spanish: String): String = if (SpanishApp.isOn) spanish else english

/** A label those pages also use as an id: compared in English, shown in the app's language. */
internal fun String.inAppLanguage(): String = if (SpanishApp.isOn) LABELS[this] ?: this else this

private val LABELS = mapOf(
    "Live now" to "En vivo ahora", "★ My teams" to "★ Mis equipos", "All" to "Todos", "Soccer" to "Todas las ligas",
    "Later today" to "Más tarde", "Starting soon" to "Por empezar", "Coming up" to "Próximos partidos", "Final" to "Terminados", "Other" to "Otros",
    "▶  Switch to game" to "▶  Ir al partido", "See the game" to "Ver el partido", "Later" to "Después", "Mute alerts" to "Silenciar avisos",
    "Recent" to "Recientes", "★ Favorites" to "★ Favoritos",
    "Tuning in…" to "Sintonizando…", "Checking the best link…" to "Buscando el mejor enlace…",
    "Starting the picture…" to "Iniciando la imagen…", "Trying a backup link…" to "Probando otro enlace…", "Almost there…" to "Ya casi…"
)

/**
 * A football league, named in English by the scoreboard. Names Spanish-language TV uses as they are (Premier League,
 * Champions League) stay.
 */
internal fun String.leagueInAppLanguage(): String = if (SpanishApp.isOn) LEAGUE_NAMES[this] ?: inAppLanguage() else this

private val LEAGUE_NAMES = mapOf(
    "International Friendly" to "Amistosos internacionales", "World Cup Qualifying" to "Eliminatorias al Mundial",
    "Scottish Premiership" to "Liga de Escocia", "Süper Lig" to "Liga de Turquía", "Saudi Pro League" to "Liga de Arabia Saudita",
    "Eredivisie" to "Liga de Holanda", "Championship" to "Segunda de Inglaterra", "LaLiga 2" to "Segunda de España",
    "Serie A" to "Serie A de Italia", "Ligue 1" to "Liga de Francia", "Bundesliga" to "Liga de Alemania",
    "Brasileirão" to "Liga de Brasil"
)

/** Where a game is ("FT", "HT", "67'"): the scoreboard's English short forms spelled out in Spanish. */
internal fun String.gameClockInAppLanguage(): String = if (!SpanishApp.isOn) this else when (uppercase()) {
    "FT" -> "Final"
    "HT" -> "Medio tiempo"
    "AET" -> "Final en tiempo extra"
    "FT-PENS", "PENS", "PEN" -> "Final por penales"
    "ET" -> "Tiempo extra"
    "DELAYED" -> "Retrasado"
    "SUSPENDED" -> "Suspendido"
    "ABANDONED" -> "Interrumpido"
    else -> this
}

/** The channels of a game ("NBC, Tele") without the scoreboard's short forms. */
internal fun String.channelsInAppLanguage(): String =
    if (!SpanishApp.isOn) this else split(", ").joinToString(", ") { CHANNEL_NAMES[it] ?: it }

private val CHANNEL_NAMES = mapOf("Tele" to "Telemundo", "USA Net" to "USA Network", "Uni" to "Univision")

/** A row or pill of a streaming service's page ("Top 10 Shows Today", "Comedy"), named in English in the collection. */
internal fun String.serviceRowInAppLanguage(): String {
    if (!SpanishApp.isOn) return this
    SERVICE_ROWS[trim().lowercase()]?.let { return it }
    if (!startsWith("Top 10", ignoreCase = true)) return this
    val what = when {
        contains("anime movie", ignoreCase = true) -> " películas de anime"
        contains("anime", ignoreCase = true) -> " anime"
        contains("movie", ignoreCase = true) -> " películas"
        contains("show", ignoreCase = true) || contains("series", ignoreCase = true) -> " series"
        else -> ""
    }
    val whenShown = when {
        contains("week", ignoreCase = true) -> " de la semana"
        contains("today", ignoreCase = true) -> " de hoy"
        else -> ""
    }
    return "Top 10$what$whenShown"
}

private val SERVICE_ROWS = mapOf(
    "Originals" to "Originales", "New Movies" to "Películas nuevas", "New Shows" to "Series nuevas", "New Releases" to "Estrenos",
    "Popular Series" to "Series populares", "Popular Shows" to "Series populares", "Popular Movies" to "Películas populares",
    "Popular Anime" to "Anime popular", "Trending" to "Tendencias", "Trending Now" to "Tendencias", "Action" to "Acción",
    "Adventure" to "Aventura", "Animation" to "Animación", "Comedy" to "Comedia", "Crime" to "Crimen", "Drama" to "Drama",
    "Family" to "Familia", "Kids" to "Niños", "Fantasy" to "Fantasía", "Horror" to "Terror", "Mystery" to "Misterio",
    "Romance" to "Romance", "Sci-Fi" to "Ciencia ficción", "Thriller" to "Suspenso", "Documentaries" to "Documentales",
    "Documentary" to "Documentales", "Reality" to "Reality", "Sports" to "Deportes", "Anime Movies" to "Películas de anime",
    "This Season" to "Esta temporada", "Next Season" to "Próxima temporada", "Continue Watching" to "Seguir viendo",
    "Trending Anime" to "Anime en tendencia", "Movies" to "Películas", "Shows" to "Series", "Series" to "Series",
    "Top Rated Movies" to "Películas mejor calificadas", "Top Rated Shows" to "Series mejor calificadas",
    "Top Rated Series" to "Series mejor calificadas", "Top Rated Anime" to "Anime mejor calificado", "Top Rated" to "Mejor calificados",
    "New Series" to "Series nuevas", "New Anime" to "Anime nuevo", "New Episodes" to "Episodios nuevos", "Recently Added" to "Agregados hace poco",
    "Coming Soon" to "Próximamente", "Popular" to "Populares", "Sci-Fi & Fantasy" to "Ciencia ficción y fantasía",
    "Action & Adventure" to "Acción y aventura", "Slice of Life" to "Vida cotidiana", "Supernatural" to "Sobrenatural",
    "Psychological" to "Psicológico", "Music" to "Música", "War" to "Guerra", "History" to "Historia", "Western" to "Del Oeste"
).mapKeys { it.key.lowercase() }
