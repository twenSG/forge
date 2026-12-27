package forge.deck;

import forge.ai.rival.DeckReader;
import forge.ai.rival.Lessons;
import forge.ai.simulation.ComboCatalog;
import forge.deck.io.DeckSerializer;
import forge.gui.GuiBase;
import forge.gui.download.GuiDownloadZipService;
import forge.localinstance.properties.ForgeConstants;
import forge.model.FModel;
import forge.util.FileSection;
import forge.util.FileUtil;
import forge.util.Localizer;
import forge.util.MyRandom;
import forge.util.WaitCallback;

import org.apache.commons.lang3.StringUtils;
import org.tinylog.Logger;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Recent MTGO tournament decks in one small zip, made by forge-gui/tools/metaDecks.py. The app comes with a pack and works
 * offline with it; a newer one is only downloaded when the player asks for it.
 */
public final class MetaDeckPack {
    private static final String FILE_NAME = "meta-decks.zip";
    private static final String DOWNLOAD_URL = "https://github.com/twenSG/forge-rival/raw/refs/heads/meta-decks/" + FILE_NAME;
    private static final String INDEX = "index.txt";
    private static final String ARCHETYPES = "rival.txt", CARD_VALUES = "rival-cards.txt", PILOTS = "ai-pilots.txt", COMBOS = "more-combos.txt";
    /** The AI plays a deck badly or well if it wins less or more of its games against other AIs, in percent. */
    private static final int WEAK = 42, GOOD = 52;
    private static final String INDEX_HEADER = "updated ";
    public static final String DUEL_COMMANDER = "Duel Commander";
    private static final String[] FORMATS = {"Standard", "Pioneer", "Modern", "Pauper", "Legacy", "Vintage"};
    private static final int RANDOM_CANDIDATES = 12;
    /** Random decks come from the last days before the pack was made, or from all of it if a format has too few there. */
    private static final int RECENT_DAYS = 30, RECENT_DECKS = 100;

    /** One tournament. */
    public static final class Event {
        private final String format, month, id, date, name;
        private final int deckCount;

        private Event(final String[] fields) {
            format = fields[0];
            month = fields[1];
            id = fields[2];
            date = fields[3];
            name = fields[4];
            deckCount = Integer.parseInt(fields[5]);
        }

        public String getFormat() {
            return format;
        }

        private String getEntryName() {
            return format + "/" + month + ".txt";
        }

        @Override
        public String toString() {
            return date + " " + name + " (" + deckCount + " decks)";
        }
    }

    private static MetaDeckPack current;

    private final File file;
    private final String updated;
    private final List<Event> events = new ArrayList<>();

    MetaDeckPack(final File file0) throws IOException {
        file = file0;
        try (ZipFile zip = new ZipFile(file); BufferedReader reader = open(zip, INDEX)) {
            final String header = reader.readLine();
            if (header == null || !header.startsWith(INDEX_HEADER)) {
                throw new IOException("Not a meta deck pack: " + file);
            }
            updated = header.substring(INDEX_HEADER.length()).trim();
            String line;
            while ((line = reader.readLine()) != null) {
                final String[] fields = StringUtils.splitPreserveAllTokens(line, '|');
                if (fields.length == 6) {
                    events.add(new Event(fields));
                }
            }
        } catch (NumberFormatException e) {
            throw new IOException(e);
        }
        if (events.isEmpty()) {
            throw new IOException("Empty meta deck pack: " + file);
        }
    }

    private static BufferedReader open(final ZipFile zip, final String entryName) throws IOException {
        final ZipEntry entry = zip.getEntry(entryName);
        if (entry == null) {
            throw new IOException(entryName + " is missing in " + zip.getName());
        }
        return new BufferedReader(new InputStreamReader(zip.getInputStream(entry), StandardCharsets.UTF_8));
    }

    /** The newer one of the pack the player downloaded and the one that came with the app, or null if there is none. */
    public static synchronized MetaDeckPack get() {
        if (current == null) {
            for (final String dir : new String[] {ForgeConstants.CACHE_DIR, ForgeConstants.LISTS_DIR}) {
                final File file = new File(dir + FILE_NAME);
                if (!file.exists()) {
                    continue;
                }
                try {
                    final MetaDeckPack pack = new MetaDeckPack(file);
                    if (current == null || pack.updated.compareTo(current.updated) > 0) {
                        current = pack;
                    }
                } catch (IOException | RuntimeException e) {
                    Logger.error(e, "Could not read " + file);
                }
            }
        }
        return current;
    }

    /** Downloads the newest pack. The old one stays if that fails. Must not be called on the UI thread. */
    static void update() {
        final WaitCallback<Boolean> callback = new WaitCallback<Boolean>() {
            @Override
            public void run() {
                GuiBase.getInterface().download(new UpdateService(), this);
            }
        };
        callback.invokeAndWait();
    }

    private static final class UpdateService extends GuiDownloadZipService {
        private boolean installed;

        private UpdateService() {
            super(Localizer.getInstance().getMessage("lblMetaDecks"), "meta decks", DOWNLOAD_URL, ForgeConstants.CACHE_DIR, null, null);
        }

