package com.nuvio.tv.core.tmdb

import com.nuvio.tv.data.remote.api.TmdbTheaterFacts
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class TheaterFilmsTest {
    private val adapter = Moshi.Builder().add(KotlinJsonAdapterFactory()).build().adapter(TmdbTheaterFacts::class.java)
    private val today = LocalDate.of(2026, 12, 30)

    private fun only(dates: String, providers: String = "", on: LocalDate = today): Boolean = theaterOnly(
        adapter.fromJson(
            """{"title":"x","release_dates":{"results":[{"iso_3166_1":"US","release_dates":[$dates]}]},
               "watch/providers":{"results":{$providers}}}"""
        )!!, on
    )

    private fun date(day: String, type: Int) = """{"certification":"R","release_date":"${day}T00:00:00.000Z","type":$type}"""

    // Werwulf
    private val werwulf = date("2026-12-09", 1) + "," + date("2026-12-25", 3)

    @Test fun aFilmThatJustOpenedIsOnlyInTheaters() = assertTrue(only(werwulf))

    @Test fun aPreOrderIsNotARelease() = assertTrue(
        only(werwulf, """"CA":{"link":"https://x","buy":[{"provider_id":2,"provider_name":"Store"}]}""")
    )

    @Test fun aDigitalDateStillAheadIsNotARelease() {
        val planned = werwulf + "," + date("2027-01-20", 4)
        assertTrue(only(planned))
        assertFalse(only(planned, on = LocalDate.of(2027, 1, 20)))
    }

    @Test fun outDigitallyOnDiscOrOnTv() = listOf(4, 5, 6).forEach {
        assertFalse(only(werwulf + "," + date("2026-12-29", it)))
    }

    @Test fun rentedOrStreamedSomewhere() {
        assertFalse(only(werwulf, """"US":{"link":"https://x","rent":[{"provider_id":2}]}"""))
        assertFalse(only(werwulf, """"IN":{"link":"https://x","flatrate":[{"provider_id":8}]}"""))
    }

    @Test fun anOldFilmWithoutDatesAtHomeIsNotFlagged() = assertFalse(only(date("1987-05-01", 3)))

    @Test fun neitherIsOneThatHasNotOpenedOrIsUnknown() {
        assertFalse(only(date("2027-02-01", 3)))
        assertFalse(only(date("2026-12-09", 1)))
        assertFalse(only(""))
        assertFalse(theaterOnly(TmdbTheaterFacts(), today))
    }
}
