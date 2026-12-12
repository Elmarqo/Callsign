package callsign.source;

import callsign.config.Config;
import callsign.data.AircraftDatabase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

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

    public OpenSkySource(String clientId, String clientSecret, AircraftDatabase aircraft) {
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.aircraft = aircraft;
    }

    public static OpenSkySource fromConfig(Config config, AircraftDatabase aircraft) throws FlightDataException {
        String id = config.get("opensky.clientId", "OPENSKY_CLIENT_ID").orElse(null);
        String secret = config.get("opensky.clientSecret", "OPENSKY_CLIENT_SECRET").orElse(null);
        if (id == null || secret == null) {
            throw new FlightDataException("Brak kluczy OpenSky: ustaw opensky.clientId i opensky.clientSecret"
                    + " w ~/.callsign/config.properties albo OPENSKY_CLIENT_ID i OPENSKY_CLIENT_SECRET.");
        }
        return new OpenSkySource(id, secret, aircraft);
    }

    @Override
    public String name() {
        return "OpenSky Network";
    }

    @Override
    public List<FlightRecord> departures(String airportIcao, Instant from, Instant to)
            throws IOException, InterruptedException {
        URI uri = URI.create(API + "/flights/departure?airport=" + enc(airportIcao)
                + "&begin=" + from.getEpochSecond() + "&end=" + to.getEpochSecond());
        HttpResponse<String> resp = get(uri);
        if (resp.statusCode() == 401) { // token expired early: refresh once and retry
            synchronized (this) {
                token = null;
            }
            resp = get(uri);
        }
        return switch (resp.statusCode()) {
            case 200 -> parseDepartures(resp.body(), aircraft);
            case 404 -> List.of(); // no flights in the window
            case 429 -> throw new FlightDataException("Wyczerpane kredyty OpenSky. Spróbuj ponownie za "
                    + resp.headers().firstValue("X-Rate-Limit-Retry-After-Seconds").orElse("?") + " s.");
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
            throw new FlightDataException("Logowanie do OpenSky nieudane (HTTP " + resp.statusCode()
                    + "). Sprawdź client ID i secret.");
        }
        JsonNode body = JSON.readTree(resp.body());
        token = body.path("access_token").asText(null);
        if (token == null) {
            throw new FlightDataException("OpenSky nie zwrócił tokenu.");
        }
        tokenExpiry = Instant.now().plusSeconds(body.path("expires_in").asLong(1800));
        return token;
    }

    /** OpenSky has no aircraft type: it comes from the aircraft database by icao24 (null if unknown). */
    static List<FlightRecord> parseDepartures(String json, AircraftDatabase aircraft) throws IOException {
        List<FlightRecord> out = new ArrayList<>();
        for (JsonNode f : JSON.readTree(json)) {
            String icao24 = trimToNull(f.path("icao24").asText(null));
            var known = aircraft.find(icao24);
            out.add(new FlightRecord(
                    trimToNull(f.path("callsign").asText(null)),
                    icao24,
                    known.map(AircraftDatabase.Aircraft::typeCode).orElse(null),
                    known.map(AircraftDatabase.Aircraft::registration).orElse(null),
                    trimToNull(f.path("estDepartureAirport").asText(null)),
                    trimToNull(f.path("estArrivalAirport").asText(null)),
                    Instant.ofEpochSecond(f.path("firstSeen").asLong())));
        }
        return out;
    }

    private static String trimToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, java.nio.charset.StandardCharsets.UTF_8);
    }
}