        @Override
        public void downloadAndUnzip() {
            final String path = download(FILE_NAME + ".new"); //stays zipped, it is read from the zip
            if (StringUtils.isEmpty(path)) {
                return;
            }
            final File downloaded = new File(path);
            try {
                new MetaDeckPack(downloaded); //throws if it is damaged
                final File target = new File(ForgeConstants.CACHE_DIR + FILE_NAME);
                synchronized (MetaDeckPack.class) {
                    current = null;
                    if (target.exists() && !target.delete()) {
                        throw new IOException("Could not replace " + target);
                    }
                    if (!downloaded.renameTo(target)) {
                        throw new IOException("Could not write " + target);
                    }
                }
                installed = true;
                DeckReader.configure(MetaDeckPack::getArchetypeCards);
                Lessons.startWith(MetaDeckPack::getCardValues);
                ComboCatalog.configure(MetaDeckPack::getCombos);
            } catch (IOException | RuntimeException e) {
                Logger.error(e, "Could not install the meta decks");
                downloaded.delete();
            }
        }

        @Override
        protected void finish() {
            final MetaDeckPack pack = get();
            progressBar.setDescription(installed && pack != null
                    ? Localizer.getInstance().getMessage("lblMetaDecksUpdated", pack.updated)
                    : Localizer.getInstance().getMessage("lblMetaDecksNotUpdated"));
            super.finish();
        }
    }

    /** The cards of each archetype, for {@link forge.ai.rival.DeckReader}. Empty if the pack is older than that. */
    public static List<String> getArchetypeCards() {
        return readLines(ARCHETYPES);
    }

    /** How much cards hurt, for {@link forge.ai.rival.Lessons}: from the pack, or else what came with the app. */
    public static List<String> getCardValues() {
        return readLinesOrDefault(CARD_VALUES);
    }

    /** The combos the AI knows: those of the original file, and more that come with the decks. */
    public static List<String> getCombos() {
        final List<String> result = new ArrayList<>(FileUtil.readFile(ForgeConstants.AI_COMBOS_FILE));
        result.addAll(readLinesOrDefault(COMBOS));
        return result;
    }

    private static List<String> readLinesOrDefault(final String name) {
        final List<String> result = readLines(name);
        return result.isEmpty() ? FileUtil.readFile(ForgeConstants.LISTS_DIR + name) : result;
    }

    private Map<String, Integer> pilots;

    /** How many percent of its games the AI wins with the archetype, or -1 if it did not play enough of them. */
    private synchronized int getAiWins(final String format, final Deck deck) {
        if (pilots == null) {
            pilots = new HashMap<>();
            for (final String line : readLinesOrDefault(PILOTS)) {
                final String[] parts = line.split("\\|");
                try {
                    if (parts.length == 4 && !line.startsWith("#")) {
                        pilots.put(parts[0] + "|" + parts[1], Integer.parseInt(parts[2]));
                    }
                } catch (NumberFormatException e) {
                    Logger.warn("Not a line of " + PILOTS + ": " + line);
                }
            }
        }
        return pilots.getOrDefault(format + "|" + getArchetype(deck), -1);
    }

    /** The deck with a note in its name if it is known how well the AI plays it: "01 Tron (5-0, AI: good)". */
    Deck withAiNote(final String format, final Deck deck) {
        final int wins = getAiWins(format, deck);
        if (wins < 0 || !deck.getName().endsWith(")")) {
            return deck;
        }
        final String note = Localizer.getInstance().getMessage(wins < WEAK ? "lblAiWeak" : wins < GOOD ? "lblAiOk" : "lblAiGood");
        return new Deck(deck, deck.getName().substring(0, deck.getName().length() - 1) + ", " + note + ")");
    }

