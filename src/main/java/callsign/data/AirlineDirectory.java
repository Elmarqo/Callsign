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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Airline ICAO code → IATA code and name, from the bundled airlines.csv; callsign → flight number. */
public final class AirlineDirectory {
    // airline callsign: 3-letter ICAO prefix + designator starting with a digit (AAL1234, BAW12AB)
    private static final Pattern CALLSIGN = Pattern.compile("([A-Z]{3})(\\d[A-Z0-9]*)");

    public record Airline(String icao, String iata, String name) {
    }

    private final Map<String, Airline> byIcao;

    private AirlineDirectory(Map<String, Airline> byIcao) {
        this.byIcao = byIcao;
    }

    public static AirlineDirectory bundled() {
        try (Reader in = new InputStreamReader(
                AirlineDirectory.class.getResourceAsStream("/callsign/data/airlines.csv"), StandardCharsets.UTF_8)) {
            return parse(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Lines "icao,iata,name"; the name is the rest of the line, so it may contain commas. */
    static AirlineDirectory parse(Reader in) throws IOException {
        Map<String, Airline> map = new HashMap<>();
        BufferedReader r = new BufferedReader(in);
        for (String line; (line = r.readLine()) != null; ) {
            String[] p = line.split(",", 3);
            if (line.startsWith("#") || line.startsWith("icao,") || p.length < 3 || p[0].isBlank()) {
                continue;
            }
            String iata = p[1].trim();
            map.put(p[0].trim(), new Airline(p[0].trim(), iata.isEmpty() ? null : iata, p[2].trim()));
        }
        return new AirlineDirectory(map);
    }

    /** The airline flying under this callsign; empty for registrations (N123AB), military etc. */
    public Optional<Airline> airline(String callsign) {
        if (callsign == null) {
            return Optional.empty();
        }
        Matcher m = CALLSIGN.matcher(callsign);
        return m.matches() ? Optional.ofNullable(byIcao.get(m.group(1))) : Optional.empty();
    }

    /**
     * IATA flight number (AAL0123 → AA123). Null when the airline has no IATA code or the callsign
     * is alphanumeric (BAW12AB), where callsign and flight number differ.
     */
    public String flightNumber(String callsign) {
        Optional<Airline> airline = airline(callsign);
        if (airline.isEmpty() || airline.get().iata() == null) {
            return null;
        }
        String digits = callsign.substring(3);
        if (!digits.chars().allMatch(Character::isDigit)) {
            return null;
        }
        return airline.get().iata() + Integer.parseInt(digits);
    }
}
