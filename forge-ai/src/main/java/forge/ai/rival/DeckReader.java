package forge.ai.rival;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;

import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.spellability.SpellAbilityStackInstance;
import forge.game.zone.ZoneType;

import org.tinylog.Logger;

/**
 * Recognizes the deck of a player from the cards that everyone has seen. It never looks at a hidden card or at the deck list.
 * The known decks are the archetypes of recent tournaments ("rival.txt" of the meta deck pack, made by metaDecks.py):
 * <pre>
 * =Modern|Amulet Titan|612        format, archetype, number of decks
 * Amulet of Vigor|100|97          card, percent of the decks that play it, how typical it is (0 to 100)
 * </pre>
 */
public final class DeckReader {
    private static final double UNKNOWN = 0.01; //chance to see a card that the archetype usually does not play
    private static final int CACHE = 300;

    static final class Archetype {
        final String format, name;
        final int decks;
        final Map<String, int[]> cards = new HashMap<>(); //percent, weight

        Archetype(final String format0, final String name0, final int decks0) {
            format = format0;
            name = name0;
            decks = decks0;
        }
    }

    /** What the cards tell. */
    static final class Reading {
        static final Reading NOTHING = new Reading(null, 0);

        final Archetype archetype;
        final int confidence; //percent

        Reading(final Archetype archetype0, final int confidence0) {
            archetype = archetype0;
            confidence = confidence0;
        }

        /** How typical the card is for the deck, or -1 if that is not known. */
        int weight(final Card c) {
            final int[] entry = archetype == null || c.isToken() ? null : archetype.cards.get(name(c));
            return entry == null ? -1 : entry[1];
        }

        @Override
        public String toString() {
            return archetype == null ? "unknown deck" : archetype.name + " (" + archetype.format + ", " + confidence + "%)";
        }
    }

    private static Supplier<List<String>> source;
    private static List<Archetype> archetypes;
    private static final Map<Set<String>, Reading> CACHED = new LinkedHashMap<Set<String>, Reading>(16, 0.75f, true) {
        private static final long serialVersionUID = 1L;

        @Override
        protected boolean removeEldestEntry(final Map.Entry<Set<String>, Reading> eldest) {
            return size() > CACHE;
        }
    };

    private DeckReader() {
    }

    /** Says where the lines are. They are read when they are needed for the first time. */
    public static synchronized void configure(final Supplier<List<String>> source0) {
        source = source0;
        archetypes = null;
        CACHED.clear();
    }

    private static List<Archetype> archetypes() {
        if (archetypes == null) {
            final List<Archetype> result = new ArrayList<>();
            final List<String> lines = source == null ? null : source.get();
            Archetype current = null;
            for (final String line : lines == null ? Collections.<String>emptyList() : lines) {
                final String[] parts = line.split("\\|");
                if (parts.length != 3) {
                    continue;
                }
                try {
                    if (line.startsWith("=")) {
                        current = new Archetype(parts[0].substring(1), parts[1], Math.max(1, Integer.parseInt(parts[2])));
                        result.add(current);
                    } else if (current != null) {
                        current.cards.put(parts[0], new int[] {percent(parts[1]), percent(parts[2])});
                    }
                } catch (NumberFormatException e) {
                    Logger.warn("Not a line of the archetypes: " + line);
                }
            }
            archetypes = result;
        }
        return archetypes;
    }

    private static int percent(final String text) {
        return Math.max(0, Math.min(100, Integer.parseInt(text)));
    }

    /** The name in deck lists: that of the front side. */
    static String name(final Card c) {
        if (c.getPaperCard() == null) {
            return c.getName();
        }
        final String name = c.getPaperCard().getName();
        final int end = name.indexOf(" // ");
        return end < 0 ? name : name.substring(0, end);
    }

    /** The own deck, of which the AI knows all cards. */
    static Reading own(final Player ai) {
        final Set<String> all = new TreeSet<>();
        for (final Card c : ai.getAllCards()) {
            if (!c.isToken() && !c.isBasicLand() && ai.equals(c.getOwner())) {
                all.add(name(c));
            }
        }
        return all.isEmpty() ? Reading.NOTHING : read(all);
    }

    static Reading read(final Player player) {
        if (player == null) {
            return Reading.NOTHING;
        }
        final Set<String> seen = shown(player);
        seen.addAll(earlier(player));
        return seen.isEmpty() ? Reading.NOTHING : read(seen);
    }

