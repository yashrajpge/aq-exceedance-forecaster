package exceedance;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;

/**
 * A small JSON/HTTP face on the model.
 *
 * GET  /health  -> {"status":"ok","threshold":35.0,"features":7}
 * POST /score   -> {"features":[7 numbers]}  or  {"yesterday":..,"mean3":..,"mean7":..,
 *                  "max7":..,"prior7":..,"dayOfYear":..}
 *                  -> {"probability":..,"exceedance":..,"threshold":..}
 *
 * Every failure is a JSON body with a message and a non-200 status: a client
 * never gets a bare connection drop or an HTML error page from this service.
 */
public final class Server {
    private final Model model;

    public Server(Model model) {
        this.model = model;
    }

    public HttpServer start(int port) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/health", this::handleHealth);
        server.createContext("/score", this::handleScore);
        server.setExecutor(Executors.newFixedThreadPool(4, runnable -> {
            Thread thread = new Thread(runnable, "exceedance-http");
            thread.setDaemon(true);   // a stopped server must not keep the JVM alive
            return thread;
        }));
        server.start();
        return server;
    }

    private void handleHealth(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) {
            send(exchange, 405, "{\"error\":\"method not allowed\"}");
            return;
        }
        send(exchange, 200, String.format("{\"status\":\"ok\",\"threshold\":%.1f,\"features\":%d}",
                model.threshold, Features.COUNT));
    }

    private void handleScore(HttpExchange exchange) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            send(exchange, 405, "{\"error\":\"method not allowed\"}");
            return;
        }
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        double[] features;
        try {
            features = parseFeatures(body);
        } catch (IllegalArgumentException e) {
            send(exchange, 400, "{\"error\":\"" + escape(e.getMessage()) + "\"}");
            return;
        }
        double probability = model.logistic.probability(features);
        send(exchange, 200, String.format(
                "{\"probability\":%.6f,\"exceedance\":%s,\"threshold\":%.1f}",
                probability, probability >= 0.5 ? "true" : "false", model.threshold));
    }

    /** Accepts the raw feature vector or the six named inputs the vector is built from. */
    public static double[] parseFeatures(String body) {
        String json = body == null ? "" : body.trim();
        if (json.isEmpty()) throw new IllegalArgumentException("empty body");
        int arrayStart = json.indexOf('[');
        if (arrayStart >= 0) {
            int arrayEnd = json.indexOf(']', arrayStart);
            if (arrayEnd < 0) throw new IllegalArgumentException("unterminated features array");
            String inner = json.substring(arrayStart + 1, arrayEnd).trim();
            if (inner.isEmpty()) throw new IllegalArgumentException("features array is empty");
            String[] parts = inner.split(",");
            if (parts.length != Features.COUNT) {
                throw new IllegalArgumentException("expected " + Features.COUNT + " features, got " + parts.length);
            }
            double[] features = new double[Features.COUNT];
            for (int i = 0; i < parts.length; i++) features[i] = number(parts[i]);
            return features;
        }
        double yesterday = named(json, "yesterday");
        double mean3 = named(json, "mean3");
        double mean7 = named(json, "mean7");
        double max7 = named(json, "max7");
        double prior7 = named(json, "prior7");
        int dayOfYear = (int) named(json, "dayOfYear");
        if (dayOfYear < 1 || dayOfYear > 366) throw new IllegalArgumentException("dayOfYear out of range");
        return new double[] {
                yesterday, mean3, mean7, max7, prior7,
                Math.sin(2 * Math.PI * dayOfYear / 365.0),
                Math.cos(2 * Math.PI * dayOfYear / 365.0)
        };
    }

    private static double named(String json, String key) {
        int at = json.indexOf("\"" + key + "\"");
        if (at < 0) throw new IllegalArgumentException("missing field: " + key);
        int colon = json.indexOf(':', at);
        if (colon < 0) throw new IllegalArgumentException("missing value for: " + key);
        int end = colon + 1;
        while (end < json.length() && ",}\n\t ".indexOf(json.charAt(end)) < 0) end++;
        return number(json.substring(colon + 1, end));
    }

    private static double number(String raw) {
        try {
            double value = Double.parseDouble(raw.trim());
            if (Double.isNaN(value) || Double.isInfinite(value)) {
                throw new IllegalArgumentException("not a finite number: " + raw.trim());
            }
            return value;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("not a number: " + raw.trim());
        }
    }

    private static String escape(String text) {
        return text.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
