package forge.ai.rival;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import forge.ai.ComputerUtilMana;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

import org.tinylog.Logger;

/**
 * What Rival can learn without a new app: numbers, switches and small rules in a text file (rival-brain.txt) that the app
 * gets from the network. Only a whole file counts: it starts with "brain", the version and a name, and ends with "end".
 * <pre>
 * brain 1 2026-12-27
 * number counter.from 10
 * parts ctdpg...
 * rule target +60 card=Ocelot Pride; theirdeck~Energy        added to the value of a target
 * rule play +5 card=Exploration; mydeck~Lands; turn<=4       cast first (or, below zero, not now)
 * rule use +5 card=Expedition Map; ability~Search           use an ability in the own main phase, once each turn
 * rule search.hand +9 card=Echo of Eons; mana<=2             what to look for (also search.battlefield, .graveyard, .exile)
 * end
 * </pre>
 * The kinds of rules are value, counter, target, discard, play, use, search and keep (an opening hand: above zero yes,
 * below zero no; it knows only mydeck, theirdeck, ihold and hand.size, .lands, .fast, .cheap; "or" in a list is |). All conditions of a rule must be true. An unknown
 * condition makes the rule false, so an old app only leaves out what it does not know.
 * Whole plans, step by step, are rules too: see {@link Plans}.
 */
public final class Brain {
    public static final int VERSION = 1;
    private static final int MOST_RULES = 2000, MOST_BONUS = 300;

    private static final class Condition {
        String key;
        final String sign;
        String value;
        String[] names;
        final int number;

        Condition(final String key0, final String sign0, final String value0) {
            key = key0;
            sign = sign0;
            value = value0;
            names = value0.split("\\|");
            int n = Integer.MIN_VALUE;
            try {
                n = Integer.parseInt(value0);
            } catch (final NumberFormatException e) {
                //a name
            }
            number = n;
        }

        boolean compares(final int now) {
            switch (sign) {
                case "<=": return number != Integer.MIN_VALUE && now <= number;
                case ">=": return number != Integer.MIN_VALUE && now >= number;
                case "=": return now == number;
                default: return false;
            }
        }

        boolean names(final String now) {
            if (now != null) {
                for (final String name : names) {
                    if (sign.equals("=") ? now.equals(name) : sign.equals("~") && now.contains(name)) {
                        return true;
                    }
                }
            }
            return false;
        }

        boolean anyNamed(final Iterable<Card> cards) {
            for (final Card c : cards) {
                if (names(c.getName())) {
                    return true;
                }
            }
            return false;
        }
    }

    private static final class Rule {
        final int bonus;
        final List<Condition> conditions = new ArrayList<>();

        Rule(final int bonus0) {
            bonus = bonus0;
        }
    }

    private static final class Content {
        String name = "", parts;
        boolean settings;
        final Map<String, Integer> numbers = new HashMap<>();
        final Map<String, List<Rule>> rules = new java.util.LinkedHashMap<>();
    }

    private static volatile Content content = new Content();

    private Brain() {
    }

    /** Whether the lines are a whole file that this app can read. */
    public static boolean isGood(final List<String> lines) {
        return read(lines) != null;
    }

    /** Uses the lines from now on. If they are not good, all stays as it is. */
    public static boolean use(final List<String> lines) {
        final Content next = read(lines);
        if (next == null) {
            return false;
        }
        content = next;
        return true;
    }

    /** Back to what is in the app. */
    public static void forget() {
        content = new Content();
    }

    /** Its name, or empty for what is in the app. */
    public static String getName() {
        return content.name;
    }

