package dev.lyricscord;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.Channels;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * Reads what the Sonora desktop app (https://github.com/sonorahq/sonora) is playing.
 *
 * Sonora exposes the same local socket its own command line uses (`sonora watch`, `sonora lyrics`):
 * a Unix socket on Linux/macOS and the named pipe "sonora.sock" on Windows. One JSON line goes in,
 * one JSON line comes out: {"v":2,"body":...}. No login or API key is needed, Sonora just has to run.
 */
public final class SonoraService {
    private SonoraService() {}

    static final ScheduledExecutorService EXEC = Executors.newScheduledThreadPool(2, r -> {
        Thread t = new Thread(r, "lyricscord-worker");
        t.setDaemon(true);
        return t;
    });

    private static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase().contains("win");

    /** Protocol version; follows the one Sonora reports if it differs. */
    private static volatile int version = 2;
    private static volatile String lastError = "";

    public static void start() {
        Thread t = new Thread(SonoraService::watchLoop, "lyricscord-watch");
        t.setDaemon(true);
        t.start();
    }

    // ------------------------------------------------------------------ connection

    private interface Conn extends Closeable {
        InputStream in();
        OutputStream out();
    }

    private static Conn open() throws IOException {
        String name = Config.get().socketName;
        if (name == null || name.isBlank()) name = "sonora.sock";
        if (WINDOWS) return openPipe("\\\\.\\pipe\\" + name);
        return openUnix(name);
    }

    private static Conn openPipe(String path) throws IOException {
        IOException last = null;
        for (int i = 0; i < 5; i++) {
            try {
                RandomAccessFile f = new RandomAccessFile(path, "rw");
                InputStream in = new InputStream() {
                    @Override public int read() throws IOException { return f.read(); }
                    @Override public int read(byte[] b, int off, int len) throws IOException { return f.read(b, off, len); }
                };
                OutputStream out = new OutputStream() {
                    @Override public void write(int b) throws IOException { f.write(b); }
                    @Override public void write(byte[] b, int off, int len) throws IOException { f.write(b, off, len); }
                };
                return new Conn() {
                    @Override public InputStream in() { return in; }
                    @Override public OutputStream out() { return out; }
                    @Override public void close() throws IOException { f.close(); }
                };
            } catch (IOException e) {
                last = e; // pipe busy for a moment, or Sonora not running
                try { Thread.sleep(150); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); break; }
            }
        }
        throw last != null ? last : new IOException("cannot open " + path);
    }

    private static Conn openUnix(String name) throws IOException {
        Path sock = findUnixSocket(name);
        if (sock == null) throw new IOException("Sonora socket not found");
        SocketChannel ch = SocketChannel.open(StandardProtocolFamily.UNIX);
        try {
            ch.connect(UnixDomainSocketAddress.of(sock));
        } catch (IOException e) {
            ch.close();
            throw e;
        }
        InputStream in = Channels.newInputStream(ch);
        OutputStream out = Channels.newOutputStream(ch);
        return new Conn() {
            @Override public InputStream in() { return in; }
            @Override public OutputStream out() { return out; }
            @Override public void close() throws IOException { ch.close(); }
        };
    }

    private static Path findUnixSocket(String name) {
        List<Path> candidates = new ArrayList<>();
        String runtime = System.getenv("XDG_RUNTIME_DIR");
        if (runtime != null && !runtime.isBlank()) {
            Path r = Path.of(runtime);
            candidates.add(r.resolve(name));
            try (var dirs = Files.list(r.resolve("app"))) { // Flatpak
                dirs.forEach(d -> candidates.add(d.resolve(name)));
            } catch (Exception ignored) {}
        }
        String home = System.getProperty("user.home");
        if (home != null) candidates.add(Path.of(home, ".cache", "sonora", name));
        String tmp = System.getProperty("java.io.tmpdir");
        if (tmp != null) candidates.add(Path.of(tmp, name)); // macOS per-user temp folder
        for (Path p : candidates) if (Files.exists(p)) return p;
        return null;
    }

    private static void send(Conn c, String body) throws IOException {
        String line = "{\"v\":" + version + ",\"body\":" + body + "}\n";
        c.out().write(line.getBytes(StandardCharsets.UTF_8));
        c.out().flush();
    }

    /** Parses one reply line; returns its body, adopting Sonora's protocol version when it differs. */
    private static JsonElement body(String line) {
        JsonObject env = JsonParser.parseString(line).getAsJsonObject();
        if (env.has("v") && env.get("v").isJsonPrimitive()) {
            int v = env.get("v").getAsInt();
            if (v != version) version = v;
        }
        return env.get("body");
    }

    private static JsonElement value(JsonElement body, String key) {
        if (body == null || !body.isJsonObject()) return null;
        JsonObject o = body.getAsJsonObject();
        if (!o.has("value") || !o.get("value").isJsonObject()) return null;
        return o.getAsJsonObject("value").get(key);
    }

    private static boolean versionFailure(JsonElement body) {
        return body != null && body.isJsonObject() && body.getAsJsonObject().has("failed")
                && body.getAsJsonObject().get("failed").isJsonObject()
                && body.getAsJsonObject().getAsJsonObject("failed").has("version");
    }

    // ------------------------------------------------------------------ watching

    private static void watchLoop() {
        while (true) {
            try (Conn c = open()) {
                send(c, "{\"watch\":{\"position\":true}}");
                BufferedReader r = new BufferedReader(new InputStreamReader(c.in(), StandardCharsets.UTF_8));
                String line;
                while ((line = r.readLine()) != null) {
                    if (line.isBlank()) continue;
                    JsonElement b = body(line);
                    if (versionFailure(b)) { versionFailureRetry = true; break; } // version adopted by body(); reconnect
                    JsonElement cur = value(b, "current");
                    if (cur == null) continue;
                    if (cur.isJsonNull()) {
                        PlaybackState.set(PlaybackState.Snapshot.idle("Nothing playing in Sonora"));
                    } else {
                        onCurrent(cur.getAsJsonObject());
                    }
                }
                if (!versionFailureRetry) PlaybackState.set(PlaybackState.Snapshot.idle("Sonora closed"));
            } catch (Exception e) {
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                if (!msg.equals(lastError)) {
                    lastError = msg;
                    System.err.println("[Lyricscord] " + msg);
                }
                PlaybackState.set(PlaybackState.Snapshot.idle("Open the Sonora app"));
            }
            versionFailureRetry = false;
            try { Thread.sleep(2000); } catch (InterruptedException e) { return; }
        }
    }

    private static volatile boolean versionFailureRetry = false;

    private static void onCurrent(JsonObject cur) {
        String state = str(cur, "state");
        JsonObject t = cur.getAsJsonObject("track");
        if (t == null) {
            PlaybackState.set(PlaybackState.Snapshot.idle("Nothing playing in Sonora"));
            return;
        }
        String title = str(t, "title");
        String album = str(t, "album");
        List<String> artists = new ArrayList<>();
        if (t.has("artists") && t.get("artists").isJsonArray()) {
            for (JsonElement a : t.getAsJsonArray("artists")) artists.add(a.getAsString());
        }
        String artist = String.join(", ", artists);
        String id = str(t, "id");
        if (id.isEmpty()) id = title + "|" + artist;
        long durationMs = t.has("duration") && !t.get("duration").isJsonNull() ? t.get("duration").getAsLong() * 1000 : 0;
        long posMs = cur.has("position") && !cur.get("position").isJsonNull() ? cur.get("position").getAsLong() * 1000 : 0;
        boolean playing = state.equals("playing");

        PlaybackState.Track track = new PlaybackState.Track(id, title, artist, album, durationMs);
        PlaybackState.Snapshot prev = PlaybackState.get();
        boolean sameTrack = prev.track() != null && prev.track().id().equals(id);

        // Sonora reports whole seconds. While playing, keep our smooth local estimate if it is still
        // inside the reported second; only jump when it drifted or after a seek/pause.
        long progress = posMs;
        long sample = System.nanoTime();
        if (sameTrack && playing && prev.playing()) {
            long est = prev.positionMs();
            if (est >= posMs && est < posMs + 1500) {
                progress = prev.progressMs();
                sample = prev.sampleNanos();
            } else if (est < posMs && posMs - est < 300) {
                progress = prev.progressMs();
                sample = prev.sampleNanos();
            }
        }

        List<PlaybackState.LrcLine> lyrics = sameTrack ? prev.lyrics() : List.of();
        PlaybackState.set(new PlaybackState.Snapshot(track, playing, progress, sample, lyrics, ""));

        if (!sameTrack) {
            final String trackId = id;
            EXEC.execute(() -> PlaybackState.attachLyrics(trackId, loadLyrics(track)));
        }
    }

    // ------------------------------------------------------------------ lyrics

    /** Asks Sonora for the lyrics it holds; falls back to LRCLIB when it has no synced text. */
    private static List<PlaybackState.LrcLine> loadLyrics(PlaybackState.Track track) {
        for (int attempt = 0; attempt < 12; attempt++) {
            if (!stillPlaying(track.id())) return List.of();
            try (Conn c = open()) {
                send(c, "\"lyrics\"");
                BufferedReader r = new BufferedReader(new InputStreamReader(c.in(), StandardCharsets.UTF_8));
                String line = r.readLine();
                if (line == null) break;
                JsonElement ly = value(body(line), "lyrics");
                if (ly == null || !ly.isJsonObject()) break;
                JsonObject o = ly.getAsJsonObject();
                String st = str(o, "state");
                if (st.equals("loading") || st.equals("idle")) {
                    Thread.sleep(1200);
                    continue;
                }
                if (st.equals("ready") && o.has("synced") && o.get("synced").getAsBoolean()) {
                    List<PlaybackState.LrcLine> out = new ArrayList<>();
                    JsonArray lines = o.getAsJsonArray("lines");
                    for (JsonElement e : lines) {
                        JsonObject l = e.getAsJsonObject();
                        if (!l.has("start_ms") || l.get("start_ms").isJsonNull()) continue;
                        out.add(new PlaybackState.LrcLine(l.get("start_ms").getAsLong(), str(l, "text")));
                    }
                    if (!out.isEmpty()) return out;
                }
                break; // missing, failed, disabled, instrumental or plain text
            } catch (Exception e) {
                System.err.println("[Lyricscord] Sonora lyrics: " + e);
                break;
            }
        }
        return Lyrics.fetch(track);
    }

    private static boolean stillPlaying(String id) {
        PlaybackState.Track t = PlaybackState.get().track();
        return t != null && t.id().equals(id);
    }

    // ------------------------------------------------------------------ control

    /** Sends a playback command: play, pause, toggle, next or previous. */
    public static void control(String action) {
        String kebab = switch (action) {
            case "play", "pause", "toggle", "next" -> action;
            case "prev", "previous" -> "previous";
            default -> null;
        };
        if (kebab == null) return;
        EXEC.execute(() -> {
            try (Conn c = open()) {
                send(c, "{\"playback\":\"" + kebab + "\"}");
                new BufferedReader(new InputStreamReader(c.in(), StandardCharsets.UTF_8)).readLine();
            } catch (Exception e) {
                Chat.say("Sonora is not running.");
            }
        });
    }

    private static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return (e == null || e.isJsonNull()) ? "" : e.getAsString();
    }
}
