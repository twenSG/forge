package forge.ai.rival;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Predicate;

import forge.card.MagicColor;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardCollectionView;
import forge.game.card.CardLists;
import forge.game.card.CounterEnumType;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;

/**
 * Welder Cam: Sewer-veillance Cam untaps Goblin Welder when it enters and when it leaves. So the Welder swaps the Cam for
 * another artifact and back, again and again, and what that artifact does when it enters or leaves happens each time:
 * Legion Extruder shoots, Phyrexian Dragon Engine and Chromatic Star draw until it is found, Chaos Defiler destroys.
 * With Agatha's Soul Cauldron and a Welder from the graveyard, another creature with a +1/+1 counter does the same.
 * With Emry, Lurker of the Loch, the Cam comes back for one mana, and Lion's Eye Diamond gives three each round: mana without
 * end, for the Cam to draw cards, or for Pyrite Spellbomb.
 * Kappa Cannoneer grows with each artifact that enters and cannot be blocked: the other way to win.
 */
final class WelderLoop {
    private static final String WELDER = "Goblin Welder", CAM = "Sewer-veillance Cam", ENGINEER = "Goblin Engineer", OPAL = "Mox Opal", BOARD = "Skateboard", CAULDRON = "Agatha's Soul Cauldron";
    private static final String KAPPA = "Kappa Cannoneer", LED = "Lion's Eye Diamond", BOMB = "Pyrite Spellbomb", DRAGON = "Phyrexian Dragon Engine";
    private static final int MOST_STEPS = 400, LIBRARY_TO_KEEP = 5;

    /** What an artifact does each time that it enters or leaves. */
    private enum Role { SHOOTS, DRAWS, DESTROYS, OTHER }

    private static final Predicate<Card> SHOOTS = c -> role(c) == Role.SHOOTS, DRAWS = c -> role(c) == Role.DRAWS, DESTROYS = c -> role(c) == Role.DESTROYS;

    private static Role role(final Card c) {
        if (!c.isArtifact()) {
            return Role.OTHER;
        }
        for (final Trigger t : c.getTriggers()) {
            if (t.getMode() != TriggerType.ChangesZone || !t.getParamOrDefault("ValidCard", "").startsWith("Card.Self") || t.getMapParams().toString().contains("wasCast")) {
                continue;
            }
            for (SpellAbility part = t.ensureAbility(); part != null; part = part.getSubAbility()) {
                if (part.getApi() == ApiType.DealDamage && part.usesTargeting() && part.getParam("ValidTgts").matches("Any|Player|Opponent")) {
                    return Role.SHOOTS;
                }
                if (part.getApi() == ApiType.Draw && !part.usesTargeting()) {
                    return Role.DRAWS;
                }
                if (part.getApi() == ApiType.Destroy && part.usesTargeting()) {
                    return Role.DESTROYS;
                }
            }
        }
        return c.getName().equals("Chaos Defiler") ? Role.DESTROYS : Role.OTHER;
    }

    /** The turn and the number of steps in it, so that no loop goes on forever. */
    private static final Map<Player, int[]> STEPS = java.util.Collections.synchronizedMap(new WeakHashMap<>());

    private WelderLoop() {
    }

    static boolean isDeck(final Player ai) {
        boolean welder = false, cam = false;
        for (final Card c : ai.getAllCards()) {
            welder |= c.getName().equals(WELDER);
            cam |= c.getName().equals(CAM);
        }
        return welder && cam;
    }

    private static Card named(final CardCollectionView cards, final String name) {
        for (final Card c : cards) {
            if (c.getName().equals(name)) {
                return c;
            }
        }
        return null;
    }

    /** The cheapest one: it is also the easiest to replace. The Dragon Engine draws the most. */
    private static Card oneOf(final CardCollectionView cards, final Predicate<Card> wanted) {
        Card best = null;
        for (final Card c : cards) {
            if (wanted.test(c) && (best == null || c.getName().equals(DRAGON) || !best.getName().equals(DRAGON) && c.getCMC() < best.getCMC())) {
                best = c;
            }
        }
        return best;
    }

