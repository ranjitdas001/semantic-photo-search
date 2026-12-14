package com.ranjit.semanticphotosearch.ui

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class DateSectionsTest {
    @Test fun groupsLocalMidnightAndMonthBoundariesWithoutChangingIndices() {
        val zone = ZoneId.of("Asia/Kolkata")
        val today = LocalDate.of(2027, 1, 1)
        val dates = listOf(0L, 0L, 1L, 2L, 20L, 40L)
        val groups = dateSections(dates, zone, today) { today.minusDays(it).atStartOfDay(zone).toEpochSecond() }
        assertEquals(listOf(
            DateSection("Today", 0, 2),
            DateSection("Yesterday", 2, 1),
            DateSection("December 2026", 3, 2),
            DateSection("November 2026", 5, 1),
        ), groups)
        assertEquals(emptyList<DateSection>(), dateSections(emptyList<Long>(), zone, today) { it })
    }
}
