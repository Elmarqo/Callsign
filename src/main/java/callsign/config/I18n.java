package callsign.config;

import java.util.List;
import java.util.Locale;
import java.util.ResourceBundle;

/** UI language: texts from callsign/i18n/messages*.properties (base file = English). */
public final class I18n {
    public static final String KEY = "ui.language";
    public static final String DEFAULT = "en";
    /** Language codes, alphabetical. */
    public static final List<String> LANGUAGES = List.of("cs", "de", "en", "es", "fr", "it", "pl");
    private static final String BUNDLE = "callsign.i18n.messages";

    private static volatile Locale locale;
    private static volatile ResourceBundle bundle;

    static {
        use(DEFAULT);
    }

    private I18n() {
    }

    /** Switches the language; unknown codes fall back to English. */
    public static void use(String code) {
        Locale l = Locale.forLanguageTag(LANGUAGES.contains(code) ? code : DEFAULT);
        // no fallback to the system locale: English comes from the base file
        bundle = ResourceBundle.getBundle(BUNDLE, l,
                ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES));
        locale = l;
        Locale.setDefault(Locale.Category.FORMAT, l); // month and day names in the date pickers
    }

    /** Reads the saved language (default English) and switches to it. */
    public static void useSaved() {
        try {
            use(Config.load().get(KEY, "CALLSIGN_LANGUAGE").orElse(DEFAULT));
        } catch (Exception e) {
            use(DEFAULT);
        }
    }

    public static String code() {
        return locale.getLanguage();
    }

    public static Locale locale() {
        return locale;
    }

    /** "CS · Čeština": the code and the language's own name. */
    public static String label(String code) {
        Locale l = Locale.forLanguageTag(code);
        String name = l.getDisplayLanguage(l);
        return code.toUpperCase(Locale.ROOT) + " · " + name.substring(0, 1).toUpperCase(l) + name.substring(1);
    }

    /** The text for {@code key}; {@code args} fill its %s placeholders. */
    public static String t(String key, Object... args) {
        String text = bundle.getString(key);
        return args.length == 0 ? text : String.format(locale, text, args);
    }

    /** Thousands always separated by a no-break space (1 510), whatever the language (user decision 2026-12-13). */
    public static String number(long n) {
        return String.format(Locale.ROOT, "%,d", n).replace(',', ' ');
    }
}
