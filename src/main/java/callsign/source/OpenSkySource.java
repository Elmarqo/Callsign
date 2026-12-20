package callsign.source;

import callsign.cache.FlightCache;
import callsign.config.Config;
import callsign.config.I18n;
import callsign.data.AircraftDatabase;
import callsign.data.AirportDirectory;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

/** OpenSky Network REST API with OAuth2 client credentials. */
public final class OpenSkySource implements FlightDataSource {
    private static final URI TOKEN_URI = URI.create(
            "https://auth.opensky-network.org/auth/realms/opensky-network/protocol/openid-connect/token");
    private static final String API = "https://opensky-network.org/api";
    private static final Duration TOKEN_MARGIN = Duration.ofSeconds(30);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
    private final String clientId;
    private final String clientSecret;
    private final AircraftDatabase aircraft;
    private String token;
    private Instant tokenExpiry = Instant.EPOCH;
    private volatile Long remainingCredits;

    public OpenSkySource(String clientId, String clientSecret, AircraftDatabase aircraft) {
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.aircraft = aircraft;
    }

    public static OpenSkySource fromConfig(Config config, AircraftDatabase aircraft) throws FlightDataException {
        String id = config.get("opensky.clientId", "OPENSKY_CLIENT_ID").orElse(null);
        String secret = config.get("opensky.clientSecret", "OPENSKY_CLIENT_SECRET").orElse(null);
        if (id == null || secret == null) {
            throw new FlightDataException(I18n.t("err.noKeys"));
        }
        return new OpenSkySource(id, secret, aircraft);
    }

    @Override
    public String name() {
        return "OpenSky Network";
    }

    /** Credits left in the flights bucket after the last request, if OpenSky reported it. */
    public OptionalLong remainingCredits() {
        Long r = remainingCredits;
        return r == null ? OptionalLong.empty() : OptionalLong.of(r);
    }

    /**
     * OpenSky has no free "credits left" call: the count comes only with a flights request, so this asks
     * for the last hour of departures at a fixed airport and keeps only the header.
     */
    public OptionalLong checkCredits() throws IOException, InterruptedException {
        Instant now = Instant.now();
        fetch("departure", "EPWA", now.minus(1, ChronoUnit.HOURS), now);
        return remainingCredits();
    }

    /**
     * Splits the window into chunks within two UTC calendar days: a chunk touching 1-2 days costs
     * 30 credits, one window over 7 days ~480 (see CLAUDE.md, "Ustalenia").
     */
    @Override
    public List<FlightRecord> departures(String airportIcao, Instant from, Instant to)
            throws IOException, InterruptedException {
        return parse(inChunks("departure", airportIcao, from, to), aircraft, false);
    }

    /** Arrivals come from a nightly batch: only the previous UTC day or earlier (OpenSky docs). */
    @Override
    public List<FlightRecord> arrivals(String airportIcao, Instant from, Instant to)
            throws IOException, InterruptedException {
        return parse(inChunks("arrival", airportIcao, from, to), aircraft, true);
    }

    /**
     * Like {@link #departures}/{@link #arrivals}, but a fresh cache file of this airport is used instead of
     * OpenSky whatever the period; {@code force} asks OpenSky anyway. Non-empty answers replace the file.
     */
    public List<FlightRecord> cached(FlightCache cache, boolean arrivals, String airportIcao, Instant from,
            Instant to, boolean force) throws IOException, InterruptedException {
        String kind = arrivals ? "arrival" : "departure";
        var saved = force ? Optional.<String>empty() : cache.read(airportIcao, kind, LocalDate.now());
        if (saved.isPresent()) {
            return parse(JSON.readTree(saved.get()), aircraft, arrivals);
        }
        ArrayNode all = inChunks(kind, airportIcao, from, to);
        if (!all.isEmpty()) {
            cache.write(airportIcao, kind, all.toString());
        }
        return parse(all, aircraft, arrivals);
    }

    /** Raw OpenSky records of all chunks in one array. */
    private ArrayNode inChunks(String kind, String airportIcao, Instant from, Instant to)
            throws IOException, InterruptedException {
        ArrayNode all = JSON.createArrayNode();
        for (Instant start = from; start.isBefore(to); ) {
            Instant next = start.truncatedTo(ChronoUnit.DAYS).plus(2, ChronoUnit.DAYS);
            Instant end = next.isBefore(to) ? next : to;
            fetch(kind, airportIcao, start, end.minusSeconds(1)).forEach(all::add); // end is inclusive
            start = end;
        }
        return all;
    }

