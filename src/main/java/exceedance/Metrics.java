package exceedance;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Discrimination and calibration metrics for a binary probabilistic forecast.
 *
 * AUC is computed from ranks (ties handled by averaging ranks), so it needs no
 * library. Average precision is the area under the precision/recall curve with
 * step interpolation, which is the honest summary when positives are the
 * minority. Brier and the calibration bins say whether the probabilities mean
 * anything, which AUC alone does not.
 */
public final class Metrics {
    private Metrics() {}

    public static double auc(double[] probs, int[] labels) {
        int n = probs.length;
        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) order[i] = i;
        java.util.Arrays.sort(order, Comparator.comparingDouble(i -> probs[i]));
        double[] ranks = new double[n];
        int i = 0;
        while (i < n) {
            int j = i;
            while (j + 1 < n && probs[order[j + 1]] == probs[order[i]]) j++;
            double avgRank = (i + j) / 2.0 + 1.0;
            for (int k = i; k <= j; k++) ranks[order[k]] = avgRank;
            i = j + 1;
        }
        double positives = 0;
        double negatives = 0;
        double rankSum = 0;
        for (int k = 0; k < n; k++) {
            if (labels[k] == 1) {
                positives++;
                rankSum += ranks[k];
            } else {
                negatives++;
            }
        }
        if (positives == 0 || negatives == 0) return Double.NaN;
        return (rankSum - positives * (positives + 1) / 2.0) / (positives * negatives);
    }

    public static double averagePrecision(double[] probs, int[] labels) {
        int n = probs.length;
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < n; i++) order.add(i);
        order.sort((a, b) -> Double.compare(probs[b], probs[a]));
        double positives = 0;
        for (int label : labels) positives += label;
        if (positives == 0) return Double.NaN;
        double tp = 0;
        double ap = 0;
        double previousRecall = 0;
        for (int k = 0; k < n; k++) {
            if (labels[order.get(k)] == 1) tp++;
            double precision = tp / (k + 1);
            double recall = tp / positives;
            ap += (recall - previousRecall) * precision;
            previousRecall = recall;
        }
        return ap;
    }

    public static double brier(double[] probs, int[] labels) {
        double total = 0;
        for (int i = 0; i < probs.length; i++) {
            double d = probs[i] - labels[i];
            total += d * d;
        }
        return total / probs.length;
    }

    /**
     * Brier skill score against a reference forecast: 1 - BS / BS_ref.
     *
     * Positive means the forecast beats the reference, zero means it is no
     * better, negative means it is worse. It is the number that makes "does the
     * model add anything over the rule of thumb" a single signed value instead
     * of two rows a reader has to compare by eye.
     */
    public static double brierSkillScore(double[] probs, int[] labels, double[] referenceProbs) {
        if (probs.length != referenceProbs.length) {
            throw new IllegalArgumentException("forecast and reference lengths differ");
        }
        double reference = brier(referenceProbs, labels);
        if (reference <= 0) return Double.NaN;
        return 1.0 - brier(probs, labels) / reference;
    }

    public static double logLoss(double[] probs, int[] labels) {
        double total = 0;
        for (int i = 0; i < probs.length; i++) {
            double p = Math.min(1 - 1e-12, Math.max(1e-12, probs[i]));
            total += labels[i] == 1 ? -Math.log(p) : -Math.log(1 - p);
        }
        return total / probs.length;
    }

    /** Fraction of positives predicted positive. */
    public static double recall(double[] probs, int[] labels) {
        int tp = 0;
        int actual = 0;
        for (int i = 0; i < probs.length; i++) {
            if (labels[i] == 1) {
                actual++;
                if (probs[i] >= 0.5) tp++;
            }
        }
        return actual == 0 ? Double.NaN : (double) tp / actual;
    }

    /** Of the days predicted positive, the fraction that were. */
    public static double precision(double[] probs, int[] labels) {
        int tp = 0;
        int predicted = 0;
        for (int i = 0; i < probs.length; i++) {
            if (probs[i] >= 0.5) {
                predicted++;
                if (labels[i] == 1) tp++;
            }
        }
        return predicted == 0 ? Double.NaN : (double) tp / predicted;
    }

    /** Predicted mean probability against observed frequency, in 5 equal-width bins. */
    public static String calibration(double[] probs, int[] labels) {
        StringBuilder out = new StringBuilder();
        int bins = 5;
        for (int b = 0; b < bins; b++) {
            double low = b / (double) bins;
            double high = (b + 1) / (double) bins;
            double predicted = 0;
            double observed = 0;
            int count = 0;
            for (int i = 0; i < probs.length; i++) {
                boolean inBin = b == bins - 1 ? probs[i] >= low && probs[i] <= high
                                              : probs[i] >= low && probs[i] < high;
                if (!inBin) continue;
                count++;
                predicted += probs[i];
                observed += labels[i];
            }
            out.append(String.format("%.1f-%.1f n=%d predicted=%.3f observed=%.3f%n",
                    low, high, count, count == 0 ? 0 : predicted / count, count == 0 ? 0 : observed / count));
        }
        return out.toString();
    }
}
