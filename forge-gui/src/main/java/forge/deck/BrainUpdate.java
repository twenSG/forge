package forge.deck;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import forge.ai.rival.Brain;
import forge.ai.rival.Rival;
import forge.localinstance.properties.ForgeConstants;
import forge.util.FileUtil;

import org.tinylog.Logger;

/**
 * Gets the newest rules of the AI "Rival" ({@link Brain}) when the app starts, so that it gets better without a new app.
 * The last file that was good stays on the device, and works without a network. A file with which Rival failed is not used again.
 */
public final class BrainUpdate {
    private static final String URL = "https://github.com/twenSG/forge-rival/raw/refs/heads/rival-brain/";
    private static final int TIMEOUT = 8000, MOST_LINES = 2500;

    private BrainUpdate() {
    }

    private static File file(final String name) {
        return new File(ForgeConstants.USER_DIR, name);
    }

    /** For people who want the newest rules, which are not in many games yet. */
    public static boolean isTester() {
        return file("rival-test-brain").exists();
    }

    public static void setTester(final boolean tester) {
        try {
            if (tester) {
                FileUtil.writeFile(file("rival-test-brain"), "The newest rules of the AI Rival");
            } else if (!file("rival-test-brain").delete()) {
                return;
            }
            update();
        } catch (final RuntimeException e) {
            Logger.warn(e, "Could not change the rules of Rival");
        }
    }

    /** Never waits, and never fails. */
    public static void start() {
        if (System.getenv("CI") != null) {
            return; //the tests use what is in the app
        }
        try {
            Rival.onBadBrain(name -> FileUtil.writeFile(file("rival-bad-brain.txt"), name));
            use(FileUtil.readFile(file("rival-brain.txt")));
            update();
        } catch (final RuntimeException | LinkageError e) {
            Logger.warn(e, "No new rules for Rival");
        }
    }

    private static boolean use(final List<String> lines) {
        if (lines.isEmpty() || !Brain.isGood(lines)) {
            return false;
        }
        final List<String> bad = FileUtil.readFile(file("rival-bad-brain.txt"));
        if (!bad.isEmpty() && lines.get(0).endsWith(" " + bad.get(0).trim())) {
            return false;
        }
        return Brain.use(lines);
    }

    private static void update() {
        final Thread thread = new Thread(() -> {
            try {
                final List<String> lines = download(URL + (isTester() ? "test.txt" : "stable.txt"));
                if (use(lines)) {
                    FileUtil.writeFile(file("rival-brain.txt"), lines);
                }
            } catch (final IOException | RuntimeException | LinkageError e) {
                Logger.info("No new rules for Rival: " + e); //without a network the last ones stay
            }
        }, "Rival rules");
        thread.setDaemon(true);
        thread.start();
    }

    private static List<String> download(final String address) throws IOException {
        final HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setConnectTimeout(TIMEOUT);
        connection.setReadTimeout(TIMEOUT);
        connection.setUseCaches(false);
        try {
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                throw new IOException("answer " + connection.getResponseCode());
            }
            final List<String> lines = new ArrayList<>();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line = reader.readLine(); line != null && lines.size() < MOST_LINES; line = reader.readLine()) {
                    lines.add(line);
                }
            }
            return lines;
        } finally {
            connection.disconnect();
        }
    }
}
