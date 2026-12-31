package forge.ai.rival;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * One turn of a storm deck with Lion's Eye Diamond, without the game: which steps end with Tendrils of Agony for the whole life of
 * the opponent, and how good the chance is after Echo of Eons with seven new cards from the own library. It only knows names and
 * numbers, so that it is quick and can be tested alone.
 */
final class StormTurn {
    /** Colors as bits: W 1, U 2, B 4, R 8, G 16, colorless 32. */
    static final int W = 1, U = 2, B = 4, R = 8, G = 16, C = 32, ANY = 31;

    enum Kind { LED, PETAL, CHROME, OPAL, FREE, RITUAL, RITE, CABAL, SEETHING, GUIDE, ECHO, WISH, GAMBLE, BESEECH, WILL, INFERNAL, TENDRILS, EMPTY, NAUSEAM, CLAW, FLAMES, FILL, LAND, OTHER }

    /** A card by name. */
    static final class Type {
        final String name;
        final Kind kind;
        final int colors, mana, amount; //its own colors; for lands what it makes and how much
        final int generic, need; //the cost of a cheap spell: generic mana and one colored mana
        int cost; //the mana value, for Ad Nauseam
        boolean draws; //one spell more, and a card that nobody knows yet

        Type(final String name0, final Kind kind0, final int colors0, final int mana0, final int amount0, final int generic0, final int need0) {
            name = name0;
            kind = kind0;
            colors = colors0;
            mana = mana0;
            amount = amount0;
            generic = generic0;
            need = need0;
        }
    }

    static Kind kind(final String name) {
        switch (name) {
            case "Lion's Eye Diamond": return Kind.LED;
            case "Lotus Petal": return Kind.PETAL;
            case "Chrome Mox": return Kind.CHROME;
            case "Mox Opal": return Kind.OPAL;
            case "Mishra's Bauble": case "Urza's Bauble": return Kind.FREE;
            case "Dark Ritual": return Kind.RITUAL;
            case "Rite of Flame": return Kind.RITE;
            case "Cabal Ritual": return Kind.CABAL;
            case "Seething Song": return Kind.SEETHING;
            case "Simian Spirit Guide": return Kind.GUIDE;
            case "Echo of Eons": return Kind.ECHO;
            case "Burning Wish": return Kind.WISH;
            case "Gamble": return Kind.GAMBLE;
            case "Beseech the Mirror": return Kind.BESEECH;
            case "Gaea's Will": return Kind.WILL;
            case "Infernal Tutor": return Kind.INFERNAL;
            case "Tendrils of Agony": return Kind.TENDRILS;
            case "Empty the Warrens": return Kind.EMPTY;
            case "Ad Nauseam": return Kind.NAUSEAM;
            case "Wishclaw Talisman": return Kind.CLAW;
            case "Past in Flames": return Kind.FLAMES;
            default: return null;
        }
    }

    /** A step: what to do with which card, and what the choices are. */
    static final class Step {
        final String act, card, choice; //act: land, cast, crack, tap, claw
        final boolean graveyard;

        Step(final String act0, final String card0, final String choice0, final boolean graveyard0) {
            act = act0;
            card = card0;
            choice = choice0;
            graveyard = graveyard0;
        }

        @Override
        public String toString() {
            return act + " " + card + (choice == null ? "" : " [" + choice + "]") + (graveyard ? " (graveyard)" : "");
        }
    }

    /** What is there. The arrays go by the number of the type. */
    static final class State {
        int[] hand, grave, library, side;
        int[] taps = new int[64]; //untapped lands and Moxen by the colors that they make
        int[] pool = new int[6];
        int leds, petals, opals, otherArtifacts; //untapped Diamonds, Petals; Mox Opal that is untapped; all other artifacts in play
        int claws; //Wishclaw Talisman that is untapped
        int[] flash; //after Past in Flames: what can be cast from the graveyard
        int storm, life, own = 20;
        boolean opalInPlay, land, will, safe; //safe: Veil of Summer or a discard spell this turn
        int petalId = -1, ledId = -1; //for the graveyard

        State(final int n) {
            hand = new int[n];
            grave = new int[n];
            library = new int[n];
            side = new int[n];
        }

