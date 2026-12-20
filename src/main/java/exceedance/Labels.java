package exceedance;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Label policies.
 *
 * The default label is absolute: a station-day exceeds when its mean is above a
 * fixed level (35 µg/m³, the US EPA 24-hour standard). That is the number a
 * health-based decision uses, but it makes the task partly a station
 * identification problem, because a station whose median is 9 can never produce
 * a positive and one whose median is 52 produces mostly positives.
 *
 * The relative policy labels each station against its own percentile, computed
 * only from days before the fit boundary. A station that never approaches 35
 * still contributes a balanced mix of labels, and the model is asked the
 * question the absolute label hides: on this station, is this day unusual?
 */
public final class Labels {
    public static final double DEFAULT_PERCENTILE = 90.0;

    private Labels() {}

    /**
     * The p-th percentile of each station's daily means over the days strictly
     * before {@code before}, by nearest rank.
     *
     * A station with no days before the boundary is absent from the result, and
     * relabelling a sample from that station fails rather than silently using
     * zero.
     */
    public static Map<String, Double> stationThresholds(Map<String, List<Day>> series,
                                                        String before, double percentile) {
        if (percentile <= 0 || percentile > 100) {
            throw new IllegalArgumentException("percentile must be in (0, 100], got " + percentile);
        }
        Map<String, Double> thresholds = new HashMap<>();
        for (Map.Entry<String, List<Day>> entry : series.entrySet()) {
            List<Double> values = new ArrayList<>();
            for (Day day : entry.getValue()) {
                if (day.date.compareTo(before) < 0) values.add(day.mean);
            }
            if (values.isEmpty()) continue;
            values.sort(Double::compareTo);
            int index = (int) Math.round(percentile / 100.0 * (values.size() - 1));
            index = Math.max(0, Math.min(values.size() - 1, index));
            thresholds.put(entry.getKey(), values.get(index));
        }
        return thresholds;
    }

    /** Re-labels samples against per-station thresholds, using each sample's own day. */
    public static List<Sample> relative(List<Sample> samples, Map<String, Double> thresholds) {
        List<Sample> out = new ArrayList<>(samples.size());
        for (Sample s : samples) {
            Double threshold = thresholds.get(s.station);
            if (threshold == null) {
                throw new IllegalStateException("no threshold for station " + s.station);
            }
            if (Double.isNaN(s.target)) {
                throw new IllegalStateException("sample " + s.station + " " + s.date + " has no target mean");
            }
            out.add(new Sample(s.features, s.target > threshold ? 1 : 0, s.station, s.date, s.target));
        }
        return out;
    }

    /** Re-labels samples against one absolute level. */
    public static List<Sample> absolute(List<Sample> samples, double threshold) {
        List<Sample> out = new ArrayList<>(samples.size());
        for (Sample s : samples) {
            if (Double.isNaN(s.target)) {
                throw new IllegalStateException("sample " + s.station + " " + s.date + " has no target mean");
            }
            out.add(new Sample(s.features, s.target > threshold ? 1 : 0, s.station, s.date, s.target));
        }
        return out;
    }

    public static String describe(Map<String, Double> thresholds) {
        StringBuilder out = new StringBuilder();
        List<String> stations = new ArrayList<>(thresholds.keySet());
        stations.sort(String::compareTo);
        for (String station : stations) {
            if (out.length() > 0) out.append(", ");
            out.append(station).append('=').append(String.format("%.1f", thresholds.get(station)));
        }
        return out.toString();
    }
}
