package forge.ai.rival;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Predicate;

import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardCollectionView;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.replacement.ReplacementEffect;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Doomsday as the Legacy decks play it: a search for the line that ends with Thassa's Oracle and at most two cards in the
 * library. The five cards are chosen while the search draws them, so the pile fits the hand and the mana. The line may
 * pass the turn: the card for the turn is then the cantrip, and the lands untap. Each step is searched again from what is
 * really there, so a line that the opponent disturbs is replaced by the next best one.
 */
final class Piles {
    private static final int ORACLE = 0, WRAITH = 1, EDGE = 2, PETAL = 3, RITUAL = 4, BRAINSTORM = 5, PONDER = 6, CONSIDER = 7;
    private static final int LAND_U = 8, LAND_B = 9, LAND_D = 10, FORCE = 11, DAZE = 12, DOOMSDAY = 13, BLUE = 14, OTHER = 15, CAVERN = 16, LED = 17, KINDS = 18;
    private static final int PASS = 20, FETCH = 21;
    /** Added to a step: Lion's Eye Diamond answers it, so the hand is gone before the card is drawn. */
    private static final int WITH_LED = 100;
    /** What may go into a pile, the most useful first. */
    private static final int[] PILE = {ORACLE, WRAITH, EDGE, PETAL, BRAINSTORM, CONSIDER, PONDER, CAVERN, LED, LAND_U, LAND_D, FORCE, DAZE};
    private static final int CARDS = 5;
    private static final int MOST_STEPS = 40000;
    /** What the deck of the opponent can do, and so what a line is worth. */
    private static final class Fear {
        /** Not known, or all of it a little. */
        static final Fear SOME = new Fear(400, 300, 30, 2500);

        /** Thassa's Oracle cannot be countered; a Force of Will and a blue card for it; for each card less in the library; for a turn. */
        final int safe, shield, empty, turn;

        Fear(final int safe0, final int shield0, final int empty0, final int turn0) {
            safe = safe0;
            shield = shield0;
            empty = empty0;
            turn = turn0;
        }

        String key() {
            return "," + safe + "," + shield + "," + empty + "," + turn;
        }
    }

    private static final String[] COUNTERS = {"Force of Will", "Daze", "Force of Negation", "Flusterstorm", "Counterspell", "Pyroblast", "Red Elemental Blast"};
    private static final String[] REMOVAL = {"Swords to Plowshares", "Fatal Push", "Lightning Bolt", "Solitude", "Prismatic Ending", "Unholy Heat"};

    private static Fear fear(final Player ai) {
        if (!Rival.has("Z")) {
            return Fear.SOME;
        }
        final Player opponent = ai.getSingleOpponent();
        final DeckReader.Reading reading = opponent == null ? DeckReader.Reading.NOTHING : DeckReader.read(opponent);
        if (reading.archetype == null || reading.confidence < 50) {
            return Fear.SOME;
        }
        final boolean counters = plays(reading, COUNTERS), removal = plays(reading, REMOVAL);
        //with an empty library Thassa's Oracle wins even without itself in play
        final int empty = removal ? 200 : 20;
        if (!counters) {
            return new Fear(40, 60, empty, 2500);
        }
        //a turn to be protected, if the opponent does nothing with it
        return new Fear(500, 400, empty, damage(ai) <= LIFE_BUFFER + 1 && !opponent.getCardsIn(ZoneType.Hand).isEmpty() ? 350 : 2500);
    }

    private static boolean plays(final DeckReader.Reading reading, final String[] names) {
        for (final String name : names) {
            final int[] entry = reading.archetype.cards.get(name);
            if (entry != null && entry[0] >= 40) {
                return true;
            }
        }
        return false;
    }

    private static final int LIFE_BUFFER = 3; //a surprise during the turn of the opponent

    /** What to take next for a Doomsday or Brainstorm that resolves, by player. */
    private static final Map<Player, List<Integer>> PILES = java.util.Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Player, List<Card>> BACK = java.util.Collections.synchronizedMap(new WeakHashMap<>());

    private Piles() {
    }

    //---- the search

