package callsign.source;

import callsign.config.I18n;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.locks.ReentrantLock;

/**
 * OAuth2 token of one pair of OpenSky keys, kept in memory and reused by all searches made with those keys.
 * The keys never change within a session: other keys get another session, so a token cannot mix with them.
 */
final class OpenSkySession {
    private static final URI TOKEN_URI = URI.create(
            "https://auth.opensky-network.org/auth/realms/opensky-network/protocol/openid-connect/token");
    private static final Duration TOKEN_MARGIN = Duration.ofSeconds(30);
    private static final ObjectMapper JSON = new ObjectMapper();

    private static HttpClient http = newClient();
    private static OpenSkySession shared;

    private final URI tokenUri;
    private final String clientId;
    private final String clientSecret;
    // not synchronized: a cancelled search must be able to stop waiting for another one's login
    private final ReentrantLock lock = new ReentrantLock();
    private String token;
    private Instant tokenExpiry = Instant.EPOCH;

    OpenSkySession(URI tokenUri, String clientId, String clientSecret) {
        this.tokenUri = tokenUri;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
    }

    /** The session of the last used keys, or a new one when the keys have changed. */
    static synchronized OpenSkySession shared(String clientId, String clientSecret) {
        if (shared == null || !shared.clientId.equals(clientId) || !shared.clientSecret.equals(clientSecret)) {
            shared = new OpenSkySession(TOKEN_URI, clientId, clientSecret);
        }
        return shared;
    }

    /** Authorized GET; on 401 (token expired early) logs in again and retries once. */
    HttpResponse<String> get(URI uri) throws IOException, InterruptedException {
        String used = token(null);
        HttpResponse<String> resp = get(uri, used);
        return resp.statusCode() == 401 ? get(uri, token(used)) : resp;
    }

    private static HttpResponse<String> get(URI uri, String token) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(uri)
                .header("Authorization", "Bearer " + token)
                .timeout(Duration.ofSeconds(60))
                .GET().build();
        return send(req);
    }

    /**
     * After a network error or a cancelled request the next one gets a new client: the pooled connections
     * may be dead (computer asleep, network changed) and would hang until the timeout again.
     */
    private static HttpResponse<String> send(HttpRequest req) throws IOException, InterruptedException {
        HttpClient used = client();
        try {
            return used.send(req, HttpResponse.BodyHandlers.ofString());
        } catch (IOException | InterruptedException e) {
            replace(used);
            throw e;
        }
    }

    private static synchronized HttpClient client() {
        return http;
    }

    /** Keeps a client already replaced by another request; the old one is not closed, it may be in use. */
    private static synchronized void replace(HttpClient failed) {
        if (http == failed) {
            http = newClient();
        }
    }

    private static HttpClient newClient() {
        return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
    }

    /** {@code rejected}: a token refused by OpenSky, or null; a newer one from another search is kept. */
    private String token(String rejected) throws IOException, InterruptedException {
        lock.lockInterruptibly();
        try {
            if (token == null || token.equals(rejected) || !Instant.now().isBefore(tokenExpiry.minus(TOKEN_MARGIN))) {
                token = null; // a failed login must not leave the old one
                logIn();
            }
            return token;
        } finally {
            lock.unlock();
        }
    }

    private void logIn() throws IOException, InterruptedException {
        String form = "grant_type=client_credentials&client_id=" + enc(clientId)
                + "&client_secret=" + enc(clientSecret);
        HttpRequest req = HttpRequest.newBuilder(tokenUri)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .timeout(Duration.ofSeconds(30))
                .POST(HttpRequest.BodyPublishers.ofString(form)).build();
        HttpResponse<String> resp = send(req);
        if (resp.statusCode() != 200) {
            throw new FlightDataException(I18n.t("err.login", resp.statusCode()));
        }
        JsonNode body = JSON.readTree(resp.body());
        String received = body.path("access_token").asText(null);
        if (received == null) {
            throw new FlightDataException(I18n.t("err.noToken"));
        }
        tokenExpiry = Instant.now().plusSeconds(body.path("expires_in").asLong(1800));
        token = received;
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
