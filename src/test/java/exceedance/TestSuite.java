package exceedance;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The whole suite. Run with:
 *
 *   javac -d out $(find src -name '*.java') && java -cp out exceedance.TestSuite
 *
 * No test framework: the project ships with no dependencies, and a failed
 * assertion should stop the run with the reason, not scroll past it.
 */
public final class TestSuite {
    private static int passed = 0;
    private static final List<String> failures = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        csvParsesFixture();
        csvRejectsBadHeader();
        csvRejectsNonNumericMean();
        featuresUseOnlyPriorDays();
        featuresSkipWarmup();
        dayOfYearIsCorrect();
        logisticSeparatesSyntheticData();
        logisticIsDeterministic();
        metricsAucOnKnownCases();
        metricsAveragePrecisionOnKnownCase();
        metricsBrierAndRates();
        modelRoundTripsThroughDisk();
        modelExceedsAtHalf();
        parseFeaturesAcceptsArrayAndNamedForm();
        parseFeaturesRejectsBadInput();
        serverAnswersHealthAndScore();
        holdoutReportUsesTrainedWeights();
        datesDoCalendarArithmetic();
        uniformWeightsReproducePlainTraining();
        recencyWeightsLeanOnTheRecentClass();
        brierSkillScoreSignsAreRight();
        backtestWindowRespectsItsBoundary();
        backtestWeightsHalvePerHalfLife();
        backtestNeverPredictsFromAFitThatSawTheDay();
        backtestIsDeterministic();
        backtestRespectsAnExplicitForwardWindow();
        stationPercentilesUseOnlyEarlierDays();
        relabellingUsesTheSamplesOwnDay();
        labelPoliciesChangeThePrevalence();
        seasonalFeaturesCanBeDropped();
        baselineFeaturesDescribeTheStationsOwnRegime();
        featureSetsParseAndReportTheirWidth();
        labelComparisonSizesItsModelFromTheSamples();
        rollingThresholdsUseOnlyTheWindowBeforeTheDay();