    private static Content read(final List<String> lines) {
        if (lines == null || lines.size() < 2 || lines.size() > MOST_RULES + 200) {
            return null;
        }
        try {
            final String[] head = lines.get(0).trim().split(" ", 3);
            if (head.length != 3 || !head[0].equals("brain") || Integer.parseInt(head[1]) > VERSION) {
                return null;
            }
            final Content result = new Content();
            result.name = head[2].trim();
            boolean whole = false;
            for (int i = 1; i < lines.size(); i++) {
                final String line = lines.get(i).trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                if (whole) {
                    return null;
                }
                final String[] words = line.split(" ", 4);
                if (line.equals("end")) {
                    whole = true;
                } else if (words[0].equals("parts") && words.length == 2) {
                    result.parts = words[1];
                } else if (words[0].equals("number") && words.length == 3) {
                    result.numbers.put(words[1], Integer.parseInt(words[2]));
                    result.settings |= words[1].startsWith("ai.");
                } else if (words[0].equals("rule") && words.length == 4) {
                    final Rule rule = new Rule(Math.max(-MOST_BONUS, Math.min(MOST_BONUS, Integer.parseInt(words[2].startsWith("+") ? words[2].substring(1) : words[2]))));
                    for (final String part : words[3].split(";")) {
                        rule.conditions.add(condition(part.trim()));
                    }
                    result.rules.computeIfAbsent(words[1], k -> new ArrayList<>()).add(rule);
                } else {
                    return null;
                }
            }
            for (final List<Rule> rules : result.rules.values()) {
                for (final Rule rule : rules) {
                    for (final Condition condition : rule.conditions) {
                        if (condition.key.startsWith("count ") || condition.key.startsWith("!count ")) {
                            final int filter = condition.key.lastIndexOf(' ', condition.key.indexOf('$')) + 1;
                            condition.key = condition.key.indexOf('$') < 0 ? condition.key : condition.key.substring(0, filter) + withLists(result, condition.key.substring(filter));
                        }
                        if (condition.value.indexOf('$') >= 0) {
                            condition.value = withLists(result, condition.value);
                            condition.names = condition.value.split("\\|");
                        }
                    }
                }
            }
            return whole ? result : null;
        } catch (final RuntimeException e) {
            Logger.warn(e, "Not a brain file");
            return null;
        }
    }

    /** "$dredgers" is what "rule list.dredgers +0 card=..." says. */
    private static String withLists(final Content all, final String value) {
        final StringBuilder text = new StringBuilder();
        for (final String name : value.split("\\|")) {
            final List<Rule> list = name.startsWith("$") ? all.rules.get("list." + name.substring(1)) : null;
            text.append(text.length() == 0 ? "" : "|").append(list == null ? name : list.get(0).conditions.get(0).value);
        }
        return text.toString();
    }

    private static Condition condition(final String text) {
        for (int i = 0; i < text.length(); i++) {
            final char c = text.charAt(i);
            if (c == '=' || c == '~') {
                return new Condition(text.substring(0, i).trim(), "" + c, text.substring(i + 1).trim());
            }
            if ((c == '<' || c == '>') && i + 1 < text.length() && text.charAt(i + 1) == '=') {
                return new Condition(text.substring(0, i).trim(), c + "=", text.substring(i + 2).trim());
            }
        }
        throw new IllegalArgumentException(text);
    }

    private static final boolean TESTS_SETTINGS = System.getProperties().stringPropertyNames().stream().anyMatch(p -> p.startsWith("rival.n.ai."));

    /** Whether the file changes the AI profile. */
    static boolean hasSettings() {
        return TESTS_SETTINGS || content.settings;
    }

    static int number(final String name, final int otherwise) {
        final Integer n = content.numbers.get(name);
        return n == null ? Integer.getInteger("rival.n." + name, otherwise) : n; //the property is for tests
    }

    static String parts(final String otherwise) {
        final String parts = content.parts;
        return parts == null ? otherwise : parts;
    }

    /** Whether a rule of this kind can be about the card at all: quick, because most cards are in no plan. */
    static boolean names(final String kind, final Card c) {
        for (final Rule rule : content.rules.getOrDefault(kind, Collections.<Rule>emptyList())) {
            boolean can = true;
            for (final Condition condition : rule.conditions) {
                can &= !condition.key.equals("card") || condition.names(DeckReader.name(c));
            }
            if (can) {
                return true;
            }
        }
        return false;
    }

    static boolean hasRules(final String kind) {
        return content.rules.containsKey(kind);
    }

    /** The sum of the rules of this kind that are true for the card. */
    static int bonus(final String kind, final Player ai, final Card c) {
        return bonus(kind, ai, c, null);
    }