        /** What can be cast from the graveyard. */
        int[] yard() {
            if (will || flash == null) {
                return grave;
            }
            final int[] cards = new int[grave.length];
            for (int i = 0; i < cards.length; i++) {
                cards[i] = Math.min(grave[i], flash[i]);
            }
            return cards;
        }

        boolean fromYard() {
            return will || flash != null;
        }

        /** With zones of its own. */
        State copy2() {
            final State s = copy();
            s.library = library.clone();
            s.side = side.clone();
            return s;
        }

        State copy() {
            final State s = new State(0);
            s.hand = hand.clone();
            s.grave = grave.clone();
            s.library = library; //changes only with copies
            s.side = side;
            s.taps = taps.clone();
            s.pool = pool.clone();
            s.leds = leds;
            s.petals = petals;
            s.opals = opals;
            s.otherArtifacts = otherArtifacts;
            s.claws = claws;
            s.flash = flash == null ? null : flash.clone();
            s.storm = storm;
            s.life = life;
            s.own = own;
            s.opalInPlay = opalInPlay;
            s.land = land;
            s.will = will;
            s.safe = safe;
            s.petalId = petalId;
            s.ledId = ledId;
            return s;
        }

        int artifacts() {
            return leds + petals + claws + otherArtifacts + (opalInPlay ? 1 : 0);
        }

        String key() {
            return Arrays.toString(hand) + Arrays.toString(grave) + Arrays.toString(pool) + tapKey() + leds + "," + petals + "," + opals + "," + otherArtifacts + "," + storm
                    + (opalInPlay ? "o" : "") + (land ? "l" : "") + (will ? "w" : "") + (safe ? "s" : "") + side(side) + "c" + claws + (flash == null ? "" : Arrays.toString(flash));
        }

        private String tapKey() {
            final StringBuilder text = new StringBuilder();
            for (int i = 0; i < 64; i++) {
                if (taps[i] > 0) {
                    text.append(i).append('x').append(taps[i]).append(' ');
                }
            }
            return text.toString();
        }

        private static int side(final int[] a) {
            return Arrays.hashCode(a);
        }
    }

    /** The value of a line, and its first steps. */
    static final class Line {
        final double value;
        final List<Step> steps;

        Line(final double value0, final List<Step> steps0) {
            value = value0;
            steps = steps0;
        }
    }

    static final List<String> SAFE = Arrays.asList("Veil of Summer", "Thoughtseize", "Duress", "Hexing Squelcher", "Silence", "Defense Grid");
    private static final Line NOTHING = new Line(0, new ArrayList<>());

    final List<Type> types;
    private final int[] of = new int[Kind.values().length];
    private final long until;
    private final int samples, nodesPerSample;
    private final double afterEcho;
    private int nodes, limit;
    /** The name of the card that a cantrip draws. */
    static final String UNKNOWN = "?";
    static final List<String> DRAWS = Arrays.asList("Brainstorm", "Ponder", "Preordain", "Flow State", "Consider");
    private int unknown = -1;
    private boolean late; //the time is up: every search ends
    private final long seed;
    private Map<String, Line> known = new HashMap<>();
    private boolean inside; //after the first Echo of Eons
    /** What a Goblin of Empty the Warrens is worth, in chances to win: less when the game is older. */
    double goblin = 0.055;
    /** What a life point is worth that a Tendrils of Agony takes which does not kill: only when the next attack does. */
    double drain = 0;
    /** Infernal Tutor also for a second Infernal Tutor or Ritual. */
    boolean chains = true;
    /** The chance that the opponent stops the spell that matters. */
    double counter = 0;

    StormTurn(final List<Type> types0, final long seed0, final int samples0, final int nodesPerSample0, final double afterEcho0, final long until0) {
        types = types0;
        seed = seed0;
        samples = samples0;
        nodesPerSample = nodesPerSample0;
        afterEcho = afterEcho0;
        until = until0;
        Arrays.fill(of, -1);
        for (int i = 0; i < types.size(); i++) {
            unknown = types.get(i).name.equals(UNKNOWN) ? i : unknown;
        }
        for (int i = 0; i < types.size(); i++) {
            of[types.get(i).kind.ordinal()] = i;
        }
    }

