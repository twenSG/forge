package forge.ai.rival;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

import forge.card.MagicColor;
import forge.game.keyword.Keyword;
import forge.game.card.CounterEnumType;
import forge.game.card.Card;
import forge.game.card.CardCollectionView;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * The EPIC Storm: {@link StormTurn} looks for the best line of this turn, and this class plays it step by step. It looks again
 * after each step, so nothing has to go as planned. Below the chance storm.go it waits, and keeps what makes the storm.
 */
final class StormPlan {
    private static final List<String> TYPES = Arrays.asList("Plains", "Island", "Swamp", "Mountain", "Forest");
    private static final Set<StormTurn.Kind> KEPT = new HashSet<>(Arrays.asList(StormTurn.Kind.LED, StormTurn.Kind.PETAL, StormTurn.Kind.CHROME, StormTurn.Kind.RITUAL, StormTurn.Kind.RITE,
            StormTurn.Kind.CABAL, StormTurn.Kind.GUIDE, StormTurn.Kind.SEETHING, StormTurn.Kind.ECHO, StormTurn.Kind.WISH, StormTurn.Kind.GAMBLE, StormTurn.Kind.BESEECH, StormTurn.Kind.INFERNAL, StormTurn.Kind.TENDRILS, StormTurn.Kind.EMPTY, StormTurn.Kind.NAUSEAM, StormTurn.Kind.FLAMES));

    /** What a player of this deck is about to do. */
    private static final class Mind {
        int turn = -1;
        java.lang.ref.WeakReference<forge.game.Game> game;
        boolean going;
        String target, imprint, key;
        int cracks;
        String color;
        StormTurn.Line line;
        final Set<String> failed = new HashSet<>();
    }

    private static final Map<Player, Mind> MINDS = Collections.synchronizedMap(new Notes<>());

    private StormPlan() {
    }

    private static Mind mind(final Player ai) {
        final int turn = ai.getGame().getPhaseHandler().getTurn();
        Mind mind = MINDS.get(ai);
        if (mind == null || mind.turn != turn || mind.game.get() != ai.getGame()) { //players of two games can be equal
            mind = new Mind();
            mind.turn = turn;
            mind.game = new java.lang.ref.WeakReference<>(ai.getGame());
            MINDS.remove(ai); //else the key stays the equal player of an old game, and the entry goes away with that
            MINDS.put(ai, mind);
        }
        return mind;
    }

    static boolean isDeck(final Player ai) {
        int diamonds = 0, tendrils = 0, engines = 0, rituals = 0, tutors = 0;
        for (final Card c : ai.getAllCards()) {
            diamonds += c.getName().equals("Lion's Eye Diamond") ? 1 : 0;
            tendrils += c.getName().equals("Tendrils of Agony") ? 1 : 0;
            engines += c.getName().equals("Echo of Eons") ? 1 : 0;
            rituals += c.getName().equals("Dark Ritual") ? 1 : 0;
            tutors += c.getName().equals("Infernal Tutor") ? 1 : 0;
        }
        return diamonds >= 3 && tendrils >= 1 && (engines >= 1 || rituals >= 3 && tutors >= 3 && Brain.number("storm.black", 1) > 0);
    }

    // ------------------------------------------------------------------------------------------------------- the position

    private static int colors(final Card c) {
        int mask = 0;
        for (int i = 0; i < 5; i++) {
            final String color = MagicColor.toShortString(MagicColor.WUBRG[i]);
            for (final SpellAbility sa : c.getManaAbilities()) {
                if (sa.canProduce(color) && (sa.getPayCosts() == null || !sa.getPayCosts().hasManaCost())) {
                    mask |= 1 << i;
                }
            }
        }
        if (mask == 0) {
            for (final SpellAbility sa : c.getSpellAbilities()) {
                if (Timing.isFetch(sa)) {
                    for (int i = 0; i < 5; i++) {
                        mask |= sa.getParamOrDefault("ChangeType", "").contains(TYPES.get(i)) ? 1 << i : 0;
                    }
                }
            }
        }
        return mask == 0 ? StormTurn.C : mask;
    }

    private static boolean makesMana(final Card c) {
        return c.getManaAbilities().stream().anyMatch(sa -> sa.getPayCosts() == null || !sa.getPayCosts().hasManaCost()) || c.getSpellAbilities().anyMatch(Timing::isFetch);
    }

