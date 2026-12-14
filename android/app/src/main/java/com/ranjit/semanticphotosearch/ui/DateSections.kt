package com.ranjit.semanticphotosearch.ui

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class DateSection(val title: String, val start: Int, val count: Int)

// Keep offsets into MediaStore's newest-first list so grid headers never affect pager positions.
internal fun <T> dateSections(
    items: List<T>,
    zone: ZoneId = ZoneId.systemDefault(),
    today: LocalDate = LocalDate.now(zone),
    modifiedSeconds: (T) -> Long,
): List<DateSection> = buildList {
    val month = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
    val yesterday = today.minusDays(1)
    var start = 0
    var title = ""
    items.forEachIndexed { index, item ->
        val date = Instant.ofEpochSecond(modifiedSeconds(item)).atZone(zone).toLocalDate()
        val label = when (date) {
            today -> "Today"
            yesterday -> "Yesterday"
            else -> month.format(date)
        }
        if (label != title) {
            if (index > 0) add(DateSection(title, start, index - start))
            title = label
            start = index
        }
    }
    if (items.isNotEmpty()) add(DateSection(title, start, items.size - start))
}
