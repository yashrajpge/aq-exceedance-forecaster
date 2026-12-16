package exceedance;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * A trained model plus the decision threshold it was trained for, saved as
 * plain text so a reviewer can read the weights in a diff.
 */
public final class Model {
    public final double threshold;
    public final Logistic logistic;
    public final String provenance;

    public Model(double threshold, Logistic logistic, String provenance) {
        this.threshold = threshold;
        this.logistic = logistic;
        this.provenance = provenance;
    }

    public boolean exceeds(double[] features) {
        return logistic.probability(features) >= 0.5;
    }

    public void save(Path path) throws IOException {
        StringBuilder out = new StringBuilder();
        out.append("# aq-exceedance-forecaster model\n");
        out.append("provenance ").append(provenance).append('\n');
        out.append("threshold ").append(threshold).append('\n');
        double[] mu = logistic.mu();
        double[] sigma = logistic.sigma();
        double[] w = logistic.weights();
        out.append("features ").append(mu.length).append('\n');
        for (int j = 0; j < mu.length; j++) {
            out.append("scaler ").append(j).append(' ').append(mu[j]).append(' ').append(sigma[j]).append('\n');
        }
        out.append("bias ").append(logistic.bias()).append('\n');
        for (int j = 0; j < w.length; j++) {
            out.append("weight ").append(j).append(' ').append(w[j]).append('\n');
        }
        Files.writeString(path, out.toString(), StandardCharsets.UTF_8);
    }

    public static Model load(Path path) throws IOException {
        List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
        String provenance = "";
        double threshold = Double.NaN;
        int count = -1;
        double[] mu = null;
        double[] sigma = null;
        double bias = 0;
        double[] weights = null;
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] parts = line.split("\\s+");
            switch (parts[0]) {
                case "provenance":
                    provenance = line.substring("provenance ".length());
                    break;
                case "threshold":
                    threshold = Double.parseDouble(parts[1]);
                    break;
                case "features":
                    count = Integer.parseInt(parts[1]);
                    mu = new double[count];
                    sigma = new double[count];
                    weights = new double[count];
                    break;
                case "scaler": {
                    int j = Integer.parseInt(parts[1]);
                    mu[j] = Double.parseDouble(parts[2]);
                    sigma[j] = Double.parseDouble(parts[3]);
                    break;
                }
                case "bias":
                    bias = Double.parseDouble(parts[1]);
                    break;
                case "weight": {
                    int j = Integer.parseInt(parts[1]);
                    weights[j] = Double.parseDouble(parts[2]);
                    break;
                }
                default:
                    throw new IOException("unknown model line: " + line);
            }
        }
        if (count <= 0 || Double.isNaN(threshold)) throw new IOException("incomplete model file: " + path);
        Logistic logistic = new Logistic(count);
        logistic.setParameters(weights, bias);
        logistic.setScalers(mu, sigma);
        return new Model(threshold, logistic, provenance);
    }
}
