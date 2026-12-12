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

    private final Properties file;
    private final Map<String, String> env;

    Config(Properties file, Map<String, String> env) {
        this.file = file;
        this.env = env;
    }

    public static Config load() throws IOException {
        Properties props = new Properties();
        Path path = DIR.resolve("config.properties");
        if (Files.exists(path)) {
            try (Reader r = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                props.load(r);
            }
        }
        return new Config(props, System.getenv());
    }

    public Optional<String> get(String key, String envVar) {
        String value = env.get(envVar);
        if (value == null || value.isBlank()) {
            value = file.getProperty(key);
        }
        return Optional.ofNullable(value).map(String::trim).filter(v -> !v.isEmpty());
    }
}
