package pl.dailyquests;

import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import static org.junit.jupiter.api.Assertions.*;

class QuestCalendarTest {
    @Test void warsawMidnightChangesDayAndIsoWeekTogether() {
        QuestCalendar calendar = calendarAt("2026-12-13T23:30:00Z");
        assertEquals("2026-12-14", calendar.day());
        assertEquals("2026-W51", calendar.week());
        assertTrue(calendar.configure("UTC"));
        assertEquals("2026-12-13", calendar.day());
        assertEquals("2026-W50", calendar.week());
    }

    @Test void invalidReloadKeepsLastValidZoneAndWarns() {
        var warnings = new ArrayList<String>();
        QuestCalendar calendar = new QuestCalendar(Clock.fixed(Instant.parse("2026-12-13T23:30:00Z"), ZoneOffset.UTC), warnings::add);
        assertTrue(calendar.configure("UTC"));
        assertFalse(calendar.configure("not/a/timezone"));
        assertEquals("2026-12-13", calendar.day());
        assertEquals(1, warnings.size());
    }

    @Test void isoWeekUsesWeekBasedYearAcrossNewYear() {
        assertEquals("2020-W53", calendarAt("2021-01-01T10:00:00Z").week());
        assertEquals("2025-W01", calendarAt("2024-12-30T10:00:00Z").week());
    }

    @Test void daylightSavingUsesWarsawRulesWithoutHostTimezone() {
        assertEquals("2026-06-02", calendarAt("2026-06-01T22:30:00Z").day());
        assertEquals("2026-12-01", calendarAt("2026-12-01T22:30:00Z").day());
    }

    private QuestCalendar calendarAt(String instant) {
        return new QuestCalendar(Clock.fixed(Instant.parse(instant), ZoneOffset.UTC), ignored -> {});
    }
}