    private static CardCollectionView in(final Player ai, final ZoneType zone) {
        return ai.getCardsIn(zone);
    }

    /** The next step in an own main phase, or null. */
    static SpellAbility next(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        if (!ai.getGame().getStack().isEmpty() || !phase.is(PhaseType.MAIN1, ai) && !phase.is(PhaseType.MAIN2, ai)) {
            return null;
        }
        Card welder = readyWelder(ai);
        if (welder == null) {
            final SpellAbility brew = brew(ai, choices, canCast);
            if (brew != null) {
                return brew;
            }
        }
        if (oneOf(in(ai, ZoneType.Battlefield), SHOOTS) == null && oneOf(in(ai, ZoneType.Graveyard), SHOOTS) == null && !growsKappa(ai)) {
            final SpellAbility step = diamonds(ai, welder, choices, canCast);
            if (step != null) {
                return step;
            }
        }
        if (welder != null) {
            final SpellAbility step = loop(ai, welder, choices, canCast);
            if (step != null) {
                return step;
            }
        }
        final SpellAbility piece = deploy(ai, welder, choices, canCast);
        return piece != null ? piece : beatdown(ai, welder, choices, canCast);
    }

    /** Kappa Cannoneer attacks: an artifact first, so that nothing can block it. */
    private static SpellAbility beatdown(final Player ai, final Card welder, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final CardCollectionView table = in(ai, ZoneType.Battlefield);
        final Card kappa = named(table, KAPPA);
        if (kappa == null) {
            return cast(ai, named(in(ai, ZoneType.Hand), KAPPA), choices, canCast);
        }
        if (!ai.getGame().getPhaseHandler().is(PhaseType.MAIN1) || kappa.isSick() || kappa.isTapped() || kappa.getCounters(CounterEnumType.P1P1) > 0 && ai.getWeakestOpponent().getCreaturesInPlay().isEmpty()) {
            return null;
        }
        final Card artifact = cheapest(CardLists.filter(in(ai, ZoneType.Hand), Card::isArtifact));
        final SpellAbility cast = cast(ai, artifact, choices, canCast);
        if (cast != null) {
            return cast;
        }
        final Card out = spare(ai), back = cheapest(CardLists.filter(in(ai, ZoneType.Graveyard), Card::isArtifact));
        return welder == null || out == null || back == null || !count(ai) ? null : weld(ai, welder, out, back, choices, canCast);
    }

    /** Goblin Welder, or a creature that has its ability from Agatha's Soul Cauldron. */
    private static boolean welds(final Card c) {
        return c.isCreature() && c.getSpellAbilities().anyMatch(WelderLoop::isWeld);
    }

    private static Card readyWelder(final Player ai) {
        for (final Card c : ai.getCreaturesInPlay()) {
            if (c.isUntapped() && !c.isSick() && welds(c)) {
                return c;
            }
        }
        return null;
    }

    //---- the loop

