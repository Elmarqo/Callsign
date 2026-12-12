package callsign.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import org.junit.jupiter.api.Test;

class ConfigTest {
    private static Properties file(String key, String value) {
        Properties p = new Properties();
        p.setProperty(key, value);
        return p;
    }

    @Test
    void environmentWinsOverFile() {
        Config c = new Config(file("opensky.clientId", "from-file"), Map.of("OPENSKY_CLIENT_ID", "from-env"));
        assertEquals(Optional.of("from-env"), c.get("opensky.clientId", "OPENSKY_CLIENT_ID"));
    }

    @Test
    void fallsBackToFileWhenEnvMissingOrBlank() {
        Config c = new Config(file("opensky.clientId", " from-file "), Map.of("OPENSKY_CLIENT_ID", " "));
        assertEquals(Optional.of("from-file"), c.get("opensky.clientId", "OPENSKY_CLIENT_ID"));
    }

    @Test
    void emptyWhenNowhere() {
        Config c = new Config(new Properties(), Map.of());
        assertEquals(Optional.empty(), c.get("opensky.clientId", "OPENSKY_CLIENT_ID"));
    }
}
