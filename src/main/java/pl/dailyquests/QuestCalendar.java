package pl.dailyquests;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.WeekFields;
import java.util.Locale;
import java.util.function.Consumer;

/** One calendar for all daily NPC limits, assignments and weekly rewards. */
final class QuestCalendar {
    private final Clock clock;
    private final Consumer<String> warnings;
    private ZoneId zone = ZoneId.of("Europe/Warsaw");

    QuestCalendar(Clock clock, Consumer<String> warnings) {
        this.clock = clock;
        this.warnings = warnings;
    }

    boolean configure(String configuredZone) {
        try {
            zone = ZoneId.of(configuredZone);
            return true;
        } catch (RuntimeException ex) {
            warnings.accept("Nieprawidłowa strefa czasowa; zachowano " + zone + ".");
            return false;
        }
    }

    LocalDate date() { return LocalDate.now(clock.withZone(zone)); }
    ZoneId zone() { return zone; }
    String day() { return date().toString(); }
    String week() {
        LocalDate date = date();
        WeekFields iso = WeekFields.ISO;
        return date.get(iso.weekBasedYear()) + "-W"
                + String.format(Locale.ROOT, "%02d", date.get(iso.weekOfWeekBasedYear()));
    }
}
