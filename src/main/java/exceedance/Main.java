package exceedance;

import com.sun.net.httpserver.HttpServer;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Command line entry point.
 *
 *   train    --data data/daily.csv --model models/model.txt [--threshold 35] [--split 2026-10-01]
 *   eval     --data data/daily.csv --model models/model.txt [--threshold 35] [--split 2026-10-01]
 *   backtest --data data/daily.csv --model models/model.txt [--split 2026-10-01]
 *            [--start YYYY-MM-DD] [--end YYYY-MM-DD] [--features core|seasonal|baseline]
 *            [--window 60] [--refit-every 7] [--half-life 30]
 *
 * --start and --end cut the window the backtest predicts over, which is how a
 * forward test runs on days the sensitivity sweep never saw: point it past the
 * last day the project has looked at and nothing changes except which rows are
 * scored.
 *   labels   --data data/daily.csv [--split 2026-10-01] [--threshold 35] [--percentile 90]
 *            [--features core|seasonal|baseline]
 *   serve    --model models/model.txt [--port 8080]
 *
 * train fits on every day before the split date and reports the held-out
 * numbers, so the printed table is an out-of-sample result, not a fit score.
 */
public final class Main {
    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            System.out.println("usage: train|eval|backtest|labels|serve [options]");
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
            case "backtest": {
                Model staticModel = Model.load(modelPath);
                Map<String, List<Day>> series = Csv.readDaily(data);
                List<Sample> all = new ArrayList<>();
                for (List<Day> s : series.values()) all.addAll(Features.build(s, staticModel.threshold));
                List<Sample> holdout = from(all, split);
                if (holdout.isEmpty()) {
                    System.err.println("no station-days on or after " + split);
                    System.exit(1);
                }
                String start = parsed.get("start", split);
                String end = parsed.get("end", "");
                if (end.isEmpty()) {
                    end = holdout.get(0).date;
                    for (Sample s : holdout) if (s.date.compareTo(end) > 0) end = s.date;
                }
                if (start.compareTo(end) > 0) {
                    System.err.println("--start " + start + " is after --end " + end);
                    System.exit(2);
                }
                FeatureSet featureSet = featureSet(parsed);
                if (featureSet != FeatureSet.SEASONAL) {
                    List<Sample> rebuilt = new ArrayList<>();
                    for (List<Day> s : series.values()) {
                        rebuilt.addAll(Features.build(s, staticModel.threshold, featureSet));
                    }
                    all = rebuilt;
                }
                boolean seasonal = featureSet == FeatureSet.SEASONAL;
                Backtest.Config config = new Backtest.Config(
                        Integer.parseInt(parsed.get("window", "60")),
                        Integer.parseInt(parsed.get("refit-every", "7")),
                        Double.parseDouble(parsed.get("half-life", "30")));
                Backtest.Result result = Backtest.run(all, start, end, config);
                if (result.predictions.isEmpty()) {
                    System.err.println("backtest produced no predictions; widen the window or check the data");
                    System.exit(1);
                }
                System.out.println(backtestReport(staticModel, result, config, seasonal, featureSet));
                break;
            }
            case "labels": {
                Map<String, List<Day>> series = Csv.readDaily(data);
                FeatureSet featureSet = featureSet(parsed);
                List<Sample> all = new ArrayList<>();
                for (List<Day> s : series.values()) all.addAll(Features.build(s, threshold, featureSet));
                double percentile = Double.parseDouble(parsed.get("percentile", "90"));
                Map<String, Double> stationThresholds = Labels.stationThresholds(series, split, percentile);
                if (stationThresholds.isEmpty()) {
                    System.err.println("no station has days before " + split);
                    System.exit(1);
                }
                System.out.println("feature set: " + featureSet + " (" + featureSet.count + " features)");
                System.out.println("station " + percentile + "th percentile from days before " + split + ":");
                System.out.println("  " + Labels.describe(stationThresholds));
                System.out.println();
                System.out.println(labelComparison("absolute: mean > " + threshold,
                        Labels.absolute(all, threshold), split));
                System.out.println(labelComparison("station p" + (int) percentile,
                        Labels.relative(all, stationThresholds), split));
                int window = Integer.parseInt(parsed.get("rolling", "0"));
                if (window > 0) {
                    Map<String, Map<String, Double>> rolling =
                            Labels.rollingThresholds(series, percentile, window);
                    List<Sample> relabelled = Labels.relativeRolling(all, rolling);
                    System.out.println(labelComparison("station p" + (int) percentile
                            + " rolling " + window + "d", relabelled, split));
                }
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

    /** Reads --features, with --drop-seasonal kept as the older spelling of core. */
    static FeatureSet featureSet(Args parsed) {
        if ("true".equals(parsed.get("drop-seasonal", "false"))) {
            return FeatureSet.CORE;
        }
        return FeatureSet.parse(parsed.get("features", "seasonal"));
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



    /**
     * Trains one model per label policy and reports the holdout, so the two
     * policies are compared on the same station-days with the same features and
     * the same protocol. The label is the only thing that changes.
     */
    public static String labelComparison(String name, List<Sample> samples, String split) {
        List<Sample> train = before(samples, split);
        List<Sample> test = from(samples, split);
        int trainPositive = 0;
        for (Sample s : train) trainPositive += s.label;
        int testPositive = 0;
        for (Sample s : test) testPositive += s.label;
        StringBuilder out = new StringBuilder();
        out.append("== ").append(name).append('\n');
        out.append(String.format("features: %d%n", Features.width(train)));
        out.append(String.format("train %d rows, prevalence %.3f; holdout %d rows, prevalence %.3f%n",
                train.size(), train.isEmpty() ? 0 : (double) trainPositive / train.size(),
                test.size(), test.isEmpty() ? 0 : (double) testPositive / test.size()));
        if (train.isEmpty() || test.isEmpty()) return out.append("not enough data to compare\n").toString();
        Logistic logistic = new Logistic(Features.width(train)).train(train, 0.5, 4000, 1e-3);
        Model model = new Model(Double.NaN, logistic, "label comparison: " + name);
        double[] probs = new double[test.size()];
        int[] labels = new int[test.size()];
        double[] rule = new double[test.size()];
        double[] climatology = new double[test.size()];
        double positive = 0;
        for (int i = 0; i < test.size(); i++) {
            Sample s = test.get(i);
            probs[i] = logistic.probability(s.features);
            labels[i] = s.label;
            rule[i] = s.features[0] > s.target ? 1.0 : 0.0; // kept only to fill the array; not reported
            positive += s.label;
        }
        double prevalence = positive / test.size();
        java.util.Arrays.fill(climatology, prevalence);
        out.append(String.format("%-22s %7s %7s %7s %7s%n", "forecast", "AUC", "AP", "Brier", "logLoss"));
        out.append(String.format("%-22s %7.3f %7.3f %7.4f %7.4f%n", "logistic model",
                Metrics.auc(probs, labels), Metrics.averagePrecision(probs, labels),
                Metrics.brier(probs, labels), Metrics.logLoss(probs, labels)));
        out.append(String.format("%-22s %7.3f %7.3f %7.4f %7.4f%n", "climatology",
                Metrics.auc(climatology, labels), Metrics.averagePrecision(climatology, labels),
                Metrics.brier(climatology, labels), Metrics.logLoss(climatology, labels)));
        return out.toString();
    }

    /**
     * Walk-forward report: the refit model, the static committed model, the
     * persistence rule and climatology, all on exactly the same station-days so
     * the comparison is like for like. Brier skill score is measured against the
     * rule, so a negative number says the forecast is worse than a rule of thumb.
     */
    public static String backtestReport(Model staticModel, Backtest.Result result, Backtest.Config config) {
        return backtestReport(staticModel, result, config, true, FeatureSet.SEASONAL);
    }

    /**
     * The same report, with the static row omitted when the features changed:
     * the committed model was fitted on seven features, so scoring it against a
     * five-feature run would be a different model, not a comparison.
     */
    public static String backtestReport(Model staticModel, Backtest.Result result, Backtest.Config config,
                                        boolean includeStatic, FeatureSet featureSet) {
        List<Sample> samples = result.samples();
        int n = samples.size();
        double[] walkForward = result.probabilities();
        int[] labels = result.labels();
        double[] stat = new double[n];
        double[] rule = new double[n];
        double positive = 0;
        for (int i = 0; i < n; i++) {
            Sample s = samples.get(i);
            if (includeStatic) {
                stat[i] = staticModel.logistic.probability(s.features);
            }
            rule[i] = s.features[0] > staticModel.threshold ? 1.0 : 0.0;
            positive += s.label;
        }
        double prevalence = positive / n;
        double[] climatology = new double[n];
        java.util.Arrays.fill(climatology, prevalence);

        StringBuilder out = new StringBuilder();
        out.append("== walk-forward backtest\n");
        out.append("config: ").append(config.describe()).append(", ").append(result.refits).append(" fits\n");
        out.append("features: ").append(featureSet).append(" (").append(featureSet.count).append(")\n");
        out.append(String.format("station-days: %d, exceedance prevalence: %.3f (%d positives)%n",
                n, prevalence, (int) positive));
        out.append(String.format("%-24s %7s %7s %7s %7s %7s %7s %8s%n",
                "forecast", "AUC", "AP", "Brier", "logLoss", "prec", "recall", "BSS vs rule"));
        out.append(row("walk-forward model", walkForward, labels, rule));
        if (includeStatic) {
            out.append(row("static model", stat, labels, rule));
        }
        out.append(row("rule: yesterday>x", rule, labels, rule));
        out.append(row("climatology", climatology, labels, rule));

        String earliest = null;
        for (Backtest.Prediction p : result.predictions) {
            if (p.fittedThrough.compareTo(p.sample.date) >= 0) {
                throw new IllegalStateException("prediction for " + p.sample.date
                        + " came from a fit that had already seen " + p.fittedThrough);
            }
            if (earliest == null || p.fittedThrough.compareTo(earliest) < 0) earliest = p.fittedThrough;
        }
        out.append("leakage check: all ").append(n)
           .append(" predictions come from a fit whose last training day is earlier than the day it predicts; earliest training day used was ")
           .append(earliest).append('\n');
        return out.toString();
    }

    private static String row(String name, double[] probs, int[] labels) {
        return row(name, probs, labels, null);
    }

    private static String row(String name, double[] probs, int[] labels, double[] reference) {
        if (reference != null) {
            return String.format("%-24s %7.3f %7.3f %7.4f %7.4f %7.3f %7.3f %8.3f%n",
                    name,
                    Metrics.auc(probs, labels),
                    Metrics.averagePrecision(probs, labels),
                    Metrics.brier(probs, labels),
                    Metrics.logLoss(probs, labels),
                    Metrics.precision(probs, labels),
                    Metrics.recall(probs, labels),
                    Metrics.brierSkillScore(probs, labels, reference));
        }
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