    static int bonus(final String kind, final Player ai, final Card c, final SpellAbility sa) {
        return match(kind, ai, c, sa, false).sum;
    }

    /** What the rules of a kind say about a card. */
    static final class Match {
        int sum;
        /** How to do it: the values of "do.target=me" and so on, from the strongest rules last. */
        final Map<String, String> how = new HashMap<>();
        private int strongest = Integer.MIN_VALUE;
    }

    /** With timed: only the rules that name a phase or a turn. */
    static Match match(final String kind, final Player ai, final Card c, final SpellAbility sa, final boolean timed) {
        final Match result = new Match();
        for (final Rule rule : content.rules.getOrDefault(kind, Collections.<Rule>emptyList())) {
            boolean all = true, named = !timed;
            for (final Condition condition : rule.conditions) {
                named |= condition.key.equals("phase") || condition.key.equals("myturn");
                if (!condition.key.startsWith("do.") && !holds(condition, ai, c, sa)) {
                    all = false;
                    break;
                }
            }
            if (!all || !named) {
                continue;
            }
            result.sum += rule.bonus;
            for (final Condition condition : rule.conditions) {
                if (condition.key.startsWith("do.") && (rule.bonus >= result.strongest || !result.how.containsKey(condition.key))) {
                    result.how.put(condition.key, condition.value);
                }
            }
            result.strongest = Math.max(result.strongest, rule.bonus);
        }
        result.sum = Math.max(-MOST_BONUS, Math.min(MOST_BONUS, result.sum));
        return result;
    }

    /** "!key" is the opposite. What this app does not know is false in both ways. */
    private static boolean holds(final Condition condition, final Player ai, final Card c, final SpellAbility sa) {
        final boolean not = condition.key.startsWith("!");
        final String key = not ? condition.key.substring(1).trim() : condition.key;
        if (ai.getSingleOpponent() == null || c == null && CARD_KEYS.contains(key)) {
            return false;
        }
        final Boolean plan = Plans.isTrue(key, condition.value, condition::compares, condition::names, ai, c, sa);
        if (plan != null) {
            return plan != not;
        }
        return KEYS.contains(key) && isTrue(key, condition, ai, c, sa) != not;
    }

    private static final java.util.Set<String> KEYS = new java.util.HashSet<>(java.util.Arrays.asList("card", "type", "text", "cost", "power", "mydeck", "theirdeck",
            "mylife", "theirlife", "myhand", "theirhand", "mylands", "theirlands", "mycreatures", "theircreatures", "attack", "turn", "phase", "ability", "mana", "storm",
            "library", "iburied", "myturn", "ihave", "theyhave", "ihold", "hand.size", "hand.lands", "hand.fast", "hand.cheap"));

