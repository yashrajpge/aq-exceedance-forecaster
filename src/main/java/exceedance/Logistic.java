package exceedance;

import java.util.List;

/**
 * L2-regularised logistic regression, trained by full-batch gradient descent.
 *
 * Two things matter for reproducibility: features are standardised with the
 * training mean and standard deviation, and the optimiser starts from zero and
 * uses no randomness, so the same training file always produces the same
 * weights. There is no shuffle and no early stopping to drift with.
 */
public final class Logistic {
    private final double[] mu;
    private final double[] sigma;
    private double[] weights;
    private double bias;

    public Logistic(int featureCount) {
        this.mu = new double[featureCount];
        this.sigma = new double[featureCount];
        this.weights = new double[featureCount];
        this.bias = 0.0;
    }

    /** Trains on the given samples and returns this model. */
    public Logistic train(List<Sample> samples, double learningRate, int epochs, double l2) {
        if (samples.isEmpty()) throw new IllegalArgumentException("no training samples");
        int n = samples.size();
        int d = mu.length;
        for (int j = 0; j < d; j++) {
            double sum = 0;
            for (Sample s : samples) sum += s.features[j];
            double mean = sum / n;
            double sq = 0;
            for (Sample s : samples) sq += (s.features[j] - mean) * (s.features[j] - mean);
            mu[j] = mean;
            sigma[j] = Math.sqrt(sq / n);
            if (sigma[j] < 1e-9) sigma[j] = 1.0;
        }
        double[] scaled = new double[d];
        for (int epoch = 0; epoch < epochs; epoch++) {
            double[] grad = new double[d];
            double gradBias = 0;
            for (Sample s : samples) {
                scale(s.features, scaled);
                double error = sigmoid(dot(weights, scaled) + bias) - s.label;
                for (int j = 0; j < d; j++) grad[j] += error * scaled[j];
                gradBias += error;
            }
            for (int j = 0; j < d; j++) weights[j] -= learningRate * (grad[j] / n + l2 * weights[j]);
            bias -= learningRate * (gradBias / n);
        }
        return this;
    }

    public double probability(double[] raw) {
        double[] scaled = new double[raw.length];
        scale(raw, scaled);
        return sigmoid(dot(weights, scaled) + bias);
    }

    public double[] weights() { return weights.clone(); }

    public double bias() { return bias; }

    public double[] mu() { return mu.clone(); }

    public double[] sigma() { return sigma.clone(); }

    void setScalers(double[] mu, double[] sigma) {
        if (mu.length != this.mu.length || sigma.length != this.sigma.length) {
            throw new IllegalArgumentException("scaler length mismatch");
        }
        System.arraycopy(mu, 0, this.mu, 0, mu.length);
        System.arraycopy(sigma, 0, this.sigma, 0, sigma.length);
    }

    void setParameters(double[] w, double b) {
        if (w.length != weights.length) throw new IllegalArgumentException("weight length mismatch");
        this.weights = w.clone();
        this.bias = b;
    }

    private void scale(double[] raw, double[] out) {
        for (int j = 0; j < raw.length; j++) out[j] = (raw[j] - mu[j]) / sigma[j];
    }

    private static double dot(double[] a, double[] b) {
        double total = 0;
        for (int i = 0; i < a.length; i++) total += a[i] * b[i];
        return total;
    }

    public static double sigmoid(double z) {
        if (z >= 0) {
            double e = Math.exp(-z);
            return 1.0 / (1.0 + e);
        }
        double e = Math.exp(z);
        return e / (1.0 + e);
    }
}