    private int id(final Kind kind) {
        return of[kind.ordinal()];
    }

    private static int has(final int[] zone, final int id) {
        return id < 0 ? 0 : zone[id];
    }

    Line best(final State s) {
        nodes = 0;
        limit = 60000;
        known = new HashMap<>();
        inside = false;
        s.petalId = id(Kind.PETAL);
        s.ledId = id(Kind.LED);
        return search(s);
    }

    private boolean isOver() {
        late |= (nodes & 63) == 0 && System.currentTimeMillis() > until;
        return late || nodes > limit;
    }

    // ------------------------------------------------------------------------------------------------------- mana

    /** Pays generic mana and up to two kinds of colored mana; null if that is not possible. A Diamond is never cracked here. */
    static State pay(final State from, final int generic, final int color, final int times) {
        final State s = from.copy();
        for (int i = 0; i < times; i++) {
            if (!takeColor(s, color)) {
                return null;
            }
        }
        for (int i = 0; i < generic; i++) {
            if (!takeAny(s)) {
                return null;
            }
        }
        return s;
    }

    private static boolean takeColor(final State s, final int color) {
        final int bit = Integer.numberOfTrailingZeros(color);
        if (s.pool[bit] > 0) {
            s.pool[bit]--;
            return true;
        }
        int best = -1;
        for (int mask = 1; mask < 64; mask++) {
            if (s.taps[mask] > 0 && (mask & color) != 0 && (best < 0 || Integer.bitCount(mask) < Integer.bitCount(best))) {
                best = mask;
            }
        }
        if (best >= 0) {
            s.taps[best]--;
            return true;
        }
        return any(s);
    }

    private static boolean any(final State s) {
        if (s.opals > 0 && s.artifacts() >= 3) {
            s.opals--;
            return true;
        }
        if (s.petals > 0) {
            s.petals--;
            if (s.petalId >= 0 && !s.will) {
                s.grave[s.petalId]++;
            }
            return true;
        }
        return false;
    }

    private static boolean takeAny(final State s) {
        if (s.pool[5] > 0) {
            s.pool[5]--;
            return true;
        }
        if (s.taps[C] > 0) {
            s.taps[C]--;
            return true;
        }
        int best = -1;
        for (int mask = 1; mask < 64; mask++) {
            if (s.taps[mask] > 0 && (best < 0 || Integer.bitCount(mask) < Integer.bitCount(best))) {
                best = mask;
            }
        }
        int pool = -1;
        for (int i = 0; i < 5; i++) {
            if (s.pool[i] > 0 && (pool < 0 || s.pool[i] > s.pool[pool])) {
                pool = i;
            }
        }
        if (pool >= 0) {
            s.pool[pool]--;
            return true;
        }
        if (best >= 0) {
            s.taps[best]--;
            return true;
        }
        return any(s);
    }

    // ------------------------------------------------------------------------------------------------------- the search

    private Line better(final Line best, final Line rest, final double chance, final Step... first) {
        final double value = rest.value * chance;
        if (value <= best.value) {
            return best;
        }
        final List<Step> steps = new ArrayList<>(Arrays.asList(first));
        steps.addAll(rest.steps);
        return new Line(value, steps);
    }

    private double passes(final State s) {
        return s.safe || inside ? 1 : 1 - counter;
    }

    private Line search(final State s) {
        nodes++;
        if (isOver()) {
            return NOTHING;
        }
        final String key = s.key();
        final Line before = known.get(key);
        if (before != null) {
            return before;
        }
        known.put(key, NOTHING);
        final Line result = steps(s);
        known.put(key, result);
        return result;
    }

    /** Takes one card of the type out of the hand, or out of the graveyard after Gaea's Will. */
    private static State take(final State s, final int id, final boolean graveyard) {
        final State next = s.copy();
        if (graveyard) {
            next.grave[id]--;
            if (next.flash != null && next.flash[id] > 0) {
                next.flash[id]--;
            }
        } else {
            next.hand[id]--;
        }
        return next;
    }

    private static void used(final State s, final int id, final boolean graveyard) {
        if (!graveyard && !s.will) {
            s.grave[id]++;
        }
    }

