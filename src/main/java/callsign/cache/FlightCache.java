package callsign.cache;

import callsign.config.Config;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

/**
 * The last non-empty OpenSky answer per airport and direction, one raw JSON file each. Only the date of
 * the file counts, not the period it covers (user's decision 2026-12-21): asked on 20.12, it is used until
 * 27.12 and asked again on 28.12.
 */
public final class FlightCache {
    public static final int FRESH_DAYS = 7;

    private final Path dir;

    public FlightCache(Path dir) {
        this.dir = dir;
    }

    public static FlightCache standard() {
        return new FlightCache(Config.DIR.resolve("cache"));
    }

    /** {@code kind}: "departure" or "arrival". Empty if there is no file or it is too old. */
    public Optional<String> read(String airport, String kind, LocalDate today) {
        Path file = file(airport, kind);
        try {
            return file != null && Files.isRegularFile(file) && fresh(file, today)
                    ? Optional.of(Files.readString(file, StandardCharsets.UTF_8)) : Optional.empty();
        } catch (IOException e) {
            return Optional.empty(); // unreadable cache = ask OpenSky
        }
    }

    public void write(String airport, String kind, String json) {
        Path file = file(airport, kind);
        if (file == null) {
            return;
        }
        try {
            Files.createDirectories(dir);
            Path tmp = Files.createTempFile(dir, "write", ".tmp");
            Files.writeString(tmp, json, StandardCharsets.UTF_8);
            // atomic: a half-written file would break every search of this airport for a week
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            // no cache this time; the search itself succeeded
        }
    }

    /** Deletes files too old to be used and leftovers of interrupted writes. */
    public void purge(LocalDate today) {
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir)) {
            for (Path f : files) {
                if (f.toString().endsWith(".tmp") || !fresh(f, today)) {
                    Files.deleteIfExists(f);
                }
            }
        } catch (IOException e) {
            // try again at the next start
        }
    }

    private Path file(String airport, String kind) {
        // the code comes from a text field: only plain codes become file names
        return airport != null && airport.matches("[A-Z0-9]{3,4}") ? dir.resolve(airport + "-" + kind + ".json") : null;
    }

    private static boolean fresh(Path file, LocalDate today) throws IOException {
        LocalDate saved = LocalDate.ofInstant(Files.getLastModifiedTime(file).toInstant(), ZoneId.systemDefault());
        return ChronoUnit.DAYS.between(saved, today) <= FRESH_DAYS;
    }
}
