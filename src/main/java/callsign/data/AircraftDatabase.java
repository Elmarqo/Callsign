package callsign.data;

import callsign.config.Config;
import callsign.config.I18n;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.Writer;
import java.io.Reader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * icao24 → type code and registration, from the OpenSky aircraft database kept locally. The full dump
 * (108 MB, 32 columns) is read once after each download and kept as a slim copy with the 3 needed columns,
 * which is what later starts read.
 */
public final class AircraftDatabase {
    public static final Path FILE = Config.DIR.resolve("aircraft-database.csv");
    public static final Path SLIM = Config.DIR.resolve("aircraft-slim.csv");
    private static final String SLIM_HEADER = "icao24,typecode,registration";

    private static final String BUCKET = "https://s3.opensky-network.org/data-samples";
    // Only the monthly "complete" dumps are complete (see the bucket's metadata/README.TXT).
    private static final Pattern COMPLETE_DUMP =
            Pattern.compile("<Key>(metadata/aircraft-database-complete-\\d{4}-\\d{2}\\.csv)</Key>");
    private static final char QUOTE = '\'';

    public record Aircraft(String typeCode, String registration) {
    }

    private final Map<String, Aircraft> byIcao24;

    private AircraftDatabase(Map<String, Aircraft> byIcao24) {
        this.byIcao24 = byIcao24;
    }

    /** Used when the database cannot be loaded: every type is then unknown. */
    public static AircraftDatabase empty() {
        return new AircraftDatabase(Map.of());
    }

    public Optional<Aircraft> find(String icao24) {
        return icao24 == null ? Optional.empty() : Optional.ofNullable(byIcao24.get(icao24.toLowerCase(Locale.ROOT)));
    }

    public int size() {
        return byIcao24.size();
    }

    /** The local database: the slim copy if it is not older than the full dump, else the dump, slimmed for next time. */
    public static AircraftDatabase load() throws IOException {
        return load(FILE, SLIM);
    }

    static AircraftDatabase load(Path full, Path slim) throws IOException {
        if (Files.isRegularFile(slim) && (!Files.exists(full)
                || Files.getLastModifiedTime(slim).compareTo(Files.getLastModifiedTime(full)) >= 0)) {
            try (BufferedReader in = Files.newBufferedReader(slim, StandardCharsets.UTF_8)) {
                return readSlim(in);
            } catch (IOException e) {
                if (Thread.currentThread().isInterrupted()) {
                    throw e; // cancelled (whatever the exception type), not damaged
                }
                // damaged copy: rebuild it from the full dump below
            }
        }
        AircraftDatabase db = load(full);
        db.writeSlim(slim);
        return db;
    }

