package exceedance;

/** One station-day of archived PM2.5: the mean the archive holds for that local date. */
public final class Day {
    public final String station;
    public final String date;      // YYYY-MM-DD, station-local
    public final double mean;

    public Day(String station, String date, double mean) {
        this.station = station;
        this.date = date;
        this.mean = mean;
    }
}