    private static int amount(final Card c) {
        return c.getName().equals("Ancient Tomb") || c.getName().equals("City of Traitors") ? 2 : 1;
    }

    private static StormTurn.Type type(final Card c, final Set<String> failed) {
        final StormTurn.Kind known = failed.contains(c.getName()) ? StormTurn.Kind.OTHER : StormTurn.kind(c.getName());
        int colors = 0;
        for (int i = 0; i < 5; i++) {
            colors |= c.getColor().hasAnyColor(MagicColor.WUBRG[i]) ? 1 << i : 0;
        }
        if (c.isLand()) {
            final boolean tapped = c.getReplacementEffects().anyMatch(r -> "Card.Self".equals(r.getParam("ValidCard")) && "Battlefield".equals(r.getParam("Destination")));
            return new StormTurn.Type(c.getName(), StormTurn.Kind.LAND, 0, colors(c), tapped || !makesMana(c) ? -1 : amount(c), 0, 0);
        }
        if (known != null) {
            final StormTurn.Type type = new StormTurn.Type(c.getName(), known, colors, 0, 0, 0, 0);
            type.cost = c.getCMC();
            return type;
        }
        final int symbols = c.getManaCost() == null || c.getManaCost().isNoCost() ? 9 : c.getCMC() - c.getManaCost().getGenericCost();
        final SpellAbility sa = c.getFirstSpellAbility();
        final boolean discard = c.getName().equals("Thoughtseize") || c.getName().equals("Duress");
        final StormTurn.Type type;
        final boolean draws = StormTurn.DRAWS.contains(c.getName()) && Brain.number("storm.cantrips", 1) > 0;
        if (symbols <= 1 && c.getCMC() <= 2 && sa != null && Integer.bitCount(colors) <= 1 && (discard || draws || !sa.usesTargeting() && (c.isPermanent() || c.getName().equals("Veil of Summer") || c.getName().equals("Silence")))) {
            type = new StormTurn.Type(c.getName(), StormTurn.Kind.FILL, colors, 0, 0, c.getManaCost().getGenericCost(), symbols == 0 ? 0 : colors);
            type.draws = draws;
        } else {
            type = new StormTurn.Type(c.getName(), StormTurn.Kind.OTHER, colors, 0, 0, 0, 0);
        }
        type.cost = c.getCMC();
        return type;
    }

    private static List<StormTurn.Type> types(final Player ai, final Set<String> failed) {
        final Map<String, StormTurn.Type> result = new TreeMap<>();
        for (final ZoneType zone : new ZoneType[] {ZoneType.Hand, ZoneType.Library, ZoneType.Graveyard, ZoneType.Sideboard}) {
            for (final Card c : ai.getCardsIn(zone)) {
                if (!result.containsKey(c.getName())) {
                    result.put(c.getName(), type(c, failed));
                }
            }
        }
        result.put(StormTurn.UNKNOWN, new StormTurn.Type(StormTurn.UNKNOWN, StormTurn.Kind.OTHER, 0, 0, 0, 0, 0));
        return new ArrayList<>(result.values());
    }

