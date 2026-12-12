package callsign.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class I18nTest {
    private static Properties read(String file) throws Exception {
        Properties p = new Properties();
        try (var in = new InputStreamReader(I18nTest.class.getResourceAsStream("/callsign/i18n/" + file),
                StandardCharsets.UTF_8)) {
            p.load(in);
        }
        return p;
    }

    private static long placeholders(String text) {
        return text.split("%s", -1).length - 1;
    }

    @AfterEach
    void reset() {
        I18n.use(I18n.DEFAULT);
    }

    @Test
    void everyLanguageHasEveryTextWithTheSamePlaceholders() throws Exception {
        Properties base = read("messages.properties");
        for (String lang : I18n.LANGUAGES) {
            if (lang.equals("en")) {
                continue;
            }
            Properties tr = read("messages_" + lang + ".properties");
            assertEquals(base.stringPropertyNames(), tr.stringPropertyNames(), lang);
            for (String key : base.stringPropertyNames()) {
                assertEquals(placeholders(base.getProperty(key)), placeholders(tr.getProperty(key)), lang + " " + key);
                assertEquals(0, tr.getProperty(key).replace("%s", "").chars().filter(c -> c == '%').count(),
                        lang + " " + key);
            }
        }
    }

    @Test
    void switchesLanguageAndFallsBackToEnglish() {
        I18n.use("pl");
        assertEquals("Szukaj", I18n.t("search"));
        assertEquals("Maksymalnie 7 dni", I18n.t("form.maxDays", 7));
        I18n.use("xx");
        assertEquals("Search", I18n.t("search"));
        assertEquals("en", I18n.code());
    }

    @Test
    void labelsShowCodeAndOwnName() {
        assertEquals("CS · Čeština", I18n.label("cs"));
        assertEquals("DE · Deutsch", I18n.label("de"));
    }
}
