package forge.ai.rival;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import forge.ai.ComputerUtilAbility;
import forge.ai.ComputerUtilCost;
import forge.ai.ComputerUtilMana;
import forge.game.ability.ApiType;
import forge.game.card.Card;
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
        if (COUNTERS > 0 && !ai.getGame().isSimulationCopy()) {
            chosen = counters(ai, chosen);
        }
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

    //---- counterspells by chance: -Drival.counters=percent

    private static final int COUNTERS = Integer.getInteger("rival.counters", 0);

    /**
     * A spell of the opponent that the AI lets through is countered by chance, and one that it counters is let through by chance.
     * The report: "+ Force of Will>Ocelot Pride" countered by chance, "- ..." let through as the AI wanted, and with "=" before
     * the name what the AI wanted to counter: "+" countered, "-" let through by chance.
     */
    private static List<SpellAbility> counters(final Player ai, final List<SpellAbility> chosen) {
        final SpellAbility top = ai.getGame().getStack().isEmpty() ? null : ai.getGame().getStack().peekAbility();
        if (top == null || !top.isSpell() || top.getHostCard() == null || top.getActivatingPlayer() == null || !top.getActivatingPlayer().isOpponentOf(ai)) {
            return chosen;
        }
        final Notebook book = book(ai);
        final String key = "stack " + ai.getGame().getStack().peek().getId();
        final Boolean before = book.held.get(key);
        if (before != null) {
            return before && chosen != null && !chosen.isEmpty() && chosen.get(0).getApi() == ApiType.Counter ? null : chosen;
        }
        final boolean wants = chosen != null && !chosen.isEmpty() && chosen.get(0).getApi() == ApiType.Counter;
        if (!wants && chosen != null && !chosen.isEmpty()) {
            return chosen; //another answer
        }
        final SpellAbility counter = wants ? chosen.get(0) : counter(ai, top);
        if (counter == null) {
            return chosen;
        }
        final boolean counts = wants ? RANDOM.nextInt(100) >= COUNTERS / 2 : RANDOM.nextInt(100) < COUNTERS;
        book.held.put(key, wants && !counts);
        final boolean own = ai.getGame().getPhaseHandler().isPlayerTurn(ai);
        book.text.append(book.turn).append(own ? "" : "o").append(counts ? "r+ " : "r- ").append(wants ? "=" : "").append(counter.getHostCard().getName())
                .append('>').append(top.getHostCard().getName()).append("; ");
        return counts ? wants ? chosen : Collections.singletonList(counter) : null;
    }

    /** A counterspell that the AI can cast now against this spell, a free one first. */
    private static SpellAbility counter(final Player ai, final SpellAbility top) {
        final List<SpellAbility> bases = new ArrayList<>();
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            for (final SpellAbility sa : c.getSpellAbilities()) {
                if (sa.isSpell() && sa.getApi() == ApiType.Counter) {
                    bases.add(sa);
                }
            }
        }
        SpellAbility best = null;
        final int open = ComputerUtilMana.getAvailableManaEstimate(top.getActivatingPlayer(), false);
        for (final SpellAbility sa : ComputerUtilAbility.getOriginalAndAltCostAbilities(bases, ai)) {
            sa.setActivatingPlayer(ai);
            final String tax = sa.getParam("UnlessCost");
            if (tax != null && (!tax.matches("\\d+") || Integer.parseInt(tax) <= open)) {
                continue; //the opponent pays
            }
            if (!ComputerUtilAbility.checkRestrictions(sa, ai) || !sa.canPlay() || !sa.canTargetSpellAbility(top)) {
                continue;
            }
            sa.resetTargets();
            sa.getTargets().add(top);
            if (ComputerUtilCost.canPayCost(sa, ai, false) && top.isCounterableBy(sa)) {
                if (best == null || rank(sa) < rank(best)) {
                    best = sa;
                }
            } else {
                sa.resetTargets();
            }
        }
        return best;
    }

    /** Daze before Force of Will, and mana before cards. */
    private static int rank(final SpellAbility sa) {
        return sa.getParam("UnlessCost") != null ? 0 : sa.getHostCard().getName().startsWith("Force of") ? 2 : 1;
    }

    //---- settings by chance: -Drival.mix=file with lines NAME=now/other/other

    private static final Map<String, String[]> MIX = mix(System.getProperty("rival.mix"));
    private static final Map<String, Map<String, String>> DRAWN = new ConcurrentHashMap<>(); //by the name of the player: "A" and "B"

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
        final Map<String, String> drawn = DRAWN.get(ai.getLobbyPlayer().getName());
        final String value = drawn == null ? null : drawn.get(name);
        return "close".equals(value) ? String.valueOf(isClose(ai)) : "early".equals(value) ? String.valueOf(!isClose(ai)) : value;
    }

    /** One of the players can lose in the next two attacks, or has not much life left. */
    private static boolean isClose(final Player ai) {
        final Player opponent = ai.getSingleOpponent();
        return opponent != null && (isLow(ai, opponent) || isLow(opponent, ai));
    }

    private static boolean isLow(final Player who, final Player attacker) {
        int power = 0;
        for (final forge.game.card.Card c : attacker.getCreaturesInPlay()) {
            power += Math.max(0, c.getNetCombatDamage());
        }
        return who.getLife() <= 7 || power > 0 && 2 * power >= who.getLife();
    }

    /** The test program calls this once before each game: nothing else may change the settings. */
    public static void draws(final Player ai) {
        final Map<String, String> drawn = new LinkedHashMap<>();
        for (final Map.Entry<String, String[]> e : MIX.entrySet()) {
            drawn.put(e.getKey(), e.getValue()[RANDOM.nextInt(e.getValue().length)]);
        }
        DRAWN.put(ai.getLobbyPlayer().getName(), drawn);
    }

    /** The number of the option of each setting. */
    public static String mixed(final Player ai) {
        final StringBuilder text = new StringBuilder();
        for (final Map.Entry<String, String> e : DRAWN.get(ai.getLobbyPlayer().getName()).entrySet()) {
            text.append(Arrays.asList(MIX.get(e.getKey())).indexOf(e.getValue()));
        }
        return text.toString();
    }

    public static String report(final Player ai) {
        final Notebook book = BOOKS.get(ai);
        return book == null ? "" : book.text.toString();
    }
}
