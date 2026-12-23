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

    /**
     * A p-th percentile per station per day, from that station's trailing window
     * of days strictly before the day being labelled.
     *
     * The frozen form above computes one number per station from everything before
     * a fit boundary, which is a statement about a season: on the committed data
     * the relative label is 0.134 before the boundary and 0.583 after it. A
     * rolling threshold moves with the station, so the question stays "is this day
     * unusual for this station now" and the prevalence does not drift by
     * construction.
     *
     * A station with fewer days in its history than the window uses what it has;
     * a day with no earlier day at all is absent from the result, and relabelling
     * against it fails rather than silently using zero.
     */
    public static Map<String, Map<String, Double>> rollingThresholds(Map<String, List<Day>> series,
                                                                    double percentile, int windowDays) {
        if (percentile <= 0 || percentile > 100) {
            throw new IllegalArgumentException("percentile must be in (0, 100], got " + percentile);
        }
        if (windowDays <= 0) {
            throw new IllegalArgumentException("window must be positive, got " + windowDays);
        }
        Map<String, Map<String, Double>> out = new HashMap<>();
        for (Map.Entry<String, List<Day>> entry : series.entrySet()) {
            List<Day> days = new ArrayList<>(entry.getValue());
            days.sort((a, b) -> a.date.compareTo(b.date));
            Map<String, Double> byDate = new HashMap<>();
            for (int i = 0; i < days.size(); i++) {
                int from = Math.max(0, i - windowDays);
                if (from == i) continue; // no earlier day to measure against
                List<Double> values = new ArrayList<>(i - from);
                for (int k = from; k < i; k++) values.add(days.get(k).mean);
                values.sort(Double::compareTo);
                int index = (int) Math.round(percentile / 100.0 * (values.size() - 1));
                index = Math.max(0, Math.min(values.size() - 1, index));
                byDate.put(days.get(i).date, values.get(index));
            }
            if (!byDate.isEmpty()) out.put(entry.getKey(), byDate);
        }
        return out;
    }

    /** Re-labels samples against a per-station, per-day threshold. */
    public static List<Sample> relativeRolling(List<Sample> samples,
                                               Map<String, Map<String, Double>> thresholds) {
        List<Sample> out = new ArrayList<>(samples.size());
        for (Sample s : samples) {
            Map<String, Double> byDate = thresholds.get(s.station);
            Double threshold = byDate == null ? null : byDate.get(s.date);
            if (threshold == null) {
                throw new IllegalStateException("no rolling threshold for station " + s.station + " on " + s.date);
            }
            if (Double.isNaN(s.target)) {
                throw new IllegalStateException("sample " + s.station + " " + s.date + " has no target mean");
            }
            out.add(new Sample(s.features, s.target > threshold ? 1 : 0, s.station, s.date, s.target));
        }
        return out;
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