    /** From the newest pack, or from the one that came with the app if the other one is older than that. */
    private static List<String> readLines(final String entryName) {
        final MetaDeckPack pack = get();
        final File[] files = {pack == null ? null : pack.file, new File(ForgeConstants.LISTS_DIR + FILE_NAME)};
        for (final File file : files) {
            if (file == null || !file.exists()) {
                continue;
            }
            try (ZipFile zip = new ZipFile(file)) {
                if (zip.getEntry(entryName) == null) {
                    continue;
                }
                final List<String> result = new ArrayList<>();
                try (BufferedReader reader = open(zip, entryName)) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        result.add(line);
                    }
                }
                return result;
            } catch (IOException | RuntimeException e) {
                Logger.warn(e, "Could not read " + entryName + " in " + file);
            }
        }
        return new ArrayList<>();
    }

    /** Date of the newest decks. */
    public String getUpdated() {
        return updated;
    }

    /** The formats of 60 card decks, or Duel Commander only. */
    public List<String> getFormats(final boolean commander) {
        final List<String> result = new ArrayList<>();
        for (final String format : commander ? new String[] {DUEL_COMMANDER} : FORMATS) {
            if (!getEvents(format).isEmpty()) {
                result.add(format);
            }
        }
        return result;
    }

    /** Newest first. */
    public List<Event> getEvents(final String format) {
        final List<Event> result = new ArrayList<>();
        for (final Event event : events) {
            if (event.format.equals(format)) {
                result.add(event);
            }
        }
        return result;
    }

    /** The tournaments of the last days. */
    List<Event> getRecentEvents(final String format) {
        final List<Event> all = getEvents(format);
        final String oldest;
        try {
            final SimpleDateFormat format0 = new SimpleDateFormat("yyyy-MM-dd");
            oldest = format0.format(new Date(format0.parse(updated).getTime() - TimeUnit.DAYS.toMillis(RECENT_DAYS)));
        } catch (ParseException e) {
            return all;
        }
        final List<Event> recent = new ArrayList<>();
        int total = 0;
        for (final Event event : all) {
            if (event.date.compareTo(oldest) >= 0) {
                recent.add(event);
                total += event.deckCount;
            }
        }
        return total < RECENT_DECKS ? all : recent;
    }

    /** "Izzet Prowess" for a deck with the name "01 Izzet Prowess (5-0)". */
    public static String getArchetype(final Deck deck) {
        return deck.getName().replaceFirst("^\\d+ ", "").replaceFirst(" \\([^(]*\\)$", "");
    }

    private interface DeckHandler {
        void accept(String eventId, List<String> lines);
    }

    private void readDecks(final String entryName, final String onlyEventId, final DeckHandler handler) {
        try (ZipFile zip = new ZipFile(file); BufferedReader reader = open(zip, entryName)) {
            String eventId = null;
            List<String> deck = new ArrayList<>();
            String line;
            while ((line = reader.readLine()) != null) {
                final boolean newEvent = line.startsWith("=");
                if (newEvent || line.equals("[metadata]")) {
                    if (!deck.isEmpty()) {
                        handler.accept(eventId, deck);
                        deck = new ArrayList<>();
                    }
                    if (newEvent) {
                        if (onlyEventId != null && onlyEventId.equals(eventId)) {
                            return;
                        }
                        eventId = line.substring(1);
                        continue;
                    }
                }
                if (onlyEventId == null || onlyEventId.equals(eventId)) {
                    deck.add(line);
                }
            }
            if (!deck.isEmpty()) {
                handler.accept(eventId, deck);
            }
        } catch (IOException e) {
            Logger.error(e, "Could not read " + entryName);
        }
    }

    /** The decks of a tournament, without those that use cards this version of Forge does not have yet. */
    public List<Deck> getDecks(final Event event) {
        final List<Deck> result = new ArrayList<>();
        readDecks(event.getEntryName(), event.id, (id, lines) -> {
            final Deck deck = parse(lines);
            if (deck != null) {
                result.add(deck);
            }
        });
        return result;
    }

    /**
     * A random recent deck of the format, or null if there is none.
     * @param forAi prefer a deck without cards that the AI cannot play
     */
    public Deck getRandomDeck(final String format, final boolean forAi) {
        final List<Event> choices = getRecentEvents(format);
        int total = 0;
        for (final Event event : choices) {
            total += event.deckCount;
        }
        if (total == 0) {
            return null;
        }
        //the month of a random deck: only that one is read
        int pick = MyRandom.getRandom().nextInt(total);
        Event picked = null;
        for (final Event event : choices) {
            picked = event;
            pick -= event.deckCount;
            if (pick < 0) {
                break;
            }
        }
        final Set<String> ids = new HashSet<>();
        for (final Event event : choices) {
            ids.add(event.id);
        }
        //an even sample of its decks, and only those are turned into decks
        final List<List<String>> sample = new ArrayList<>();
        final int[] seen = {0};
        readDecks(picked.getEntryName(), null, (id, lines) -> {
            if (!ids.contains(id)) {
                return;
            }
            seen[0]++;
            if (sample.size() < RANDOM_CANDIDATES) {
                sample.add(lines);
            } else {
                final int i = MyRandom.getRandom().nextInt(seen[0]);
                if (i < RANDOM_CANDIDATES) {
                    sample.set(i, lines);
                }
            }
        });
        Deck best = null;
        int fewest = Integer.MAX_VALUE;
        while (!sample.isEmpty()) {
            final Deck deck = parse(sample.remove(MyRandom.getRandom().nextInt(sample.size())));
            if (deck == null) {
                continue;
            }
            int unplayable = 0;
            if (forAi) {
                final int wins = getAiWins(format, deck);
                unplayable = deck.getUnplayableAICards().inMainDeck + (wins >= 0 && wins < WEAK ? 4 : 0);
            }
            if (unplayable < fewest) {
                fewest = unplayable;
                best = deck;
            }
            if (fewest == 0) {
                break;
            }
        }
        return best;
    }

    private static Deck parse(final List<String> lines) {
        final Map<String, List<String>> sections = FileSection.parseSections(lines);
        for (final Map.Entry<String, List<String>> section : sections.entrySet()) {
            if (section.getKey().equals("metadata")) {
                continue;
            }
            for (final String line : section.getValue()) {
                final String name = line.substring(line.indexOf(' ') + 1);
                if (FModel.getMagicDb().getCommonCards().getCard(name) == null) {
                    return null;
                }
            }
        }
        return DeckSerializer.fromSections(sections);
    }
}