    private static final class State implements Cloneable {
        int[] hand = new int[KINDS], options = new int[KINDS];
        /** Mana now: blue, black, both, other, Lotus Petals in play. Then the lands, for the next turn. */
        int u, b, d, c, petals, landsU, landsB, landsD, landsC;
        /** Cavern of Souls: mana for Thassa's Oracle only, which nobody can counter then. */
        int v, landsV, leds;
        int life, fetches, passes, unknown;
        boolean pending, drop;
        int[] known = {}; //the library, top first; below it are the unknown cards

        int library() {
            return known.length + unknown;
        }

        State copy() {
            try {
                final State s = (State) clone();
                s.hand = hand.clone();
                s.options = options.clone();
                return s;
            } catch (final CloneNotSupportedException e) {
                throw new IllegalStateException(e);
            }
        }

        boolean payBlue() {
            if (u > 0) { u--; } else if (d > 0) { d--; } else if (petals > 0) { petals--; } else { return false; }
            return true;
        }

        boolean payBlack() {
            if (b > 0) { b--; } else if (d > 0) { d--; } else if (petals > 0) { petals--; } else { return false; }
            return true;
        }

        /** Lion's Eye Diamond for blue mana. */
        State cracked() {
            final State s = copy();
            s.leds--;
            s.u += 3;
            s.hand = new int[KINDS];
            return s;
        }

        String key() {
            return Arrays.toString(hand) + Arrays.toString(options) + Arrays.toString(known) + u + "," + b + "," + d + "," + c + "," + petals + ","
                    + landsU + "," + landsB + "," + landsD + "," + landsC + "," + life + "," + fetches + "," + passes + "," + unknown + pending + drop + v + "," + landsV + "," + leds;
        }
    }

    /** The best way to go on: a step, what it takes for the pile, and the rest. */
    private static final class Line {
        final int score, step;
        final int[] picks;
        final Line next;

        Line(final int score0, final int step0, final int[] picks0, final Line next0) {
            score = score0;
            step = step0;
            picks = picks0;
            next = next0;
        }

        List<Integer> pile() {
            final List<Integer> pile = new ArrayList<>();
            for (Line line = this; line != null; line = line.next) {
                for (final int pick : line.picks) {
                    pile.add(pick);
                }
            }
            return pile;
        }
    }

    private static final int[] NOTHING = {};

    private static final class Search {
        final Map<String, Line> done = new HashMap<>();
        final int mostPasses, damage;
        final Fear fear;
        int steps;
        Line best;

        Search(final int mostPasses0, final int damage0, final Fear fear0) {
            fear = fear0;
            mostPasses = mostPasses0;
            damage = damage0;
        }

        Line find(final State s) {
            if (++steps > MOST_STEPS) {
                return null;
            }
            final String key = s.key();
            if (done.containsKey(key)) {
                return done.get(key);
            }
            final Line outer = best;
            best = null;
            explore(s);
            final Line line = best;
            best = outer;
            done.put(key, line);
            return line;
        }

        private void go(final State next, final int step, final int... picks) {
            final Line rest = find(next);
            if (rest != null && (best == null || rest.score > best.score)) {
                best = new Line(rest.score, step, picks, rest);
            }
        }

