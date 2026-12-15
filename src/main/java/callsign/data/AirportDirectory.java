package callsign.data;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/** Airport ICAO code → label (city and name), from the bundled airports.csv (OurAirports, public domain). */
public final class AirportDirectory {
    private static final Map<String, String> ALIASES = load("/callsign/data/airport-aliases.csv");
    private static final AirportDirectory BUNDLED = new AirportDirectory(load("/callsign/data/airports.csv"));
    private final Map<String, String> byIcao;

    private AirportDirectory(Map<String, String> byIcao) {
        this.byIcao = byIcao;
    }

    public static AirportDirectory bundled() {
        return BUNDLED;
    }

    /** OurAirports ident (as OpenSky returns it, e.g. "IN-0276") → ICAO code ("VANM"); other codes unchanged. */
    public static String toIcao(String ident) {
        return ident == null ? null : ALIASES.getOrDefault(ident, ident);
    }

    private static Map<String, String> load(String resource) {
        try (Reader in = new InputStreamReader(
                AirportDirectory.class.getResourceAsStream(resource), StandardCharsets.UTF_8)) {
            return parse(in).byIcao;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Lines "icao,label"; the label is the rest of the line, so it may contain commas. */
    static AirportDirectory parse(Reader in) throws IOException {
        Map<String, String> map = new HashMap<>();
        BufferedReader r = new BufferedReader(in);
        for (String line; (line = r.readLine()) != null; ) {
            String[] p = line.split(",", 2);
            if (line.startsWith("#") || line.startsWith("icao,") || p.length < 2 || p[0].isBlank()) {
                continue;
            }
            map.put(p[0].trim(), p[1].trim());
        }
        return new AirportDirectory(map);
    }

    public Optional<String> label(String icao) {
        return icao == null ? Optional.empty() : Optional.ofNullable(byIcao.get(icao));
    }

    /** "LIRF – Rome–Fiumicino Leonardo da Vinci", or just the code when the airport is not known. */
    public String describe(String icao) {
        return label(icao).map(l -> icao + " – " + l).orElse(icao);
    }
}
