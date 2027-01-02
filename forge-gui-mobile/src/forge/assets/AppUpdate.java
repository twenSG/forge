package forge.assets;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import org.tinylog.Logger;

import com.badlogic.gdx.Application.ApplicationType;
import com.badlogic.gdx.Gdx;

import forge.Forge;
import forge.gui.FThreads;
import forge.localinstance.properties.ForgeConstants;
import forge.screens.LoadingOverlay;
import forge.screens.home.HomeScreen;
import forge.toolbox.FOptionPane;
import forge.toolbox.FOverlay;
import forge.util.FileUtil;

/**
 * Gets a new version of this app from inside the app. Android and Windows load the installer and open it, and the new version
 * goes over the old one. iOS does not allow that, so there the page with the file opens.
 */
public final class AppUpdate {
    private static final String PAGE = "https://github.com/twenSG/forge-rival/releases/latest";
    private static final String FILES = PAGE + "/download/";
    private static final int TIMEOUT = 15000;
    private static final long NUMBER = Long.getLong("forge.app.number", AppBuild.NUMBER); //the property is for tests
    /** For tests: gets the new version without a question. */
    private static final boolean TEST = Boolean.getBoolean("forge.app.update");

    private static final class Version {
        final long number, size;
        final String sum, file;

        /** A line: "android 1798875600 13786649 d9c569aa... Forge-Rival-Android.apk". */
        Version(final String[] words) {
            number = Long.parseLong(words[1]);
            size = Long.parseLong(words[2]);
            sum = words[3];
            file = words[4];
        }

        String date() {
            return AppUpdate.date(number);
        }
    }

    private AppUpdate() {
    }

    private static String date(final long number) {
        return new SimpleDateFormat("d MMMM yyyy, HH:mm", Locale.ENGLISH).format(new Date(number * 1000));
    }

    /** The name in the list of versions, or null if this app has no update. */
    private static String device() {
        if (NUMBER == 0) {
            return null;
        }
        final ApplicationType type = Gdx.app.getType();
        if (type == ApplicationType.Android) {
            return "android";
        }
        if (type == ApplicationType.iOS) {
            return "ios";
        }
        return System.getProperty("os.name", "").startsWith("Windows") && System.getProperty("jpackage.app-path") != null ? "windows" : null;
    }

    public static String getDescription() {
        return NUMBER == 0 ? "" : date(NUMBER);
    }

    //---- at the start of the app: asks once for each version

    public static void start() {
        final String device = device();
        if (device == null || device.equals("android") || System.getenv("CI") != null && !TEST) { //Android asks before the cards are loaded
            return;
        }
        FThreads.invokeInBackgroundThread(() -> {
            try {
                final Version version = newest(device);
                final File asked = new File(ForgeConstants.USER_DIR, "update-asked.txt");
                final List<String> before = FileUtil.readFile(asked);
                if (version == null || version.number <= NUMBER || !before.isEmpty() && before.get(0).trim().equals(String.valueOf(version.number))) {
                    return;
                }
                if (TEST) {
                    FThreads.invokeInEdtLater(() -> load(version));
                    return;
                }
                for (int i = 0; i < 60; i++) { //only on the home screen, never in a game
                    Thread.sleep(1000);
                    if (Forge.getCurrentScreen() instanceof HomeScreen && FOverlay.getTopOverlay() == null) {
                        FileUtil.writeFile(asked, String.valueOf(version.number));
                        FThreads.invokeInEdtLater(() -> offer(version));
                        return;
                    }
                }
            } catch (final InterruptedException | IOException | RuntimeException e) {
                Logger.info("No new version: " + e); //without a network all stays as it is
            }
        });
    }

    //---- the button in the settings

    public static void check() {
        final String device = device();
        if (device == null) {
            tell(text("lblUpdateNotHere"));
            return;
        }
        LoadingOverlay.runBackgroundTask(text("lblUpdateLooks"), true, loader -> {
            try {
                final Version version = newest(device);
                FThreads.invokeInEdtLater(() -> {
                    if (version == null || version.number <= NUMBER) {
                        tell(text("lblUpdateNone", date(NUMBER)));
                    } else {
                        offer(version);
                    }
                });
            } catch (final IOException | RuntimeException e) {
                Logger.warn(e, "Could not look for a new version");
                FThreads.invokeInEdtLater(() -> tell(text("lblUpdateNoNetwork")));
            }
        });
    }

