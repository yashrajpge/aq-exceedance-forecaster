package exceedance;

import com.sun.net.httpserver.HttpServer;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Command line entry point.
 *
 *   train --data data/daily.csv --model models/model.txt [--threshold 35] [--split 2026-10-01]
 *   eval  --data data/daily.csv --model models/model.txt [--threshold 35] [--split 2026-10-01]
 *   serve --model models/model.txt [--port 8080]
 *
 * train fits on every day before the split date and reports the held-out
 * numbers, so the printed table is an out-of-sample result, not a fit score.
 */
public final class Main {
    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            System.out.println("usage: train|eval|serve [options]");
            System.exit(2);
        }
        String command = args[0];
        Args parsed = Args.parse(args);
        Path data = Path.of(parsed.get("data", "data/daily.csv"));
        Path modelPath = Path.of(parsed.get("model", "models/model.txt"));
        double threshold = Double.parseDouble(parsed.get("threshold", "35"));
        String split = parsed.get("split", "2026-10-01");

        switch (command) {
            case "train": {
                Map<String, List<Day>> series = Csv.readDaily(data);
                List<Sample> all = new ArrayList<>();
                for (List<Day> s : series.values()) all.addAll(Features.build(s, threshold));
                List<Sample> train = before(all, split);
                List<Sample> test = from(all, split);
                if (train.isEmpty() || test.isEmpty()) {
                    System.err.println("split " + split + " leaves an empty side: train="
                            + train.size() + " test=" + test.size());
                    System.exit(1);
                }
                Logistic logistic = new Logistic(Features.COUNT).train(train, 0.5, 4000, 1e-3);
                Model model = new Model(threshold, logistic,
                        "train=" + train.size() + " rows before " + split + ", features=" + Features.COUNT);
                if (modelPath.getParent() != null) java.nio.file.Files.createDirectories(modelPath.getParent());
                model.save(modelPath);
                System.out.println("trained on " + train.size() + " station-days before " + split
                        + ", threshold " + threshold + " ug/m3");
                System.out.println("saved " + modelPath);
                System.out.println();
                System.out.println(report(model, train, "train (in-sample, before " + split + ")"));
                System.out.println(report(model, test, "holdout (on/after " + split + ")"));
                break;
            }
            case "eval": {
                Model model = Model.load(modelPath);
                Map<String, List<Day>> series = Csv.readDaily(data);
                List<Sample> all = new ArrayList<>();
                for (List<Day> s : series.values()) all.addAll(Features.build(s, model.threshold));
                System.out.println(report(model, from(all, split), "holdout (on/after " + split + ")"));
                break;
            }
            case "serve": {
                Model model = Model.load(modelPath);
                int port = Integer.parseInt(parsed.get("port", "8080"));
                HttpServer server = new Server(model).start(port);
                System.out.println("listening on http://localhost:" + port + " threshold " + model.threshold);
                Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(0)));
                break;
            }
            default:
                System.err.println("unknown command: " + command);
                System.exit(2);
        }
    }

    static List<Sample> before(List<Sample> samples, String split) {
        List<Sample> out = new ArrayList<>();
        for (Sample s : samples) if (s.date.compareTo(split) < 0) out.add(s);
        return out;
    }

    static List<Sample> from(List<Sample> samples, String split) {
        List<Sample> out = new ArrayList<>();
        for (Sample s : samples) if (s.date.compareTo(split) >= 0) out.add(s);
        return out;
    }

    /** Held-out report: the model next to two baselines a reader can check by hand. */
    public static String report(Model model, List<Sample> samples, String title) {
        int n = samples.size();
        double[] probs = new double[n];
        int[] labels = new int[n];
        double[] rule = new double[n];      // yesterday > threshold
        double[] always = new double[n];    // the prevalence, predicted flat
        double positive = 0;
        for (int i = 0; i < n; i++) {
            Sample s = samples.get(i);
            probs[i] = model.logistic.probability(s.features);
            labels[i] = s.label;
            rule[i] = s.features[0] > model.threshold ? 1.0 : 0.0;
            positive += s.label;
        }
        double prevalence = positive / n;
        for (int i = 0; i < n; i++) always[i] = prevalence;

        StringBuilder out = new StringBuilder();
        out.append("== ").append(title).append('\n');
        out.append(String.format("station-days: %d, exceedance prevalence: %.3f (%d positives)%n",
                n, prevalence, (int) positive));
        out.append(String.format("%-22s %7s %7s %7s %7s %7s %7s%n",
                "forecast", "AUC", "AP", "Brier", "logLoss", "prec", "recall"));
        out.append(row("logistic model", probs, labels));
        out.append(row("rule: yesterday>x", rule, labels));
        out.append(row("climatology", always, labels));
        out.append("calibration of the model, 5 bins (predicted vs observed):\n");
        out.append(Metrics.calibration(probs, labels));
        return out.toString();
    }

    private static String row(String name, double[] probs, int[] labels) {
        return String.format("%-22s %7.3f %7.3f %7.4f %7.4f %7.3f %7.3f%n",
                name,
                Metrics.auc(probs, labels),
                Metrics.averagePrecision(probs, labels),
                Metrics.brier(probs, labels),
                Metrics.logLoss(probs, labels),
                Metrics.precision(probs, labels),
                Metrics.recall(probs, labels));
    }

    /** Tiny --key value parser; unknown flags are ignored so the CLI stays forgiving. */
    static final class Args {
        private final Map<String, String> values = new java.util.HashMap<>();

        static Args parse(String[] args) {
            Args parsed = new Args();
            for (int i = 1; i < args.length; i++) {
                if (!args[i].startsWith("--")) continue;
                String key = args[i].substring(2);
                if (i + 1 < args.length && !args[i + 1].startsWith("--")) {
                    parsed.values.put(key, args[i + 1]);
                    i++;
                } else {
                    parsed.values.put(key, "true");
                }
            }
            return parsed;
        }

        String get(String key, String fallback) {
            return values.getOrDefault(key, fallback);
        }
    }
}
