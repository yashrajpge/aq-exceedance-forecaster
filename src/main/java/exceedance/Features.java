package exceedance;

import java.util.ArrayList;
import java.util.List;

/**
 * Feature construction for "will tomorrow's daily mean exceed the level?".
 *
 * Every feature for a target day is built from days strictly before it: the
 * yesterday/3-day/7-day means, the 7-day maximum, the mean of the week before
 * that, and the day of year as a sine/cosine pair so the model can learn a
 * seasonal shape without a discontinuity at new year.
 *
 * A day is skipped unless the station has at least 14 prior days, so the
 * longest window is always fully populated rather than silently zero-filled.
 */
public final class Features {
    public static final int WARMUP_DAYS = 14;
    public static final int COUNT = 7;
    /** Feature count without the two day-of-year terms. */
    public static final int COUNT_NO_SEASONAL = 5;

    private Features() {}

    public static int count(boolean seasonal) {
        return seasonal ? COUNT : COUNT_NO_SEASONAL;
    }

    public static List<Sample> build(List<Day> series, double threshold) {
        return build(series, threshold, true);
    }

    /**
     * Builds samples with or without the two day-of-year terms.
     *
     * The seasonal terms carry the largest weights in the static fit, and the
     * README argues they act as a season flag rather than a seasonal shape. This
     * switch is how that claim gets tested: drop them, refit, and see whether the
     * walk-forward numbers move.
     */
    public static List<Sample> build(List<Day> series, double threshold, boolean seasonal) {
        List<Sample> samples = new ArrayList<>();
        for (int i = WARMUP_DAYS; i < series.size(); i++) {
            Day target = series.get(i);
            double[] x = new double[count(seasonal)];
            x[0] = mean(series, i - 1, 1);
            x[1] = mean(series, i - 1, 3);
            x[2] = mean(series, i - 1, 7);
            x[3] = max(series, i - 1, 7);
            x[4] = mean(series, i - 8, 7);
            if (seasonal) {
                int dayOfYear = dayOfYear(target.date);
                x[5] = Math.sin(2 * Math.PI * dayOfYear / 365.0);
                x[6] = Math.cos(2 * Math.PI * dayOfYear / 365.0);
            }
            int label = target.mean > threshold ? 1 : 0;
            samples.add(new Sample(x, label, target.station, target.date, target.mean));
        }
        return samples;
    }

    static double mean(List<Day> series, int endInclusive, int count) {
        double total = 0;
        for (int i = endInclusive - count + 1; i <= endInclusive; i++) total += series.get(i).mean;
        return total / count;
    }

    static double max(List<Day> series, int endInclusive, int count) {
        double best = Double.NEGATIVE_INFINITY;
        for (int i = endInclusive - count + 1; i <= endInclusive; i++) {
            best = Math.max(best, series.get(i).mean);
        }
        return best;
    }

    static int dayOfYear(String isoDate) {
        int month = Integer.parseInt(isoDate.substring(5, 7));
        int day = Integer.parseInt(isoDate.substring(8, 10));
        int[] lengths = {31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
        int doy = day;
        for (int m = 0; m < month - 1; m++) doy += lengths[m];
        return doy;
    }
}