        System.out.println();
        if (failures.isEmpty()) {
            System.out.println("all " + passed + " checks passed");
        } else {
            System.out.println(passed + " passed, " + failures.size() + " failed:");
            for (String f : failures) System.out.println("  - " + f);
            System.exit(1);
        }
    }

    // --- Csv -----------------------------------------------------------------

    static void csvParsesFixture() throws IOException {
        Path file = Files.createTempFile("daily", ".csv");
        Files.writeString(file, "station,date,mean,samples\n5631,2026-09-02,41.5,24\n5631,2026-09-01,38.0,24\n",
                StandardCharsets.UTF_8);
        Map<String, List<Day>> series = Csv.readDaily(file);
        check("csv: one station", series.size() == 1);
        List<Day> days = series.get("5631");
        check("csv: two rows", days.size() == 2);
        check("csv: sorted by date", days.get(0).date.equals("2026-09-01") && days.get(1).date.equals("2026-09-02"));
        check("csv: mean parsed", Math.abs(days.get(0).mean - 38.0) < 1e-9);
    }

    static void csvRejectsBadHeader() throws IOException {
        Path file = Files.createTempFile("daily", ".csv");
        Files.writeString(file, "station,day,value\n", StandardCharsets.UTF_8);
        check("csv: bad header throws", throwsIo(() -> Csv.readDaily(file)));
    }

    static void csvRejectsNonNumericMean() throws IOException {
        Path file = Files.createTempFile("daily", ".csv");
        Files.writeString(file, "station,date,mean,samples\n5631,2026-09-01,NA,24\n", StandardCharsets.UTF_8);
        check("csv: non-numeric mean throws", throwsIo(() -> Csv.readDaily(file)));
    }

    // --- Features -------------------------------------------------------------

    static void featuresUseOnlyPriorDays() {
        List<Day> series = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            String date = String.format("2026-09-%02d", i + 1 > 30 ? 30 : i + 1);
            series.add(new Day("s", String.format("2026-09-%02d", Math.min(30, i + 1)), 10 + i));
        }
        List<Sample> samples = Features.build(series, 35);
        check("features: one sample per day after warmup", samples.size() == series.size() - Features.WARMUP_DAYS);
        Sample first = samples.get(0);
        // day index 14 has value 24; yesterday is index 13 -> 23
        check("features: yesterday", Math.abs(first.features[0] - 23) < 1e-9);
        check("features: mean of last 3", Math.abs(first.features[1] - 22) < 1e-9);
        check("features: mean of last 7", Math.abs(first.features[2] - 20) < 1e-9);
        check("features: max of last 7", Math.abs(first.features[3] - 23) < 1e-9);
        check("features: mean of the week before", Math.abs(first.features[4] - 13) < 1e-9);
        check("features: label from the day itself", first.label == 0);
    }

    static void featuresSkipWarmup() {
        List<Day> series = new ArrayList<>();
        for (int i = 0; i < 13; i++) series.add(new Day("s", String.format("2026-09-%02d", i + 1), 50));
        check("features: nothing before warmup", Features.build(series, 35).isEmpty());
    }

    static void dayOfYearIsCorrect() {
        check("doy: first of january", Features.dayOfYear("2026-01-01") == 1);
        check("doy: end of february", Features.dayOfYear("2026-02-28") == 59);
        check("doy: end of year", Features.dayOfYear("2026-12-31") == 365);
        check("doy: first of october", Features.dayOfYear("2026-10-01") == 274);
    }

    // --- Logistic -------------------------------------------------------------

    static void logisticSeparatesSyntheticData() {
        List<Sample> samples = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            double level = i;
            double[] x = {level, level, level, level, level, 0, 1};
            samples.add(new Sample(x, level > 20 ? 1 : 0, "s", "2026-09-01"));
        }
        Logistic model = new Logistic(Features.COUNT).train(samples, 0.5, 2000, 1e-3);
        double low = model.probability(new double[] {2, 2, 2, 2, 2, 0, 1});
        double high = model.probability(new double[] {38, 38, 38, 38, 38, 0, 1});
        check("logistic: low level scores low", low < 0.1);
        check("logistic: high level scores high", high > 0.9);
        check("logistic: probabilities stay in range", low > 0 && high < 1);
    }

    static void logisticIsDeterministic() {
        List<Sample> samples = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            double level = (i * 7) % 30;
            double[] x = {level, level * 0.9, level * 0.8, level + 2, level * 0.5, 0.1, -0.9};
            samples.add(new Sample(x, level > 15 ? 1 : 0, "s", "2026-09-01"));
        }
        Logistic a = new Logistic(Features.COUNT).train(samples, 0.3, 500, 1e-3);
        Logistic b = new Logistic(Features.COUNT).train(samples, 0.3, 500, 1e-3);
        double[] wa = a.weights();
        double[] wb = b.weights();
        boolean same = wa.length == wb.length;
        for (int i = 0; same && i < wa.length; i++) same = wa[i] == wb[i];
        check("logistic: training is deterministic", same && a.bias() == b.bias());
    }

    // --- Metrics --------------------------------------------------------------

    static void metricsAucOnKnownCases() {
        double perfect = Metrics.auc(new double[] {0.1, 0.4, 0.6, 0.9}, new int[] {0, 0, 1, 1});
        check("auc: perfect ranking is 1.0", Math.abs(perfect - 1.0) < 1e-9);
        double inverted = Metrics.auc(new double[] {0.9, 0.6, 0.4, 0.1}, new int[] {0, 0, 1, 1});
        check("auc: inverted ranking is 0.0", Math.abs(inverted) < 1e-9);
        double ties = Metrics.auc(new double[] {0.5, 0.5, 0.5, 0.5}, new int[] {0, 1, 0, 1});
        check("auc: all ties is 0.5", Math.abs(ties - 0.5) < 1e-9);
        double known = Metrics.auc(new double[] {0.1, 0.2, 0.3, 0.4}, new int[] {0, 1, 0, 1});
        check("auc: known pairwise case", Math.abs(known - 0.75) < 1e-9);
        check("auc: one class only is undefined", Double.isNaN(Metrics.auc(new double[] {0.1, 0.2}, new int[] {1, 1})));
    }

    static void metricsAveragePrecisionOnKnownCase() {
        double ap = Metrics.averagePrecision(new double[] {0.9, 0.8, 0.7, 0.1}, new int[] {1, 0, 1, 0});
        // ranking: 1,0,1,0 -> precision at each hit: 1/1, 2/3 -> AP = 0.5*1 + 0.5*0.6667
        check("ap: known case", Math.abs(ap - (0.5 + 0.5 * (2.0 / 3.0))) < 1e-9);
    }

    static void metricsBrierAndRates() {
        double[] probs = {0.9, 0.1, 0.4, 0.6};
        int[] labels = {1, 0, 1, 0};
        check("brier: known value", Math.abs(Metrics.brier(probs, labels) - (0.01 + 0.01 + 0.36 + 0.36) / 4) < 1e-9);
        check("recall: one of two positives at 0.5", Math.abs(Metrics.recall(probs, labels) - 0.5) < 1e-9);
        check("precision: one of two predicted at 0.5", Math.abs(Metrics.precision(probs, labels) - 0.5) < 1e-9);
        check("logloss: positive and finite", Metrics.logLoss(probs, labels) > 0);
        String calibration = Metrics.calibration(probs, labels);
        check("calibration: five bins", calibration.split("\n").length == 5);
    }

    // --- Model ----------------------------------------------------------------

    static void modelRoundTripsThroughDisk() throws IOException {
        List<Sample> samples = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            double level = (i * 5) % 40;
            double[] x = {level, level, level * 0.9, level + 3, level * 0.4, 0.2, -0.8};
            samples.add(new Sample(x, level > 18 ? 1 : 0, "s", "2026-09-01"));
        }
        Logistic logistic = new Logistic(Features.COUNT).train(samples, 0.4, 800, 1e-3);
        Model original = new Model(35, logistic, "test fixture");
        Path file = Files.createTempFile("model", ".txt");
        original.save(file);
        Model loaded = Model.load(file);
        double[] probe = {12, 14, 15, 19, 9, 0.1, -0.9};
        check("model: threshold survives the round trip", loaded.threshold == 35);
        check("model: provenance survives", loaded.provenance.equals("test fixture"));
        check("model: probabilities match",
                Math.abs(loaded.logistic.probability(probe) - original.logistic.probability(probe)) < 1e-12);
        check("model: saved file is readable text",
                Files.readString(file).startsWith("# aq-exceedance-forecaster model"));
    }

    static void modelExceedsAtHalf() {
        double[] flat = new double[Features.COUNT];
        double[] ones = {1, 1, 1, 1, 1, 1, 1};
        Logistic below = new Logistic(Features.COUNT);
        below.setParameters(flat, -1.0);
        below.setScalers(flat, ones);
        check("model: probability below half is not an exceedance", !new Model(35, below, "flat").exceeds(new double[7]));

        Logistic above = new Logistic(Features.COUNT);
        above.setParameters(flat, 1.0);
        above.setScalers(flat, ones);
        Model model = new Model(35, above, "flat");
        check("model: probability above half is an exceedance", model.exceeds(new double[7]));
        check("model: threshold is carried for the caller", model.threshold == 35);
    }

    // --- Server ---------------------------------------------------------------

    static void parseFeaturesAcceptsArrayAndNamedForm() {
        double[] fromArray = Server.parseFeatures("{\"features\":[1,2,3,4,5,0,1]}");
        check("parse: array form", fromArray.length == 7 && Math.abs(fromArray[4] - 5) < 1e-9);
        double[] fromNames = Server.parseFeatures(
                "{\"yesterday\":40,\"mean3\":38,\"mean7\":36,\"max7\":44,\"prior7\":30,\"dayOfYear\":274}");
        check("parse: named form builds the same layout",
                fromNames.length == 7 && Math.abs(fromNames[0] - 40) < 1e-9 && Math.abs(fromNames[3] - 44) < 1e-9);
        check("parse: day of year becomes sine and cosine",
                Math.abs(fromNames[5] - Math.sin(2 * Math.PI * 274 / 365.0)) < 1e-9
                        && Math.abs(fromNames[6] - Math.cos(2 * Math.PI * 274 / 365.0)) < 1e-9);
    }

    static void parseFeaturesRejectsBadInput() {
        check("parse: empty body rejected", throwsIllegal(() -> Server.parseFeatures("")));
        check("parse: wrong feature count rejected", throwsIllegal(() -> Server.parseFeatures("{\"features\":[1,2]}")));
        check("parse: non-number rejected", throwsIllegal(() -> Server.parseFeatures("{\"features\":[1,2,3,4,5,6,x]}")));
        check("parse: missing named field rejected", throwsIllegal(() -> Server.parseFeatures("{\"yesterday\":1}")));
        check("parse: day of year range checked", throwsIllegal(() -> Server.parseFeatures(
                "{\"yesterday\":1,\"mean3\":1,\"mean7\":1,\"max7\":1,\"prior7\":1,\"dayOfYear\":400}")));
    }

    static void serverAnswersHealthAndScore() throws Exception {
        Logistic logistic = new Logistic(Features.COUNT);
        logistic.setParameters(new double[] {0.5, 0.5, 0.5, 0.5, 0.5, 0, 0}, 0.0);
        logistic.setScalers(new double[] {20, 20, 20, 20, 20, 0, 0}, new double[] {10, 10, 10, 10, 10, 1, 1});
        Model model = new Model(35, logistic, "server fixture");
        HttpServer server = new Server(model).start(0);
        int port = server.getAddress().getPort();
        HttpClient client = HttpClient.newHttpClient();
        try {
            HttpResponse<String> health = client.send(
                    HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/health")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            check("server: health is 200", health.statusCode() == 200);
            check("server: health names the threshold", health.body().contains("\"threshold\":35.0"));

            HttpResponse<String> score = client.send(
                    HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/score"))
                            .POST(HttpRequest.BodyPublishers.ofString("{\"features\":[60,60,60,60,60,0,0]}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            check("server: score is 200", score.statusCode() == 200);
            check("server: score returns a probability and a verdict",
                    score.body().contains("\"probability\"") && score.body().contains("\"exceedance\":true"));

            HttpResponse<String> bad = client.send(
                    HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/score"))
                            .POST(HttpRequest.BodyPublishers.ofString("{\"features\":[]}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            check("server: bad body is a 400 with a message", bad.statusCode() == 400 && bad.body().contains("\"error\""));

            HttpResponse<String> wrongMethod = client.send(
                    HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/score")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            check("server: GET on score is 405", wrongMethod.statusCode() == 405);
        } finally {
            server.stop(0);
        }
    }

    // --- End to end -----------------------------------------------------------

    static void holdoutReportUsesTrainedWeights() throws IOException {
        Path data = Files.createTempFile("daily", ".csv");
        StringBuilder csv = new StringBuilder("station,date,mean,samples\n");
        for (int i = 0; i < 40; i++) {
            int day = i + 1;
            String date = String.format("2026-09-%02d", Math.min(30, day));
            if (day > 30) date = String.format("2026-10-%02d", day - 30);
            double level = 20 + (i % 5) * 6;
            csv.append("s,").append(date).append(',').append(level).append(",24\n");
        }
        Files.writeString(data, csv.toString(), StandardCharsets.UTF_8);
        Map<String, List<Day>> series = Csv.readDaily(data);
        List<Sample> samples = Features.build(series.get("s"), 35);
        Logistic logistic = new Logistic(Features.COUNT).train(samples, 0.5, 500, 1e-3);
        Model model = new Model(35, logistic, "e2e");
        String report = Main.report(model, samples, "test holdout");
        check("report: names the three forecasts",
                report.contains("logistic model") && report.contains("rule: yesterday>x") && report.contains("climatology"));
        check("report: prints the prevalence", report.contains("exceedance prevalence"));
    }


    // --- Dates ---------------------------------------------------------------

    static void datesDoCalendarArithmetic() {
        check("dates: month boundary", Dates.daysBetween("2026-09-01", "2026-10-01") == 30);
        check("dates: across a leap-free february", Dates.daysBetween("2026-02-27", "2026-03-01") == 2);
        check("dates: negative when reversed", Dates.daysBetween("2026-10-01", "2026-09-01") == -30);
        check("dates: plus and minus cancel", Dates.plusDays(Dates.minusDays("2026-10-01", 60), 60).equals("2026-10-01"));
        check("dates: minus crosses the month", Dates.minusDays("2026-10-01", 60).equals("2026-08-02"));
    }

    // --- Weighted training ---------------------------------------------------

    static List<Sample> syntheticSamples() {
        List<Sample> samples = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            double level = i;
            double[] x = {level, level * 0.9, level * 0.8, level + 4, level * 0.5, 0.2, -0.9};
            samples.add(new Sample(x, level > 20 ? 1 : 0, "s", "2026-09-01"));
        }
        return samples;
    }

    static void uniformWeightsReproducePlainTraining() {
        List<Sample> samples = syntheticSamples();
        Logistic plain = new Logistic(Features.COUNT).train(samples, 0.4, 500, 1e-3);
        double[] ones = new double[samples.size()];
        java.util.Arrays.fill(ones, 1.0);
        Logistic weighted = new Logistic(Features.COUNT).trainWeighted(samples, ones, 0.4, 500, 1e-3);
        double[] a = plain.weights();
        double[] b = weighted.weights();
        boolean same = a.length == b.length && plain.bias() == weighted.bias();
        for (int i = 0; same && i < a.length; i++) same = a[i] == b[i];
        check("weighted training with uniform weights equals plain training", same);
    }

    static void recencyWeightsLeanOnTheRecentClass() {
        List<Sample> samples = syntheticSamples();
        double[] favourHigh = new double[samples.size()];
        for (int i = 0; i < samples.size(); i++) favourHigh[i] = samples.get(i).label == 1 ? 50.0 : 1.0;
        Logistic plain = new Logistic(Features.COUNT).train(samples, 0.4, 800, 1e-3);
        Logistic weighted = new Logistic(Features.COUNT).trainWeighted(samples, favourHigh, 0.4, 800, 1e-3);
        double[] probe = {18, 16, 14, 20, 9, 0.2, -0.9};
        check("weighting the positive class raises its score",
                weighted.probability(probe) > plain.probability(probe));
        check("negative weights are rejected", throwsIllegal(() -> {
            double[] bad = new double[samples.size()];
            bad[0] = -1;
            new Logistic(Features.COUNT).trainWeighted(samples, bad, 0.4, 10, 1e-3);
        }));
        check("weight count must match sample count", throwsIllegal(() -> {
            double[] shortWeights = new double[samples.size() - 1];
            new Logistic(Features.COUNT).trainWeighted(samples, shortWeights, 0.4, 10, 1e-3);
        }));
    }

    static void brierSkillScoreSignsAreRight() {
        int[] labels = {1, 0, 1, 0};
        double[] good = {0.9, 0.1, 0.8, 0.2};
        double[] bad = {0.1, 0.9, 0.2, 0.8};
        check("bss: a forecast against itself is zero",
                Math.abs(Metrics.brierSkillScore(good, labels, good)) < 1e-12);
        check("bss: beating the reference is positive", Metrics.brierSkillScore(good, labels, bad) > 0);
        check("bss: losing to the reference is negative", Metrics.brierSkillScore(bad, labels, good) < 0);
        check("bss: mismatched lengths are rejected",
                throwsIllegal(() -> Metrics.brierSkillScore(good, labels, new double[] {0.5})));
    }

    // --- Backtest ------------------------------------------------------------

    static List<Sample> datedSamples(int days, String start) {
        List<Sample> samples = new ArrayList<>();
        for (int i = 0; i < days; i++) {
            double level = 15 + (i % 7) * 5;
            double[] x = {level, level, level, level + 3, level * 0.6, 0.1, -0.9};
            samples.add(new Sample(x, level > 35 ? 1 : 0, "s", Dates.plusDays(start, i)));
        }
        return samples;
    }

    static void backtestWindowRespectsItsBoundary() {
        List<Sample> samples = datedSamples(40, "2026-09-01");
        List<Sample> window = Backtest.windowBefore(samples, "2026-09-21", 10);
        check("backtest: window holds only days before the boundary",
                window.stream().allMatch(s -> s.date.compareTo("2026-09-21") < 0));
        check("backtest: window length honours the trailing limit", window.size() == 10);
        check("backtest: expanding window keeps everything before the boundary",
                Backtest.windowBefore(samples, "2026-09-21", 0).size() == 20);
    }

    static void backtestWeightsHalvePerHalfLife() {
        List<Sample> train = datedSamples(10, "2026-09-01");
        double[] weights = Backtest.weightsFor(train, "2026-09-11", 4);
        // The boundary sits one day after the newest sample, so nothing has weight 1;
        // what has to hold is that four days older is half the weight.
        check("backtest: newest day is one day old, so it weighs 0.5^(1/4)",
                Math.abs(weights[9] - Math.pow(0.5, 0.25)) < 1e-9);
        check("backtest: four days older is half the weight", Math.abs(weights[5] - weights[9] / 2) < 1e-9);
        check("backtest: eight days older is a quarter", Math.abs(weights[1] - weights[9] / 4) < 1e-9);
        double[] uniform = Backtest.weightsFor(train, "2026-09-11", 0);
        boolean allOne = true;
        for (double w : uniform) allOne &= w == 1.0;
        check("backtest: a zero half-life means uniform weights", allOne);
    }

    static void backtestNeverPredictsFromAFitThatSawTheDay() {
        List<Sample> samples = datedSamples(90, "2026-08-01");
        Backtest.Config config = new Backtest.Config(30, 7, 14, 400, 0.5, 1e-3);
        Backtest.Result result = Backtest.run(samples, "2026-09-15", "2026-10-29", config);
        check("backtest: produced predictions", !result.predictions.isEmpty());
        check("backtest: ran at least one fit", result.refits > 0);
        boolean clean = true;
        for (Backtest.Prediction p : result.predictions) {
            clean &= p.fittedThrough.compareTo(p.sample.date) < 0;
        }
        check("backtest: every prediction comes from an earlier fit", clean);
    }

    static void backtestIsDeterministic() {
        List<Sample> samples = datedSamples(90, "2026-08-01");
        Backtest.Config config = new Backtest.Config(30, 7, 14, 400, 0.5, 1e-3);
        Backtest.Result a = Backtest.run(samples, "2026-09-15", "2026-10-29", config);
        Backtest.Result b = Backtest.run(samples, "2026-09-15", "2026-10-29", config);
        double[] pa = a.probabilities();
        double[] pb = b.probabilities();
        boolean same = pa.length == pb.length;
        for (int i = 0; same && i < pa.length; i++) same = pa[i] == pb[i];
        check("backtest: two runs agree exactly", same && a.refits == b.refits);
        check("backtest: an impossible cadence is rejected",
                throwsIllegal(() -> new Backtest.Config(30, 0, 14)));
    }

    static void backtestRespectsAnExplicitForwardWindow() {
        List<Sample> samples = datedSamples(90, "2026-08-01");
        Backtest.Config config = new Backtest.Config(30, 7, 0, 300, 0.5, 1e-3);
        Backtest.Result result = Backtest.run(samples, "2026-10-01", "2026-10-20", config);
        check("backtest: a forward window still produces predictions", !result.predictions.isEmpty());
        boolean inside = true;
        for (Backtest.Prediction p : result.predictions) {
            inside &= p.sample.date.compareTo("2026-10-01") >= 0 && p.sample.date.compareTo("2026-10-20") <= 0;
        }
        check("backtest: every prediction falls inside the window it was given", inside);
        check("backtest: the window is what limits the rows, not the data",
                result.predictions.size() == 20);
    }


    // --- Label policies -------------------------------------------------------

    static void stationPercentilesUseOnlyEarlierDays() {
        java.util.Map<String, List<Day>> series = new java.util.LinkedHashMap<>();
        List<Day> days = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            days.add(new Day("s1", String.format("2026-09-%02d", i), i * 10));
        }
        series.put("s1", days);
        java.util.Map<String, Double> thresholds = Labels.stationThresholds(series, "2026-09-06", 50);
        // Days before the boundary are 10,20,30,40,50; the median of five is 30.
        check("labels: percentile uses only days before the boundary",
                Math.abs(thresholds.get("s1") - 30) < 1e-9);
        java.util.Map<String, Double> ninetieth = Labels.stationThresholds(series, "2026-09-11", 90);
        check("labels: the 90th percentile of ten days is the ninth", Math.abs(ninetieth.get("s1") - 90) < 1e-9);
        check("labels: a station with no earlier days is absent",
                Labels.stationThresholds(series, "2026-09-01", 50).isEmpty());
        check("labels: a percentile outside the range is rejected", throwsIllegal(
                () -> Labels.stationThresholds(series, "2026-09-06", 0)));
        check("labels: a percentile above 100 is rejected", throwsIllegal(
                () -> Labels.stationThresholds(series, "2026-09-06", 101)));
    }

    static void relabellingUsesTheSamplesOwnDay() {
        double[] x = {1, 2, 3, 4, 5, 0.1, -0.9};
        List<Sample> samples = new ArrayList<>();
        samples.add(new Sample(x, 0, "s1", "2026-10-01", 40));
        samples.add(new Sample(x, 1, "s1", "2026-10-02", 10));
        java.util.Map<String, Double> thresholds = new java.util.HashMap<>();
        thresholds.put("s1", 25.0);
        List<Sample> relative = Labels.relative(samples, thresholds);
        check("labels: a day above its station threshold becomes positive", relative.get(0).label == 1);
        check("labels: a day below it becomes negative", relative.get(1).label == 0);
        check("labels: the target mean is carried through", relative.get(0).target == 40);
        List<Sample> absolute = Labels.absolute(samples, 25.0);
        check("labels: the absolute policy agrees here", absolute.get(0).label == 1 && absolute.get(1).label == 0);
        check("labels: a sample without a target is refused",
                throwsState(() -> Labels.absolute(List.of(new Sample(x, 0, "s1", "2026-10-01")), 25.0)));
        check("labels: a station without a threshold is refused",
                throwsState(() -> Labels.relative(samples, new java.util.HashMap<>())));
    }

    static void labelPoliciesChangeThePrevalence() {
        List<Sample> samples = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            double[] x = {i, i, i, i, i, 0, 1};
            samples.add(new Sample(x, i > 15 ? 1 : 0, "s1", "2026-09-01", i));
        }
        int absolutePositive = 0;
        for (Sample s : Labels.absolute(samples, 15).subList(0, 20)) absolutePositive += s.label;
        java.util.Map<String, Double> thresholds = new java.util.HashMap<>();
        thresholds.put("s1", 5.0);
        int relativePositive = 0;
        for (Sample s : Labels.relative(samples, thresholds)) relativePositive += s.label;
        check("labels: the absolute policy counts the days above the level", absolutePositive == 4);
        check("labels: the relative policy counts the days above the station level", relativePositive == 14);
    }


    static void seasonalFeaturesCanBeDropped() {
        List<Day> series = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            series.add(new Day("s", Dates.plusDays("2026-09-01", i), 20 + (i % 7) * 5));
        }
        List<Sample> full = Features.build(series, 35, true);
        List<Sample> lean = Features.build(series, 35, false);
        check("features: the default keeps the seasonal terms", full.get(0).features.length == Features.COUNT);
        check("features: dropping them leaves five", lean.get(0).features.length == Features.COUNT_NO_SEASONAL);
        check("features: the count helper agrees", Features.count(false) == lean.get(0).features.length);
        check("features: the first five values are identical either way",
                full.get(0).features[0] == lean.get(0).features[0]
                        && full.get(0).features[4] == lean.get(0).features[4]);
        check("features: labels do not depend on the seasonal switch", full.get(0).label == lean.get(0).label);
    }


    static void baselineFeaturesDescribeTheStationsOwnRegime() {
        List<Day> series = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            series.add(new Day("s", Dates.plusDays("2026-09-01", i), 10 + (i % 2) * 10)); // 10,20,10,20,...
        }
        List<Sample> samples = Features.build(series, 15, FeatureSet.BASELINE);
        check("baseline: seven features", samples.get(0).features.length == 7);
        Sample first = samples.get(0); // target day index 14
        double expected = 0;
        for (int k = 0; k < 14; k++) expected += series.get(k).mean;
        expected /= 14;
        check("baseline: trailing mean over what exists", Math.abs(first.features[5] - expected) < 1e-9);
        check("baseline: ratio is yesterday over the baseline",
                Math.abs(first.features[6] - first.features[0] / expected) < 1e-9);
        Sample late = samples.get(samples.size() - 1);
        int targetIndex = series.size() - 1;
        int from = Math.max(0, targetIndex - Features.BASELINE_DAYS);
        double windowed = 0;
        for (int k = from; k < targetIndex; k++) windowed += series.get(k).mean;
        windowed /= (targetIndex - from);
        check("baseline: a long series uses the full trailing window",
                Math.abs(late.features[5] - windowed) < 1e-9);
        check("baseline: labels do not depend on the feature set",
                Features.build(series, 15, FeatureSet.CORE).get(0).label == first.label);
    }

    static void featureSetsParseAndReportTheirWidth() {
        check("feature sets: core is five", FeatureSet.CORE.count == 5);
        check("feature sets: seasonal is seven", FeatureSet.SEASONAL.count == 7);
        check("feature sets: baseline is seven too, so the comparison is about content",
                FeatureSet.BASELINE.count == 7);
        check("feature sets: parse by name", FeatureSet.parse("baseline") == FeatureSet.BASELINE);
        check("feature sets: parse is case-insensitive", FeatureSet.parse("CORE") == FeatureSet.CORE);
        check("feature sets: an unknown name is rejected",
                throwsIllegal(() -> FeatureSet.parse("kitchen-sink")));
    }

    // --- tiny harness ---------------------------------------------------------

    static List<Sample> narrow(List<Sample> samples, int width) {
        List<Sample> out = new ArrayList<>();
        for (Sample s : samples) {
            out.add(new Sample(java.util.Arrays.copyOf(s.features, width), s.label, s.station, s.date, s.target));
        }
        return out;
    }

    static void labelComparisonSizesItsModelFromTheSamples() {
        List<Sample> seven = datedSamples(40, "2026-09-10");
        List<Sample> five = narrow(seven, Features.COUNT_NO_SEASONAL);
        check("width: empty samples report zero", Features.width(new ArrayList<>()) == 0);
        check("width: seven-feature samples", Features.width(seven) == Features.COUNT);
        check("width: five-feature samples", Features.width(five) == Features.COUNT_NO_SEASONAL);

        String seasonal = Main.labelComparison("absolute: mean > 35", seven, "2026-10-01");
        check("labels: the comparison names the width it trained", seasonal.contains("features: 7"));
        check("labels: the comparison reports a model", seasonal.contains("logistic model"));

        // This sized its model from Features.COUNT and indexed past the end of a
        // five-wide sample, which crashed `labels --features core`.
        String core = Main.labelComparison("absolute: mean > 35", five, "2026-10-01");
        check("labels: a five-feature comparison runs", core.contains("features: 5"));
        check("labels: a five-feature comparison reports a model", core.contains("logistic model"));

        boolean rejected = false;
        try {
            new Logistic(Features.COUNT).train(five, 0.5, 10, 1e-3);
        } catch (IllegalArgumentException e) {
            rejected = e.getMessage().contains("features");
        }
        check("logistic: a model refuses samples of another width", rejected);
    }

    static Map<String, List<Day>> rollingSeries() {
        Map<String, List<Day>> series = new java.util.LinkedHashMap<>();
        List<Day> days = new ArrayList<>();
        double[] means = {10, 20, 30, 40, 50, 60, 70, 80, 90, 100};
        for (int i = 0; i < means.length; i++) {
            days.add(new Day("a", "2026-09-" + String.format("%02d", i + 1), means[i]));
        }
        series.put("a", days);
        return series;
    }

    static void rollingThresholdsUseOnlyTheWindowBeforeTheDay() {
        Map<String, List<Day>> series = rollingSeries();
        Map<String, Map<String, Double>> rolling = Labels.rollingThresholds(series, 90, 3);
        Map<String, Double> byDate = rolling.get("a");
        check("rolling: the first day has no threshold", !byDate.containsKey("2026-09-01"));
        check("rolling: the second day uses the first day only", byDate.get("2026-09-02") == 10.0);
        // Three days of window: 10, 20, 30 for 2026-09-04; p90 by nearest rank is 30.
        check("rolling: the window is the trailing three days", byDate.get("2026-09-04") == 30.0);
        check("rolling: the window moves with the day", byDate.get("2026-09-10") == 90.0);
        check("rolling: every day after the first has a threshold", byDate.size() == 9);

        // A station with fewer days than the window uses what it has.
        Map<String, List<Day>> shortSeries = new java.util.LinkedHashMap<>();
        List<Day> two = new ArrayList<>();
        two.add(new Day("b", "2026-09-01", 5));
        two.add(new Day("b", "2026-09-02", 15));
        shortSeries.put("b", two);
        Map<String, Map<String, Double>> shortRolling = Labels.rollingThresholds(shortSeries, 90, 30);
        check("rolling: a short station still gets a threshold", shortRolling.get("b").get("2026-09-02") == 5.0);

        boolean rejected = false;
        try {
            Labels.rollingThresholds(series, 90, 0);
        } catch (IllegalArgumentException e) {
            rejected = true;
        }
        check("rolling: a window of zero days is rejected", rejected);

        List<Sample> samples = new ArrayList<>();
        double[] x = {1, 1, 1, 1, 1, 0, 0};
        samples.add(new Sample(x, 0, "a", "2026-09-02", 20));
        samples.add(new Sample(x, 0, "a", "2026-09-04", 25));
        List<Sample> relabelled = Labels.relativeRolling(samples, rolling);
        check("rolling: a day above its threshold is positive", relabelled.get(0).label == 1);
        check("rolling: a day below its threshold is negative", relabelled.get(1).label == 0);
    }

    private static void check(String name, boolean condition) {
        if (condition) {
            passed++;
        } else {
            failures.add(name);
        }
    }

    private static boolean throwsIo(IoBody body) {
        try {
            body.run();
            return false;
        } catch (IOException e) {
            return true;
        }
    }

    private static boolean throwsState(Runnable body) {
        try {
            body.run();
            return false;
        } catch (IllegalStateException e) {
            return true;
        }
    }

    private static boolean throwsIllegal(Runnable body) {
        try {
            body.run();
            return false;
        } catch (IllegalArgumentException e) {
            return true;
        }
    }

    private interface IoBody {
        void run() throws IOException;
    }
}
