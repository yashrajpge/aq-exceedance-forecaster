package exceedance;

/** One training row: the features for a day and whether that day exceeded the level. */
public final class Sample {
    public final double[] features;
    public final int label;
    public final String station;
    public final String date;

    public Sample(double[] features, int label, String station, String date) {
        this.features = features;
        this.label = label;
        this.station = station;
        this.date = date;
    }
}