    private Line steps(final State s) {
        // free artifacts first: nothing is lost, and each is one spell more
        for (final Kind kind : new Kind[] {Kind.PETAL, Kind.LED, Kind.FREE, Kind.OPAL}) {
            for (int zone = 0; zone < (s.will ? 2 : 1); zone++) {
                for (int id = 0; id < types.size(); id++) {
                    if (types.get(id).kind != kind || (zone == 0 ? s.hand : s.grave)[id] == 0) {
                        continue;
                    }
                    final State next = take(s, id, zone == 1);
                    next.storm++;
                    if (kind == Kind.PETAL) {
                        next.petals++;
                    } else if (kind == Kind.LED) {
                        next.leds++;
                    } else if (kind == Kind.FREE) {
                        next.otherArtifacts++;
                    } else if (!next.opalInPlay) {
                        next.opalInPlay = true;
                        next.opals++;
                    }
                    return better(NOTHING, search(next), 1, new Step("cast", types.get(id).name, null, zone == 1));
                }
            }
        }
        Line best = NOTHING;
        final int tendrils = id(Kind.TENDRILS), echo = id(Kind.ECHO), led = id(Kind.LED), will = id(Kind.WILL);
        final int nauseam = id(Kind.NAUSEAM), flames = id(Kind.FLAMES), beseeches = id(Kind.BESEECH);
        for (int zone = 0; zone < (s.fromYard() ? 2 : 1); zone++) {
            final boolean yard = zone == 1;
            final int[] cards = yard ? s.yard() : s.hand;
            // the kill
            if (has(cards, tendrils) > 0 && 2 * (s.storm + 1) >= s.life && pay(s, 2, B, 2) != null) {
                return better(NOTHING, new Line(1, new ArrayList<>()), 1, new Step("cast", types.get(tendrils).name, null, yard));
            }
            if (drain > 0 && has(cards, tendrils) > 0 && pay(s, 2, B, 2) != null) {
                best = better(best, drains(s.storm + 1), 1, new Step("cast", types.get(tendrils).name, null, yard));
            }
            for (int id = 0; id < types.size() && best.value < 1; id++) {
                if (cards[id] == 0) {
                    continue;
                }
                final Type type = types.get(id);
                switch (type.kind) {
                    case LAND:
                        if (s.land) {
                            final State next = take(s, id, yard);
                            next.land = false;
                            next.taps[type.mana == 0 ? C : type.mana] += Math.max(0, type.amount); //none if it enters tapped
                            best = better(best, search(next), 1, new Step("land", type.name, null, yard));
                        }
                        break;
                    case CHROME:
                        for (int other = 0; other < types.size(); other++) {
                            final Type gone = types.get(other);
                            if (s.hand[other] > 0 && gone.colors != 0 && gone.kind != Kind.LAND) {
                                final State next = take(s, id, yard);
                                next.hand[other]--;
                                next.storm++;
                                next.otherArtifacts++;
                                next.taps[gone.colors]++;
                                best = better(best, search(next), 1, new Step("cast", type.name, gone.name, yard));
                            }
                        }
                        final State bare = take(s, id, yard);
                        bare.storm++;
                        bare.otherArtifacts++;
                        best = better(best, search(bare), 1, new Step("cast", type.name, "", yard));
                        break;
                    case RITUAL:
                        best = ritual(best, s, id, yard, 0, B, 1, B, 3);
                        break;
                    case RITE:
                        best = ritual(best, s, id, yard, 0, R, 1, R, 2 + s.grave[id]);
                        break;
                    case CABAL:
                        best = ritual(best, s, id, yard, 1, B, 1, B, Arrays.stream(s.grave).sum() >= 7 ? 5 : 3);
                        break;
                    case SEETHING:
                        best = ritual(best, s, id, yard, 2, R, 1, R, 5);
                        break;
                    case GUIDE:
                        if (!yard) {
                            final State next = take(s, id, false);
                            next.pool[3]++;
                            best = better(best, search(next), 1, new Step("tap", type.name, null, false));
                        }
                        break;
                    case FILL:
                        final State paid = type.draws && unknown < 0 ? null : pay(s, type.generic, type.need, type.need == 0 ? 0 : 1);
                        if (paid != null) {
                            final State next = take(paid, id, yard);
                            next.storm++;
                            next.safe |= SAFE.contains(type.name);
                            if (type.draws) {
                                next.hand[unknown]++;
                            }
                            used(next, id, yard);
                            best = better(best, search(next), 1, new Step("cast", type.name, null, yard));
                        }
                        break;
                    case WISH:
                        final State wish = pay(s, 1, R, 1);
                        if (wish != null) {
                            best = tutor(best, wish, id, yard, s.side, new int[] {tendrils, echo, id(Kind.EMPTY), beseeches, nauseam, flames}, 0);
                        }
                        break;
                    case GAMBLE:
                        final State gamble = pay(s, 0, R, 1);
                        if (gamble != null) {
                            best = tutor(best, gamble, id, yard, s.library, new int[] {echo, tendrils, led}, 1);
                        }
                        break;
                    case INFERNAL:
                        final State infernal = pay(s, 1, B, 1);
                        if (infernal != null) {
                            best = tutor(best, infernal, id, yard, s.library, chains ? new int[] {tendrils, echo, led, nauseam, flames, beseeches, id, id(Kind.RITUAL)}
                                    : new int[] {tendrils, echo, led, nauseam, flames, beseeches}, 2);
                            best = chains ? copies(best, infernal, id, yard) : best;
                        }
                        break;
                    case BESEECH:
                        final State beseech = pay(s, 1, B, 3);
                        if (beseech != null) {
                            best = beseech(best, beseech, id, yard, tendrils, will, echo, led);
                        }
                        break;
                    case CLAW:
                        final State claw = pay(s, 1, B, 1);
                        if (claw != null) {
                            final State next = take(claw, id, yard);
                            next.storm++;
                            next.claws++;
                            best = better(best, search(next), 1, new Step("cast", type.name, null, yard));
                        }
                        break;
                    case FLAMES:
                        final State fire = pay(s, 3, R, 1);
                        if (fire != null) {
                            final State next = take(fire, id, yard);
                            next.storm++;
                            next.flash = spells(next.grave);
                            used(next, id, yard);
                            best = better(best, search(next), passes(s), new Step("cast", type.name, null, yard));
                        }
                        break;
                    case NAUSEAM:
                        final State five = pay(s, 3, B, 2);
                        if (five != null) {
                            final State next = take(five, id, yard);
                            next.storm++;
                            used(next, id, yard);
                            best = better(best, nauseam(next), passes(s), new Step("cast", type.name, null, yard));
                        }
                        break;
                    case EMPTY:
                        if (pay(s, 3, R, 1) != null) {
                            best = better(best, new Line(Math.min(0.75, goblin * 2 * (s.storm + 1)), new ArrayList<>()), 1, new Step("cast", type.name, null, yard));
                        }
                        break;
                    case ECHO:
                        if (!yard) {
                            final State paid6 = pay(s, 4, U, 2);
                            if (paid6 != null) {
                                best = better(best, echo(take(paid6, id, false), false), passes(s), new Step("cast", type.name, null, false));
                            }
                        }
                        break;
                    default:
                        break;
                }
            }
        }
        // flashback
        if (best.value < 1 && has(s.grave, echo) > 0) {
            final State paid = pay(s, 2, U, 1);
            if (paid != null) {
                paid.grave[echo]--;
                best = better(best, echo(paid, true), passes(s), new Step("cast", types.get(echo).name, null, true));
            }
        }
        if (best.value < 1 && !s.will && has(s.grave, flames) > 0) {
            final State paid = pay(s, 4, R, 1);
            if (paid != null) {
                final State next = take(paid, flames, true);
                next.storm++;
                next.flash = spells(next.grave);
                best = better(best, search(next), passes(s), new Step("cast", types.get(flames).name, null, true));
            }
        }
        // Wishclaw Talisman in play
        if (best.value < 1 && s.claws > 0) {
            final State paid = pay(s, 1, B, 0);
            if (paid != null) {
                paid.claws--;
                best = tutor(best, paid, id(Kind.CLAW), false, s.library, new int[] {tendrils, echo, led, nauseam, flames, beseeches}, 3);
            }
        }
        // a Diamond: the hand goes to the graveyard
        final boolean empty = Arrays.stream(s.hand).sum() == 0 && (s.claws > 0 || has(s.grave, flames) > 0);
        if (best.value < 1 && s.leds > 0 && (has(s.grave, echo) > 0 || has(s.hand, echo) > 0 || s.fromYard() || empty)) {
            for (final int color : s.fromYard() || empty ? new int[] {1, 2, 3} : new int[] {1}) {
                final State next = s.copy();
                crack(next, 1, color);
                best = better(best, search(next), 1, new Step("crack", "Lion's Eye Diamond", String.valueOf("WUBRG".charAt(color)), false));
            }
        }
        return best;
    }

