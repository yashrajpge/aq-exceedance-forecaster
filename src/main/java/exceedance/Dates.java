package exceedance;

import java.time.LocalDate;

/**
 * The date arithmetic the backtest needs, in one place.
 *
 * Dates travel through this codebase as ISO {@code YYYY-MM-DD} strings because
 * that is what the archive gives and what the committed CSV holds. String order
 * is chronological for that format, so comparisons stay strings, but window
 * arithmetic needs real calendar days and that is what this class is for.
 */
public final class Dates {
    private Dates() {}

    public static LocalDate parse(String isoDate) {
        return LocalDate.parse(isoDate);
    }

    /** Whole days from {@code earlier} to {@code later}; negative if later is earlier. */
    public static int daysBetween(String earlier, String later) {
        return (int) (parse(later).toEpochDay() - parse(earlier).toEpochDay());
    }

    public static String plusDays(String isoDate, int days) {
        return parse(isoDate).plusDays(days).toString();
    }

    public static String minusDays(String isoDate, int days) {
        return parse(isoDate).minusDays(days).toString();
    }
}
