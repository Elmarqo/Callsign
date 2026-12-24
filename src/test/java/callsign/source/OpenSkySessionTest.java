package callsign.source;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import callsign.data.AircraftDatabase;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Against a local server; no request leaves this computer. */
class OpenSkySessionTest {
    private final List<String> logins = new CopyOnWriteArrayList<>(); // request forms
    private final List<String> authorizations = new CopyOnWriteArrayList<>();
    private final Set<String> rejected = ConcurrentHashMap.newKeySet();
    private final CountDownLatch loginStarted = new CountDownLatch(1);
    private final CountDownLatch releaseLogin = new CountDownLatch(1);
    private volatile boolean holdFirstLogin;
    private volatile int loginStatus = 200;
    private volatile int expiresIn = 1800;
    private final CountDownLatch heldStarted = new CountDownLatch(1);
    private final CountDownLatch releaseHeld = new CountDownLatch(1);
    private final List<Integer> clientPorts = new CopyOnWriteArrayList<>(); // of /api requests
    private volatile int apiStatus = 200;
    private ExecutorService threads;
    private HttpServer server;

    @BeforeEach
    void startServer() throws IOException {
        threads = Executors.newCachedThreadPool();
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(threads);
        server.createContext("/token", x -> {
            int n;
            synchronized (logins) {
                logins.add(new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                n = logins.size();
            }
            if (holdFirstLogin && n == 1) {
                loginStarted.countDown();
                try {
                    releaseLogin.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            reply(x, loginStatus, "{\"access_token\":\"token" + n + "\",\"expires_in\":" + expiresIn + "}");
        });
        server.createContext("/api", x -> {
            String authorization = x.getRequestHeaders().getFirst("Authorization");
            authorizations.add(authorization);
            clientPorts.add(x.getRemoteAddress().getPort());
            x.getResponseHeaders().add("X-Rate-Limit-Remaining", "3970");
            if (apiStatus == 429) {
                x.getResponseHeaders().add("X-Rate-Limit-Retry-After-Seconds", "1234");
            }
            reply(x, rejected.contains(authorization) ? 401 : apiStatus, "[]");
        });
        server.createContext("/held", x -> { // answers 401 to a rejected token, but only when released
            hold();
            reply(x, rejected.contains(x.getRequestHeaders().getFirst("Authorization")) ? 401 : 200, "[]");
        });
        server.createContext("/broken", x -> { // the connection breaks in the middle of the answer
            hold();
            x.sendResponseHeaders(200, 10);
            x.getResponseBody().write('[');
            x.getResponseBody().flush();
            x.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        releaseLogin.countDown();
        releaseHeld.countDown();
        server.stop(0);
        threads.shutdownNow();
    }

    private void hold() {
        heldStarted.countDown();
        try {
            releaseHeld.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void reply(HttpExchange x, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        x.sendResponseHeaders(status, bytes.length);
        try (var out = x.getResponseBody()) {
            out.write(bytes);
        }
    }

    private URI uri(String path) {
        return URI.create("http://" + server.getAddress().getAddress().getHostAddress() + ":"
                + server.getAddress().getPort() + path);
    }

    private OpenSkySession session(String id, String secret) {
        return new OpenSkySession(uri("/token"), id, secret);
    }

    @Test
    void reusesTokenBetweenRequests() throws Exception {
        OpenSkySession session = session("id-a", "secret-a");

        session.get(uri("/api"));
        session.get(uri("/api"));

        assertEquals(1, logins.size());
        assertEquals(List.of("Bearer token1", "Bearer token1"), authorizations);
    }

    @Test
    void sharedSessionLastsAsLongAsTheKeys() {
        OpenSkySession first = OpenSkySession.shared("id-a", "secret-a");

        assertSame(first, OpenSkySession.shared("id-a", "secret-a"));
        OpenSkySession newSecret = OpenSkySession.shared("id-a", "secret-b");
        assertNotSame(first, newSecret);
        assertNotSame(newSecret, OpenSkySession.shared("id-b", "secret-b"));
    }

    @Test
    void otherKeysGetTheirOwnToken() throws Exception {
        OpenSkySession old = session("id-a", "secret-a");
        old.get(uri("/api"));
        session("id-b", "secret-b").get(uri("/api"));
        old.get(uri("/api")); // a search still finishing with the old keys

        assertEquals(List.of("Bearer token1", "Bearer token2", "Bearer token1"), authorizations);
        assertTrue(logins.get(0).contains("client_id=id-a&client_secret=secret-a"));
        assertTrue(logins.get(1).contains("client_id=id-b&client_secret=secret-b"));
    }

    @Test
    void logsInAgainAndRetriesOnceAfter401() throws Exception {
        OpenSkySession session = session("id-a", "secret-a");
        session.get(uri("/api"));
        rejected.add("Bearer token1");

        assertEquals(200, session.get(uri("/api")).statusCode());
        assertEquals(List.of("Bearer token1", "Bearer token1", "Bearer token2"), authorizations);

        rejected.add("Bearer token2");
        rejected.add("Bearer token3");
        assertEquals(401, session.get(uri("/api")).statusCode()); // no endless retrying
        assertEquals(3, logins.size());
    }

    @Test
    void refreshesTokenAboutToExpire() throws Exception {
        expiresIn = 29; // within the 30 s margin
        OpenSkySession session = session("id-a", "secret-a");

        session.get(uri("/api"));
        session.get(uri("/api"));

        assertEquals(List.of("Bearer token1", "Bearer token2"), authorizations);
    }

    @Test
    void failedLoginIsNotRemembered() throws Exception {
        OpenSkySession session = session("id-a", "secret-a");
        loginStatus = 401;
        assertThrows(FlightDataException.class, () -> session.get(uri("/api")));

        loginStatus = 200;
        assertEquals(200, session.get(uri("/api")).statusCode());
        assertEquals(List.of("Bearer token2"), authorizations);
    }

    @Test
    void searchCancelledDuringLoginDoesNotBreakTheNextOne() throws Exception {
        holdFirstLogin = true;
        OpenSkySession session = session("id-a", "secret-a");
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        Thread cancelled = new Thread(() -> {
            try {
                session.get(uri("/api"));
            } catch (Exception e) {
                thrown.set(e);
            }
        });
        cancelled.start();
        assertTrue(loginStarted.await(10, TimeUnit.SECONDS));

        cancelled.interrupt();

        assertEquals(200, session.get(uri("/api")).statusCode());
        cancelled.join(10_000);
        assertTrue(thrown.get() instanceof InterruptedException);
        assertEquals(List.of("Bearer token2"), authorizations);
    }

    @Test
    void searchCancelledWhileWaitingForAnotherLoginStopsAtOnce() throws Exception {
        holdFirstLogin = true;
        OpenSkySession session = session("id-a", "secret-a");
        var first = threads.submit(() -> session.get(uri("/api")).statusCode());
        assertTrue(loginStarted.await(10, TimeUnit.SECONDS));
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        Thread waiting = new Thread(() -> {
            try {
                session.get(uri("/api"));
            } catch (Exception e) {
                thrown.set(e);
            }
        });
        waiting.start();

        waiting.interrupt();
        waiting.join(5_000); // the first login is still held

        assertTrue(thrown.get() instanceof InterruptedException);
        releaseLogin.countDown();
        assertEquals(200, first.get(10, TimeUnit.SECONDS));
        assertEquals(1, logins.size());
    }

    @Test
    void late401KeepsTheNewerToken() throws Exception {
        OpenSkySession session = session("id-a", "secret-a");
        var late = threads.submit(() -> session.get(uri("/held")).statusCode());
        assertTrue(heldStarted.await(10, TimeUnit.SECONDS));
        rejected.add("Bearer token1");
        assertEquals(200, session.get(uri("/api")).statusCode()); // gets token2

        releaseHeld.countDown();

        assertEquals(200, late.get(10, TimeUnit.SECONDS));
        assertEquals(2, logins.size());
    }

    @Test
    void networkErrorDropsPooledConnectionsButNotTheToken() throws Exception {
        OpenSkySession session = session("id-a", "secret-a");
        var broken = threads.submit(() -> session.get(uri("/broken")));
        assertTrue(heldStarted.await(10, TimeUnit.SECONDS));
        session.get(uri("/api")); // leaves an idle connection in the pool
        session.get(uri("/api"));
        assertEquals(clientPorts.get(0), clientPorts.get(1));

        releaseHeld.countDown();
        var error = assertThrows(ExecutionException.class, () -> broken.get(10, TimeUnit.SECONDS));
        assertTrue(error.getCause() instanceof IOException);
        session.get(uri("/api"));

        assertNotEquals(clientPorts.get(1), clientPorts.get(2));
        assertEquals(1, logins.size());
    }

    private OpenSkySource source() {
        return new OpenSkySource(uri("/api").toString(), session("id-a", "secret-a"), AircraftDatabase.empty());
    }

    private static List<FlightRecord> oneHour(OpenSkySource source) throws Exception {
        Instant from = Instant.parse("2026-12-01T10:00:00Z");
        return source.departures("KPHX", from, from.plusSeconds(3600));
    }

    @Test
    void notFoundMeansNoFlights() throws Exception {
        apiStatus = 404;
        OpenSkySource source = source();

        assertEquals(List.of(), oneHour(source));
        assertEquals(OptionalLong.of(3970), source.remainingCredits());
    }

    @Test
    void usedUpCreditsAreReportedWithTheWaitingTime() {
        apiStatus = 429;
        OpenSkySource source = source();

        var error = assertThrows(FlightDataException.class, () -> oneHour(source));
        assertTrue(error.getMessage().contains("1234"), error.getMessage());
        assertEquals(1, authorizations.size()); // no retry
    }

    @Test
    void creditsComeFromTheResponseHeader() throws Exception {
        OpenSkySource source = source();
        assertEquals(OptionalLong.empty(), source.remainingCredits());

        assertEquals(OptionalLong.of(3970), source.checkCredits());
    }
}
