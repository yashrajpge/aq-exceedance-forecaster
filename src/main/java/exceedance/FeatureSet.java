package exceedance;

/**
 * The feature sets this project has measured.
 *
 * All three share the five core features (yesterday, 3-day mean, 7-day mean,
 * 7-day maximum, the week before). They differ in what is added on top:
 *
 * <ul>
 *   <li>{@link #CORE} adds nothing. It exists as the control.</li>
 *   <li>{@link #SEASONAL} adds the day of year as a sine/cosine pair, which is
 *       the committed model's feature set.</li>
 *   <li>{@link #BASELINE} adds the station's own trailing 30-day mean and
 *       yesterday's ratio to it. The relative label failed because the model had
 *       no way to say "this day is high for this station"; this is that way.</li>
 * </ul>
 *
 * SEASONAL and BASELINE have the same width on purpose, so comparing them is a
 * comparison of content rather than of capacity.
 */
public enum FeatureSet {
    CORE(5),
    SEASONAL(7),
    BASELINE(7);

    public final int count;

    FeatureSet(int count) {
        this.count = count;
    }

    public static FeatureSet parse(String name) {
        switch (name.toLowerCase()) {
            case "core":
                return CORE;
            case "seasonal":
                return SEASONAL;
            case "baseline":
                return BASELINE;
            default:
                throw new IllegalArgumentException("unknown feature set: " + name);
        }
    }
}