    private static SpellAbility loop(final Player ai, final Card welder, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final CardCollectionView table = in(ai, ZoneType.Battlefield), yard = in(ai, ZoneType.Graveyard);
        final Card camOnTable = named(table, CAM), camInYard = named(yard, CAM);
        if (camOnTable == null && camInYard == null) {
            return null;
        }
        final Card shooterInHand = oneOf(in(ai, ZoneType.Hand), SHOOTS);
        final boolean shoots = oneOf(table, SHOOTS) != null || oneOf(yard, SHOOTS) != null;
        if (!shoots && shooterInHand != null) {
            final SpellAbility cast = cast(ai, shooterInHand, choices, canCast);
            if (cast != null) {
                return cast; //it shoots once now, and the loop does the rest
            }
        }
        Predicate<Card> partners = SHOOTS;
        if (!shoots) {
            final boolean mana = shooterInHand != null && (named(table, OPAL) != null || named(yard, OPAL) != null)
                    && CardLists.count(table, Card::isArtifact) >= 3;
            final boolean dragon = named(yard, DRAGON) != null || named(table, DRAGON) != null;
            if (growsKappa(ai)) {
                partners = c -> c.isArtifact() && !c.getName().equals(CAM) && !c.getName().equals(KAPPA);
            } else if (mana) {
                final SpellAbility tap = tap(ai, named(table, OPAL));
                if (tap != null) {
                    return tap;
                }
                partners = c -> c.getName().equals(OPAL);
            } else if (shooterInHand != null && dragon) {
                partners = c -> c.getName().equals(DRAGON); //it discards the shooter, and then the Welder can take that
            } else if (shooterInHand == null && in(ai, ZoneType.Library).size() > LIBRARY_TO_KEEP && oneOf(in(ai, ZoneType.Library), SHOOTS) != null
                    && (oneOf(table, DRAWS) != null || oneOf(yard, DRAWS) != null)) {
                partners = DRAWS;
            } else if (ai.getOpponents().anyMatch(o -> o.getCardsIn(ZoneType.Battlefield).anyMatch(c -> !c.isLand() && c.canBeDestroyed()))) {
                partners = DESTROYS;
            } else {
                return null;
            }
        }
        final Card partnerOnTable = oneOf(table, partners), partnerInYard = oneOf(yard, partners);
        Card out = null, back = null;
        if (camOnTable != null && partnerInYard != null) {
            out = camOnTable;
            back = partnerInYard;
        } else if (camInYard != null && partnerOnTable != null) {
            out = partnerOnTable;
            back = camInYard;
        } else if (camInYard != null && partnerInYard != null) {
            final SpellAbility again = castAgain(ai, camInYard, choices, canCast);
            if (again != null) {
                return again;
            }
            out = spare(ai); //any other artifact brings the Cam back
            back = camInYard;
        } else if (camOnTable != null && partnerOnTable != null) {
            out = camOnTable; //through any other artifact card
            back = cheapest(CardLists.filter(yard, c -> c.isArtifact() && !c.equals(camOnTable)));
        }
        return out == null || back == null || !count(ai) ? null : weld(ai, welder, out, back, choices, canCast);
    }

    //---- Emry and Lion's Eye Diamond

    private static final int MANA_TO_DRAW = 6, CARDS_TO_KEEP = 6;

    /** "You may cast that card this turn", for an artifact in the graveyard. */
    private static boolean isRecast(final SpellAbility sa) {
        return sa.getApi() == ApiType.Effect && sa.isActivatedAbility() && "Artifact.YouOwn".equals(sa.getParam("ValidTgts")) && "Graveyard".equals(sa.getParam("TgtZone"));
    }

    private static boolean recasts(final Card c) {
        return c.isCreature() && c.getSpellAbilities().anyMatch(WelderLoop::isRecast);
    }

