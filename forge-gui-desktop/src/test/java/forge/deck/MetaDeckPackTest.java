package forge.deck;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertNotNull;
import static org.testng.Assert.assertThrows;
import static org.testng.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.testng.annotations.Test;

import forge.ai.AITest;

public class MetaDeckPackTest extends AITest {
    private static final String INDEX = "updated 2026-12-25\n"
            + "Modern|2026-12|two|2026-12-25|Modern Challenge 32|2\n"
            + "Modern|2026-12|one|2026-12-24|Modern League|1\n"
            + "Duel Commander|2026-12|duel|2026-12-23|Duel Commander League|1\n";
    private static final String MODERN = "=two\n"
            + "[metadata]\nName=01 Izzet Prowess (1st Place)\n[Main]\n56 Mountain\n4 Wear // Tear\n[sideboard]\n2 Detect Intrusion\n"
            + "[metadata]\nName=02 Tron (2nd Place)\n[Main]\n60 Card That Is Not In Forge\n"
            + "=one\n"
            + "[metadata]\nName=01 Goblins (5-0)\n[Main]\n60 Island\n";
    private static final String DUEL = "=duel\n[metadata]\nName=01 Llanowar Elves (5-0)\n[Main]\n99 Forest\n[commander]\n1 Llanowar Elves\n";

    private static File zip(final String... namesAndTexts) throws IOException {
        final File file = File.createTempFile("meta", ".zip");
        file.deleteOnExit();
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(file.toPath()))) {
            for (int i = 0; i < namesAndTexts.length; i += 2) {
                out.putNextEntry(new ZipEntry(namesAndTexts[i]));
                out.write(namesAndTexts[i + 1].getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return file;
    }

    @Test
    public void readsTournamentsAndDecks() throws IOException {
        final MetaDeckPack pack = new MetaDeckPack(zip("index.txt", INDEX, "Modern/2026-12.txt", MODERN, "Duel Commander/2026-12.txt", DUEL));
        assertEquals(pack.getUpdated(), "2026-12-25");
        assertEquals(pack.getFormats(false), List.of("Modern"));
        assertEquals(pack.getFormats(true), List.of("Duel Commander"));

        final List<MetaDeckPack.Event> events = pack.getEvents("Modern");
        assertEquals(events.get(0).toString(), "2026-12-25 Modern Challenge 32 (2 decks)");
        final List<Deck> decks = pack.getDecks(events.get(0)); //Bob's deck has an unknown card
        assertEquals(decks.size(), 1);
        assertEquals(decks.get(0).getName(), "01 Izzet Prowess (1st Place)");
        assertEquals(MetaDeckPack.getArchetype(decks.get(0)), "Izzet Prowess");
        assertEquals(pack.getRecentEvents("Modern").size(), events.size()); //few decks: all of them
        assertEquals(decks.get(0).getMain().countAll(), 60);
        assertEquals(decks.get(0).get(DeckSection.Sideboard).countAll(), 2);
        assertEquals(pack.getDecks(events.get(1)).get(0).getName(), "01 Goblins (5-0)");

        final Deck duel = pack.getDecks(pack.getEvents("Duel Commander").get(0)).get(0);
        assertEquals(duel.getMain().countAll(), 99);
        assertTrue(duel.has(DeckSection.Commander));
        for (int i = 0; i < 20; i++) {
            assertNotNull(pack.getRandomDeck("Modern", true));
        }
    }

    @Test
    public void refusesADamagedPack() throws IOException {
        final File notAPack = zip("index.txt", "something else\n");
        assertThrows(IOException.class, () -> new MetaDeckPack(notAPack));
    }
}