    private static void offer(final Version version) {
        final boolean ios = Gdx.app.getType() == ApplicationType.iOS;
        FOptionPane.showConfirmDialog(text(ios ? "lblUpdateIos" : "lblUpdateFound", version.date(), date(NUMBER), String.valueOf(version.size / 1000000)),
                text("lblUpdate"), text(ios ? "lblUpdatePage" : "lblUpdateNow"), text("lblUpdateLater"), yes -> {
                    if (yes && ios) {
                        Gdx.net.openURI(PAGE);
                    } else if (yes) {
                        load(version);
                    }
                });
    }

    private static void load(final Version version) {
        LoadingOverlay.runBackgroundTask(text("lblUpdateLoads", "0"), true, loader -> {
            try {
                final File file = new File(Gdx.app.getType() == ApplicationType.Android ? Forge.getDeviceAdapter().getUpdateDownloadDir()
                        : System.getProperty("java.io.tmpdir"), version.file);
                download(version, file, percent -> loader.setCaption(text("lblUpdateLoads", String.valueOf(percent))));
                if (Gdx.app.getType() == ApplicationType.Android) {
                    if (!Forge.getDeviceAdapter().openFile(file.getAbsolutePath())) {
                        throw new IOException("The installer did not open");
                    }
                } else { //closes the app, puts the new version over it, and starts it again
                    new ProcessBuilder(file.getAbsolutePath(), "/SILENT", "/SP-", "/CLOSEAPPLICATIONS", "/FROMTHEAPP=1").start();
                    FThreads.invokeInEdtLater(() -> Forge.getDeviceAdapter().exit());
                }
            } catch (final Exception e) {
                Logger.warn(e, "Could not get the new version");
                FThreads.invokeInEdtLater(() -> tell(text("lblUpdateFailed")));
            }
        });
    }

    //---- the network

    private static HttpURLConnection open(final String file) throws IOException {
        final HttpURLConnection connection = (HttpURLConnection) new URL(FILES + file).openConnection();
        connection.setConnectTimeout(TIMEOUT);
        connection.setReadTimeout(TIMEOUT);
        connection.setUseCaches(false);
        if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
            throw new IOException("answer " + connection.getResponseCode());
        }
        return connection;
    }

    private static Version newest(final String device) throws IOException {
        final HttpURLConnection connection = open("versions.txt");
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                final String[] words = line.trim().split(" ");
                if (words.length == 5 && words[0].equals(device) && words[4].matches("[A-Za-z0-9.-]+")) {
                    return new Version(words);
                }
            }
            return null;
        } finally {
            connection.disconnect();
        }
    }

    /** Only a whole file with the right sum stays. */
    private static void download(final Version version, final File file, final Consumer<Integer> progress) throws Exception {
        final MessageDigest digest = MessageDigest.getInstance("SHA-256");
        final HttpURLConnection connection = open(version.file);
        long total = 0;
        try (InputStream in = connection.getInputStream(); OutputStream out = Files.newOutputStream(file.toPath())) {
            final byte[] data = new byte[1 << 16];
            int shown = 0;
            for (int n = in.read(data); n >= 0; n = in.read(data)) {
                out.write(data, 0, n);
                digest.update(data, 0, n);
                total += n;
                final int percent = (int) (100 * total / Math.max(1, version.size));
                if (percent != shown) {
                    shown = percent;
                    progress.accept(percent);
                    Gdx.graphics.requestRendering();
                }
            }
        } finally {
            connection.disconnect();
        }
        final StringBuilder sum = new StringBuilder();
        for (final byte b : digest.digest()) {
            sum.append(String.format("%02x", b));
        }
        if (total != version.size || !sum.toString().equals(version.sum)) {
            file.delete();
            throw new IOException("The file is not complete");
        }
    }

    private static String text(final String key, final String... values) {
        return Forge.getLocalizer().getMessage(key, (Object[]) values);
    }

    private static void tell(final String message) {
        FOptionPane.showMessageDialog(message, text("lblUpdate"));
    }
}
