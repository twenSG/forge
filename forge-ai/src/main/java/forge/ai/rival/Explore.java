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

import forge.ai.ComputerUtilCost;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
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
        if (REMOVAL > 0 && !ai.getGame().isSimulationCopy() && (chosen == null || chosen.isEmpty())) {
            chosen = removal(ai, chosen);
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
        final SpellAbility counter = wants ? chosen.get(0) : Must.counter(ai, top);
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

    //---- removal by chance: -Drival.removal=percent

    private static final int REMOVAL = Integer.getInteger("rival.removal", 0);

    /**
     * Once in a turn, when the AI passes with a removal spell that it could cast: a creature of the opponent by chance, and chance
     * says whether the spell is cast on it now. The report: "+ Swords to Plowshares>Ocelot Pride" cast, "-" kept as the AI wanted.
     */
    private static List<SpellAbility> removal(final Player ai, final List<SpellAbility> chosen) {
        final forge.game.phase.PhaseType phase = ai.getGame().getPhaseHandler().getPhase();
        final boolean own = ai.getGame().getPhaseHandler().isPlayerTurn(ai);
        if (!ai.getGame().getStack().isEmpty() || (own ? phase != forge.game.phase.PhaseType.MAIN1 && phase != forge.game.phase.PhaseType.MAIN2
                : phase != forge.game.phase.PhaseType.COMBAT_DECLARE_ATTACKERS && phase != forge.game.phase.PhaseType.END_OF_TURN)) {
            return chosen;
        }
        final Notebook book = book(ai);
        if (book.held.containsKey("removal")) {
            return chosen;
        }
        final List<SpellAbility> can = new ArrayList<>();
        final List<forge.game.card.Card> targets = new ArrayList<>();
        for (final forge.game.card.Card c : ai.getCardsIn(ZoneType.Hand)) {
            for (final SpellAbility sa : c.getSpellAbilities()) {
                if (!sa.isSpell() || !sa.usesTargeting() || sa.costHasManaX()
                        || sa.getApi() != ApiType.DealDamage && sa.getApi() != ApiType.Destroy
                        && !(sa.getApi() == ApiType.ChangeZone && "Battlefield".equals(sa.getParam("Origin")) && "Exile".equals(sa.getParam("Destination")))) {
                    continue;
                }
                sa.setActivatingPlayer(ai);
                if (!sa.canPlay() || !ComputerUtilCost.canPayCost(sa, ai, false)) {
                    continue;
                }
                for (final forge.game.card.Card target : ai.getSingleOpponent().getCreaturesInPlay()) {
                    if (!sa.canTarget(target) || sa.getApi() == ApiType.Destroy && !target.canBeDestroyed()
                            || sa.getApi() == ApiType.DealDamage && AbilityUtils.calculateAmount(c, sa.getParam("NumDmg"), sa) < target.getNetToughness() - target.getDamage()) {
                        continue;
                    }
                    can.add(sa);
                    targets.add(target);
                }
            }
        }
        if (can.isEmpty()) {
            return chosen;
        }
        final int i = RANDOM.nextInt(can.size());
        final boolean now = RANDOM.nextInt(100) < REMOVAL;
        book.held.put("removal", now);
        book.text.append(book.turn).append(own ? "" : "o").append(now ? "+ " : "- ").append(can.get(i).getHostCard().getName()).append('>')
                .append(targets.get(i).isToken() ? "token " : "").append(targets.get(i).getName()).append("; ");
        if (!now) {
            return chosen;
        }
        can.get(i).resetTargets();
        can.get(i).getTargets().add(targets.get(i));
        return Collections.singletonList(can.get(i));
    }

    //---- combat by chance: -Drival.combat=percent

    private static final int COMBAT = Integer.getInteger("rival.combat", 0);

    private static String life(final Player p) {
        return p.getLife() <= 5 ? "1-5" : p.getLife() <= 10 ? "6-10" : p.getLife() <= 15 ? "11-15" : "16+";
    }

    private static boolean kills(final forge.game.card.Card a, final forge.game.card.Card b) {
        return a.getNetCombatDamage() > 0 && (a.getNetCombatDamage() >= b.getNetToughness() - b.getDamage() || a.hasKeyword(forge.game.keyword.Keyword.DEATHTOUCH));
    }

    private static void note(final Player ai, final boolean done, final String text) {
        final Notebook book = book(ai);
        book.text.append(book.turn).append(ai.getGame().getPhaseHandler().isPlayerTurn(ai) ? "" : "o").append(done ? "+ " : "- ").append(text).append("; ");
    }

    /**
     * One creature of the attack by chance, and chance says whether it does the opposite. "+ home>.." a creature that the AI keeps at home
     * attacks, "- home>.." it stays, "+ goes>.." an attacker attacks, "- goes>.." it stays at home.
     */
    public static void attacks(final Player ai, final forge.game.combat.Combat combat) {
        if (COMBAT <= 0 || ai.getGame().isSimulationCopy() || ai.getSingleOpponent() == null) {
            return;
        }
        final Player opponent = ai.getSingleOpponent();
        final List<forge.game.card.Card> can = new ArrayList<>();
        for (final forge.game.card.Card c : ai.getCreaturesInPlay()) {
            if (c.getNetCombatDamage() > 0 && (combat.isAttacking(c) ? combat.getDefenderByAttacker(c) == opponent : forge.game.combat.CombatUtil.canAttack(c, opponent))) {
                can.add(c);
            }
        }
        if (can.isEmpty()) {
            return;
        }
        final forge.game.card.Card c = can.get(RANDOM.nextInt(can.size()));
        boolean risky = false;
        for (final forge.game.card.Card b : opponent.getCreaturesInPlay()) {
            risky |= !b.isTapped() && forge.game.combat.CombatUtil.canBlock(c, b) && kills(b, c);
        }
        final boolean goes = combat.isAttacking(c);
        boolean changes = RANDOM.nextInt(100) < COMBAT;
        if (changes) {
            if (goes) {
                combat.removeFromCombat(c);
            } else {
                combat.addAttacker(c, opponent);
            }
            if (!forge.game.combat.CombatUtil.validateAttackers(combat)) {
                if (goes) {
                    combat.addAttacker(c, opponent);
                } else {
                    combat.removeFromCombat(c);
                }
                return;
            }
        }
        note(ai, goes != changes, (goes ? "goes" : "home") + (risky ? ">risky" : ">safe") + ">my life " + life(ai) + ">" + c.getName());
    }

    /** The same for one attacker and one possible blocker: "open" is an attacker that the AI does not block, "stop" one that it blocks. */
    public static void blocks(final Player ai, final forge.game.combat.Combat combat) {
        if (COMBAT <= 0 || ai.getGame().isSimulationCopy() || combat.getAttackers().isEmpty()) {
            return;
        }
        final forge.game.card.Card attacker = combat.getAttackers().get(RANDOM.nextInt(combat.getAttackers().size()));
        final List<forge.game.card.Card> now = new ArrayList<>();
        final List<forge.game.card.Card> can = new ArrayList<>();
        for (final forge.game.card.Card b : combat.getBlockers(attacker)) {
            now.add(b);
        }
        for (final forge.game.card.Card b : ai.getCreaturesInPlay()) {
            if (now.isEmpty() && !combat.isBlocking(b) && forge.game.combat.CombatUtil.canBlock(attacker, b, combat)) {
                can.add(b);
            }
        }
        if (now.isEmpty() && can.isEmpty()) {
            return;
        }
        final forge.game.card.Card blocker = now.isEmpty() ? can.get(RANDOM.nextInt(can.size())) : now.get(0);
        final boolean changes = RANDOM.nextInt(100) < COMBAT;
        if (changes) {
            if (now.isEmpty()) {
                combat.addBlocker(attacker, blocker);
            } else {
                for (final forge.game.card.Card b : now) {
                    combat.removeBlockAssignment(attacker, b);
                }
            }
            if (forge.game.combat.CombatUtil.validateBlocks(combat, ai) != null) {
                if (now.isEmpty()) {
                    combat.removeBlockAssignment(attacker, blocker);
                } else {
                    for (final forge.game.card.Card b : now) {
                        combat.addBlocker(attacker, b);
                    }
                }
                return;
            }
        }
        final boolean wins = kills(blocker, attacker), dies = kills(attacker, blocker);
        note(ai, now.isEmpty() == changes, (now.isEmpty() ? "open" : now.size() > 1 ? "gang" : "stop") + (wins ? dies ? ">trade" : ">eat" : dies ? ">chump" : ">wall")
                + ">my life " + life(ai) + ">" + blocker.getName() + (blocker.isToken() ? " token" : "") + " on " + attacker.getName());
    }

    //---- tutors by chance: -Drival.finds=percent

    private static final int FINDS = Integer.getInteger("rival.finds", 0);

    /**
     * The card that a tutor finds, by chance another one (each name has the same chance). The report:
     * "+ Green Sun's Zenith>Dryad Arbor" the choice of the AI, "- ..." a card by chance. Fetch lands do not count.
     */
    public static forge.game.card.Card finds(final Player ai, final SpellAbility sa, final List<ZoneType> origin, final Iterable<forge.game.card.Card> cards, final forge.game.card.Card chosen) {
        final forge.game.card.Card host = sa.getHostCard();
        if (FINDS <= 0 || chosen == null || host == null || ai.getGame().isSimulationCopy() || !origin.contains(ZoneType.Library) || host.getName().equals("Doomsday") || host.isLand() && !host.getName().equals("Urza's Saga")) {
            return chosen;
        }
        final Map<String, forge.game.card.Card> names = new java.util.TreeMap<>();
        for (final forge.game.card.Card c : cards) {
            names.put(c.getName(), c);
        }
        if (names.size() < 2) {
            return chosen;
        }
        final boolean other = RANDOM.nextInt(100) < FINDS;
        final forge.game.card.Card card = other ? new ArrayList<>(names.values()).get(RANDOM.nextInt(names.size())) : chosen;
        note(ai, !other, host.getName() + ">" + card.getName());
        return card;
    }

    //---- opening hands with many lands and no play: -Drival.idle=percent that goes back

    private static final int IDLE = Integer.getInteger("rival.idle", 0);

    static boolean idle(final Player ai, final int lands, final boolean wanted) {
        if (IDLE <= 0) {
            return wanted;
        }
        final boolean back = RANDOM.nextInt(100) < IDLE;
        System.out.println("PAIR IDLE | " + ai.getName() + " | " + lands + " | " + (back ? "back" : "keep"));
        return back;
    }

    //---- sideboards by chance: -Drival.sides=percent, the noise in the value of each card (100 = one ordinary card)

    private static final int SIDES_NOISE = Integer.getInteger("rival.sides", 0);
    private static final Map<String, String> SIDES = new ConcurrentHashMap<>(); //for the next game, by the name of the player

    /** One number for each card name and game, added to what the card is worth. */
    static double noise(final Map<String, Double> drawn, final String name) {
        return SIDES_NOISE <= 0 ? 0 : drawn.computeIfAbsent(name, n -> RANDOM.nextGaussian() * SIDES_NOISE / 100.0);
    }

    /** "+ side>X" a card of the sideboard that came in, "- side>X" one that did not; "+ main>X" all copies stay, "- main>X" some are out. */
    static void sides(final Player ai, final List<forge.item.PaperCard> main, final List<forge.item.PaperCard> side, final List<forge.item.PaperCard> result) {
        if (SIDES_NOISE <= 0) {
            return;
        }
        final Map<String, Integer> before = new java.util.TreeMap<>(), after = new HashMap<>(), all = new java.util.TreeMap<>();
        main.forEach(c -> before.merge(c.getName(), 1, Integer::sum));
        result.forEach(c -> after.merge(c.getName(), 1, Integer::sum));
        main.stream().filter(c -> !c.getRules().getType().isLand()).forEach(c -> all.put(c.getName(), 1));
        side.stream().filter(c -> !c.getRules().getType().isLand()).forEach(c -> all.put(c.getName(), 1));
        final StringBuilder text = new StringBuilder();
        for (final String name : all.keySet()) {
            final int b = before.getOrDefault(name, 0), n = after.getOrDefault(name, 0);
            final boolean sided = side.stream().anyMatch(c -> c.getName().equals(name));
            if (b > 0) {
                text.append("0").append(n < b ? "- " : "+ ").append("main>").append(name).append("; ");
            }
            if (sided) {
                text.append("0").append(n > b ? "+ " : "- ").append("side>").append(name).append("; ");
            }
        }
        SIDES.put(ai.getLobbyPlayer().getName(), text.toString());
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
        final String side = SIDES.remove(ai.getLobbyPlayer().getName());
        return (side == null ? "" : side) + (book == null ? "" : book.text.toString());
    }
}