        private void explore(final State s) {
            if (!s.pending && s.hand[ORACLE] > 0 && s.library() <= 2) {
                final State safe = s.copy();
                if (safe.v > 0 && safe.payBlue()) {
                    safe.v--;
                    safe.hand[ORACLE]--;
                    best = new Line(score(safe) + fear.safe, ORACLE, NOTHING, null);
                    return;
                }
                final State end = s.copy();
                if (end.payBlue() && end.payBlue()) {
                    end.hand[ORACLE]--;
                    best = new Line(score(end), ORACLE, NOTHING, null);
                    return;
                }
            }
            if (s.hand[PETAL] > 0) {
                final State next = s.copy();
                next.hand[PETAL]--;
                next.petals++;
                go(next, PETAL);
                return; //it costs nothing
            }
            if (s.drop) {
                for (final int land : new int[] {LAND_D, LAND_U, LAND_B, CAVERN}) {
                    if (s.hand[land] > 0) {
                        final State next = s.copy();
                        next.hand[land]--;
                        next.drop = false;
                        if (land == LAND_D) { next.d++; next.landsD++; } else if (land == LAND_U) { next.u++; next.landsU++; } else if (land == CAVERN) { next.v++; next.landsV++; } else { next.b++; next.landsB++; }
                        go(next, land);
                    }
                }
            }
            if (s.pending) {
                if (s.fetches > 0 && s.life > 1) {
                    final State next = s.copy();
                    next.fetches--;
                    next.life--;
                    next.d++;
                    next.landsD++;
                    go(next, FETCH);
                }
                final State doom = s.copy();
                if (s.life >= 4 && doom.payBlack() && doom.payBlack() && doom.payBlack()) {
                    doom.hand[DOOMSDAY]--;
                    doom.pending = false;
                    doom.life -= (doom.life + 1) / 2;
                    doom.unknown = CARDS;
                    doom.known = NOTHING;
                    go(doom, DOOMSDAY);
                }
                final State ritual = s.copy();
                if (s.hand[RITUAL] > 0 && ritual.payBlack()) {
                    ritual.hand[RITUAL]--;
                    ritual.b += 3;
                    go(ritual, RITUAL);
                }
                return;
            }
            final int library = s.library();
            if (library == 0) {
                return;
            }
            if (s.hand[LED] > 0) {
                final State next = s.copy();
                next.hand[LED]--;
                next.leds++;
                go(next, LED);
                return; //it costs nothing, and nothing forces the AI to use it
            }
            if (s.hand[WRAITH] > 0 && s.life > 2) {
                final State next = s.copy();
                next.hand[WRAITH]--;
                next.life -= 2;
                draws(next, WRAITH);
            }
            final int lands = s.landsU + s.landsB + s.landsD + s.landsC + s.landsV;
            if (s.hand[EDGE] > 0 && lands > 0) {
                final State next = s.copy();
                next.hand[EDGE]--;
                final boolean allUntapped = s.u + s.b + s.d + s.c + s.v >= lands;
                if (next.landsC > 0) { next.landsC--; if (allUntapped) { next.c = Math.max(0, next.c - 1); } }
                else if (next.landsB > 0) { next.landsB--; if (allUntapped) { next.b = Math.max(0, next.b - 1); } }
                else if (next.landsD > 0) { next.landsD--; if (allUntapped) { next.d = Math.max(0, next.d - 1); } }
                else if (next.landsU > 0) { next.landsU--; if (allUntapped) { next.u = Math.max(0, next.u - 1); } }
                else { next.landsV--; next.v = Math.min(next.v, next.landsV); }
                draws(next, EDGE);
            }
            for (final int cantrip : new int[] {PONDER, CONSIDER}) {
                final State next = s.copy();
                if (s.hand[cantrip] > 0 && next.payBlue()) {
                    next.hand[cantrip]--;
                    draws(next, cantrip);
                }
            }
            final State storm = s.copy();
            if (s.hand[BRAINSTORM] > 0 && library >= 3 && storm.payBlue()) {
                storm.hand[BRAINSTORM]--;
                brainstorm(storm.copy(), BRAINSTORM);
                if (storm.leds > 0) {
                    brainstorm(storm.cracked(), BRAINSTORM + WITH_LED);
                }
            }
            if (s.passes < mostPasses && s.life > damage) {
                final State next = s.copy();
                next.passes++;
                next.life -= damage;
                next.u = s.landsU;
                next.b = s.landsB;
                next.d = s.landsD;
                next.c = s.landsC;
                next.v = s.landsV;
                next.drop = true;
                draw(next, PASS);
            }
        }

        private void draws(final State s, final int step) {
            final State cracked = s.leds > 0 ? s.cracked() : null;
            draw(s, step);
            if (cracked != null) {
                draw(cracked, step + WITH_LED);
            }
        }

        private void draw(final State s, final int step) {
            if (s.known.length > 0) {
                s.hand[s.known[0]]++;
                s.known = Arrays.copyOfRange(s.known, 1, s.known.length);
                go(s, step);
                return;
            }
            for (final int pick : PILE) {
                if (s.options[pick] > 0) {
                    final State next = s.copy();
                    next.options[pick]--;
                    next.unknown--;
                    next.hand[pick]++;
                    go(next, step, pick);
                }
            }
        }