    /** Instants and sorceries, which Past in Flames gives flashback. */
    private int[] spells(final int[] grave) {
        final int[] result = new int[grave.length];
        for (int i = 0; i < result.length; i++) {
            switch (types.get(i).kind) {
                case RITUAL: case RITE: case CABAL: case SEETHING: case WISH: case GAMBLE: case BESEECH: case INFERNAL: case TENDRILS: case EMPTY: case NAUSEAM:
                    result[i] = grave[i];
                    break;
                default:
                    break;
            }
        }
        return result;
    }

    private static void crack(final State s, final int times, final int color) {
        s.leds -= times;
        s.pool[color] += 3 * times;
        if (s.ledId >= 0 && !s.will) {
            s.grave[s.ledId] += times;
        }
        for (int i = 0; i < s.hand.length; i++) {
            s.grave[i] += s.will ? 0 : s.hand[i];
            s.hand[i] = 0;
        }
    }

    private Line ritual(final Line best, final State s, final int id, final boolean yard, final int generic, final int color, final int times, final int makes, final int amount) {
        final State paid = pay(s, generic, color, times);
        if (paid == null) {
            return best;
        }
        final State next = take(paid, id, yard);
        next.storm++;
        next.pool[Integer.numberOfTrailingZeros(makes)] += amount;
        used(next, id, yard);
        return better(best, search(next), 1, new Step("cast", types.get(id).name, null, yard));
    }

