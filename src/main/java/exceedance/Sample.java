package exceedance;

/**
 * One training row: the features for a day, whether that day exceeded the level,
 * and the day's own mean.
 *
 * The mean is carried so a label policy can be applied after the features are
 * built: the same row can be judged against a fixed level or against its
 * station's own percentile without rebuilding anything.
 */
public final class Sample {
    public final double[] features;
    public final int label;
    public final String station;
    public final String date;
    /** The station-day mean this row is judged on, or NaN when a fixture did not set it. */
    public final double target;

    public Sample(double[] features, int label, String station, String date) {
        this(features, label, station, date, Double.NaN);
    }

    public Sample(double[] features, int label, String station, String date, double target) {
        this.features = features;
        this.label = label;
        this.station = station;
        this.date = date;
        this.target = target;
    }
}
