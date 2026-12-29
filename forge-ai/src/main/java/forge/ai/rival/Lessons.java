package forge.ai.rival;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.tinylog.Logger;

/**
 * What Rival learned about cards in games against the player. All lessons are small, so that a strange game cannot spoil
 * it, and a file that is damaged only means that Rival starts to learn again.
 */
public final class Lessons {
    private static final String HEADER = "rival 1";
    private static final int MOST = 15, LEAST = -8; //of the 100 of the importance
    private static final int MAX_CARDS = 3000;
    private static final int MAX_EVER = 1000000;
    private static final int MAX_COUNT = Integer.getInteger("rival.count", 60); //then the older half is forgotten

    private static final class Card {
        int resolved, hurt; //how often it was played, and the sum of what that cost Rival, in hundredths
        int games, wins; //with it, of the player
        int carried, carriedGames; //a lesson from another device, and how many games it counts for
        int ever; //all games with it, also those before the lesson came from the other device

        void forget() {
            if (resolved > MAX_COUNT) {
                resolved /= 2;
                hurt /= 2;
            }
            if (games > MAX_COUNT) {
                games /= 2;
                wins /= 2;
            }
        }
    }

    private static Supplier<List<String>> startLines;
    private static Map<String, Integer> start; //what it knows before the first game
    private static File file;
    private static Map<String, Card> cards; //null until they are needed
    private static final Card ALL = new Card();
    private static int rivalWins, playerWins;

    private Lessons() {
    }

    /** Where they are kept. Without that nothing is learned. */
    public static synchronized void keepIn(final File file0) {
        file = file0;
        cards = null;
    }

    /**
     * What it knows before the first game: "card|value", from -25 to 25. Measured in many games of AIs against each other,
     * see .github/RivalDuel.java.
     */
    public static synchronized void startWith(final Supplier<List<String>> lines) {
        startLines = lines;
        start = null;
    }

    private static int start(final String name) {
        if (start == null) {
            start = new HashMap<>();
            final List<String> lines = startLines == null ? null : startLines.get();
            for (final String line : lines == null ? new ArrayList<String>() : lines) {
                final int end = line.indexOf('|');
                try {
                    if (end > 0 && !line.startsWith("#")) {
                        start.put(line.substring(0, end), Math.max(-25, Math.min(25, Integer.parseInt(line.substring(end + 1).trim()))));
                    }
                } catch (NumberFormatException e) {
                    Logger.warn("Not a value of a card: " + line);
                }
            }
        }
        return start.getOrDefault(name, 0);
    }

    /** Added to the importance of the card: what it knew at the start and what it learned. */
    static synchronized int all(final String name) {
        return start(name) + get(name);
    }

    private static Map<String, Card> cards() {
        if (cards == null) {
            cards = new HashMap<>();
            ALL.resolved = ALL.hurt = ALL.games = ALL.wins = 0;
            rivalWins = playerWins = 0;
            if (file != null && file.exists()) {
                read();
            }
        }
        return cards;
    }