    /** {@code kind}: "departure" or "arrival" (same response format). */
    private JsonNode fetch(String kind, String airportIcao, Instant from, Instant to)
            throws IOException, InterruptedException {
        URI uri = URI.create(API + "/flights/" + kind + "?airport=" + enc(airportIcao)
                + "&begin=" + from.getEpochSecond() + "&end=" + to.getEpochSecond());
        HttpResponse<String> resp = get(uri);
        if (resp.statusCode() == 401) { // token expired early: refresh once and retry
            synchronized (this) {
                token = null;
            }
            resp = get(uri);
        }
        resp.headers().firstValueAsLong("X-Rate-Limit-Remaining").ifPresent(r -> remainingCredits = r);
        return switch (resp.statusCode()) {
            case 200 -> JSON.readTree(resp.body());
            case 404 -> JSON.createArrayNode(); // no flights in the window
            case 429 -> throw new FlightDataException(I18n.t("err.credits",
                    resp.headers().firstValue("X-Rate-Limit-Retry-After-Seconds").orElse("?")));
            default -> throw new FlightDataException("OpenSky: HTTP " + resp.statusCode() + " " + resp.body());
        };
    }

    private HttpResponse<String> get(URI uri) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(uri)
                .header("Authorization", "Bearer " + token())
                .timeout(Duration.ofSeconds(60))
                .GET().build();
        return http.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private synchronized String token() throws IOException, InterruptedException {
        if (token != null && Instant.now().isBefore(tokenExpiry.minus(TOKEN_MARGIN))) {
            return token;
        }
        String form = "grant_type=client_credentials&client_id=" + enc(clientId)
                + "&client_secret=" + enc(clientSecret);
        HttpRequest req = HttpRequest.newBuilder(TOKEN_URI)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .timeout(Duration.ofSeconds(30))
                .POST(HttpRequest.BodyPublishers.ofString(form)).build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() != 200) {
            throw new FlightDataException(I18n.t("err.login", resp.statusCode()));
        }
        JsonNode body = JSON.readTree(resp.body());
        token = body.path("access_token").asText(null);
        if (token == null) {
            throw new FlightDataException(I18n.t("err.noToken"));
        }
        tokenExpiry = Instant.now().plusSeconds(body.path("expires_in").asLong(1800));
        return token;
    }

    static List<FlightRecord> parseDepartures(String json, AircraftDatabase aircraft) throws IOException {
        return parse(JSON.readTree(json), aircraft, false);
    }

    static List<FlightRecord> parseArrivals(String json, AircraftDatabase aircraft) throws IOException {
        return parse(JSON.readTree(json), aircraft, true);
    }

    /**
     * OpenSky has no aircraft type: it comes from the aircraft database by icao24 (null if unknown).
     * The other airport (destination of departures, origin of arrivals) is an estimate and becomes null
     * when it is the queried airport or not on the airport list.
     */
    private static List<FlightRecord> parse(JsonNode json, AircraftDatabase aircraft, boolean arrivals) {
        List<FlightRecord> out = new ArrayList<>();
        for (JsonNode f : json) {
            String icao24 = trimToNull(f.path("icao24").asText(null));
            var known = aircraft.find(icao24);
            String origin = AirportDirectory.toIcao(trimToNull(f.path("estDepartureAirport").asText(null)));
            String destination = AirportDirectory.toIcao(trimToNull(f.path("estArrivalAirport").asText(null)));
            String other = arrivals ? origin : destination;
            String queried = arrivals ? destination : origin;
            if (other != null && other.equals(queried)) {
                other = null; // out-and-back glued into one flight (landing or take-off not seen): unknown
            } else if (AirportDirectory.bundled().label(other).isEmpty()) {
                other = null; // small airfield near the first/last seen position (e.g. KR-0299 instead of RKSI)
            }
            if (arrivals) {
                origin = other;
            } else {
                destination = other;
            }
            out.add(new FlightRecord(
                    trimToNull(f.path("callsign").asText(null)),
                    icao24,
                    known.map(AircraftDatabase.Aircraft::typeCode).orElse(null),
                    known.map(AircraftDatabase.Aircraft::registration).orElse(null),
                    origin,
                    destination,
                    Instant.ofEpochSecond(f.path("firstSeen").asLong()),
                    f.path("lastSeen").isNumber() ? Instant.ofEpochSecond(f.path("lastSeen").asLong()) : null));
        }
        return out;
    }

    private static String trimToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
