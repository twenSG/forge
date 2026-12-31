package forge.ai.rival;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import java.util.function.Predicate;

import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtilCard;
import forge.ai.PlayerControllerAi;
import forge.game.GameActionUtil;
import forge.game.GameObject;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardUtil;
import forge.game.card.CounterType;
import forge.game.combat.CombatUtil;
import forge.game.keyword.Keyword;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.replacement.ReplacementEffect;
import forge.game.spellability.OptionalCostValue;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Whole plans in the brain file. A plan is a list of steps, and each step says when it is right, so that the next one follows from
 * what is on the table. All of it is written as rules, which an older app reads and leaves out.
 * <pre>
 * rule list.dredgers +0 card=Golgari Grave-Troll|Stinkweed Imp           a name for many cards, used as $dredgers
 * rule do +50 card=Cabal Therapy; from=Hand; ihold=$dredgers; do.target=me; do.name=$dredgers
 * rule do +40 card=Lion's Eye Diamond; from=Battlefield; do.color=R      also mana abilities, flashback and free costs
 * rule respond +10 card=Lion's Eye Diamond; stack=Breakthrough; stack.mine=1
 * rule wait -10 card=Dread Return; count me battlefield @Creature<=3     not now, whatever the original AI thinks
 * rule land +20 card=Dark Depths; ihave=Thespian's Stage                 which land to play
 * rule pick.discard +20 card=$dredgers; source=Faithless Looting         also pick.sacrifice, .target, .legend, .surveil, .dredge
 * </pre>
 * Steps ("do") are taken in the own main phases with nothing on the stack; a step that names a phase or a turn also at other times.
 * do.times is how often in one turn (1 for abilities). The conditions below come on top of those of {@link Brain}; "!" before one
 * is the opposite. "count me graveyard X" counts names, $lists, or @Type, @keyword and the words in {@link #fits}, joined with &amp;.
 */
final class Plans {
    /** A choice with this or less is never made. */
    static final int NEVER = -100;

    private Plans() {
    }

    // ------------------------------------------------------------------------------------------------------- conditions

    /** Null: not a condition of a plan. */
    static Boolean isTrue(final String key, final String value, final IntPredicate compares, final Predicate<String> names, final Player ai, final Card c, final SpellAbility sa) {
        if (key.startsWith("count ")) {
            final String[] words = key.split(" ", 4);
            final Player owner = words.length < 4 ? null : words[1].equals("me") ? ai : words[1].equals("them") ? ai.getSingleOpponent() : null;
            final ZoneType zone = owner == null ? null : zone(words[2]);
            if (zone == null || owner != ai && (zone == ZoneType.Hand || zone == ZoneType.Library)) {
                return false; //the cards that the opponent hides stay hidden
            }
            int count = 0;
            for (final Card card : owner.getCardsIn(zone)) {
                count += fits(card, words[3]) ? 1 : 0;
            }
            return compares.test(count);
        }
        final SpellAbility top;
        switch (key) {
            case "from": return c != null && c.getZone() != null && names.test(c.getZone().getZoneType().name());
            case "is": return c != null && fits(c, value);
            case "own": return ai.getAllCards().anyMatch(card -> ai.equals(card.getOwner()) && names.test(card.getName())); //the own deck list
            case "free": return sa != null && compares.test(sa.getPayCosts() == null || sa.getPayCosts().getTotalMana() == null || sa.getPayCosts().getTotalMana().isZero() ? 1 : 0);
            case "source": return sa != null && sa.getHostCard() != null && names.test(sa.getHostCard().getName());
            case "dredge": return c != null && compares.test(c.getKeywordMagnitude(Keyword.DREDGE));
            case "left": return c != null && compares.test(ai.getCardsIn(ZoneType.Library).size() - c.getKeywordMagnitude(Keyword.DREDGE));
            case "stack":
                top = ai.getGame().getStack().isEmpty() ? null : ai.getGame().getStack().peekAbility();
                return top != null && top.getHostCard() != null && names.test(top.getHostCard().getName());
            case "stack.mine":
                top = ai.getGame().getStack().isEmpty() ? null : ai.getGame().getStack().peekAbility();
                return top != null && compares.test(ai.equals(top.getActivatingPlayer()) ? 1 : 0);
            case "margin": return compares.test(swing(ai) - ai.getSingleOpponent().getLife());
            case "ringturns": return compares.test(ringTurns(ai));
            case "spare": //the life that is left after the next attack
                int attack = 0;
                for (final Card creature : ai.getSingleOpponent().getCreaturesInPlay()) {
                    attack += Math.max(0, creature.getNetCombatDamage());
                }
                return compares.test(ai.getLife() - attack);
            case "copy": return c != null && compares.test(c.getType().isLegendary() && ai.isCardInPlay(c.getName()) ? 1 : 0);
            case "pool": return compares.test(ai.getManaPool().totalMana());
            case "blue": return compares.test(looksBlue(ai.getSingleOpponent()) ? 1 : 0);
            case "kill": return compares.test(2 * (ai.getGame().getStack().getSpellsCastThisTurn().size() + 1) - ai.getSingleOpponent().getLife()); //with Tendrils of Agony
            case "fuelkill": return compares.test(2 * (EchoLine.fuel(ai) + 1) - ai.getSingleOpponent().getLife()); //after all rituals and free artifacts
            case "burst": return compares.test(EchoLine.burst(ai));
            case "fuel": return compares.test(EchoLine.fuel(ai));
            case "handlands": return compares.test(count(ai, ZoneType.Hand, "@Land"));
            case "opponent.board": return compares.test(count(ai.getSingleOpponent(), ZoneType.Battlefield, "@Creature&@untapped"));
            default: return null;
        }
    }

    /** Only from what the player has shown: blue cards, and lands that give or find blue mana. */
    static boolean looksBlue(final Player p) {
        if (p == null) {
            return false;
        }
        for (final ZoneType zone : new ZoneType[] {ZoneType.Battlefield, ZoneType.Graveyard, ZoneType.Exile, ZoneType.Stack}) {
            for (final Card c : p.getCardsIn(zone)) {
                if (!c.isFaceDown() && (c.getColor().hasBlue() || c.isLand() && (c.getType().hasStringType("Island") || c.getOracleText().contains("Island") || c.getOracleText().contains("Add {U}")))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static ZoneType zone(final String name) {
        try {
            return ZoneType.smartValueOf(name);
        } catch (final IllegalArgumentException e) {
            return null;
        }
    }

    private static int count(final Player p, final ZoneType zone, final String filter) {
        int count = 0;
        for (final Card c : p.getCardsIn(zone)) {
            count += fits(c, filter) ? 1 : 0;
        }
        return count;
    }

    private static boolean fits(final Card c, final String filter) {
        for (final String part : filter.split("&")) {
            if (!fitsOne(c, part.trim())) {
                return false;
            }
        }
        return true;
    }

    private static boolean fitsOne(final Card c, final String word) {
        if (!word.startsWith("@")) {
            for (final String name : word.split("\\|")) {
                if (c.getName().equals(name)) {
                    return true;
                }
            }
            return false;
        }
        switch (word) {
            case "@any": return true;
            case "@untapped": return c.isUntapped();
            case "@tapped": return c.isTapped();
            case "@sick": return c.isCreature() && c.isSick();
            case "@ready": return c.isCreature() && CombatUtil.canAttack(c);
            case "@left1": case "@left2": case "@left3": case "@left4": //what so much damage kills
                return c.isCreature() && c.getLethalDamage() <= word.charAt(5) - '0';
            case "@small": return c.isCreature() && c.getNetPower() <= 2;
            case "@big": return c.isCreature() && c.getNetPower() >= 5;
            case "@token": return c.isToken();
            case "@legend": return c.getType().isLegendary();
            case "@white": return c.getColor().hasWhite();
            case "@blue": return c.getColor().hasBlue();
            case "@black": return c.getColor().hasBlack();
            case "@red": return c.getColor().hasRed();
            case "@green": return c.getColor().hasGreen();
            default:
                final Keyword keyword = Keyword.smartValueOf(word.substring(1));
                return keyword != Keyword.UNDEFINED ? c.hasKeyword(keyword) : c.getType().hasStringType(word.substring(1));
        }
    }

    static int burden(final Card c) {
        return c.getCounters(CounterType.getType("BURDEN"));
    }

    /** One more burden counter costs life in every turn from now on: how many turns that leaves. */
    private static int ringTurns(final Player ai) {
        int burden = 0;
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            burden = Math.max(burden, c.getName().equals("The One Ring") ? burden(c) : 0);
        }
        return ai.getLife() / (burden + 1);
    }

    /** Ugin, Eye of the Storms gives 3 life in each turn (a player's advice): so much less burns The One Ring. */
    static int lifeEachTurn(final Player ai) {
        return ai.isCardInPlay("Ugin, Eye of the Storms") && ai.canGainLife() ? 3 : 0;
    }

    /** Karn and Mycosynth Lattice: the opponent does nothing any more, so new cards are worth less than the life. */
    private static boolean outlives(final Player ai, final int burden) {
        final Player opponent = ai.getSingleOpponent();
        int clock = 0, biggest = 0, damage = 0;
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (c.isCreature()) {
                clock += forge.ai.ComputerUtilCombat.canAttackNextTurn(c) ? Math.max(0, c.getNetCombatDamage()) : 0;
            } else {
                biggest = Math.max(biggest, c.getCMC()); //Karn makes it a creature
            }
        }
        for (final Card c : opponent.getCreaturesInPlay()) {
            damage += Math.max(0, c.getNetCombatDamage());
        }
        clock += biggest;
        final int turns = clock <= 0 ? 99 : (opponent.getLife() + clock - 1) / clock;
        return ai.getLife() > turns * (Math.max(0, burden + 1 - lifeEachTurn(ai)) + damage);
    }

    /** Whether one more use of The One Ring kills its owner soon, with no fresh one in the hand that would take its place. */
    static boolean ringKills(final Player ai, final int burden) {
        final int through = Rival.has("V") ? KarnWish.throughBridge(ai, ai.getCardsIn(ZoneType.Hand).size() + burden + 1) : 0;
        if (through > 0 && ai.getLife() <= 4 * through) {
            return true; //with so many cards Ensnaring Bridge stops nothing any more
        }
        if (burden <= 0 || !ai.canLoseLife()) {
            return false;
        }
        if (ai.isCardInPlay("Karn, the Great Creator") && ai.getGame().isCardInPlay("Mycosynth Lattice") && ai.getSingleOpponent() != null) {
            return !outlives(ai, burden);
        }
        return ai.getLife() < Brain.number("ring.turns", 2) * (burden + 1 - lifeEachTurn(ai))
                && !ai.getCardsIn(ZoneType.Hand).anyMatch(c -> c.getName().equals("The One Ring"));
    }

    /** The damage of an attack now, when each creature that can block stops the biggest one that is left. */
    static int swing(final Player ai) {
        final List<Integer> power = new ArrayList<>();
        for (final Card c : ai.getCreaturesInPlay()) {
            if (CombatUtil.canAttack(c)) {
                power.add(Math.max(0, c.getNetCombatDamage()));
            }
        }
        power.sort(Comparator.reverseOrder());
        int damage = 0;
        for (int i = count(ai.getSingleOpponent(), ZoneType.Battlefield, "@Creature&@untapped"); i < power.size(); i++) {
            damage += power.get(i);
        }
        return damage;
    }

    // ------------------------------------------------------------------------------------------------------------ steps

    /** How often each step was taken in this turn, so that nothing goes round in circles. */
    private static final Map<Player, Map<String, Integer>> DONE = Collections.synchronizedMap(new Notes<>());
    /** What the next spell with this name says when it asks for a card name. */
    private static final Map<Player, String[]> NAMES = Collections.synchronizedMap(new Notes<>());

    private static String key(final SpellAbility sa) {
        return sa.getHostCard().getName() + " " + (sa.isSpell() ? "spell" : sa.getHostCard().getId() + " " + sa.getDescription());
    }

    private static Map<String, Integer> done(final Player ai) {
        final String turn = "turn " + ai.getGame().getPhaseHandler().getTurn();
        Map<String, Integer> done = DONE.get(ai);
        if (done == null || !done.containsKey(turn)) {
            done = new HashMap<>();
            done.put(turn, 1);
            DONE.put(ai, done);
        }
        return done;
    }

    private static final class Step {
        final SpellAbility sa;
        final Brain.Match match;

        Step(final SpellAbility sa0, final Brain.Match match0) {
            sa = sa0;
            match = match0;
        }
    }

    /** The next step of the plan, or null. */
    static SpellAbility next(final Player ai, final Predicate<SpellAbility> canCast) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        final boolean empty = ai.getGame().getStack().isEmpty();
        final String kind = empty ? "do" : "respond";
        if (!Brain.hasRules(kind)) {
            return null;
        }
        final boolean main = phase.is(PhaseType.MAIN1, ai) || phase.is(PhaseType.MAIN2, ai);
        final List<Step> steps = new ArrayList<>();
        for (final ZoneType zone : new ZoneType[] {ZoneType.Hand, ZoneType.Battlefield, ZoneType.Graveyard, ZoneType.Exile}) {
            for (final Card c : ai.getCardsIn(zone)) {
                if (!Brain.names(kind, c)) {
                    continue;
                }
                for (final SpellAbility sa : c.getAllPossibleAbilities(ai, true)) {
                    if (sa.isLandAbility()) {
                        continue; //which land to play has its own choice
                    }
                    final Brain.Match match = Brain.match(kind, ai, c, sa, empty && !main);
                    if (match.sum > 0) {
                        steps.add(new Step(withOptionalCosts(ai, sa), match));
                    }
                }
            }
        }
        steps.sort(Comparator.comparingInt((Step s) -> s.match.sum).reversed());
        final Map<String, Integer> done = done(ai);
        for (final Step step : steps) {
            final int times = number(step.match.how.get("do.times"), step.sa.isSpell() ? 20 : 1);
            if (done.getOrDefault(key(step.sa), 0) < times && isPossible(ai, step, canCast)) {
                done.merge(key(step.sa), 1, Integer::sum);
                EchoLine.forget();
                final String name = step.match.how.get("do.name");
                if (name != null) {
                    NAMES.put(ai, new String[] {step.sa.getHostCard().getName(), name, step.match.how.getOrDefault("do.target", "")});
                }
                return step.sa;
            }
        }
        return null;
    }

    /** Bargain, kicker and so on, as the original AI wants to pay them. */
    static SpellAbility withOptionalCosts(final Player ai, final SpellAbility sa) {
        sa.setActivatingPlayer(ai);
        if (!sa.isSpell()) {
            return sa;
        }
        List<OptionalCostValue> costs = GameActionUtil.getOptionalCostValues(sa);
        if (!costs.isEmpty()) {
            costs = ai.getController().chooseOptionalCosts(sa, costs);
        }
        return costs.isEmpty() ? sa : GameActionUtil.addOptionalCosts(sa, costs);
    }

    private static int number(final String text, final int otherwise) {
        try {
            return text == null ? otherwise : Integer.parseInt(text);
        } catch (final NumberFormatException e) {
            return otherwise;
        }
    }

    private static boolean isPossible(final Player ai, final Step step, final Predicate<SpellAbility> canCast) {
        final SpellAbility sa = step.sa;
        sa.setActivatingPlayer(ai);
        final String color = step.match.how.get("do.color");
        if (sa.isManaAbility()) {
            if (color != null && sa.getManaPart() != null) {
                sa.getManaPart().setExpressChoice(color);
            }
            return sa.canPlay();
        }
        final String target = step.match.how.get("do.target");
        boolean aims = false, open = false;
        for (SpellAbility part = sa; part != null; part = part.getSubAbility()) {
            if (!part.usesTargeting()) {
                continue;
            }
            if (target == null && !Brain.hasRules("pick.target")) {
                open = true;
                continue;
            }
            final GameObject best = target(ai, sa, part, target);
            if (best == null) {
                open |= target == null;
                if (target != null) {
                    return false;
                }
                continue;
            }
            part.resetTargets();
            part.getTargets().add(best);
            aims = true;
        }
        if (!sa.canPlay() || !canCast.test(sa)) {
            return false;
        }
        //without a target in the plan the original AI finds one
        return !open || !aims && ((PlayerControllerAi) ai.getController()).getAi().canPlaySa(sa) == AiPlayDecision.WillPlay;
    }

    private static GameObject target(final Player ai, final SpellAbility sa, final SpellAbility part, final String target) {
        if ("me".equals(target) || "them".equals(target)) {
            final Player player = target.equals("me") ? ai : ai.getSingleOpponent();
            return part.canTarget(player) ? player : null;
        }
        Card best = null;
        int most = 0;
        final boolean hurts = hurts(part);
        for (final Card c : CardUtil.getValidCardsToTarget(part)) {
            if (hurts && !c.getController().isOpponentOf(ai)) {
                continue; //both players can have the card that the rule names
            }
            final int bonus = target != null ? fits(c, target) ? 1 + worth(c) : 0 : Brain.bonus("pick.target", ai, c, sa);
            if (bonus > most) {
                best = c;
                most = bonus;
            }
        }
        return best;
    }

    private static boolean hurts(final SpellAbility part) {
        if (part.getApi() == null) {
            return false;
        }
        switch (part.getApi()) {
            case Destroy: case DealDamage: case Fight: case GainControl:
                return true;
            case ChangeZone:
                return "Battlefield".equals(part.getParam("Origin"));
            default:
                return false;
        }
    }

    /** Of the cards that a rule names, the most dangerous one. */
    private static int worth(final Card c) {
        return c.isCreature() && c.isInPlay() ? Math.max(0, ComputerUtilCard.evaluateCreature(c)) : 0;
    }

    /** A step that the plan forbids for now. */
    static boolean waits(final Player ai, final SpellAbility sa) {
        return Brain.hasRules("wait") && sa.getHostCard() != null && Brain.bonus("wait", ai, sa.getHostCard(), sa) < 0;
    }

    // ---------------------------------------------------------------------------------------------------------- choices

    /** The name for a spell of the plan that asks for one, or null. A card in the own hand if the spell aims at it. */
    static void names(final Player ai, final String card, final String name, final String target) {
        NAMES.put(ai, new String[] {card, name, target});
    }

    /** The part of a spell that has a target, or null. */
    static SpellAbility targeting(final SpellAbility sa) {
        for (SpellAbility part = sa; part != null; part = part.getSubAbility()) {
            if (part.usesTargeting()) {
                return part;
            }
        }
        return null;
    }

    static String name(final Player ai, final SpellAbility sa) {
        final String[] wanted = NAMES.remove(ai);
        if (wanted == null || sa.getHostCard() == null || !sa.getHostCard().getName().equals(wanted[0])) {
            return null;
        }
        final String[] names = wanted[1].split("\\|");
        if (wanted[2].equals("me")) {
            for (final String name : names) {
                if (ai.getCardsIn(ZoneType.Hand).anyMatch(c -> c.getName().equals(name))) {
                    return name;
                }
            }
        }
        return names[0];
    }

    /** Whether another land in the hand is better for this turn, or the plan never plays this one now. */
    static boolean keepsLand(final Player ai, final Card land) {
        final int own = Brain.bonus("land", ai, land);
        if (own <= NEVER) {
            return true;
        }
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (c.isLand() && !c.equals(land) && Brain.bonus("land", ai, c) > own) {
                return true;
            }
        }
        return false;
    }

    /** The one with the most points; null if no rule is for one of them. */
    static Card best(final String kind, final Player ai, final SpellAbility sa, final Iterable<Card> options) {
        if (!Brain.hasRules(kind)) {
            return null;
        }
        Card best = null;
        int most = 0;
        for (final Card c : options) {
            final int bonus = Brain.bonus(kind, ai, c, sa);
            if (bonus > most) {
                best = c;
                most = bonus;
            }
        }
        return best;
    }

    /** So many cards, those with the most points first; null if the rules make no difference. */
    static CardCollection best(final String kind, final Player ai, final SpellAbility sa, final Iterable<Card> options, final int amount) {
        if (amount <= 0 || !Brain.hasRules(kind)) {
            return null;
        }
        final Map<Card, Integer> points = new HashMap<>();
        final List<Card> sorted = new ArrayList<>();
        for (final Card c : options) {
            points.put(c, Brain.bonus(kind, ai, c, sa));
            sorted.add(c);
        }
        if (sorted.size() <= amount || points.values().stream().distinct().count() < 2) {
            return null;
        }
        //the same points: the one that is worth less
        sorted.sort(Comparator.comparingInt((Card c) -> -points.get(c)).thenComparingInt(c -> c.isCreature() ? ComputerUtilCard.evaluateCreature(c) : 0));
        return new CardCollection(sorted.subList(0, amount));
    }

    /** What can be sacrificed as a cost: only the best ones, and without what the plan never gives. */
    static CardCollection sacrifices(final Player ai, final SpellAbility sa, final CardCollection options, final int amount) {
        if (!Brain.hasRules("pick.sacrifice")) {
            return options;
        }
        final CardCollection allowed = new CardCollection();
        for (final Card c : options) {
            if (Brain.bonus("pick.sacrifice", ai, c, sa) > NEVER) {
                allowed.add(c);
            }
        }
        final CardCollection best = best("pick.sacrifice", ai, sa, allowed, amount);
        return best == null ? allowed : best;
    }

    /** The card to dredge back; null if the rules say nothing about them. */
    static ReplacementEffect dredge(final Player ai, final List<ReplacementEffect> options) {
        ReplacementEffect best = null;
        int most = 0;
        for (final ReplacementEffect effect : options) {
            final int bonus = effect.isKeyword(Keyword.DREDGE) && effect.getHostCard() != null ? Brain.bonus("pick.dredge", ai, effect.getHostCard()) : 0;
            if (bonus > most) {
                best = effect;
                most = bonus;
            }
        }
        return best;
    }

    /** Whether to dredge at all; null if the rules say nothing. */
    static Boolean dredges(final Player ai, final ReplacementEffect effect) {
        if (!effect.isKeyword(Keyword.DREDGE) || effect.getHostCard() == null) {
            return null;
        }
        final int bonus = Brain.bonus("pick.dredge", ai, effect.getHostCard());
        return bonus == 0 ? null : bonus > 0;
    }
}
