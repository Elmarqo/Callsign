package callsign.data;

import callsign.config.Config;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** The user's aircraft type list, kept in an editable text file in ~/.callsign. */
public final class AircraftTypeList {
    public static final Path FILE = Config.DIR.resolve("aircraft-types.txt");
    private static final String DEFAULT = "/callsign/data/aircraft-types.txt";
    private static final Pattern CODE = Pattern.compile("[A-Z0-9]{2,4}");

    public record Type(String code, String name) {
    }

    /** Types in file order; {@code skipped} counts lines that are not a valid type. */
    public record Loaded(List<Type> types, int skipped) {
    }

    private AircraftTypeList() {
    }

    /** Creates the file from the bundled default list when it does not exist yet. */
    public static void ensureExists(Path file) throws IOException {
        if (Files.notExists(file)) {
            Files.createDirectories(file.getParent());
            try (InputStream in = AircraftTypeList.class.getResourceAsStream(DEFAULT)) {
                Files.copy(in, file);
            }
        }
    }

    public static Loaded load(Path file) throws IOException {
        return parse(Files.readAllLines(file, StandardCharsets.UTF_8));
    }

    public static List<Type> defaults() {
        try (InputStream in = AircraftTypeList.class.getResourceAsStream(DEFAULT)) {
            return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList()).types();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** "CODE  optional name" per line; blank lines and # comments ignored; duplicates kept once. */
    static Loaded parse(List<String> lines) {
        List<Type> types = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int skipped = 0;
        for (String raw : lines) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String[] parts = line.split("\\s+", 2);
            String code = parts[0].toUpperCase(Locale.ROOT);
            if (!CODE.matcher(code).matches()) {
                skipped++;
            } else if (seen.add(code)) {
                types.add(new Type(code, parts.length > 1 ? parts[1].strip() : ""));
            }
        }
        return new Loaded(List.copyOf(types), skipped);
    }
}
