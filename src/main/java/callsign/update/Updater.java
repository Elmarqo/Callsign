package callsign.update;

import callsign.config.Config;
import callsign.config.I18n;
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
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Properties;
import java.util.function.DoubleConsumer;

/**
 * Checks GitHub for a newer release and installs it. Rules (CLAUDE.md, 2026-12-13): the update comes
 * only over HTTPS from this repository's releases, under the expected file name, and is run only after the
 * user agreed. {@code update.source} in config.properties points to a folder with latest.json and the files
 * instead, e.g. in OneDrive (updates before anything is released). The update is the installer on Windows
 * and the new callsign.jar on macOS.
 */
public final class Updater {
    static final String GITHUB = "https://api.github.com/repos/Elmarqo/Callsign/releases/latest";
    static final String DOWNLOADS = "https://github.com/Elmarqo/Callsign/releases/download/";

    private static final boolean MAC = System.getProperty("os.name", "").startsWith("Mac");

    /**
     * A release newer than this app; {@code installer} is null when it has no file for this system,
     * {@code sha256} when the release does not give it.
     */
    public record Release(String version, URI page, URI installer, String sha256) {}

    /** Downloaded updates, the install script and its log. */
    private static final Path DIR = Path.of(System.getProperty("java.io.tmpdir"), "callsign-update");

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
            Path folder = null;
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
                folder = Path.of(source.get());
                json = Files.readString(folder.resolve("latest.json"));
            }
            Optional<Release> release = parse(json, current(), folder, MAC);
            return folder == null ? release : release.filter(Updater::complete);
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    /**
     * Reads a GitHub "latest release" answer. {@code folder}: the update.source it was read from, where the
     * file lies next to it (its link is ignored: the folder has another path on each computer); null = from
     * GitHub, where only an HTTPS link into this repository's releases is accepted.
     */
    static Optional<Release> parse(String json, String current, Path folder, boolean mac) throws IOException {
        JsonNode root = new ObjectMapper().readTree(json);
        String version = root.path("tag_name").asText("").replaceFirst("^v", "");
        // the whole number is checked: it becomes part of file names and script arguments
        if (!version.matches("\\d+(\\.\\d+)*") || !newer(version, current)) {
            return Optional.empty();
        }
        String name = fileName(version, mac);
        URI installer = null;
        String sha256 = null;
        for (JsonNode asset : root.path("assets")) {
            if (name.equals(asset.path("name").asText())) {
                URI uri = folder != null ? folder.resolve(name).toUri()
                        : URI.create(asset.path("browser_download_url").asText());
                if (folder != null || trusted(uri, name)) {
                    installer = uri;
                    String digest = asset.path("digest").asText("");
                    sha256 = digest.startsWith("sha256:") ? digest.substring(7) : null;
                }
            }
        }
        String page = root.path("html_url").asText("");
        return Optional.of(new Release(version, page.isEmpty() ? null : URI.create(page), installer, sha256));
    }

    static String fileName(String version, boolean mac) {
        return mac ? "Callsign-" + version + ".jar" : "Callsign-Setup-" + version + ".exe";
    }

    static boolean trusted(URI uri, String name) {
        String s = uri.toString();
        return s.startsWith(DOWNLOADS) && s.endsWith("/" + name);
    }

    /** False while a synchronized folder (OneDrive) has not brought the whole file of this release yet. */
    static boolean complete(Release release) {
        try {
            return release.installer() != null && release.sha256() != null
                    && release.sha256().equalsIgnoreCase(sha256(Path.of(release.installer())));
        } catch (IOException e) {
            return false;
        }
    }

    private static String sha256(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[64 * 1024];
            for (int n; (n = in.read(buf)) > 0; ) {
                digest.update(buf, 0, n);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // every Java has SHA-256
        }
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
     * Installed on Windows by the installer, or a Callsign.app this user may change: only then can an update
     * install itself. Not from a jar or from the portable folder on Windows (build-installer.ps1 -Portable
     * leaves a marker file in it).
     */
    public static boolean canInstall() {
        String app = System.getProperty("jpackage.app-path"); // the program file, set by the jpackage launcher
        if (app == null) {
            return false;
        }
        if (MAC) { // not writable e.g. when started straight from the disk image
            Path bundle = bundle(app);
            return Files.isWritable(bundle.getParent()) && Files.isWritable(bundle.resolve("Contents/app/callsign.jar"));
        }
        return System.getProperty("os.name", "").startsWith("Windows")
                && !Files.exists(Path.of(app).resolveSibling("app").resolve("portable"));
    }

    /** Callsign.app of the program file Callsign.app/Contents/MacOS/Callsign. */
    private static Path bundle(String app) {
        return Path.of(app).getParent().getParent().getParent();
    }

    /** True once after an update that install-mac.sh could not finish: the old version was started again. */
    public static boolean takeFailure() {
        return takeFailure(DIR);
    }

    static boolean takeFailure(Path dir) {
        try {
            return Files.deleteIfExists(dir.resolve("failed"));
        } catch (IOException e) {
            return false;
        }
    }

    /** Downloads the update to the temp folder; {@code progress} gets 0..1, or -1 when the size is unknown. */
    public static Path download(Release release, DoubleConsumer progress) throws IOException, InterruptedException {
        Path file = fetch(release, progress);
        if (release.sha256() != null && !release.sha256().equalsIgnoreCase(sha256(file))) {
            Files.delete(file);
            throw new IOException(I18n.t("update.damaged"));
        }
        return file;
    }

    private static Path fetch(Release release, DoubleConsumer progress) throws IOException, InterruptedException {
        Path dir = Files.createDirectories(DIR);
        Path target = dir.resolve(fileName(release.version(), MAC));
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
     * Starts a hidden script that waits for this app to exit, installs the update without questions (Windows:
     * the installer with only a progress bar, macOS: the new jar in Callsign.app) and starts the new version.
     * The caller then exits the app.
     */
    public static void install(Release release, Path installer) throws IOException {
        String name = MAC ? "install-mac.sh" : "install.ps1";
        Path script = installer.resolveSibling(name);
        try (InputStream in = Updater.class.getResourceAsStream("/callsign/update/" + name)) {
            Files.copy(in, script, StandardCopyOption.REPLACE_EXISTING);
        }
        if (MAC) {
            new ProcessBuilder("/bin/bash", script.toString(), Long.toString(ProcessHandle.current().pid()),
                    bundle(System.getProperty("jpackage.app-path")).toString(), installer.toString(),
                    release.version())
                    .redirectErrorStream(true)
                    .redirectOutput(installer.resolveSibling("install.log").toFile()).start();
            return;
        }
        new ProcessBuilder("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass",
                "-WindowStyle", "Hidden", "-File", script.toString(),
                "-AppPid", Long.toString(ProcessHandle.current().pid()),
                "-Installer", installer.toString(),
                "-App", System.getProperty("jpackage.app-path")).start();
    }
}