    /** Burning Wish (0), Gamble (1), Infernal Tutor (2), Wishclaw Talisman in play (3): with none, one or all Diamonds in response. */
    private Line tutor(final Line before, final State paid, final int id, final boolean yard, final int[] from, final int[] targets, final int how) {
        Line best = before;
        for (final int target : targets) {
            if (target < 0 || from[target] <= 0) {
                continue;
            }
            for (int cracked = 0; cracked <= paid.leds; cracked++) {
                if (cracked > 1 && cracked < paid.leds) {
                    continue;
                }
                final Kind wanted = types.get(target).kind;
                final int color = wanted == Kind.ECHO ? 1 : wanted == Kind.EMPTY || wanted == Kind.FLAMES ? 3 : 2;
                final State next = how == 3 ? paid.copy() : take(paid, id, yard);
                next.storm += how == 3 ? 0 : 1;
                if (cracked > 0) {
                    crack(next, cracked, color);
                }
                final boolean noHand = Arrays.stream(next.hand).sum() == 0;
                if (how == 2 && !noHand) {
                    continue; //only a second copy
                }
                final Step cast = new Step(how == 3 ? "claw" : "cast", how == 3 ? "Wishclaw Talisman" : types.get(id).name, types.get(target).name + "|" + cracked + "|" + "WUBRG".charAt(color), yard);
                if (how != 0) {
                    next.library = next.library.clone();
                    next.library[target]--;
                } else {
                    next.side = next.side.clone();
                    next.side[target]--;
                }
                if (how == 1 || how == 2) {
                    used(next, id, yard); //Burning Wish goes to exile
                }
                next.hand[target]++;
                if (how != 1) {
                    best = better(best, search(next), how == 3 ? 1 : passes(paid), cast);
                    continue;
                }
                // Gamble: one card of the hand goes, by chance
                final int size = Arrays.stream(next.hand).sum();
                if (size > 4 && wanted != Kind.ECHO) {
                    continue;
                }
                double sum = 0;
                Line some = NOTHING;
                for (int other = 0; other < next.hand.length; other++) {
                    if (next.hand[other] > 0) {
                        final State gone = next.copy();
                        gone.hand[other]--;
                        gone.grave[other] += gone.will ? 0 : 1;
                        final Line line = search(gone);
                        sum += line.value * next.hand[other] / size;
                        some = line.value > some.value ? line : some;
                    }
                }
                if (sum > best.value) {
                    best = better(NOTHING, new Line(sum, some.steps), 1, cast); //the cheap one is not what they counter
                }
            }
        }
        return best;
    }