    private static SpellAbility diamonds(final Player ai, final Card welder, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final CardCollectionView table = in(ai, ZoneType.Battlefield), yard = in(ai, ZoneType.Graveyard), hand = in(ai, ZoneType.Hand), library = in(ai, ZoneType.Library);
        final Card cam = named(table, CAM), deadCam = named(yard, CAM), led = named(table, LED), deadLed = named(yard, LED);
        final boolean bomb = named(table, BOMB) != null || named(yard, BOMB) != null;
        if (cam == null && deadCam == null || led == null && deadLed == null || !ai.getCreaturesInPlay().anyMatch(c -> !c.isSick() && welds(c))
                || !bomb && named(hand, BOMB) == null && oneOf(hand, SHOOTS) == null && (library.size() <= CARDS_TO_KEEP || named(library, BOMB) == null && oneOf(library, SHOOTS) == null)) {
            return null;
        }
        Card emry = null;
        for (final Card c : ai.getCreaturesInPlay()) {
            emry = !c.isSick() && recasts(c) && (emry == null || emry.isTapped()) ? c : emry;
        }
        if (emry == null || !count(ai)) {
            return null;
        }
        final int blue = ai.getManaPool().getAmountOfColor(MagicColor.BLUE), red = ai.getManaPool().getAmountOfColor(MagicColor.RED);
        if (deadCam != null) { //already allowed to cast it
            for (final SpellAbility sa : choices) {
                if (sa.isSpell() && deadCam.equals(sa.getHostCard())) {
                    sa.setActivatingPlayer(ai);
                    if (sa.canPlay()) {
                        return canCast.test(sa) ? sa : led == null ? null : crack(ai, led, "U");
                    }
                }
            }
        }
        final Player opponent = ai.getWeakestOpponent();
        final int shots = (opponent.getLife() + 1) / 2;
        final boolean fires = bomb && red >= shots && blue >= shots;
        if (fires && named(table, BOMB) != null) {
            for (final SpellAbility sa : choices) {
                if (named(table, BOMB).equals(sa.getHostCard()) && sa.getApi() == ApiType.DealDamage) {
                    sa.setActivatingPlayer(ai);
                    sa.resetTargets();
                    if (sa.canPlay() && sa.canTarget(opponent)) {
                        sa.getTargets().add(opponent);
                        if (canCast.test(sa)) {
                            return sa;
                        }
                        sa.resetTargets();
                    }
                }
            }
            return null;
        }
        if (led != null && !fires && !emry.isTapped()) {
            return crack(ai, led, blue > 0 && bomb && red < shots ? "R" : "U");
        }
        if (cam != null && welder != null) {
            if (fires) {
                return weld(ai, welder, cam, named(yard, BOMB), choices, canCast);
            }
            if (!bomb && oneOf(hand, SHOOTS) == null && named(hand, BOMB) == null && blue >= MANA_TO_DRAW && library.size() > CARDS_TO_KEEP) {
                for (final SpellAbility sa : choices) {
                    if (cam.equals(sa.getHostCard()) && sa.getApi() == ApiType.Draw) {
                        sa.setActivatingPlayer(ai);
                        if (sa.canPlay() && canCast.test(sa)) {
                            return sa;
                        }
                    }
                }
            }
            return deadLed == null ? null : weld(ai, welder, cam, deadLed, choices, canCast);
        }
        return deadCam != null && !emry.isTapped() && (blue > 0 || led != null) ? recast(ai, emry, deadCam, choices, canCast) : null;
    }

    /** Emry brings the Cam back for blue mana that is there already. */
    private static SpellAbility castAgain(final Player ai, final Card dead, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        if (ai.getManaPool().getAmountOfColor(MagicColor.BLUE) == 0) {
            return null;
        }
        for (final SpellAbility sa : choices) {
            if (sa.isSpell() && dead.equals(sa.getHostCard())) {
                sa.setActivatingPlayer(ai);
                if (sa.canPlay() && canCast.test(sa)) {
                    return sa;
                }
            }
        }
        for (final Card c : ai.getCreaturesInPlay()) {
            if (c.isUntapped() && !c.isSick() && recasts(c) && count(ai)) {
                return recast(ai, c, dead, choices, canCast);
            }
        }
        return null;
    }

    private static SpellAbility crack(final Player ai, final Card led, final String color) {
        for (final SpellAbility sa : led.getManaAbilities()) {
            sa.setActivatingPlayer(ai);
            if (sa.canPlay()) {
                sa.getManaPart().setExpressChoice(color);
                return sa;
            }
        }
        return null;
    }