    private static StormTurn.State state(final Player ai, final List<StormTurn.Type> types) {
        final StormTurn.State s = new StormTurn.State(types.size());
        final Map<String, Integer> ids = new HashMap<>();
        for (int i = 0; i < types.size(); i++) {
            ids.put(types.get(i).name, i);
        }
        count(ai.getCardsIn(ZoneType.Hand), s.hand, ids);
        count(ai.getCardsIn(ZoneType.Graveyard), s.grave, ids);
        count(ai.getCardsIn(ZoneType.Library), s.library, ids);
        count(ai.getCardsIn(ZoneType.Sideboard), s.side, ids);
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            final StormTurn.Kind kind = StormTurn.kind(c.getName());
            if (kind == StormTurn.Kind.LED && c.isUntapped()) {
                s.leds++;
            } else if (kind == StormTurn.Kind.PETAL && c.isUntapped()) {
                s.petals++;
            } else if (kind == StormTurn.Kind.OPAL) {
                s.opalInPlay = true;
                s.opals += c.isUntapped() ? 1 : 0;
            } else if (kind == StormTurn.Kind.CLAW && c.isUntapped() && c.getCounters(CounterEnumType.WISH) > 0) {
                s.claws++;
            } else {
                s.otherArtifacts += c.isArtifact() ? 1 : 0;
                if (c.isUntapped() && !(c.isCreature() && c.isSick()) && makesMana(c) && !(kind == StormTurn.Kind.CHROME && c.getImprintedCards().isEmpty())) {
                    s.taps[colors(c)] += amount(c);
                }
            }
        }
        for (int i = 0; i < 5; i++) {
            s.pool[i] = ai.getManaPool().getAmountOfColor(MagicColor.WUBRG[i]);
        }
        s.pool[5] = Math.max(0, ai.getManaPool().totalMana() - Arrays.stream(s.pool).sum());
        s.storm = ai.getGame().getStack().getSpellsCastThisTurn().size();
        s.life = ai.getSingleOpponent().getLife();
        s.own = ai.getLife();
        s.land = ai.getLandsPlayedThisTurn() == 0;
        for (final Card c : ai.getCardsIn(ZoneType.Graveyard)) {
            final Integer id = ids.get(c.getName());
            if (id != null && c.isInstantOrSorcery() && !c.getName().equals("Past in Flames") && !c.getName().equals("Echo of Eons") && c.hasKeyword(Keyword.FLASHBACK)) {
                s.flash = s.flash == null ? new int[types.size()] : s.flash;
                s.flash[id]++;
            }
        }
        for (final SpellAbility sa : ai.getGame().getStack().getSpellsCastThisTurn()) {
            if (ai.equals(sa.getActivatingPlayer()) && sa.getHostCard() != null) {
                s.will |= sa.getHostCard().getName().equals("Gaea's Will");
                s.safe |= StormTurn.SAFE.contains(sa.getHostCard().getName());
            }
        }
        return s;
    }

    private static void count(final CardCollectionView cards, final int[] into, final Map<String, Integer> ids) {
        for (final Card c : cards) {
            final Integer id = ids.get(c.getName());
            if (id != null) {
                into[id]++;
            }
        }
    }

    private static StormTurn.Line line(final Player ai, final Mind mind) {
        final List<StormTurn.Type> types = types(ai, mind.failed);
        final StormTurn.State state = state(ai, types);
        final String key = state.key() + state.life + mind.failed;
        if (!key.equals(mind.key)) {
            final long until = System.currentTimeMillis() + Brain.number("storm.ms", 1500);
            final StormTurn search = new StormTurn(types, key.hashCode(), Brain.number("storm.samples", 36), Brain.number("storm.nodes", 1500), Brain.number("storm.after", 15) / 100.0, until);
            search.goblin = (ai.getGame().getPhaseHandler().getTurn() <= 6 ? Brain.number("storm.goblin", 40) : Brain.number("storm.goblin.late", 20)) / 1000.0;
            search.counter = Plans.looksBlue(ai.getSingleOpponent()) ? Brain.number("storm.counter", 20) / 100.0 : 0;
            search.drain = isLast(ai) ? Brain.number("storm.drain", 8) / 1000.0 : 0;
            search.chains = Brain.number("storm.chains", 1) > 0;
            mind.line = search.best(state);
            mind.key = key;
        }
        return mind.line;
    }

    /** The next attack kills: there is nothing to wait for. */
    private static boolean isLast(final Player ai) {
        int damage = 0;
        for (final Card c : ai.getSingleOpponent().getCreaturesInPlay()) {
            damage += Math.max(0, c.getNetCombatDamage());
        }
        return damage >= ai.getLife();
    }

    /** From which chance on it goes. */
    private static double from(final Player ai, final Mind mind) {
        if (mind.going) {
            return 0.02;
        }
        if (isLast(ai)) {
            return Brain.number("storm.last", 3) / 100.0;
        }
        if (Rival.isInDanger(ai)) {
            return Brain.number("storm.danger", 15) / 100.0;
        }
        final int turn = (ai.getGame().getPhaseHandler().getTurn() + 1) / 2;
        return Math.max(Brain.number("storm.least", 25), Brain.number("storm.go", 40) - Brain.number("storm.hurry", 3) * Math.max(0, turn - 2)) / 100.0;
    }

    // ------------------------------------------------------------------------------------------------------- playing it

    private static boolean isMyMain(final Player ai) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        return ai.getGame().getStack().isEmpty() && (phase.is(PhaseType.MAIN1, ai) || phase.is(PhaseType.MAIN2, ai)) && ai.getSingleOpponent() != null;
    }

    static SpellAbility next(final Player ai, final Predicate<SpellAbility> canCast) {
        if (!isMyMain(ai) || !isDeck(ai)) {
            return null;
        }
        final Mind mind = mind(ai);
        for (int tries = 0; tries < 4; tries++) {
            final StormTurn.Line line = line(ai, mind);
            if (line == null || line.steps.isEmpty() || line.value < from(ai, mind)) {
                return null;
            }
            final StormTurn.Step step = line.steps.get(0);
            final SpellAbility sa = find(ai, step, canCast);
            if (sa == null) {
                mind.failed.add(step.card);
                continue;
            }
            RivalLog.time("storm " + Math.round(100 * line.value) + " % " + line.steps, sa.getHostCard());
            mind.going = true;
            mind.target = null;
            mind.imprint = null;
            mind.cracks = 0;
            if (step.choice != null && (step.act.equals("cast") || step.act.equals("claw"))) {
                final String[] parts = step.choice.split("\\|", -1);
                if (parts.length == 3) {
                    mind.target = parts[0];
                    mind.cracks = Integer.parseInt(parts[1]);
                    mind.color = parts[2];
                } else {
                    mind.imprint = step.choice;
                }
            }
            return sa;
        }
        return null;
    }

    private static SpellAbility find(final Player ai, final StormTurn.Step step, final Predicate<SpellAbility> canCast) {
        //a fetch land is cracked before its mana is needed
        for (final Card c : ai.getLandsInPlay()) {
            for (final SpellAbility sa : c.getSpellAbilities()) {
                if (Timing.isFetch(sa) && ai.getLife() > 1) {
                    sa.setActivatingPlayer(ai);
                    if (sa.canPlay() && canCast.test(sa)) {
                        return sa;
                    }
                }
            }
        }
        final ZoneType zone = step.act.equals("crack") || step.act.equals("claw") ? ZoneType.Battlefield : step.graveyard ? ZoneType.Graveyard : ZoneType.Hand;
        for (final Card c : ai.getCardsIn(zone)) {
            if (!c.getName().equals(step.card)) {
                continue;
            }
            if (step.act.equals("claw")) {
                for (final SpellAbility sa : c.getSpellAbilities()) {
                    if (sa.isActivatedAbility() && !sa.isManaAbility()) {
                        sa.setActivatingPlayer(ai);
                        if (sa.canPlay() && canCast.test(sa)) {
                            return sa;
                        }
                    }
                }
                continue;
            }
            if (step.act.equals("crack") || step.act.equals("tap")) {
                for (final SpellAbility sa : c.getManaAbilities()) {
                    sa.setActivatingPlayer(ai);
                    if (sa.canPlay()) {
                        if (step.choice != null) {
                            sa.getManaPart().setExpressChoice(step.choice);
                        }
                        return sa;
                    }
                }
                continue;
            }
            for (final SpellAbility one : c.getAllPossibleAbilities(ai, true)) {
                if (step.act.equals("land") ? !one.isLandAbility() : !one.isSpell()) {
                    continue;
                }
                final SpellAbility sa = step.act.equals("land") ? one : Plans.withOptionalCosts(ai, one);
                sa.setActivatingPlayer(ai);
                if (step.act.equals("land")) {
                    if (sa.canPlay()) {
                        return sa;
                    }
                    continue;
                }
                if (sa.usesTargeting()) {
                    sa.resetTargets();
                    if (!sa.canTarget(ai.getSingleOpponent())) {
                        continue;
                    }
                    sa.getTargets().add(ai.getSingleOpponent());
                }
                if (sa.canPlay() && canCast.test(sa)) {
                    return sa;
                }
            }
        }
        return null;
    }

    /** The own spell that looks for a card is on the stack: the Diamonds, if the line says so. */
    static SpellAbility respond(final Player ai, final SpellAbility top) {
        if (!isDeck(ai) || top.getHostCard() == null) {
            return null;
        }
        final Mind mind = mind(ai);
        if (mind.cracks <= 0 || mind.target == null) {
            return null;
        }
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (c.getName().equals("Lion's Eye Diamond") && c.isUntapped()) {
                for (final SpellAbility sa : c.getManaAbilities()) {
                    sa.setActivatingPlayer(ai);
                    if (sa.canPlay()) {
                        sa.getManaPart().setExpressChoice(mind.color);
                        mind.cracks--;
                        return sa;
                    }
                }
            }
        }
        return null;
    }

    static Card search(final Player ai, final CardCollectionView options) {
        if (!isDeck(ai)) {
            return null;
        }
        final Mind mind = mind(ai);
        for (final Card c : options) {
            if (c.getName().equals(mind.target)) {
                mind.target = null;
                return c;
            }
        }
        return null;
    }

    /** The card of the hand that Infernal Tutor doubles. */
    static Card reveals(final Player ai, final CardCollectionView valid) {
        final String wanted = isDeck(ai) ? mind(ai).target : null;
        for (final Card c : valid) {
            if (wanted != null && c.getName().equals(wanted)) {
                return c;
            }
        }
        return null;
    }

    /** What Chrome Mox gets; null for no opinion. */
    static Card imprint(final Player ai, final CardCollectionView options) {
        final String wanted = isDeck(ai) ? mind(ai).imprint : null;
        for (final Card c : options) {
            if (wanted != null && c.getName().equals(wanted)) {
                return c;
            }
        }
        return null;
    }

    static boolean imprintsNothing(final Player ai) {
        return isDeck(ai) && "".equals(mind(ai).imprint);
    }

    /** Whether another land fits the line better. */
    static boolean keepsLand(final Player ai, final Card land) {
        if (!isMyMain(ai) || !isDeck(ai)) {
            return false;
        }
        final Mind mind = mind(ai);
        final StormTurn.Line line = line(ai, mind);
        if (line == null || line.value < from(ai, mind)) {
            return false;
        }
        for (final StormTurn.Step step : line.steps) {
            if (step.act.equals("land")) {
                return !step.card.equals(land.getName()) && ai.getCardsIn(ZoneType.Hand).anyMatch(c -> c.getName().equals(step.card));
            }
        }
        return false;
    }

    /** Ad Nauseam: one more card, while the next one cannot kill and the hand does not win yet. */
    static boolean another(final Player ai) {
        int most = 0;
        for (final Card c : ai.getAllCards()) { //the own deck list, not the order of the library
            most = Math.max(most, c.isInZone(ZoneType.Library) ? c.getCMC() : 0);
        }
        if (ai.getLife() <= most) {
            return false;
        }
        if (ai.getLife() > 10 || !isMyMain0(ai)) {
            return true;
        }
        final Mind mind = mind(ai);
        final StormTurn.Line line = line(ai, mind);
        return line == null || line.value < 0.99;
    }

    private static boolean isMyMain0(final Player ai) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        return (phase.is(PhaseType.MAIN1, ai) || phase.is(PhaseType.MAIN2, ai)) && ai.getSingleOpponent() != null;
    }

    /** What makes the storm stays in the hand until its turn. */
    static boolean waits(final Player ai, final SpellAbility sa) {
        final Card c = sa.getHostCard();
        if (c != null && c.isInPlay() && sa.isActivatedAbility() && !sa.isManaAbility() && StormTurn.kind(c.getName()) == StormTurn.Kind.CLAW && isDeck(ai)) {
            return true; //the opponent gets it, so only in the turn that wins
        }
        final StormTurn.Kind kind = c == null || !sa.isSpell() || !c.isInZone(ZoneType.Hand) ? null : StormTurn.kind(c.getName());
        if (kind == null || !isDeck(ai)) {
            return false;
        }
        if (kind == StormTurn.Kind.OPAL) {
            return ai.isCardInPlay("Mox Opal");
        }
        final boolean full = ai.getCardsIn(ZoneType.Hand).size() > ai.getMaxHandSize() && ai.getGame().getPhaseHandler().is(PhaseType.MAIN2, ai);
        return KEPT.contains(kind) && !(full && (kind == StormTurn.Kind.LED || kind == StormTurn.Kind.CHROME || kind == StormTurn.Kind.PETAL));
    }
}
