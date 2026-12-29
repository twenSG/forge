package forge.util;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * The backup of the classic modes. On iOS the folder of the player and the folder for downloads are the same, and the image
 * cache is in it too: there ZipUtil would put the backup into itself until the storage is full. The folder of the player has a
 * different name on each system, so a backup goes into the folder of this device, whatever its name in the file is.
 */
public final class ClassicBackup {
    private static final String LESSONS = "rival.txt"; //what the AI learned

    private ClassicBackup() {
    }

    public static void make(final File userDir, final File targetDir, final String name) throws IOException {
        final File target = new File(targetDir, name).getCanonicalFile();
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(target))) {
            final String root = userDir.getName() + "/";
            out.putNextEntry(new ZipEntry(root));
            out.closeEntry();
            final File[] files = userDir.listFiles();
            for (final File file : files == null ? new File[0] : files) {
                final String fileName = file.getName();
                if (file.isDirectory() ? !fileName.equalsIgnoreCase("adventure") && !fileName.equalsIgnoreCase("cache") : fileName.equals(LESSONS)) {
                    add(out, file, root + fileName, target);
                }
            }
        }
    }

    private static void add(final ZipOutputStream out, final File file, final String name, final File target) throws IOException {
        if (file.isHidden() || file.getCanonicalFile().equals(target)) {
            return;
        }
        if (file.isDirectory()) {
            out.putNextEntry(new ZipEntry(name + "/"));
            out.closeEntry();
            final File[] files = file.listFiles();
            for (final File child : files == null ? new File[0] : files) {
                add(out, child, name + "/" + child.getName(), target);
            }
            return;
        }
        try (InputStream in = new FileInputStream(file)) {
            out.putNextEntry(new ZipEntry(name));
            copy(in, out);
            out.closeEntry();
        }
    }

    /** Whether this is a complete backup: one folder with the decks, and nothing outside of it. */
    public static boolean isBackup(final File file) {
        String root = null;
        boolean decks = false;
        try (ZipInputStream in = new ZipInputStream(new FileInputStream(file))) {
            for (ZipEntry entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                final String name = entry.getName().replace('\\', '/');
                final int slash = name.indexOf('/');
                if (slash <= 0 || root != null && !name.startsWith(root) || ("/" + name + "/").contains("/../")) {
                    return false;
                }
                root = name.substring(0, slash + 1);
                decks |= name.startsWith(root + "decks/");
                copy(in, null); //a damaged file throws
            }
        } catch (final IOException | RuntimeException e) {
            return false;
        }
        return decks;
    }

    /**
     * The files of the backup replace those of the player. The settings of another system stay out: they fit its screen.
     * @return the folders that came back
     */
    public static String restore(final File file, final File userDir) throws IOException {
        if (!isBackup(file)) {
            throw new IOException("Not a complete backup: " + file);
        }
        final TreeSet<String> folders = new TreeSet<>();
        try (ZipInputStream in = new ZipInputStream(new FileInputStream(file))) {
            for (ZipEntry entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                final String full = entry.getName().replace('\\', '/');
                final int slash = full.indexOf('/');
                final String name = full.substring(slash + 1);
                if (name.isEmpty() || name.startsWith("preferences/") && !full.substring(0, slash).equals(userDir.getName())) {
                    continue;
                }
                final File target = new File(userDir, name);
                final File folder = entry.isDirectory() ? target : target.getParentFile();
                if (!folder.isDirectory() && !folder.mkdirs()) {
                    throw new IOException("Failed to create directory " + folder);
                }
                if (!entry.isDirectory()) {
                    try (OutputStream out = new FileOutputStream(target)) {
                        copy(in, out);
                    }
                    folders.add(name.indexOf('/') < 0 ? name : name.substring(0, name.indexOf('/')));
                }
            }
        }
        final StringBuilder result = new StringBuilder();
        for (final String folder : folders) {
            result.append(" * ").append(folder).append("\n");
        }
        return result.toString();
    }

    private static void copy(final InputStream in, final OutputStream out) throws IOException {
        final byte[] buffer = new byte[8192];
        for (int length = in.read(buffer); length >= 0; length = in.read(buffer)) {
            if (out != null) {
                out.write(buffer, 0, length);
            }
        }
    }
}
