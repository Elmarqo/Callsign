package callsign.cache;

import callsign.config.Config;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The last non-empty OpenSky answer per airport and direction, one raw JSON file each. Only the date of
 * the file counts, not the period it covers (user's decision 2026-12-21): asked on 20.12, it is used until
 * 27.12 and asked again on 28.12.
 */
public final class FlightCache {
    public static final int FRESH_DAYS = 7;
    /** Setting with the history folder chosen in Settings (per computer); empty = {@link #DEFAULT_DIR}. */
    public static final String KEY = "cache.dir";
    public static final Path DEFAULT_DIR = Config.DIR.resolve("cache");
    /** Names this class writes: results and leftovers of interrupted writes ({@link #write}). */
    private static final Pattern OWN_FILES = Pattern.compile("[A-Z0-9]{3,4}-(departure|arrival)\\.json|write\\d+\\.tmp");

    private final Path dir;

    public FlightCache(Path dir) {
        this.dir = dir;
    }

    /** The cache in the folder chosen in Settings, or in {@link #DEFAULT_DIR} if none is chosen or it is missing. */
    public static FlightCache standard() {
        return new FlightCache(dirFor(chosen()));
    }

    /** The history folder chosen in Settings, if any (it may not exist). */
    public static Optional<String> chosen() {
        try {
            return Config.load().get(KEY);
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /**
     * The chosen folder if it exists, otherwise {@link #DEFAULT_DIR}: a removed OneDrive, an unplugged drive or
     * a moved folder must not stop searching (user's decision 2026-12-21).
     */
    public static Path dirFor(Optional<String> chosen) {
        try {
            return chosen.map(Path::of).filter(Files::isDirectory).orElse(DEFAULT_DIR);
        } catch (InvalidPathException e) {
            return DEFAULT_DIR;
        }
    }

    /** True when a folder is chosen but does not exist (Settings shows a notice). */
    public static boolean chosenMissing(Optional<String> chosen) {
        try {
            return chosen.isPresent() && !Files.isDirectory(Path.of(chosen.get()));
        } catch (InvalidPathException e) {
            return true;
        }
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

    /**
     * Deletes its own files too old to be used and leftovers of interrupted writes. Nothing else: the history
     * folder may be one the user also keeps other files in (e.g. a OneDrive folder).
     */
    public void purge(LocalDate today) {
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir)) {
            for (Path f : files) {
                String name = f.getFileName().toString();
                if (OWN_FILES.matcher(name).matches() && (name.endsWith(".tmp") || !fresh(f, today))) {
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