    private static void read() {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            if (!HEADER.equals(reader.readLine())) {
                Logger.warn("Not the lessons of Rival, it starts again: " + file);
                return;
            }
            String line;
            while ((line = reader.readLine()) != null && cards.size() < MAX_CARDS) {
                final String[] parts = line.split("\\|");
                try {
                    if (parts.length == 3 && parts[0].isEmpty()) {
                        rivalWins = count(parts[1], 1000000);
                        playerWins = count(parts[2], 1000000);
                    } else if ((parts.length == 5 || parts.length == 8) && !parts[0].isEmpty()) {
                        final Card c = new Card();
                        c.resolved = count(parts[1], 2 * MAX_COUNT);
                        c.hurt = Math.max(-300 * c.resolved, Math.min(300 * c.resolved, Integer.parseInt(parts[2])));
                        c.games = count(parts[3], 2 * MAX_COUNT);
                        c.wins = Math.min(c.games, count(parts[4], 2 * MAX_COUNT));
                        c.ever = c.games;
                        if (parts.length == 8) {
                            c.carried = Math.max(LEAST, Math.min(MOST, Integer.parseInt(parts[5])));
                            c.carriedGames = count(parts[6], MAX_COUNT);
                            c.ever = Math.max(c.games, count(parts[7], MAX_EVER));
                        }
                        cards.put(parts[0], c);
                        ALL.resolved += c.resolved;
                        ALL.hurt += c.hurt;
                        ALL.games += c.games;
                        ALL.wins += c.wins;
                    }
                } catch (NumberFormatException e) {
                    Logger.warn("Not a lesson of Rival: " + line);
                }
            }
        } catch (IOException | RuntimeException e) {
            Logger.warn(e, "Could not read the lessons of Rival");
        }
    }

    private static int count(final String text, final int most) {
        return Math.max(0, Math.min(most, Integer.parseInt(text)));
    }

    private static void write() {
        if (file == null) {
            return;
        }
        final File next = new File(file.getPath() + ".new");
        try {
            final File dir = file.getParentFile();
            if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
                throw new IOException("No folder " + dir);
            }
            try (Writer writer = new OutputStreamWriter(new FileOutputStream(next), StandardCharsets.UTF_8)) {
                writer.write(HEADER + "\n|" + rivalWins + "|" + playerWins + "\n");
                for (final Map.Entry<String, Card> e : cards.entrySet()) {
                    final Card c = e.getValue();
                    writer.write(e.getKey() + "|" + c.resolved + "|" + c.hurt + "|" + c.games + "|" + c.wins
                            + (c.ever > c.games ? "|" + c.carried + "|" + c.carriedGames + "|" + c.ever : "") + "\n");
                }
            }
            //the old file stays until the new one is complete
            if (!next.renameTo(file) && (!file.delete() || !next.renameTo(file))) {
                throw new IOException("Could not replace " + file);
            }
        } catch (IOException | RuntimeException e) {
            Logger.warn(e, "Could not keep the lessons of Rival");
        }
    }

    /**
     * A game is over.
     * @param hurt for each card that the player played, what each time cost Rival, from -300 to 300
     */
    static synchronized void learn(final Map<String, List<Integer>> hurt, final Iterable<String> seen, final boolean playerWon) {
        final Map<String, Card> all = cards();
        if (playerWon) {
            playerWins++;
        } else {
            rivalWins++;
        }
        for (final String name : seen) {
            if (name.isEmpty() || name.indexOf('|') >= 0 || name.indexOf('\n') >= 0 || !all.containsKey(name) && all.size() >= MAX_CARDS) {
                continue;
            }
            final Card c = all.computeIfAbsent(name, n -> new Card());
            c.games++;
            c.ever = Math.min(MAX_EVER, c.ever + 1);
            c.wins += playerWon ? 1 : 0;
            for (final int h : hurt.getOrDefault(name, new ArrayList<>())) {
                c.resolved++;
                c.hurt += Math.max(-300, Math.min(300, h));
            }
            c.forget();
        }
        sum();
        write();
    }

    private static void sum() {
        ALL.resolved = ALL.hurt = ALL.games = ALL.wins = 0;
        for (final Card c : cards.values()) {
            ALL.resolved += c.resolved;
            ALL.hurt += c.hurt;
            ALL.games += c.games;
            ALL.wins += c.wins;
        }
    }

    /** What it learned from the player about the card, -8 to 15. */
    static synchronized int get(final String name) {
        final Card c = cards().get(name);
        if (c == null) {
            return 0;
        }
        double result = 0;
        if (c.resolved > 0 && ALL.resolved > 0) {
            //only upwards: a piece of a combo does nothing on its own, and still matters
            final double more = (double) c.hurt / c.resolved - (double) ALL.hurt / ALL.resolved;
            result += Math.max(0, Math.min(10, more / 10)) * c.resolved / (c.resolved + 5);
        }
        if (c.games > 0 && ALL.games > 0) {
            final double usual = (double) ALL.wins / ALL.games;
            result += Math.max(LEAST, Math.min(-LEAST, 30 * ((double) c.wins / c.games - usual))) * c.games / (c.games + 6);
        }
        if (c.carriedGames > 0) {
            result = (result * c.games + (double) c.carried * c.carriedGames) / (c.games + c.carriedGames);
        }
        return (int) Math.round(Math.max(LEAST, Math.min(MOST, result)));
    }

    //---- to another device

    /** What to take to another device: for each card with a lesson its value and the number of games it comes from. */
    public static synchronized Map<String, int[]> give() {
        final Map<String, int[]> result = new HashMap<>();
        for (final Map.Entry<String, Card> e : cards().entrySet()) {
            final int value = get(e.getKey());
            if (value != 0 && e.getValue().ever > 0) {
                result.put(e.getKey(), new int[] {value, e.getValue().ever});
            }
        }
        return result;
    }

    /**
     * The lessons of another device. For each card the lesson that comes from more games stays, so the same lessons twice
     * change nothing.
     * @return how many cards have a new lesson
     */
    public static synchronized int take(final Map<String, int[]> lessons, final int playerWins0, final int rivalWins0) {
        final Map<String, Card> all = cards();
        int changed = 0;
        for (final Map.Entry<String, int[]> e : lessons.entrySet()) {
            final String name = e.getKey();
            final int ever = Math.min(MAX_EVER, e.getValue()[1]);
            final Card old = all.get(name);
            if (name.isEmpty() || name.indexOf('|') >= 0 || name.indexOf('\n') >= 0 || ever <= (old == null ? 0 : old.ever)
                    || old == null && all.size() >= MAX_CARDS) {
                continue;
            }
            final Card c = new Card();
            c.carried = Math.max(LEAST, Math.min(MOST, e.getValue()[0]));
            c.carriedGames = Math.min(MAX_COUNT, ever);
            c.ever = ever;
            all.put(name, c);
            changed++;
        }
        final boolean more = (long) playerWins0 + rivalWins0 > (long) playerWins + rivalWins;
        if (more) {
            playerWins = playerWins0;
            rivalWins = rivalWins0;
        }
        if (changed > 0 || more) {
            sum();
            write();
        }
        return changed;
    }

    /** All cards it has a lesson about. */
    public static synchronized List<String> names() {
        return new ArrayList<>(cards().keySet());
    }

    //---- for the player

    public static synchronized int getRivalWins() {
        cards();
        return rivalWins;
    }

    public static synchronized int getPlayerWins() {
        cards();
        return playerWins;
    }

    /** The cards it learned the most about: "Murktide Regent +7". */
    public static synchronized List<String> describe(final int most) {
        final List<String> names = new ArrayList<>(cards().keySet());
        names.removeIf(n -> get(n) == 0);
        names.sort((a, b) -> {
            final int more = Math.abs(get(b)) - Math.abs(get(a));
            return more != 0 ? more : a.compareTo(b);
        });
        final List<String> result = new ArrayList<>();
        for (final String name : names.subList(0, Math.min(most, names.size()))) {
            result.add(name + (get(name) > 0 ? " +" : " ") + get(name));
        }
        return result;
    }

    public static synchronized void reset() {
        if (file != null && file.exists() && !file.delete()) {
            Logger.warn("Could not delete " + file);
        }
        cards = null;
    }
}
