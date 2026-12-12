package callsign.ui;

import callsign.config.Config;
import java.util.List;

/** Day / night look: night.css layered over app.css; the choice is kept in config.properties. */
public final class Theme {
    public static final String KEY = "ui.theme";
    private static final String NIGHT_CSS = Theme.class.getResource("/callsign/ui/night.css").toExternalForm();

    private Theme() {
    }

    public static boolean isNight(Config config) {
        return "night".equals(config.get(KEY, "CALLSIGN_THEME").orElse("day"));
    }

    /** Adds or removes the night stylesheet in a scene's or dialog's stylesheet list. */
    public static void apply(List<String> stylesheets, boolean night) {
        stylesheets.remove(NIGHT_CSS);
        if (night) {
            stylesheets.add(NIGHT_CSS);
        }
    }

    public static String value(boolean night) {
        return night ? "night" : "day";
    }
}