    private static SpellAbility recast(final Player ai, final Card emry, final Card dead, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        for (final SpellAbility sa : choices) {
            if (emry.equals(sa.getHostCard()) && isRecast(sa)) {
                sa.setActivatingPlayer(ai);
                sa.resetTargets();
                if (sa.canPlay() && sa.canTarget(dead)) {
                    sa.getTargets().add(dead);
                    if (canCast.test(sa)) {
                        RivalLog.time("brings back " + dead.getName(), emry);
                        return sa;
                    }
                }
                sa.resetTargets();
            }
        }
        return null;
    }

    /** Before the attack, until the Cannoneer kills. One that cannot attack yet gets big enough for the next turn. */
    private static boolean growsKappa(final Player ai) {
        final Card kappa = named(in(ai, ZoneType.Battlefield), KAPPA);
        if (kappa == null || !ai.getGame().getPhaseHandler().is(PhaseType.MAIN1)) {
            return false;
        }
        int life = 0;
        for (final Player opponent : ai.getOpponents()) {
            life = Math.max(life, opponent.getLife());
        }
        return kappa.getNetCombatDamage() < life + (kappa.isSick() ? 10 : 0) && kappa.isUntapped();
    }

    /** Counts a step. False if the loop goes on too long, or too long without a result: then it is over for this turn. */
    private static boolean count(final Player ai) {
        final int turn = ai.getGame().getPhaseHandler().getTurn();
        final int[] now = STEPS.computeIfAbsent(ai, p -> new int[] {turn, 0, 0, 0});
        if (now[0] != turn) {
            now[0] = turn;
            now[1] = 0;
            now[2] = 0;
        }
        final int table = Progress.table(ai, 80).hashCode();
        now[2] = now[3] == table ? now[2] + 1 : 0;
        now[3] = table;
        if (LAST.size() > 200) {
            LAST.clear();
        }
        //the same table again and again, also with other ones in between
        final int seen = LAST.merge(turn + " " + ai.getId() + " " + table, 1, Integer::sum);
        if (now[2] >= SAME_TABLE || seen >= 3 * SAME_TABLE) {
            now[1] = MOST_STEPS + 1;
        }
        return ++now[1] <= MOST_STEPS;
    }

    private static final int SAME_TABLE = 6;
    private static final Map<String, Integer> LAST = new java.util.concurrent.ConcurrentHashMap<>();

    private static Card spare(final Player ai) {
        return cheapest(CardLists.filter(in(ai, ZoneType.Battlefield), c -> c.isArtifact() && !c.getName().equals(CAM) && !c.getName().equals(OPAL) && !c.getName().equals(CAULDRON) && !c.isCreature()
                || c.isArtifact() && c.isToken()));
    }

    private static Card cheapest(final CardCollection cards) {
        Card best = null;
        for (final Card c : cards) {
            if (best == null || c.getCMC() < best.getCMC()) {
                best = c;
            }
        }
        return best;
    }

    private static SpellAbility weld(final Player ai, final Card welder, final Card out, final Card back, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        for (final SpellAbility sa : choices) {
            if (welder.equals(sa.getHostCard()) && isWeld(sa)) {
                sa.setActivatingPlayer(ai);
                sa.resetTargets();
                sa.getSubAbility().resetTargets();
                if (!sa.canPlay() || !sa.canTarget(out)) {
                    continue;
                }
                sa.getTargets().add(out);
                if (sa.getSubAbility().canTarget(back)) {
                    sa.getSubAbility().getTargets().add(back);
                    if (canCast.test(sa)) {
                        RivalLog.time("swaps " + out.getName() + " for " + back.getName(), welder);
                        return sa;
                    }
                }
                sa.resetTargets();
                sa.getSubAbility().resetTargets();
            }
        }
        return null;
    }

    private static boolean isWeld(final SpellAbility sa) {
        return sa.getApi() == ApiType.TargetOnly && sa.isActivatedAbility() && sa.usesTargeting() && "Artifact".equals(sa.getParam("ValidTgts"))
                && sa.getSubAbility() != null && sa.getSubAbility().usesTargeting() && "Graveyard".equals(sa.getSubAbility().getParam("TgtZone"));
    }