    /** Infernal Tutor with a hand: a second copy of what is there. */
    private Line copies(final Line before, final State paid, final int id, final boolean yard) {
        Line best = before;
        for (int same = 0; same < types.size(); same++) {
            final Kind kind = types.get(same).kind;
            if (kind != Kind.RITUAL && kind != Kind.CABAL && kind != Kind.LED && kind != Kind.INFERNAL || paid.library[same] <= 0) {
                continue;
            }
            final State next = take(paid, id, yard);
            if (next.hand[same] <= 0) {
                continue;
            }
            next.storm++;
            next.library = next.library.clone();
            next.library[same]--;
            next.hand[same]++;
            used(next, id, yard);
            best = better(best, search(next), passes(paid), new Step("cast", types.get(id).name, types.get(same).name + "|0|B", yard));
        }
        return best;
    }

    private Line drains(final int copies) {
        return new Line(Math.min(0.4, drain * 2 * copies), new ArrayList<>());
    }

    /** Beseech the Mirror with an artifact for the bargain: Tendrils of Agony or Gaea's Will at once, another card into the hand. */
    private Line beseech(final Line before, final State paid, final int id, final boolean yard, final int tendrils, final int will, final int echo, final int led) {
        Line best = before;
        final State cast = take(paid, id, yard);
        cast.storm++;
        // what is sacrificed: the least useful artifact
        final boolean bargain = cast.artifacts() > 0;
        if (cast.otherArtifacts > 0) {
            cast.otherArtifacts--;
        } else if (cast.opalInPlay && cast.opals == 0) {
            cast.opalInPlay = false;
        } else if (cast.petals > 0) {
            cast.petals--;
            cast.grave[Math.max(0, id(Kind.PETAL))] += cast.will || id(Kind.PETAL) < 0 ? 0 : 1;
        } else if (cast.opalInPlay) {
            cast.opalInPlay = false;
            cast.opals = 0;
        } else if (cast.leds > 0) {
            cast.leds--;
            cast.grave[Math.max(0, led)] += cast.will || led < 0 ? 0 : 1;
        }
        used(cast, id, yard);
        final String name = types.get(id).name;
        if (bargain && tendrils >= 0 && cast.library[tendrils] > 0 && 2 * (cast.storm + 1) >= cast.life) {
            return better(NOTHING, new Line(1, new ArrayList<>()), 1, new Step("cast", name, types.get(tendrils).name + "|0|B", yard));
        }
        if (drain > 0 && bargain && tendrils >= 0 && cast.library[tendrils] > 0) {
            best = better(best, drains(cast.storm + 1), 1, new Step("cast", name, types.get(tendrils).name + "|0|B", yard));
        }
        if (bargain && !cast.will && will >= 0 && cast.library[will] > 0) {
            // all Petals and Diamonds in response, so that they come back
            for (int all = 0; all < 2; all++) {
                final State next = cast.copy();
                next.library = next.library.clone();
                next.library[will]--;
                next.storm++;
                if (all == 1) {
                    final int petal = id(Kind.PETAL);
                    if (petal >= 0) {
                        next.pool[2] += next.petals;
                        next.grave[petal] += next.petals;
                        next.petals = 0;
                    }
                    if (next.leds > 0 && led >= 0) {
                        crack(next, next.leds, 2);
                    }
                }
                next.will = true;
                best = better(best, search(next), passes(paid), new Step("cast", name, types.get(will).name + "|" + all + "|B", yard));
            }
        }
        final int flames = id(Kind.FLAMES), nauseam = id(Kind.NAUSEAM);
        if (bargain && !cast.will && flames >= 0 && cast.library[flames] > 0) {
            final State next = cast.copy();
            next.library = next.library.clone();
            next.library[flames]--;
            next.storm++;
            next.flash = spells(next.grave);
            next.grave[flames]++;
            best = better(best, search(next), passes(paid), new Step("cast", name, types.get(flames).name + "|0|R", yard));
        }
        if (nauseam >= 0 && cast.library[nauseam] > 0) {
            final State next = cast.copy();
            next.library = next.library.clone();
            next.library[nauseam]--;
            next.hand[nauseam]++;
            best = better(best, search(next), passes(paid), new Step("cast", name, types.get(nauseam).name + "|0|B", yard));
        }
        if (echo >= 0 && cast.library[echo] > 0 && cast.leds > 0) {
            final State next = cast.copy();
            next.library = next.library.clone();
            next.library[echo]--;
            next.hand[echo]++;
            best = better(best, search(next), passes(paid), new Step("cast", name, types.get(echo).name + "|0|U", yard));
        }
        return best;
    }