    /** What everyone can see of the deck in this game. */
    private static Set<String> shown(final Player player) {
        final Set<String> seen = new TreeSet<>();
        for (final Player p : player.getGame().getPlayers()) {
            for (final ZoneType zone : new ZoneType[] {ZoneType.Battlefield, ZoneType.Graveyard, ZoneType.Exile, ZoneType.Command}) {
                for (final Card c : p.getCardsIn(zone)) {
                    see(player, c, seen);
                }
            }
        }
        for (final SpellAbilityStackInstance si : player.getGame().getStack()) {
            if (si.getSourceCard() != null) {
                see(player, si.getSourceCard(), seen);
            }
        }
        return seen;
    }

    /** The deck to play around: the recognized one, or while that is not sure a random one of the same format. */
    static Archetype imagine(final Player opponent, final Player ai, final java.util.Random random) {
        final Reading reading = read(opponent);
        if (reading.archetype != null && reading.confidence >= 50) {
            return reading.archetype;
        }
        final Reading own = own(ai);
        final String format = own.archetype == null ? null : own.archetype.format;
        final List<Archetype> all;
        synchronized (DeckReader.class) {
            all = archetypes();
        }
        int sum = 0;
        for (final Archetype a : all) {
            sum += format == null || a.format.equals(format) ? a.decks : 0;
        }
        if (sum <= 0) {
            return null;
        }
        int at = random.nextInt(sum);
        for (final Archetype a : all) {
            if (format == null || a.format.equals(format)) {
                at -= a.decks;
                if (at < 0) {
                    return a;
                }
            }
        }
        return null;
    }

    //---- a match: what the opponent showed in the games before counts too, and is forgotten with the match

    private static final class Memory {
        final Map<String, Set<String>> before = new HashMap<>(), now = new HashMap<>();
        int game = -1;
    }

    private static final Map<forge.game.Match, Memory> MATCHES = Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private static Set<String> earlier(final Player player) {
        final forge.game.Match match = player.getGame().getMatch();
        final Memory memory = match == null ? null : MATCHES.get(match);
        final Set<String> cards = memory == null || memory.game == player.getGame().getId() ? null : memory.now.get(player.getName());
        if (memory == null) {
            return Collections.emptySet();
        }
        final Set<String> before = memory.before.get(player.getName());
        if (cards == null) {
            return before == null ? Collections.<String>emptySet() : before;
        }
        final Set<String> all = new TreeSet<>(cards);
        if (before != null) {
            all.addAll(before);
        }
        return all;
    }

    /** At the end of a game: what everyone has seen of the deck. */
    static void remember(final Player player) {
        final forge.game.Match match = player.getGame().getMatch();
        if (match == null) {
            return;
        }
        final Memory memory = MATCHES.computeIfAbsent(match, m -> new Memory());
        synchronized (memory) {
            if (memory.game != player.getGame().getId()) {
                memory.now.forEach((name, cards) -> memory.before.computeIfAbsent(name, n -> new TreeSet<>()).addAll(cards));
                memory.now.clear();
                memory.game = player.getGame().getId();
            }
            memory.now.put(player.getName(), shown(player));
        }
    }

    /** Whether the AI may know the whole deck: it has recognized it in an earlier game of this match. */
    static boolean isKnown(final Player player) {
        final Set<String> cards = earlier(player);
        return !cards.isEmpty() && read(cards).confidence >= 50;
    }

    private static void see(final Player owner, final Card c, final Set<String> seen) {
        if (owner.equals(c.getOwner()) && !c.isToken() && !c.isFaceDown() && !c.isBasicLand()) {
            seen.add(name(c));
        }
    }

    static synchronized Reading read(final Set<String> seen) {
        Reading result = CACHED.get(seen);
        if (result == null) {
            result = guess(seen);
            CACHED.put(seen, result);
        }
        return result;
    }

    private static Reading guess(final Set<String> seen) {
        final List<Archetype> all = archetypes();
        if (all.isEmpty()) {
            return Reading.NOTHING;
        }
        final double[] score = new double[all.size()];
        int best = 0;
        for (int i = 0; i < score.length; i++) {
            final Archetype a = all.get(i);
            score[i] = Math.log(a.decks);
            for (final String card : seen) {
                final int[] entry = a.cards.get(card);
                score[i] += Math.log(entry == null ? UNKNOWN : Math.max(UNKNOWN, entry[0] / 100.0));
            }
            if (score[i] > score[best]) {
                best = i;
            }
        }
        //decks of other formats with the same name count as the same deck
        double same = 0, total = 0;
        for (int i = 0; i < score.length; i++) {
            final double chance = Math.exp(score[i] - score[best]);
            total += chance;
            if (all.get(i).name.equals(all.get(best).name)) {
                same += chance;
            }
        }
        int known = 0;
        for (final String card : seen) {
            known += all.get(best).cards.containsKey(card) ? 1 : 0;
        }
        //a deck that no tournament has: most of its cards do not fit
        return new Reading(all.get(best), (int) (100 * same / total * known / seen.size()));
    }
}