    private static SpellAbility tap(final Player ai, final Card opal) {
        if (opal != null && opal.isUntapped()) {
            for (final SpellAbility sa : opal.getManaAbilities()) {
                sa.setActivatingPlayer(ai);
                if (sa.canPlay()) {
                    return sa;
                }
            }
        }
        return null;
    }

    //---- the pieces on the table

    private static SpellAbility deploy(final Player ai, final Card ready, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final CardCollectionView table = in(ai, ZoneType.Battlefield), hand = in(ai, ZoneType.Hand), yard = in(ai, ZoneType.Graveyard);
        Card welder = named(table, WELDER);
        for (final Card c : ai.getCreaturesInPlay()) {
            welder = welder == null && welds(c) ? c : welder;
        }
        if (welder == null) {
            final SpellAbility cast = cast(ai, named(hand, WELDER), choices, canCast);
            if (cast != null) {
                return cast;
            }
            final SpellAbility cauldron = named(yard, WELDER) == null || named(table, CAULDRON) != null ? null : cast(ai, named(hand, CAULDRON), choices, canCast);
            if (cauldron != null) {
                return cauldron;
            }
        }
        if (named(table, CAM) == null && named(yard, CAM) == null && welder != null) {
            final SpellAbility cast = cast(ai, named(hand, CAM), choices, canCast);
            if (cast != null) {
                return cast;
            }
        }
        final boolean cam = named(table, CAM) != null || named(yard, CAM) != null, shooter = oneOf(table, SHOOTS) != null || oneOf(yard, SHOOTS) != null;
        if (!cam || !shooter) { //it brings what is missing
            final SpellAbility cast = cast(ai, named(hand, ENGINEER), choices, canCast);
            if (cast != null) {
                return cast;
            }
        }
        if (ready == null && welder != null && welder.isUntapped() && cam && shooter) { //haste for the win this turn
            final Card board = named(table, BOARD);
            if (board == null) {
                return cast(ai, named(hand, BOARD), choices, canCast);
            }
            for (final SpellAbility sa : choices) {
                if (board.equals(sa.getHostCard()) && sa.isEquip() && !welder.equals(board.getEquipping())) {
                    sa.setActivatingPlayer(ai);
                    sa.resetTargets();
                    if (sa.canPlay() && sa.canTarget(welder)) {
                        sa.getTargets().add(welder);
                        if (canCast.test(sa)) {
                            return sa;
                        }
                        sa.resetTargets();
                    }
                }
            }
        }
        return null;
    }

    /** Agatha's Soul Cauldron takes a Goblin Welder from a graveyard, for a creature that can use its ability now. */
    private static SpellAbility brew(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final Card cauldron = named(in(ai, ZoneType.Battlefield), CAULDRON);
        Card dead = named(in(ai, ZoneType.Graveyard), WELDER);
        for (final Player opponent : ai.getOpponents()) {
            dead = dead == null ? named(opponent.getCardsIn(ZoneType.Graveyard), WELDER) : dead;
        }
        if (cauldron == null || cauldron.isTapped() || dead == null || student(ai) == null) {
            return null;
        }
        for (final SpellAbility sa : choices) {
            if (cauldron.equals(sa.getHostCard()) && sa.getApi() == ApiType.ChangeZone && sa.usesTargeting()) {
                sa.setActivatingPlayer(ai);
                sa.resetTargets();
                if (sa.canPlay() && sa.canTarget(dead)) {
                    sa.getTargets().add(dead);
                    if (canCast.test(sa)) {
                        RivalLog.time("takes " + dead.getName(), cauldron);
                        return sa;
                    }
                }
                sa.resetTargets();
            }
        }
        return null;
    }

