package callsign.config;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;

/** Settings from ~/.callsign/config.properties; environment variables take precedence. */
public final class Config {
    public static final Path DIR = Path.of(System.getProperty("user.home"), ".callsign");
    public static final Path SETTINGS = DIR.resolve("config.properties");
    /** Non-secret app state (e.g. last known OpenSky credits), kept apart from the keys. */
    public static final Path STATE = DIR.resolve("state.properties");

    private final Properties file;
    private final Map<String, String> env;

    Config(Properties file, Map<String, String> env) {
        this.file = file;
        this.env = env;
    }

    public static Config load() throws IOException {
        return new Config(read(SETTINGS), System.getenv());
    }

    /** Writes the given keys into config.properties, keeping the other entries already there. */
    public static void save(Map<String, String> values) throws IOException {
        write(SETTINGS, values);
    }

    public static Properties read(Path path) throws IOException {
        Properties props = new Properties();
        if (Files.exists(path)) {
            try (Reader r = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                props.load(r);
            }
        }
        return props;
    }

    /** Merges the values into the properties file, keeping its other entries. */
    public static void write(Path path, Map<String, String> values) throws IOException {
        Properties props = read(path);
        props.putAll(values);
        Files.createDirectories(path.getParent());
        try (var w = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
            props.store(w, "Callsign");
        }
    }

    /** A setting that only lives in config.properties (no environment variable). */
    public Optional<String> get(String key) {
        return Optional.ofNullable(file.getProperty(key)).map(String::trim).filter(v -> !v.isEmpty());
    }

    public Optional<String> get(String key, String envVar) {
        String value = env.get(envVar);
        if (value == null || value.isBlank()) {
            value = file.getProperty(key);
        }
        return Optional.ofNullable(value).map(String::trim).filter(v -> !v.isEmpty());
    }
}
