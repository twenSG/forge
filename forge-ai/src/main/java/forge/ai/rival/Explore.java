package forge.ai.rival;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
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

    public static String report(final Player ai) {
        final Notebook book = BOOKS.get(ai);
        return book == null ? "" : book.text.toString();
    }
}
