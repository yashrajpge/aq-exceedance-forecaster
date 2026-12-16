package exceedance;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads the committed daily file: {@code station,date,mean,samples}.
 *
 * The file is small but it is still external data, so a malformed row fails the
 * load instead of quietly shrinking the training set. Rows come back grouped by
 * station and sorted by date, because every feature for a day is built from the
 * days before it in the same series.
 */
public final class Csv {
    private Csv() {}

    public static Map<String, List<Day>> readDaily(Path path) throws IOException {
        Map<String, List<Day>> byStation = new LinkedHashMap<>();
        try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            String header = reader.readLine();
            if (header == null || !header.startsWith("station,date,mean")) {
                throw new IOException("unexpected header: " + header);
            }
            String line;
            int lineNo = 1;
            while ((line = reader.readLine()) != null) {
                lineNo++;
                if (line.isBlank()) continue;
                String[] parts = line.split(",");
                if (parts.length < 3) throw new IOException("line " + lineNo + ": expected 3 fields");
                String station = parts[0].trim();
                String date = parts[1].trim();
                double mean;
                try {
                    mean = Double.parseDouble(parts[2].trim());
                } catch (NumberFormatException e) {
                    throw new IOException("line " + lineNo + ": mean is not a number: " + parts[2]);
                }
                if (station.isEmpty() || !date.matches("\\d{4}-\\d{2}-\\d{2}")) {
                    throw new IOException("line " + lineNo + ": bad station or date");
                }
                byStation.computeIfAbsent(station, k -> new ArrayList<>()).add(new Day(station, date, mean));
            }
        }
        for (List<Day> series : byStation.values()) {
            series.sort((a, b) -> a.date.compareTo(b.date));
        }
        return byStation;
    }
}
