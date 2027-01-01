package forge.ai.rival;

import java.lang.ref.WeakReference;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.WeakHashMap;
import java.util.function.Supplier;

import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Experiments, only for test games (-Drival.explore=percent): sometimes a play that the AI wants waits until the next turn.
 * Chance alone decides which one, so after many games the difference in wins is what the play is worth.
 */
public final class Explore {
    private static final int PERCENT = Integer.getInteger("rival.explore", 0);
    private static final Random RANDOM = new Random();

    private static final class Notebook {
        int turn = -1;
        final Map<String, Boolean> held = new HashMap<>();
        final StringBuilder text = new StringBuilder();
    }

    private static final Map<Player, Notebook> BOOKS = Collections.synchronizedMap(new Notes<>());

    private Explore() {
    }

    private static String name(final SpellAbility sa) {
        return sa == null || sa.getHostCard() == null || sa.isLandAbility() || sa.isManaAbility() ? null
                : sa.getHostCard().getName() + (sa.isSpell() ? sa.getHostCard().isInZone(ZoneType.Graveyard) ? "^" : "" : "*");
    }

    private static Notebook book(final Player ai) {
        final Notebook book = BOOKS.computeIfAbsent(ai, p -> new Notebook());
        final int turn = ai.getGame().getPhaseHandler().getTurn();
        if (book.turn != turn) {
            book.turn = turn;
            book.held.clear();
        }
        return book;
    }

    static boolean isHeld(final Player ai, final SpellAbility sa) {
        return PERCENT > 0 && !ai.getGame().isSimulationCopy() && Boolean.TRUE.equals(book(ai).held.get(name(sa)));
    }

    /** What the AI wants to do now, or, if chance says no, what it wants instead. */
    public static List<SpellAbility> tries(final Player ai, final Supplier<List<SpellAbility>> choice) {
        List<SpellAbility> chosen = choice.get();
        if (PERCENT <= 0 || ai.getGame().isSimulationCopy()) {
            return chosen;
        }
        final Notebook book = book(ai);
        for (int i = 0; i < 6; i++) {
            final String name = chosen == null || chosen.isEmpty() ? null : name(chosen.get(0));
            if (name == null) {
                return chosen;
            }
            if (!book.held.containsKey(name)) {
                final boolean waits = RANDOM.nextInt(100) < PERCENT;
                book.held.put(name, waits);
                final boolean own = ai.getGame().getPhaseHandler().isPlayerTurn(ai);
                book.text.append(book.turn).append(own ? "" : "o").append(ai.getGame().getStack().isEmpty() ? "" : "r").append(waits ? "- " : "+ ").append(name).append("; ");
            }
            if (!book.held.get(name)) {
                return chosen;
            }
            chosen = choice.get();
            if (chosen != null && !chosen.isEmpty() && name.equals(name(chosen.get(0)))) {
                return null;
            }
        }
        return null;
    }

    //---- settings by chance: -Drival.mix=file with lines NAME=now/other/other

    private static final Map<String, String[]> MIX = mix(System.getProperty("rival.mix"));
    private static final Map<Object, Map<String, String>> DRAWN = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Object, Object> GAMES = Collections.synchronizedMap(new WeakHashMap<>());

    private static Map<String, String[]> mix(final String file) {
        final Map<String, String[]> result = new LinkedHashMap<>();
        if (file != null) {
            try {
                for (final String line : Files.readAllLines(Paths.get(file))) {
                    final int i = line.indexOf('=');
                    if (i > 0) {
                        result.put(line.substring(0, i).trim(), line.substring(i + 1).trim().split("/"));
                    }
                }
            } catch (final java.io.IOException e) {
                throw new IllegalStateException(e);
            }
        }
        return result;
    }

    static boolean hasMix() {
        return !MIX.isEmpty();
    }

    /** The setting that chance gave to this player for this game, or null. The copies of a game have the same players behind them. */
    static String setting(final Player ai, final String name) {
        final String[] options = MIX.get(name);
        return options == null ? null : drawn(ai).get(name);
    }

    private static Map<String, String> drawn(final Player ai) {
        final Object who = ai.getLobbyPlayer(), game = ai.getGame();
        synchronized (GAMES) {
            final Object last = GAMES.get(who) instanceof WeakReference ? ((WeakReference<?>) GAMES.get(who)).get() : null;
            Map<String, String> drawn = DRAWN.get(who);
            if (drawn == null || last != game && !ai.getGame().isSimulationCopy()) {
                drawn = new LinkedHashMap<>();
                for (final Map.Entry<String, String[]> e : MIX.entrySet()) {
                    drawn.put(e.getKey(), e.getValue()[RANDOM.nextInt(e.getValue().length)]);
                }
                DRAWN.put(who, drawn);
                GAMES.put(who, new WeakReference<>(game));
            }
            return drawn;
        }
    }

    public static String mixed(final Player ai) {
        final StringBuilder text = new StringBuilder();
        for (final Map.Entry<String, String> e : drawn(ai).entrySet()) { //only the number of the option
            text.append(Arrays.asList(MIX.get(e.getKey())).indexOf(e.getValue()));
        }
        return text.toString();
    }

    public static String report(final Player ai) {
        final Notebook book = BOOKS.get(ai);
        return book == null ? "" : book.text.toString();
    }
}
