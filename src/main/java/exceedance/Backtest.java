package exceedance;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Walk-forward backtest.
 *
 * The static evaluation in {@code train} fits once on everything before the
 * split and predicts the whole holdout. That is the wrong shape for a quantity
 * with a drifting base rate, and the README shows what it costs: the model's
 * probabilities saturate after the monsoon and a one-line persistence rule beats
 * it. This class does the evaluation the model actually needs. For each refit
 * boundary it trains on the days before that boundary only (optionally a
 * trailing window, optionally with recency weights), then predicts forward until
 * the next boundary. No prediction ever comes from a fit that saw its own date,
 * which the tests assert directly.
 */
public final class Backtest {
    private Backtest() {}

    /** How to refit. */
    public static final class Config {
        public final int windowDays;      // trailing days per fit; 0 means expanding from the start
        public final int refitEveryDays;  // refit cadence
        public final double halfLifeDays; // recency weighting half-life; 0 means uniform weights
        public final int epochs;
        public final double learningRate;
        public final double l2;

        public Config(int windowDays, int refitEveryDays, double halfLifeDays) {
            this(windowDays, refitEveryDays, halfLifeDays, 2000, 0.5, 1e-3);
        }

        public Config(int windowDays, int refitEveryDays, double halfLifeDays,
                      int epochs, double learningRate, double l2) {
            if (refitEveryDays < 1) throw new IllegalArgumentException("refit cadence must be at least one day");
            if (windowDays < 0) throw new IllegalArgumentException("window cannot be negative");
            if (halfLifeDays < 0) throw new IllegalArgumentException("half-life cannot be negative");
            this.windowDays = windowDays;
            this.refitEveryDays = refitEveryDays;
            this.halfLifeDays = halfLifeDays;
            this.epochs = epochs;
            this.learningRate = learningRate;
            this.l2 = l2;
        }

        public String describe() {
            String window = windowDays == 0 ? "expanding window" : "trailing " + windowDays + " days";
            String weights = halfLifeDays == 0 ? "uniform weights" : "half-life " + trim(halfLifeDays) + " days";
            return window + ", refit every " + refitEveryDays + " days, " + weights;
        }

        private static String trim(double value) {
            return value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value);
        }
    }

    /** One out-of-sample prediction, with the last training day behind it. */
    public static final class Prediction {
        public final Sample sample;
        public final double probability;
        public final String fittedThrough;

        Prediction(Sample sample, double probability, String fittedThrough) {
            this.sample = sample;
            this.probability = probability;
            this.fittedThrough = fittedThrough;
        }
    }

    /** The predictions of a backtest run, plus how many fits produced them. */
    public static final class Result {
        public final List<Prediction> predictions;
        public final int refits;

        Result(List<Prediction> predictions, int refits) {
            this.predictions = predictions;
            this.refits = refits;
        }

        public double[] probabilities() {
            double[] out = new double[predictions.size()];
            for (int i = 0; i < out.length; i++) out[i] = predictions.get(i).probability;
            return out;
        }

        public int[] labels() {
            int[] out = new int[predictions.size()];
            for (int i = 0; i < out.length; i++) out[i] = predictions.get(i).sample.label;
            return out;
        }

        public List<Sample> samples() {
            List<Sample> out = new ArrayList<>(predictions.size());
            for (Prediction p : predictions) out.add(p.sample);
            return out;
        }
    }

    /**
     * Predicts every sample dated from {@code startDate} up to {@code endDate}
     * inclusive, refitting as the config says.
     *
     * A boundary whose training set is too small, or holds only one class, is
     * skipped: a fit on one class cannot learn a decision boundary, and silently
     * reporting its 0.5s as predictions would be worse than leaving those days
     * unpredicted. {@link Result#refits} says how many fits actually ran.
     */
    public static Result run(List<Sample> all, String startDate, String endDate, Config config) {
        List<Sample> sorted = new ArrayList<>(all);
        sorted.sort(Comparator.comparing((Sample s) -> s.date));
        List<Prediction> predictions = new ArrayList<>();
        int refits = 0;
        String boundary = startDate;
        while (boundary.compareTo(endDate) <= 0) {
            List<Sample> train = windowBefore(sorted, boundary, config.windowDays);
            if (train.size() >= 30 && positives(train) > 0 && positives(train) < train.size()) {
                double[] weights = weightsFor(train, boundary, config.halfLifeDays);
                // The feature count comes from the samples, so a run without the
                // seasonal terms fits a five-feature model rather than failing.
                Logistic logistic = new Logistic(train.get(0).features.length)
                        .trainWeighted(train, weights, config.learningRate, config.epochs, config.l2);
                refits++;
                String fittedThrough = train.get(train.size() - 1).date;
                String next = Dates.plusDays(boundary, config.refitEveryDays);
                for (Sample s : sorted) {
                    if (s.date.compareTo(boundary) >= 0 && s.date.compareTo(next) < 0
                            && s.date.compareTo(endDate) <= 0) {
                        predictions.add(new Prediction(s, logistic.probability(s.features), fittedThrough));
                    }
                }
            }
            boundary = Dates.plusDays(boundary, config.refitEveryDays);
        }
        return new Result(predictions, refits);
    }

    static List<Sample> windowBefore(List<Sample> sorted, String boundary, int windowDays) {
        String from = windowDays > 0 ? Dates.minusDays(boundary, windowDays) : "";
        List<Sample> kept = new ArrayList<>();
        for (Sample s : sorted) {
            if (s.date.compareTo(boundary) >= 0) break;
            if (windowDays > 0 && s.date.compareTo(from) < 0) continue;
            kept.add(s);
        }
        return kept;
    }

    static double[] weightsFor(List<Sample> train, String boundary, double halfLifeDays) {
        double[] weights = new double[train.size()];
        for (int i = 0; i < train.size(); i++) {
            if (halfLifeDays <= 0) {
                weights[i] = 1.0;
                continue;
            }
            int age = Dates.daysBetween(train.get(i).date, boundary);
            if (age < 0) age = 0;
            weights[i] = Math.pow(0.5, age / halfLifeDays);
        }
        return weights;
    }

    private static int positives(List<Sample> samples) {
        int count = 0;
        for (Sample s : samples) count += s.label;
        return count;
    }
}
