package callsign.update;

import callsign.config.Config;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Optional;
import java.util.Properties;
import java.util.function.DoubleConsumer;

/**
 * Checks GitHub for a newer release and installs it. Rules (CLAUDE.md, 2026-12-13): the installer comes
 * only over HTTPS from this repository's releases, under the expected file name, and is run only after the
 * user agreed. {@code update.source} in config.properties points to a local folder with latest.json instead
 * (for testing before anything is released).
 */
public final class Updater {
    static final String GITHUB = "https://api.github.com/repos/Elmarqo/Callsign/releases/latest";
    static final String DOWNLOADS = "https://github.com/Elmarqo/Callsign/releases/download/";

    /** A release newer than this app; {@code installer} is null when the release has no Windows installer. */
    public record Release(String version, URI page, URI installer) {}

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL) // GitHub sends downloads on to its file servers
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private Updater() {
    }

    /** This app's version, from {@code <version>} in pom.xml. */
    public static String current() {
        try (InputStream in = Updater.class.getResourceAsStream("/callsign/version.properties")) {
            Properties p = new Properties();
            p.load(in);
            return p.getProperty("version");
        } catch (Exception e) {
            return "?";
        }
    }

    /** The latest release, if newer than this app; empty also when offline or the answer is unreadable. */
    public static Optional<Release> check() {
        try {
            Optional<String> source = Config.load().get("update.source", "CALLSIGN_UPDATE_SOURCE");
            String json;
            if (source.isEmpty()) {
                HttpRequest req = HttpRequest.newBuilder(URI.create(GITHUB))
                        .header("Accept", "application/vnd.github+json")
                        .timeout(Duration.ofSeconds(15)).build();
                HttpResponse<String> res = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
                if (res.statusCode() != 200) {
                    return Optional.empty(); // 404: nothing released yet
                }
                json = res.body();
            } else {
                Path p = Path.of(source.get());
                json = Files.readString(Files.isDirectory(p) ? p.resolve("latest.json") : p);
            }
            return parse(json, current(), source.isPresent());
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    /**
     * Reads a GitHub "latest release" answer. {@code local}: from update.source, where the installer may be a
     * local file; otherwise only an HTTPS link into this repository's releases is accepted.
     */
    static Optional<Release> parse(String json, String current, boolean local) throws IOException {
        JsonNode root = new ObjectMapper().readTree(json);
        String version = root.path("tag_name").asText("").replaceFirst("^v", "");
        if (!newer(version, current)) {
            return Optional.empty();
        }
        String name = installerName(version);
        URI installer = null;
        for (JsonNode asset : root.path("assets")) {
            if (name.equals(asset.path("name").asText())) {
                URI uri = URI.create(asset.path("browser_download_url").asText());
                if (trusted(uri, name, local)) {
                    installer = uri;
                }
            }
        }
        String page = root.path("html_url").asText("");
        return Optional.of(new Release(version, page.isEmpty() ? null : URI.create(page), installer));
    }

    static String installerName(String version) {
        return "Callsign-Setup-" + version + ".exe";
    }

    static boolean trusted(URI uri, String name, boolean local) {
        String s = uri.toString();
        boolean place = s.startsWith(DOWNLOADS) || local && "file".equals(uri.getScheme());
        return place && s.endsWith("/" + name);
    }

    /** True when {@code a} is a higher dotted version than {@code b} (1.0.10 > 1.0.9); false if unreadable. */
    static boolean newer(String a, String b) {
        try {
            String[] x = a.split("\\.");
            String[] y = b.split("\\.");
            for (int i = 0; i < Math.max(x.length, y.length); i++) {
                int d = Integer.compare(i < x.length ? Integer.parseInt(x[i]) : 0,
                        i < y.length ? Integer.parseInt(y[i]) : 0);
                if (d != 0) {
                    return d > 0;
                }
            }
            return false;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /**
     * Installed on Windows by the installer: only then can an update install itself. Not from a jar, on macOS,
     * or from the portable folder (build-installer.ps1 -Portable leaves a marker file in it).
     */
    public static boolean canInstall() {
        String app = System.getProperty("jpackage.app-path"); // Callsign.exe, set by the jpackage launcher
        return app != null && System.getProperty("os.name", "").startsWith("Windows")
                && !Files.exists(Path.of(app).resolveSibling("app").resolve("portable"));
    }

    /** Downloads the installer to the temp folder; {@code progress} gets 0..1, or -1 when the size is unknown. */
    public static Path download(Release release, DoubleConsumer progress) throws IOException, InterruptedException {
        Path dir = Files.createDirectories(Path.of(System.getProperty("java.io.tmpdir"), "callsign-update"));
        Path target = dir.resolve(installerName(release.version()));
        if ("file".equals(release.installer().getScheme())) {
            Files.copy(Path.of(release.installer()), target, StandardCopyOption.REPLACE_EXISTING);
            return target;
        }
        HttpResponse<InputStream> res = HTTP.send(HttpRequest.newBuilder(release.installer()).build(),
                HttpResponse.BodyHandlers.ofInputStream());
        if (res.statusCode() != 200) {
            throw new IOException("HTTP " + res.statusCode());
        }
        long size = res.headers().firstValueAsLong("Content-Length").orElse(-1);
        Path part = dir.resolve(target.getFileName() + ".part");
        try (InputStream in = res.body(); var out = Files.newOutputStream(part)) {
            byte[] buf = new byte[64 * 1024];
            long done = 0;
            for (int n; (n = in.read(buf)) > 0; ) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new InterruptedException();
                }
                out.write(buf, 0, n);
                done += n;
                progress.accept(size > 0 ? done / (double) size : -1);
            }
        }
        Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
        return target;
    }

    /**
     * Starts a hidden script that waits for this app to exit, runs the installer with only a progress bar
     * (no questions) and starts the new version. The caller then exits the app.
     */
    public static void install(Path installer) throws IOException {
        Path script = installer.resolveSibling("install.ps1");
        try (InputStream in = Updater.class.getResourceAsStream("/callsign/update/install.ps1")) {
            Files.copy(in, script, StandardCopyOption.REPLACE_EXISTING);
        }
        new ProcessBuilder("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass",
                "-WindowStyle", "Hidden", "-File", script.toString(),
                "-AppPid", Long.toString(ProcessHandle.current().pid()),
                "-Installer", installer.toString(),
                "-App", System.getProperty("jpackage.app-path")).start();
    }
}