        private void brainstorm(final State s, final int step) {
            final int fromKnown = Math.min(3, s.known.length);
            for (int i = 0; i < fromKnown; i++) {
                s.hand[s.known[i]]++;
            }
            s.known = Arrays.copyOfRange(s.known, fromKnown, s.known.length);
            take(s, 3 - fromKnown, NOTHING, 0, step);
        }

        /** The unknown cards of a Brainstorm, in any order, then two cards back. */
        private void take(final State s, final int more, final int[] picks, final int from, final int step) {
            if (more == 0) {
                back(s, picks, step);
                return;
            }
            for (int i = from; i < PILE.length; i++) {
                if (s.options[PILE[i]] > 0) {
                    final State next = s.copy();
                    next.options[PILE[i]]--;
                    next.unknown--;
                    next.hand[PILE[i]]++;
                    final int[] all = Arrays.copyOf(picks, picks.length + 1);
                    all[picks.length] = PILE[i];
                    take(next, more - 1, all, i, step);
                }
            }
        }

        private void back(final State s, final int[] picks, final int step) {
            for (int top = 0; top < KINDS; top++) {
                for (int below = 0; below < KINDS; below++) {
                    final State next = putBack(s, top, below);
                    if (next != null) {
                        go(next, step, picks);
                    }
                }
            }
        }

        private int score(final State s) {
            final boolean blue = s.hand[FORCE] > 1 || s.hand[ORACLE] + s.hand[DAZE] + s.hand[BLUE] + s.hand[BRAINSTORM] + s.hand[PONDER] + s.hand[CONSIDER] > 0;
            return 10000 - fear.turn * s.passes + (s.hand[FORCE] > 0 && blue ? fear.shield : 0) + 60 * s.hand[DAZE] + 10 * Math.min(15, s.life)
                    + 5 * (s.u + s.b + s.d + s.petals) + fear.empty * (2 - s.library());
        }
    }

    private static State putBack(final State s, final int top, final int below) {
        if (s.hand[top] == 0 || s.hand[below] == 0 || top == below && s.hand[top] < 2) {
            return null;
        }
        final State next = s.copy();
        next.hand[top]--;
        next.hand[below]--;
        next.known = new int[s.known.length + 2];
        next.known[0] = top;
        next.known[1] = below;
        System.arraycopy(s.known, 0, next.known, 2, s.known.length);
        return next;
    }

    /** The line with the fewest turns, or null. If time does not matter much, one more turn may be better. */
    private static Line line(final State s, final int mostPasses, final int damage, final Fear fear) {
        for (int passes = 0; passes <= mostPasses; passes++) {
            final Line line = new Search(passes, damage, fear).find(s);
            if (line != null) {
                final Line slow = fear.turn < 1000 && passes < mostPasses ? new Search(passes + 1, damage, fear).find(s) : null;
                return slow != null && slow.score > line.score ? slow : line;
            }
        }
        return null;
    }

    //---- the game

    private static int kind(final Player ai, final Card c) {
        switch (c.getName()) {
            case "Thassa's Oracle": return ORACLE;
            case "Street Wraith": return WRAITH;
            case "Edge of Autumn": return EDGE;
            case "Lotus Petal": return PETAL;
            case "Dark Ritual": return RITUAL;
            case "Brainstorm": return BRAINSTORM;
            case "Ponder": return PONDER;
            case "Consider": return CONSIDER;
            case "Force of Will": return FORCE;
            case "Daze": return DAZE;
            case "Doomsday": return DOOMSDAY;
            case "Lion's Eye Diamond": return LED;
            default: break;
        }
        if (!c.isLand()) {
            return c.isBlue() ? BLUE : OTHER;
        }
        if (c.getName().equals("Cavern of Souls")) {
            return CAVERN;
        }
        final boolean blue = makes(ai, c, "U"), black = makes(ai, c, "B");
        if (!blue && !black || entersTapped(c)) {
            return OTHER;
        }
        return blue && black ? LAND_D : blue ? LAND_U : LAND_B;
    }