    /** Best effort: without the slim copy the next start just reads the full dump again. */
    void writeSlim(Path slim) {
        Path part = slim.resolveSibling(slim.getFileName() + ".part");
        try {
            try (Writer out = Files.newBufferedWriter(part, StandardCharsets.UTF_8)) {
                out.write(SLIM_HEADER + "\n");
                for (Map.Entry<String, Aircraft> e : byIcao24.entrySet()) {
                    String reg = e.getValue().registration();
                    out.write(e.getKey() + ',' + plain(e.getValue().typeCode()) + ',' + (reg == null ? "" : plain(reg)) + '\n');
                }
            }
            // atomic: a half-written copy would lose aircraft on every start
            Files.move(part, slim, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            try {
                Files.deleteIfExists(part);
            } catch (IOException ignored) {
                // leftover .part is overwritten next time
            }
        }
    }

    /** The slim file has no quoting: a separator inside a value becomes a space. */
    private static String plain(String value) {
        return value.replace(',', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    static AircraftDatabase readSlim(BufferedReader in) throws IOException {
        if (!SLIM_HEADER.equals(in.readLine())) {
            throw new IOException(I18n.t("err.dbFormat"));
        }
        Map<String, Aircraft> map = new HashMap<>(1 << 20);
        Map<String, String> typeCodes = new HashMap<>();
        String line;
        for (int row = 0; (line = in.readLine()) != null; row++) {
            stopIfCancelled(row);
            int a = line.indexOf(',');
            int b = line.indexOf(',', a + 1);
            if (a <= 0 || b <= a + 1) {
                continue;
            }
            String reg = line.substring(b + 1);
            map.put(line.substring(0, a), new Aircraft(
                    typeCodes.computeIfAbsent(line.substring(a + 1, b), k -> k), reg.isEmpty() ? null : reg));
        }
        return new AircraftDatabase(map);
    }

    public static AircraftDatabase load(Path file) throws IOException {
        try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            return parse(in);
        }
    }

    public static AircraftDatabase parse(Reader in) throws IOException {
        List<String> header = readRecord(in);
        int icao = header == null ? -1 : header.indexOf("icao24");
        int type = header == null ? -1 : header.indexOf("typecode");
        int reg = header == null ? -1 : header.indexOf("registration");
        if (icao < 0 || type < 0 || reg < 0) {
            throw new IOException(I18n.t("err.dbFormat"));
        }
        int needed = Math.max(icao, Math.max(type, reg)) + 1;
        Map<String, Aircraft> map = new HashMap<>(1 << 20);
        Map<String, String> typeCodes = new HashMap<>(); // few thousand distinct codes: share the strings
        List<String> rec;
        for (int row = 0; (rec = readRecord(in)) != null; row++) {
            stopIfCancelled(row);
            if (rec.size() < needed) {
                continue;
            }
            String t = rec.get(type).trim();
            if (t.equals("A380")) {
                t = "A388"; // not an ICAO code; OpenSky has it on one Emirates A380 (A6-EEQ)
            }
            if (t.isEmpty()) {
                continue; // a flight without a type is never listed, so its aircraft only costs memory
            }
            String r = rec.get(reg).trim();
            map.put(rec.get(icao).trim().toLowerCase(Locale.ROOT), new Aircraft(
                    typeCodes.computeIfAbsent(t, k -> k), r.isEmpty() ? null : r));
        }
        return new AircraftDatabase(map);
    }

    /**
     * Cancelling the loading task interrupts its thread, but reading a file does not notice that (checked on
     * Java 21, Windows: an interrupted thread reads on): without this check a cancelled load (e.g. on a language
     * change) would run to the end next to the new one.
     */
    private static void stopIfCancelled(int row) throws InterruptedIOException {
        if (row % 10_000 == 0 && Thread.currentThread().isInterrupted()) {
            throw new InterruptedIOException("aircraft database loading cancelled");
        }
    }

    /**
     * One CSV record: ',' separates fields, a field starting with ' is quoted, '' inside quotes is
     * a literal ', quoted fields may contain newlines. Returns null at end of input.
     */
    static List<String> readRecord(Reader in) throws IOException {
        int c = in.read();
        if (c == -1) {
            return null;
        }
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        boolean fieldStart = true;
        for (;; c = in.read()) {
            if (quoted) {
                if (c == -1) {
                    throw new IOException(I18n.t("err.dbQuote"));
                }
                if (c != QUOTE) {
                    field.append((char) c);
                    continue;
                }
                c = in.read();
                if (c == QUOTE) {
                    field.append(QUOTE);
                    continue;
                }
                quoted = false; // closing quote; handle c below as unquoted
            }
            if (c == QUOTE && fieldStart) {
                quoted = true;
                fieldStart = false;
            } else if (c == ',') {
                fields.add(field.toString());
                field.setLength(0);
                fieldStart = true;
            } else if (c == '\n' || c == -1) {
                fields.add(field.toString());
                return fields;
            } else if (c != '\r') {
                field.append((char) c);
                fieldStart = false;
            }
        }
    }

    /** Downloads the newest complete monthly dump to {@code file}; returns the dump's name. */
    public static String download(Path file) throws IOException, InterruptedException {
        HttpClient http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(20))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        HttpResponse<String> listing = http.send(HttpRequest.newBuilder(
                        URI.create(BUCKET + "?list-type=2&prefix=metadata/aircraft-database-complete-")).build(),
                HttpResponse.BodyHandlers.ofString());
        String newest = null;
        Matcher m = COMPLETE_DUMP.matcher(listing.body());
        while (m.find()) {
            if (newest == null || m.group(1).compareTo(newest) > 0) { // names end in yyyy-MM, so sort by date
                newest = m.group(1);
            }
        }
        if (listing.statusCode() != 200 || newest == null) {
            throw new IOException(I18n.t("err.dbNotFound", listing.statusCode()));
        }

        Files.createDirectories(file.getParent());
        Path part = file.resolveSibling(file.getFileName() + ".part");
        HttpResponse<Path> resp = http.send(HttpRequest.newBuilder(URI.create(BUCKET + "/" + newest)).build(),
                HttpResponse.BodyHandlers.ofFile(part));
        if (resp.statusCode() != 200) {
            Files.deleteIfExists(part);
            throw new IOException(I18n.t("err.dbDownload", resp.statusCode()));
        }
        // keep the previous copy usable until the new one is complete
        Files.move(part, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        return newest.substring(newest.lastIndexOf('/') + 1);
    }
}