    /** The creature for the counter: one that can tap this turn, and that the attack misses least. */
    private static Card student(final Player ai) {
        Card best = null;
        for (final Card c : ai.getCreaturesInPlay()) {
            if (c.isUntapped() && !c.isSick() && !welds(c) && (best == null || c.getNetPower() < best.getNetPower())) {
                best = c;
            }
        }
        return best;
    }

    private static SpellAbility cast(final Player ai, final Card c, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        if (c == null) {
            return null;
        }
        for (final SpellAbility sa : choices) {
            if (sa.isSpell() && sa.getHostCard() != null && sa.getHostCard().getName().equals(c.getName()) && sa.getHostCard().isInZone(ZoneType.Hand) && !sa.usesTargeting()) {
                sa.setActivatingPlayer(ai);
                if (sa.canPlay() && canCast.test(sa)) {
                    RivalLog.time("for the loop", sa.getHostCard());
                    return sa;
                }
            }
        }
        return null;
    }

    //---- choices

    /** The Cam untaps the Welder; the Extruder shoots the player if the loop goes on. Whether the ability is aimed now. */
    static boolean aims(final Player ai, final SpellAbility sa) {
        final Card c = sa.getHostCard();
        if (c == null || !sa.isTrigger() || !ai.equals(sa.getActivatingPlayer())) {
            return false;
        }
        if (c.getName().equals(CAULDRON) && sa.getApi() == ApiType.PutCounter && sa.usesTargeting()) {
            final Card student = student(ai);
            sa.resetTargets();
            if (student == null || !sa.canTarget(student)) {
                return false;
            }
            sa.getTargets().add(student);
            return true;
        }
        if (c.getName().equals(CAM) && sa.getApi() == ApiType.TapOrUntap) {
            for (final Card welder : ai.getCreaturesInPlay()) {
                if (welder.isTapped() && !welder.isSick() && (welds(welder) || recasts(welder))) {
                    sa.resetTargets();
                    if (sa.canTarget(welder)) {
                        sa.getTargets().add(welder);
                        return true;
                    }
                }
            }
            return false;
        }
        final int[] now = STEPS.get(ai);
        final boolean loops = now != null && now[0] == ai.getGame().getPhaseHandler().getTurn() && now[1] > 0 && now[1] <= MOST_STEPS;
        if (loops && SHOOTS.test(c) && sa.getApi() == ApiType.DealDamage) {
            for (final Player opponent : ai.getOpponents()) {
                sa.resetTargets();
                if (sa.canTarget(opponent)) {
                    sa.getTargets().add(opponent);
                    return true;
                }
            }
        }
        return loops && DRAWS.test(c) && sa.getApi() == ApiType.Draw && in(ai, ZoneType.Library).size() > LIBRARY_TO_KEEP;
    }

    /** What Goblin Engineer puts into the graveyard, or Urza's Saga brings: what the loop still needs. */
    static Card search(final Player ai, final ZoneType destination, final CardCollectionView options) {
        final CardCollectionView table = in(ai, ZoneType.Battlefield), yard = in(ai, ZoneType.Graveyard), hand = in(ai, ZoneType.Hand);
        final boolean cam = named(table, CAM) != null || named(yard, CAM) != null || named(hand, CAM) != null;
        if (destination == ZoneType.Battlefield) {
            if (!cam) {
                return named(options, CAM);
            }
            final Card welder = named(table, WELDER);
            return welder != null && welder.isSick() ? named(options, BOARD) : null;
        }
        final boolean shooter = oneOf(table, SHOOTS) != null || oneOf(yard, SHOOTS) != null;
        final Card c = !cam ? named(options, CAM) : shooter ? null : oneOf(options, SHOOTS);
        return c != null ? c : cam && !shooter ? oneOf(options, DRAWS) : null;
    }

    /** The Welder waits for the loop; the original AI does not know what it swaps for. */
    static boolean waits(final Player ai, final SpellAbility sa) {
        return isWeld(sa);
    }
}