    private static boolean makes(final Player ai, final Card c, final String color) {
        for (final SpellAbility sa : c.getManaAbilities()) {
            sa.setActivatingPlayer(ai);
            if (sa.canProduce(color)) {
                return true;
            }
        }
        return false;
    }

    private static boolean entersTapped(final Card c) {
        for (final ReplacementEffect re : c.getReplacementEffects()) {
            final SpellAbility sa = re.ensureAbility();
            if (sa != null && sa.getApi() == ApiType.Tap) {
                return true;
            }
        }
        return false;
    }

    /** Whether this deck wins with Doomsday and Thassa's Oracle. */
    static boolean isDeck(final Player ai) {
        int doomsdays = 0, oracles = 0;
        for (final Card c : ai.getAllCards()) {
            if (c.getName().equals("Doomsday")) {
                doomsdays++;
            } else if (c.getName().equals("Thassa's Oracle")) {
                oracles++;
            }
        }
        return doomsdays >= 2 && oracles >= 1;
    }

    /** Whether the library is a pile now. */
    private static boolean isPile(final Player ai) {
        return ai.getCardsIn(ZoneType.Library).size() <= CARDS;
    }

    private static State now(final Player ai, final boolean resolving) {
        final State s = new State();
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            s.hand[kind(ai, c)]++;
        }
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (c.getName().equals("Lotus Petal")) {
                s.petals++;
            } else if (c.getName().equals("Lion's Eye Diamond")) {
                s.leds += c.isUntapped() ? 1 : 0;
            } else if (isCavern(c)) {
                s.landsV++;
                s.v += c.isUntapped() ? 1 : 0;
            } else if (c.isLand()) {
                final boolean blue = makes(ai, c, "U") && !c.getName().equals("Cavern of Souls"), black = makes(ai, c, "B") && !c.getName().equals("Cavern of Souls");
                if (!c.getManaAbilities().isEmpty()) {
                    final int ready = c.isUntapped() ? 1 : 0;
                    if (blue && black) { s.landsD++; s.d += ready; } else if (blue) { s.landsU++; s.u += ready; }
                    else if (black) { s.landsB++; s.b += ready; } else { s.landsC++; s.c += ready; }
                } else if (c.isUntapped() && c.getSpellAbilities().anyMatch(Timing::isFetch)) {
                    s.fetches++;
                }
            }
        }
        s.u += ai.getManaPool().getAmountOfColor(forge.card.MagicColor.BLUE);
        s.b += ai.getManaPool().getAmountOfColor(forge.card.MagicColor.BLACK);
        s.life = ai.getLife();
        s.drop = ai.getGame().getPhaseHandler().isPlayerTurn(ai) && ai.getLandsPlayedThisTurn() == 0;
        if (resolving) {
            s.unknown = CARDS;
            s.life -= (s.life + 1) / 2;
        } else if (isPile(ai)) {
            final CardCollectionView library = ai.getCardsIn(ZoneType.Library);
            s.known = new int[library.size()];
            for (int i = 0; i < library.size(); i++) {
                s.known[i] = kind(ai, library.get(i));
            }
        } else {
            s.pending = true;
        }
        if (resolving || s.pending) {
            count(ai, s, ai.getCardsIn(ZoneType.Library));
            count(ai, s, ai.getCardsIn(ZoneType.Graveyard));
        }
        return s;
    }

    /** More than two or three of a kind only make the search longer. */
    private static void count(final Player ai, final State s, final CardCollectionView cards) {
        for (final Card c : cards) {
            final int kind = kind(ai, c);
            s.options[kind] = Math.min(kind == ORACLE || kind == EDGE || kind == PETAL || kind == WRAITH || kind == FORCE ? 2 : 1, s.options[kind] + 1);
        }
    }

    /** What the creatures of the opponents can do in one attack, and a little more. */
    private static int damage(final Player ai) {
        int damage = LIFE_BUFFER;
        for (final Player opponent : ai.getOpponents()) {
            for (final Card c : opponent.getCreaturesInPlay()) {
                damage += Math.max(0, c.getNetCombatDamage());
            }
        }
        return damage;
    }

    private static int patience(final State s) {
        if (!s.pending) {
            return 4;
        }
        return s.hand[FORCE] > 0 || s.hand[DAZE] > 0 ? 2 : 1;
    }

    private static final Map<String, Line> KNOWN = java.util.Collections.synchronizedMap(new HashMap<>());

    private static Line line(final Player ai) {
        final State s = now(ai, false);
        if (s.pending && s.hand[DOOMSDAY] == 0) {
            return null;
        }
        final int damage = damage(ai);
        final Fear fear = fear(ai);
        final String key = s.key() + damage + fear.key();
        if (KNOWN.containsKey(key)) {
            return KNOWN.get(key);
        }
        final Line line = line(s, patience(s), damage, fear);
        if (KNOWN.size() > 50) {
            KNOWN.clear();
        }
        KNOWN.put(key, line);
        return line;
    }

    /** Whether its mana makes sure that nobody counters Thassa's Oracle. */
    private static boolean isCavern(final Card c) {
        return c.getName().equals("Cavern of Souls") && c.getChosenType() != null && (c.getChosenType().equals("Wizard") || c.getChosenType().equals("Merfolk"));
    }

    /** What to name for Cavern of Souls, or null. */
    static String type(final SpellAbility sa) {
        return sa.getHostCard() != null && sa.getHostCard().getName().equals("Cavern of Souls") ? "Wizard" : null;
    }

    /** The mana of Cavern of Souls comes first, so that it is in the cost for sure. */
    private static SpellAbility cavern(final Player ai) {
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (!isCavern(c) || !c.isUntapped()) {
                continue;
            }
            for (final SpellAbility sa : c.getManaAbilities()) {
                if (sa.hasParam("AddsNoCounter")) {
                    sa.setActivatingPlayer(ai);
                    if (sa.canPlay()) {
                        sa.getManaPart().setExpressChoice("U");
                        return sa;
                    }
                }
            }
        }
        return null;
    }

    /** The card that Lion's Eye Diamond answers. */
    private static final Map<Player, Card> CRACKS = java.util.Collections.synchronizedMap(new WeakHashMap<>());

    /** The own cantrip is on the stack: now Lion's Eye Diamond, before it draws. */
    static SpellAbility crack(final Player ai, final SpellAbility top) {
        final Card c = CRACKS.get(ai);
        if (c == null || top.getHostCard() == null || !top.getHostCard().getName().equals(c.getName()) || ai.getGame().getStack().size() != 1) {
            return null;
        }
        for (final Card led : ai.getCardsIn(ZoneType.Battlefield)) {
            if (!led.getName().equals("Lion's Eye Diamond")) {
                continue;
            }
            for (final SpellAbility sa : led.getManaAbilities()) {
                sa.setActivatingPlayer(ai);
                if (sa.canPlay()) {
                    sa.getManaPart().setExpressChoice("U");
                    CRACKS.remove(ai);
                    return sa;
                }
            }
        }
        return null;
    }

    /** The next step in an own main phase, or null. */
    static SpellAbility next(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        if (!ai.getGame().getStack().isEmpty() || !phase.is(PhaseType.MAIN1, ai) && !phase.is(PhaseType.MAIN2, ai)) {
            return null;
        }
        PILES.remove(ai);
        BACK.remove(ai);
        SERVED.remove(ai);
        CRACKS.remove(ai);
        final Line line = line(ai);
        if (line == null || line.step == PASS) {
            return null;
        }
        final SpellAbility cavern = line.step == ORACLE ? cavern(ai) : null;
        if (cavern != null) {
            return cavern;
        }
        for (final SpellAbility sa : choices) {
            if (isStep(ai, sa, line.step % WITH_LED)) {
                sa.setActivatingPlayer(ai);
                if (sa.canPlay() && canCast.test(sa)) {
                    RivalLog.pile(sa.getHostCard(), line.score);
                    if (line.step >= WITH_LED) {
                        CRACKS.put(ai, sa.getHostCard());
                    }
                    return sa;
                }
            }
        }
        return null;
    }

    private static boolean isStep(final Player ai, final SpellAbility sa, final int step) {
        final Card c = sa.getHostCard();
        if (c == null) {
            return false;
        }
        if (step == FETCH) {
            return Timing.isFetch(sa);
        }
        return c.isInZone(ZoneType.Hand) && kind(ai, c) == step && (step == WRAITH || step == EDGE ? sa.isCycling() : sa.isSpell());
    }

    /** What the original AI may not do: spend the pieces, or draw and shuffle a pile. */
    static boolean waits(final Player ai, final SpellAbility sa) {
        final Card c = sa.getHostCard();
        if (c == null || sa.getApi() == ApiType.Counter) {
            return false;
        }
        if (isPile(ai)) {
            if (Timing.isFetch(sa)) {
                return line(ai) != null; //without a way to win, the blue mana is worth more than the order
            }
            if (ai.getGame().getPhaseHandler().isPlayerTurn(ai)) {
                return line(ai) != null;
            }
            return Rival.looksForCards(sa) || sa.isCycling();
        }
        switch (kind(ai, c)) {
            case ORACLE:
            case WRAITH:
            case EDGE:
            case PETAL:
            case RITUAL:
            case DOOMSDAY:
                return true;
            default:
                return c.getName().equals("Lion's Eye Diamond");
        }
    }

    /** With a pile, a land that shuffles or surveils stays in the hand, if there is a way to win without it. */
    static boolean keepsLand(final Player ai, final Card land) {
        return isPile(ai) && kind(ai, land) == OTHER && line(ai) != null;
    }

    /** What Doomsday takes, or what Brainstorm puts back, one card at a time. Null for the original choice. */
    static Card choose(final Player ai, final boolean doomsday, final CardCollectionView options) {
        if (doomsday) {
            return pick(ai, options);
        }
        if (!isPile(ai)) {
            Card worst = null;
            for (final Card c : options) {
                if (worst == null || keep(ai, c) < keep(ai, worst)) {
                    worst = c;
                }
            }
            return worst;
        }
        List<Card> back = BACK.get(ai);
        if (back == null || back.size() != 2 || !options.contains(back.get(1)) || options.contains(back.get(0))) {
            back = back(ai, options);
            if (back == null) {
                return null;
            }
            BACK.put(ai, back);
            return back.get(0);
        }
        return back.get(1);
    }

    /** The two cards for the top of the library, the lower one first. */
    private static List<Card> back(final Player ai, final CardCollectionView options) {
        final State s = now(ai, false);
        final int damage = damage(ai);
        final Fear fear = fear(ai);
        int best = 0;
        List<Card> result = null;
        for (int top = 0; top < KINDS; top++) {
            for (int below = 0; below < KINDS; below++) {
                final State next = putBack(s, top, below);
                final Line line = next == null ? null : line(next, 4, damage, fear);
                if (line != null && line.score > best) {
                    final Card a = first(ai, options, below, null), b = a == null ? null : first(ai, options, top, a);
                    if (b != null) {
                        best = line.score;
                        result = new ArrayList<>(Arrays.asList(a, b));
                    }
                }
            }
        }
        return result;
    }

    private static Card first(final Player ai, final CardCollectionView cards, final int kind, final Card without) {
        for (final Card c : cards) {
            if (c != without && kind(ai, c) == kind) {
                return c;
            }
        }
        return null;
    }

    private static Card pick(final Player ai, final CardCollectionView options) {
        List<Integer> pile = PILES.get(ai);
        if (pile == null) {
            final Line line = line(now(ai, true), 4, damage(ai), fear(ai));
            pile = line == null ? new ArrayList<>(Arrays.asList(WRAITH, WRAITH, ORACLE)) : line.pile();
            PILES.put(ai, pile);
        }
        //the pile stays as it is for the order; what is taken already is not in the options any more
        final int taken = Math.max(0, SERVED.getOrDefault(ai, 0));
        SERVED.put(ai, taken + 1 >= CARDS ? 0 : taken + 1);
        Card c = taken < pile.size() ? first(ai, options, pile.get(taken), null) : null;
        for (int i = 0; c == null && i < REST.length; i++) {
            c = first(ai, options, REST[i], null);
        }
        if (c != null) {
            if (taken < pile.size()) { pile.set(taken, kind(ai, c)); } else { pile.add(kind(ai, c)); }
        }
        return c;
    }

    private static final Map<Player, Integer> SERVED = java.util.Collections.synchronizedMap(new WeakHashMap<>());
    /** Below the cards that the line draws. */
    private static final int[] REST = {ORACLE, FORCE, WRAITH, PETAL, LED, BRAINSTORM, DAZE, LAND_D, LAND_U, BLUE, OTHER, DOOMSDAY, RITUAL};

    /** The order for the top of the library, bottom first, or null for the original one. */
    static CardCollectionView order(final Player ai, final CardCollectionView cards, final boolean doomsday) {
        final List<Card> rest = new ArrayList<>();
        cards.forEach(rest::add);
        final List<Card> topFirst = new ArrayList<>();
        if (doomsday) {
            final List<Integer> pile = PILES.get(ai);
            if (pile == null) {
                return null;
            }
            for (final int kind : pile) {
                for (final Card c : rest) {
                    if (kind(ai, c) == kind) {
                        topFirst.add(c);
                        rest.remove(c);
                        break;
                    }
                }
            }
            topFirst.addAll(rest);
        } else if (isPile(ai) || !cards.getFirst().isInZone(ZoneType.Library)) {
            final List<Card> back = BACK.get(ai);
            if (back != null && back.size() == 2 && rest.size() == 2 && rest.containsAll(back)) {
                return new CardCollection(back);
            }
            if (!cards.getFirst().isInZone(ZoneType.Library)) {
                return null;
            }
            topFirst.addAll(rest); //the pile is in the right order
        } else {
            rest.sort((x, y) -> keep(ai, y) - keep(ai, x));
            topFirst.addAll(rest);
        }
        java.util.Collections.reverse(topFirst);
        return new CardCollection(topFirst);
    }

    /** Ponder: whether to shuffle. */
    static boolean shuffles(final Player ai) {
        final CardCollectionView library = ai.getCardsIn(ZoneType.Library);
        if (isPile(ai)) {
            return false;
        }
        for (int i = 0; i < 3; i++) {
            if (keep(ai, library.get(i)) >= 55) {
                return false;
            }
        }
        return true;
    }

    /** Consider: whether the top card of a pile goes to the graveyard. The search always draws it. */
    static boolean mills(final Player ai, final Card c, final boolean original) {
        return isPile(ai) ? false : c.getName().equals("Thassa's Oracle") || c.getName().equals("Doomsday") ? false : original || keep(ai, c) < 40;
    }

    /** The best card for the hand. */
    static Card take(final Player ai, final Iterable<Card> options) {
        Card best = null;
        for (final Card c : options) {
            if (best == null || keep(ai, c) > keep(ai, best)) {
                best = c;
            }
        }
        return best;
    }

    /** Before Doomsday: how much the card is wanted in the hand. The pieces of the pile are better in the library. */
    private static int keep(final Player ai, final Card c) {
        int same = 0, lands = ai.getLandsInPlay().size();
        for (final Card h : ai.getCardsIn(ZoneType.Hand)) {
            if (h != c) {
                same += h.getName().equals(c.getName()) ? 1 : 0;
                lands += h.isLand() ? 1 : 0;
            }
        }
        if (c.isLand()) {
            return lands < 2 ? 95 : lands < 3 ? 75 : lands < 4 ? 45 : 10;
        }
        switch (kind(ai, c)) {
            case DOOMSDAY: return same == 0 ? 100 : 35;
            case RITUAL: return same == 0 ? 80 : 40;
            case PETAL: return 65;
            case LED: return 40;
            case FORCE: return same == 0 ? 78 : 50;
            case DAZE: return 50;
            case BRAINSTORM: case PONDER: case CONSIDER: return 60;
            case ORACLE: return 15;
            case WRAITH: return 25;
            case EDGE: return 12;
            default: return Math.max(20, Math.min(70, 25 + Rival.importance(ai, c) / 2));
        }
    }
}