    private static boolean isTrue(final String key, final Condition condition, final Player ai, final Card c, final SpellAbility sa) {
        final Player opponent = ai.getSingleOpponent();
        switch (key) {
            case "card": return condition.names(DeckReader.name(c));
            case "type": return c.getType().hasStringType(condition.value);
            case "text": return condition.names(c.getOracleText());
            case "cost": return condition.compares(c.getCMC());
            case "power": return condition.compares(c.isCreature() ? c.getNetPower() : 0);
            case "mydeck": return condition.names(deck(DeckReader.own(ai)));
            case "theirdeck": return condition.names(deck(DeckReader.read(opponent)));
            case "mylife": return condition.compares(ai.getLife());
            case "theirlife": return condition.compares(opponent.getLife());
            case "myhand": return condition.compares(ai.getCardsIn(ZoneType.Hand).size());
            case "theirhand": return condition.compares(opponent.getCardsIn(ZoneType.Hand).size());
            case "mylands": return condition.compares(ai.getLandsInPlay().size());
            case "theirlands": return condition.compares(opponent.getLandsInPlay().size());
            case "mycreatures": return condition.compares(ai.getCreaturesInPlay().size());
            case "theircreatures": return condition.compares(opponent.getCreaturesInPlay().size());
            case "attack": return condition.compares(attack(opponent));
            case "turn": return condition.compares((ai.getGame().getPhaseHandler().getTurn() + 1) / 2);
            case "phase": return condition.sign.equals("=") && ai.getGame().getPhaseHandler().is(PhaseType.smartValueOf(condition.value));
            case "ability": return sa != null && condition.names(sa.getDescription());
            case "mana": return condition.compares(ComputerUtilMana.getAvailableManaEstimate(ai, true));
            case "storm": return condition.compares(ai.getGame().getStack().getSpellsCastThisTurn().size());
            case "library": return condition.compares(ai.getCardsIn(ZoneType.Library).size());
            case "iburied": return condition.anyNamed(ai.getCardsIn(ZoneType.Graveyard));
            case "myturn": return condition.compares(ai.getGame().getPhaseHandler().isPlayerTurn(ai) ? 1 : 0);
            case "ihave": return condition.anyNamed(ai.getCardsIn(ZoneType.Battlefield));
            case "theyhave": return condition.anyNamed(opponent.getCardsIn(ZoneType.Battlefield));
            case "ihold": return condition.anyNamed(ai.getCardsIn(ZoneType.Hand));
            case "hand.size": return condition.compares(handSize >= 0 ? handSize : ai.getCardsIn(ZoneType.Hand).size());
            case "hand.lands": return condition.compares(count(ai, h -> h.isLand()));
            case "hand.fast": return condition.compares(count(ai, h -> EchoLine.mana(h.getName()) > 0 || h.getName().equals("Mox Opal") || h.getName().equals("Mox Diamond")));
            case "hand.cheap": return condition.compares(count(ai, h -> !h.isLand() && h.getCMC() <= 2));
            default: return false;
        }
    }

    private static final java.util.Set<String> CARD_KEYS = new java.util.HashSet<>(java.util.Arrays.asList("card", "type", "text", "cost", "power"));
    /** While an opening hand is judged: its size after the cards that go to the bottom. */
    private static volatile int handSize = -1;

    private static int count(final Player ai, final java.util.function.Predicate<Card> what) {
        int result = 0;
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            result += what.test(c) ? 1 : 0;
        }
        return result;
    }

    /**
     * Whether seven cards win less than a new hand, learned from the opening hands of many games. "rule group.Elves +0 own=Heritage
     * Druid" says which deck it is, the first one that is true counts, and "rule mull.Elves -40 ihold=Atraxa, Grand Unifier" what
     * each card is worth. Less than nothing together: a mulligan.
     */
    static boolean mulls(final Player ai) {
        if (ai.getCardsIn(ZoneType.Hand).size() != 7) {
            return false;
        }
        for (final String kind : new ArrayList<>(content.rules.keySet())) {
            if (kind.startsWith("group.") && holds(kind, ai)) {
                final String mull = "mull." + kind.substring(6);
                return hasRules(mull) && bonus(mull, ai, null) < 0;
            }
        }
        return false;
    }

    /** Whether all conditions of the first rule of a kind are true. */
    private static boolean holds(final String kind, final Player ai) {
        for (final Condition condition : content.rules.get(kind).get(0).conditions) {
            if (!holds(condition, ai, null, null)) {
                return false;
            }
        }
        return true;
    }

    /** Whether to keep the opening hand; null: no rule says something. */
    static Boolean keeps(final Player ai, final int cardsToReturn) {
        final int size = ai.getCardsIn(ZoneType.Hand).size() - cardsToReturn;
        handSize = size;
        final int bonus;
        try {
            bonus = bonus("keep", ai, null);
        } finally {
            handSize = -1;
        }
        return bonus > 0 ? Boolean.TRUE : bonus < 0 && size > number("keep.least", 5) ? Boolean.FALSE : null;
    }

    private static int attack(final Player p) {
        int damage = 0;
        for (final Card c : p.getCreaturesInPlay()) {
            damage += Math.max(0, c.getNetCombatDamage());
        }
        return damage;
    }

    private static String deck(final DeckReader.Reading reading) {
        return reading.archetype == null || reading.confidence < 40 ? null : reading.archetype.name;
    }
}
