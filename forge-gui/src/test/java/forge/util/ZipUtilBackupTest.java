package forge.util;

import org.testng.Assert;
import org.testng.annotations.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

public class ZipUtilBackupTest {
    private static File tempDir() throws IOException {
        return Files.createTempDirectory("zip-backup").toFile();
    }

    private static File zipWith(String... entries) throws IOException {
        final File zip = new File(tempDir(), "test.zip");
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
            for (String entry : entries) {
                out.putNextEntry(new ZipEntry(entry));
                out.closeEntry();
            }
        }
        return zip;
    }

    @Test
    public void acceptsOnlyEntriesUnderRoot() throws IOException {
        Assert.assertTrue(ZipUtil.isBackupOf(zipWith("data/", "data/a.txt"), "data"));
        Assert.assertFalse(ZipUtil.isBackupOf(zipWith("data/a.txt", "other/b.txt"), "data"));
        Assert.assertFalse(ZipUtil.isBackupOf(zipWith("data/../b.txt"), "data"));
    }

    @Test
    public void rejectsFileThatIsNotZip() throws IOException {
        final File file = new File(tempDir(), "note.txt");
        Files.write(file.toPath(), "hello".getBytes());
        Assert.assertFalse(ZipUtil.isBackupOf(file, "data"));
    }

    @Test
    public void renamedClassicBackupKeepsExclusions() throws IOException {
        final File source = new File(tempDir(), "Forge");
        Assert.assertTrue(new File(source, "adventure").mkdirs());
        Assert.assertTrue(new File(source, "decks").mkdirs());
        final File target = tempDir();
        final String name = ZipUtil.newClsBackupName();

        ZipUtil.zip(source, target, name, true);

        try (ZipFile zip = new ZipFile(new File(target, name))) {
            Assert.assertNotNull(zip.getEntry("Forge/decks/"));
            Assert.assertNull(zip.getEntry("Forge/adventure/"));
        }
    }

    /** iOS: the downloads are in the folder of the player. */
    @Test(timeOut = 20000)
    public void backupInItsOwnFolderEnds() throws IOException {
        final File user = new File(tempDir(), "Documents");
        Assert.assertTrue(new File(user, "decks/constructed").mkdirs());
        Assert.assertTrue(new File(user, "cache/pics").mkdirs());
        Assert.assertTrue(new File(user, "adventure").mkdirs());
        Files.write(new File(user, "decks/constructed/a.dck").toPath(), "deck".getBytes());
        Files.write(new File(user, "cache/pics/a.jpg").toPath(), new byte[1000]);
        Files.write(new File(user, "forge.log").toPath(), new byte[1000]);
        Files.write(new File(user, "rival.txt").toPath(), "lessons".getBytes());
        for (int i = 0; i < 2; i++) { //the second time the old backup is there
            ClassicBackup.make(user, user, "forge.cls");
        }
        try (ZipFile zip = new ZipFile(new File(user, "forge.cls"))) {
            Assert.assertNotNull(zip.getEntry("Documents/decks/constructed/a.dck"));
            Assert.assertNotNull(zip.getEntry("Documents/rival.txt"));
            for (final String name : new String[] {"Documents/forge.cls", "Documents/forge.log", "Documents/cache/", "Documents/adventure/"}) {
                Assert.assertNull(zip.getEntry(name), name);
            }
        }
    }

    @Test
    public void backupOfAnotherSystemComesBack() throws IOException {
        final File windows = new File(tempDir(), "Forge");
        Assert.assertTrue(new File(windows, "decks/constructed").mkdirs());
        Assert.assertTrue(new File(windows, "preferences").mkdirs());
        Files.write(new File(windows, "decks/constructed/a.dck").toPath(), "deck".getBytes());
        Files.write(new File(windows, "preferences/forge.preferences").toPath(), "windows".getBytes());
        final File downloads = tempDir();
        ClassicBackup.make(windows, downloads, "forge.cls");

        final File phone = new File(tempDir(), "Documents");
        Assert.assertTrue(new File(phone, "preferences").mkdirs());
        Files.write(new File(phone, "preferences/forge.preferences").toPath(), "phone".getBytes());
        ClassicBackup.restore(new File(downloads, "forge.cls"), phone);
        Assert.assertEquals(new String(Files.readAllBytes(new File(phone, "decks/constructed/a.dck").toPath())), "deck");
        Assert.assertEquals(new String(Files.readAllBytes(new File(phone, "preferences/forge.preferences").toPath())), "phone");
    }

    @Test
    public void damagedBackupIsRefused() throws IOException {
        Assert.assertFalse(ClassicBackup.isBackup(zipWith("Forge/decks/", "other/b.txt")));
        Assert.assertFalse(ClassicBackup.isBackup(zipWith("Forge/decks/", "Forge/../../b.txt")));
        Assert.assertFalse(ClassicBackup.isBackup(zipWith("Forge/a.txt")));
        final File user = new File(tempDir(), "Forge");
        Assert.assertTrue(new File(user, "decks").mkdirs());
        Files.write(new File(user, "decks/a.dck").toPath(), new byte[100000]);
        ClassicBackup.make(user, user, "forge.cls");
        final byte[] all = Files.readAllBytes(new File(user, "forge.cls").toPath());
        final File half = new File(tempDir(), "forge.cls");
        Files.write(half.toPath(), java.util.Arrays.copyOf(all, all.length / 3));
        Assert.assertFalse(ClassicBackup.isBackup(half));
    }
}