    // ------------------------------------------------------------------------------------------------------- new cards

    /** Below this life Ad Nauseam stops: the next card must not kill. */
    int least = 4;

    /** Ad Nauseam: cards until the life is low, and then the same turn goes on. */
    private Line nauseam(final State s) {
        if (inside) {
            return new Line(s.own >= 10 ? 0.6 : 0.2, new ArrayList<>());
        }
        int total = 0;
        for (final int n : s.library) {
            total += n;
        }
        final Map<String, Line> outer = known;
        final int outerNodes = nodes, outerLimit = limit;
        inside = true;
        final Random random = new Random(seed);
        double sum = 0;
        int done = 0;
        for (int i = 0; i < samples && (i == 0 || System.currentTimeMillis() < until); i++) {
            final State next = s.copy();
            next.library = s.library.clone();
            int left = total;
            while (left > 0 && next.own > least) {
                int at = random.nextInt(left--);
                for (int id = 0; ; id++) {
                    at -= next.library[id];
                    if (at < 0) {
                        next.library[id]--;
                        next.hand[id]++;
                        next.own -= types.get(id).cost;
                        break;
                    }
                }
            }
            known = new HashMap<>();
            nodes = 0;
            limit = nodesPerSample;
            sum += next.own <= 0 ? 0 : search(next).value;
            done++;
        }
        inside = false;
        known = outer;
        nodes = outerNodes;
        limit = outerLimit;
        final double chance = sum / done;
        return new Line(chance + (1 - chance) * afterEcho / 2, new ArrayList<>());
    }


    /** Seven new cards: the share of new hands that win, and something for those that do not. */
    private Line echo(final State s, final boolean flashback) {
        if (inside) {
            return new Line(0.35, new ArrayList<>()); //once more
        }
        final State base = s.copy();
        base.storm++;
        base.library = base.library.clone();
        for (int i = 0; i < base.library.length; i++) {
            base.library[i] += base.hand[i] + base.grave[i];
            base.hand[i] = 0;
            base.grave[i] = 0;
        }
        base.flash = null; //the graveyard is gone
        if (!flashback) {
            base.library[id(Kind.ECHO)]--; //it is on the stack, and goes to the graveyard after that
            base.grave[id(Kind.ECHO)]++;
        }
        int total = 0;
        for (final int n : base.library) {
            total += n;
        }
        if (total < 7) {
            return NOTHING;
        }
        final Map<String, Line> outer = known;
        final int outerNodes = nodes, outerLimit = limit;
        inside = true;
        final Random random = new Random(seed); //the same new hands for each way there: only the mana differs
        double sum = 0;
        int done = 0;
        for (int i = 0; i < samples && (i == 0 || System.currentTimeMillis() < until); i++) {
            final State next = base.copy();
            next.library = base.library.clone();
            int left = total;
            for (int k = 0; k < 7; k++) {
                int at = random.nextInt(left--);
                for (int id = 0; ; id++) {
                    at -= next.library[id];
                    if (at < 0) {
                        next.library[id]--;
                        next.hand[id]++;
                        break;
                    }
                }
            }
            known = new HashMap<>();
            nodes = 0;
            limit = nodesPerSample;
            sum += search(next).value;
            done++;
        }
        inside = false;
        known = outer;
        nodes = outerNodes;
        limit = outerLimit;
        final double chance = sum / done;
        return new Line(chance + (1 - chance) * afterEcho, new ArrayList<>());
    }
}
