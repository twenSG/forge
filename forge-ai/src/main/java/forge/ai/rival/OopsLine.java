package forge.ai.rival;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import forge.ai.simulation.DreadReturnWin;
import forge.game.ability.ApiType;
import forge.game.ability.effects.CharmEffect;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardCollectionView;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.AbilitySub;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Oops! All Spells: four mana for Balustrade Spy, or five for Lively Dirge, which puts the Spy into the graveyard and from
 * there into play. No land is in the deck, so the whole library goes to the graveyard, and Dread Return brings Thassa's
 * Oracle. All that makes mana stays in the hand until the turn in which it is enough.
 */
final class OopsLine {
    private static final String SPY = "Balustrade Spy", DIRGE = "Lively Dirge", RETURN = "Dread Return", ORACLE = "Thassa's Oracle", MOX = "Chrome Mox",
            PETAL = "Lotus Petal", RITUAL = "Dark Ritual", CABAL = "Cabal Ritual", PACT = "Summoner's Pact", ELF = "Elvish Spirit Guide", APE = "Simian Spirit Guide",
            REANIMATE = "Reanimate", THERAPY = "Cabal Therapy", NARCO = "Narcomoeba", POX = "Poxwalkers", BRIDGE = "Bridge from Below", SEIZE = "Thoughtseize";
    /** Cards with a land on the other side that comes untapped for three life. */
    private static final Set<String> BLACK_LANDS = new HashSet<>(Arrays.asList("Agadeem's Awakening", "Boggart Trawler", "Fell the Profane"));
    private static final Set<String> OTHER_LANDS = new HashSet<>(Arrays.asList("Disciple of Freyalise", "Turntimber Symbiosis", "Bridgeworks Battle", "Sink into Stupor", "Sea Gate Restoration", "Hydroelectric Specimen",
            "Shatterskull Smashing", "Emeria's Call"));
    /** What Chrome Mox may take, the least important first. */
    private static final List<String> SPARE = Arrays.asList(POX, REANIMATE, "Destroy the Evidence", "Beseech the Mirror", "Duress", "Unmask", THERAPY, SEIZE, BRIDGE, "Boggart Trawler", "Fell the Profane", "Agadeem's Awakening");
    private static final Set<String> KEPT = new HashSet<>(Arrays.asList(SPY, DIRGE, RETURN, ORACLE, MOX, PETAL, RITUAL, CABAL, PACT, ELF, APE, REANIMATE, NARCO, POX, BRIDGE, "Memory's Journey", "Wild Cantor", "Jack-o'-Lantern"));

    /** What was planned and could not be cast this turn. */
    private static final Map<Player, Set<String>> FAILED = Collections.synchronizedMap(new Notes<>());

    private OopsLine() {
    }

    static boolean isDeck(final Player ai) {
        int spies = 0, returns = 0, oracles = 0;
        for (final Card c : ai.getAllCards()) {
            spies += c.getName().equals(SPY) ? 1 : 0;
            returns += c.getName().equals(RETURN) ? 1 : 0;
            oracles += c.getName().equals(ORACLE) ? 1 : 0;
        }
        return spies >= 3 && returns >= 1 && oracles >= 1;
    }

    // ---------------------------------------------------------------------------------------------------- the mana

    private static int count(final List<String> names, final String name) {
        return Collections.frequency(names, name);
    }

    private static List<String> names(final CardCollectionView cards) {
        final List<String> names = new ArrayList<>();
        for (final Card c : cards) {
            names.add(c.getName());
        }
        return names;
    }

    /**
     * Whether this turn is enough: the mana for the cheapest way to the Spy.
     * @param black black mana (or any color) that is in play or in the pool
     * @param other mana of other colors
     * @param first what goes away before that: a black mana for Thoughtseize
     */
    static boolean isEnough(final List<String> hand, final List<String> grave, final boolean spyLeft, final int black, final int other, final boolean land, final int first) {
        int b = black, o = other;
        String played = null;
        if (land) {
            for (final String name : hand) {
                if (BLACK_LANDS.contains(name)) {
                    played = name;
                    b++;
                    break;
                }
            }
            if (played == null) {
                o += hand.stream().anyMatch(OTHER_LANDS::contains) ? 1 : 0;
            }
        }
        b += count(hand, PETAL);
        o += count(hand, ELF) + count(hand, APE) + count(hand, PACT);
        int spare = Math.max(0, count(hand, SPY) + count(hand, DIRGE) - 1) - (played == null ? 0 : 1);
        for (final String name : hand) {
            spare += SPARE.contains(name) ? 1 : 0;
        }
        spare -= first > 0 ? 1 : 0;
        b += Math.min(count(hand, MOX), Math.max(0, spare));
        if (b <= 0) {
            return false;
        }
        b += 2 * count(hand, RITUAL);
        for (int i = count(hand, CABAL); i > 0 && b + o >= 2; i--) {
            b += o > 0 ? 2 : 1;
            o -= o > 0 ? 1 : 0;
        }
        b -= first;
        final boolean dead = grave.contains(SPY);
        final int needed = dead && hand.contains(REANIMATE) ? 1 : hand.contains(SPY) || dead && hand.contains(DIRGE) ? 4 : hand.contains(DIRGE) && spyLeft ? 5 : 99;
        return b >= 1 && b + o >= needed;
    }

    /** Whether the win follows when the library is in the graveyard: three creatures for Dread Return, and what is still in the hand goes with Cabal Therapy. */
    static boolean isCertain(final List<String> hand, final List<String> rest, final int creatures) {
        final int therapies = Math.min(2, count(rest, THERAPY));
        int missing = 0;
        for (final String name : new String[] {RETURN, ORACLE}) {
            if (!rest.contains(name)) {
                if (!hand.contains(name)) {
                    return false;
                }
                missing++;
            }
        }
        if (missing > therapies) {
            return false;
        }
        int bodies = creatures + 1 + count(rest, NARCO), walkers = count(rest, POX);
        final int bridges = count(rest, BRIDGE);
        for (int i = 0; i < therapies && (missing > 0 || bodies < 3); i++) {
            bodies += bridges + walkers - 1;
            walkers = 0;
            missing--;
        }
        return bodies >= 3;
    }

    private static List<String> rest(final Player ai) {
        final List<String> rest = names(ai.getCardsIn(ZoneType.Library));
        rest.addAll(names(ai.getCardsIn(ZoneType.Graveyard)));
        return rest;
    }

    private static boolean isReady(final Player ai, final int first) {
        int black = ai.getManaPool().getAmountOfColor(forge.card.MagicColor.BLACK), other = ai.getManaPool().totalMana() - black;
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (c.isTapped() || c.getManaAbilities().isEmpty() || c.isCreature() && c.isSick()) {
                continue;
            }
            boolean makesBlack = false, free = false;
            for (final SpellAbility sa : c.getManaAbilities()) {
                sa.setActivatingPlayer(ai);
                if (sa.canPlay() && (sa.getPayCosts() == null || !sa.getPayCosts().hasManaCost())) {
                    free = true;
                    makesBlack |= sa.canProduce("B");
                }
            }
            black += makesBlack ? 1 : 0;
            other += free && !makesBlack ? 1 : 0;
        }
        final List<String> hand = names(ai.getCardsIn(ZoneType.Hand)), grave = names(ai.getCardsIn(ZoneType.Graveyard));
        hand.removeAll(failed(ai));
        final boolean land = ai.getLandsPlayedThisTurn() == 0 && ai.getLife() > 3;
        return isEnough(hand, grave, ai.getCardsIn(ZoneType.Library).anyMatch(c -> c.getName().equals(SPY)), black, other, land, first);
    }

    private static Set<String> failed(final Player ai) {
        final String turn = "turn " + ai.getGame().getPhaseHandler().getTurn();
        Set<String> failed = FAILED.get(ai);
        if (failed == null || !failed.contains(turn)) {
            failed = new HashSet<>();
            failed.add(turn);
            FAILED.put(ai, failed);
        }
        return failed;
    }

    // ---------------------------------------------------------------------------------------------------- the turn

    private static boolean wins(final Player ai) {
        return !Rival.losesItsGraveyard(ai) && isCertain(names(ai.getCardsIn(ZoneType.Hand)), rest(ai), ai.getCreaturesInPlay().size());
    }

    /** The Spy is in play or on its way: the own library, and not that of the opponent. */
    static boolean millsItself(final Player ai) {
        return isDeck(ai) && !Rival.losesItsGraveyard(ai) && isCertain(names(ai.getCardsIn(ZoneType.Hand)), rest(ai), ai.getCreaturesInPlay().size() - 1);
    }

    static SpellAbility next(final Player ai, final Predicate<SpellAbility> canCast) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        if (!ai.getGame().getStack().isEmpty() || !phase.is(PhaseType.MAIN1, ai) && !phase.is(PhaseType.MAIN2, ai) || ai.getSingleOpponent() == null) {
            return null;
        }
        if (ai.getCardsIn(ZoneType.Library).size() <= 2) {
            return ends(ai, canCast);
        }
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (KEPT.contains(c.getName()) && c.getFirstSpellAbility() != null && Rival.isStopped(ai, c.getFirstSpellAbility())) {
                failed(ai).add(c.getName()); //Chalice of the Void
            }
        }
        if (!wins(ai) || !isReady(ai, 0)) {
            return null;
        }
        final Predicate<SpellAbility> can = sa -> !Rival.isStopped(ai, sa) && canCast.test(sa);
        if (ai.getSingleOpponent().getCardsIn(ZoneType.Hand).size() > 0 && isReady(ai, 1) && ai.getLife() > 5) {
            final SpellAbility seize = spell(ai, SEIZE, ZoneType.Hand, can);
            if (seize != null) {
                seize.resetTargets();
                if (seize.canTarget(ai.getSingleOpponent())) {
                    seize.getTargets().add(ai.getSingleOpponent());
                    return seize;
                }
            }
        }
        final SpellAbility last = finish(ai, can);
        if (last != null) {
            return last;
        }
        if (ai.getLandsPlayedThisTurn() == 0 && ai.getLife() > 3) {
            for (final Set<String> lands : Arrays.asList(BLACK_LANDS, OTHER_LANDS)) {
                for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
                    if (lands.contains(c.getName())) {
                        for (final SpellAbility sa : c.getAllPossibleAbilities(ai, true)) {
                            if (sa.isLandAbility() && sa.canPlay()) {
                                return sa;
                            }
                        }
                    }
                }
            }
        }
        for (final String name : new String[] {PETAL, MOX, PACT, RITUAL}) {
            final SpellAbility sa = spell(ai, name, ZoneType.Hand, can);
            if (sa != null && !(name.equals(MOX) && spare(ai, ai.getCardsIn(ZoneType.Hand)) == null)) {
                return sa;
            }
        }
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (c.getName().equals(ELF) || c.getName().equals(APE)) {
                for (final SpellAbility sa : c.getManaAbilities()) {
                    sa.setActivatingPlayer(ai);
                    if (sa.canPlay()) {
                        return sa;
                    }
                }
            }
        }
        return spell(ai, CABAL, ZoneType.Hand, can);
    }

    private static SpellAbility spell(final Player ai, final String name, final ZoneType zone, final Predicate<SpellAbility> canCast) {
        for (final Card c : ai.getCardsIn(zone)) {
            if (!c.getName().equals(name)) {
                continue;
            }
            for (final SpellAbility sa : c.getAllPossibleAbilities(ai, true)) {
                if (sa.isSpell() && !sa.isLandAbility()) {
                    sa.setActivatingPlayer(ai);
                    if (sa.canPlay() && canCast.test(sa)) {
                        return sa;
                    }
                }
            }
        }
        return null;
    }

    /** The spell that brings the Spy, if the mana is there. */
    private static SpellAbility finish(final Player ai, final Predicate<SpellAbility> canCast) {
        Card dead = null;
        for (final Card c : ai.getCardsIn(ZoneType.Graveyard)) {
            dead = c.getName().equals(SPY) ? c : dead;
        }
        if (dead != null && ai.getLife() > 4) {
            for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
                if (!c.getName().equals(REANIMATE)) {
                    continue;
                }
                final SpellAbility sa = c.getFirstSpellAbility();
                sa.setActivatingPlayer(ai);
                sa.resetTargets();
                if (sa.canTarget(dead)) {
                    sa.getTargets().add(dead);
                    if (sa.canPlay() && canCast.test(sa)) {
                        return sa;
                    }
                }
            }
        }
        final SpellAbility spy = spell(ai, SPY, ZoneType.Hand, canCast);
        if (spy != null) {
            return spy;
        }
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (!c.getName().equals(DIRGE)) {
                continue;
            }
            for (final SpellAbility sa : c.getAllPossibleAbilities(ai, true)) {
                if (!sa.isSpell() || sa.getApi() != ApiType.Charm) {
                    continue;
                }
                sa.setActivatingPlayer(ai);
                final List<AbilitySub> modes = new ArrayList<>();
                for (final AbilitySub mode : CharmEffect.makePossibleOptions(sa)) {
                    mode.setActivatingPlayer(ai);
                    if (dead == null || "Battlefield".equals(mode.getParam("Destination"))) {
                        modes.add(mode);
                    }
                }
                sa.setSubAbility(null);
                sa.setChosenList(modes);
                CharmEffect.chainAbilities(sa, modes);
                if (modes.size() == (dead == null ? 2 : 1) && sa.canPlay() && canCast.test(sa)) {
                    return sa;
                }
                sa.setChosenList(null);
                sa.setSubAbility(null);
            }
        }
        return null;
    }

    /** The library is empty: Cabal Therapy for more creatures, for what is in the wrong hand, or for the counterspell; then Dread Return. */
    private static SpellAbility ends(final Player ai, final Predicate<SpellAbility> canCast) {
        final List<String> hand = names(ai.getCardsIn(ZoneType.Hand)), grave = names(ai.getCardsIn(ZoneType.Graveyard));
        final String missing = !grave.contains(RETURN) && hand.contains(RETURN) ? RETURN : !grave.contains(ORACLE) && hand.contains(ORACLE) ? ORACLE : null;
        final int bodies = ai.getCreaturesInPlay().size(), after = bodies - 1 + count(grave, BRIDGE) + count(grave, POX);
        final boolean asks = after >= 3 && !ai.getSingleOpponent().getCardsIn(ZoneType.Hand).isEmpty();
        if (bodies > 0 && (missing != null || bodies < 3 || asks)) {
            for (final Card c : ai.getCardsIn(ZoneType.Graveyard)) {
                if (!c.getName().equals(THERAPY)) {
                    continue;
                }
                for (final SpellAbility sa : c.getAllPossibleAbilities(ai, true)) {
                    if (!sa.isSpell()) {
                        continue;
                    }
                    sa.setActivatingPlayer(ai);
                    final SpellAbility aim = Plans.targeting(sa);
                    final Player target = missing != null ? ai : ai.getSingleOpponent();
                    if (aim != null) {
                        aim.resetTargets();
                        if (!aim.canTarget(target)) {
                            continue;
                        }
                        aim.getTargets().add(target);
                    }
                    if (sa.canPlay() && canCast.test(sa)) {
                        if (missing != null) {
                            Plans.names(ai, THERAPY, missing, "me");
                        }
                        return sa;
                    }
                }
            }
        }
        final List<SpellAbility> returns = new ArrayList<>();
        for (final Card c : ai.getCardsIn(ZoneType.Graveyard)) {
            if (c.getName().equals(RETURN)) {
                returns.addAll(c.getAllPossibleAbilities(ai, true));
            }
        }
        return DreadReturnWin.sureCast(ai, returns);
    }

    /** Pact of Negation for the spell that wins: there is no next upkeep in which it has to be paid. */
    static SpellAbility answer(final Player ai, final SpellAbility top, final Predicate<SpellAbility> canCast) {
        if (!ai.getGame().getPhaseHandler().isPlayerTurn(ai) || !top.isSpell() || top.getActivatingPlayer() == null || !top.getActivatingPlayer().isOpponentOf(ai)) {
            return null;
        }
        final boolean over = ai.getCardsIn(ZoneType.Library).size() <= 2; //then it is this turn or never
        final SpellAbility own = top.getApi() == ApiType.Counter && top.getTargets() != null ? top.getTargets().getFirstTargetedSpell() : null;
        final boolean stopsUs = own != null && ai.equals(own.getActivatingPlayer()) && own.getHostCard() != null
                && Arrays.asList(SPY, DIRGE, RETURN, REANIMATE, RITUAL, CABAL).contains(own.getHostCard().getName());
        if (!over && !stopsUs) {
            return null;
        }
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (!c.getName().equals("Pact of Negation")) {
                continue;
            }
            final SpellAbility sa = c.getFirstSpellAbility();
            sa.setActivatingPlayer(ai);
            sa.resetTargets();
            if (sa.canTarget(top)) {
                sa.getTargets().add(top);
                if (sa.canPlay() && canCast.test(sa)) {
                    return sa;
                }
            }
        }
        return null;
    }

    // ---------------------------------------------------------------------------------------------------- choices

    /** Chrome Mox: the card that does nothing in this turn. */
    private static Card spare(final Player ai, final CardCollectionView options) {
        final List<String> hand = names(ai.getCardsIn(ZoneType.Hand));
        for (final String name : SPARE) {
            for (final Card c : options) {
                if (c.getName().equals(name)) {
                    return c;
                }
            }
        }
        if (count(hand, SPY) + count(hand, DIRGE) >= 2) {
            for (final String name : new String[] {DIRGE, SPY}) {
                for (final Card c : options) {
                    if (c.getName().equals(name)) {
                        return c;
                    }
                }
            }
        }
        return null;
    }

    static Card choose(final Player ai, final ZoneType destination, final List<ZoneType> origin, final CardCollectionView options) {
        if (destination == ZoneType.Exile && origin.contains(ZoneType.Hand)) {
            return spare(ai, options);
        }
        final String wanted = destination == ZoneType.Hand && origin.contains(ZoneType.Library) ? ELF
                : destination == ZoneType.Graveyard && origin.contains(ZoneType.Library) || destination == ZoneType.Battlefield && origin.contains(ZoneType.Graveyard) ? SPY : null;
        for (final Card c : options) {
            if (c.getName().equals(wanted)) {
                return c;
            }
        }
        return null;
    }

    /** Three life for a land that is untapped, in the turn that wins. */
    static boolean pays(final Player ai, final SpellAbility sa) {
        final Card c = sa.getHostCard();
        return c != null && c.isLand() && sa.getApi() == ApiType.Tap && ai.getLife() > 3 && ai.getGame().getPhaseHandler().isPlayerTurn(ai) && isDeck(ai) && isReadyWith(ai);
    }

    private static boolean isReadyWith(final Player ai) {
        //the land itself is on its way: it counts as a black mana
        final int black = ai.getManaPool().getAmountOfColor(forge.card.MagicColor.BLACK);
        int more = 1;
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            more += c.isUntapped() && c.getManaAbilities().anyMatch(sa -> sa.canProduce("B")) ? 1 : 0;
        }
        return isEnough(names(ai.getCardsIn(ZoneType.Hand)), names(ai.getCardsIn(ZoneType.Graveyard)), true, black + more, ai.getManaPool().totalMana() - black, false, 0);
    }

    /** What makes the mana stays in the hand for the turn that wins. */
    static boolean waits(final Player ai, final SpellAbility sa) {
        final Card c = sa.getHostCard();
        return c != null && sa.isSpell() && !sa.isLandAbility() && c.isInZone(ZoneType.Hand) && KEPT.contains(c.getName()) && isDeck(ai) && ai.getCardsIn(ZoneType.Library).size() > 2;
    }

    // ---------------------------------------------------------------------------------------------------- the opening hand

    /** The turn in which the hand wins alone: 1, 2, 3 for a hand that is close, or 9. */
    private static int speed(final List<String> hand, final List<String> deck) {
        final List<String> rest = new ArrayList<>(deck);
        for (final String name : hand) {
            rest.remove(name);
        }
        if (!isCertain(hand, rest, 0)) {
            return 9;
        }
        final List<String> none = Collections.emptyList();
        if (isEnough(hand, none, rest.contains(SPY), 0, 0, true, 0)) {
            return 1;
        }
        int blacks = 0, lands = 0, mana = 0;
        for (final String name : hand) {
            blacks += BLACK_LANDS.contains(name) ? 1 : 0;
            lands += BLACK_LANDS.contains(name) || OTHER_LANDS.contains(name) ? 1 : 0;
            mana += name.equals(PETAL) || name.equals(ELF) || name.equals(APE) || name.equals(RITUAL) || name.equals(CABAL) ? 1 : 0;
        }
        if (lands > 0) {
            final List<String> later = new ArrayList<>(hand);
            later.remove(later.stream().filter(blacks > 0 ? BLACK_LANDS::contains : OTHER_LANDS::contains).findFirst().get());
            if (isEnough(later, none, rest.contains(SPY), blacks > 0 ? 1 : 0, blacks > 0 ? 0 : 1, true, 0)) {
                return 2;
            }
        }
        return (hand.contains(SPY) || hand.contains(DIRGE)) && mana + blacks >= 3 ? 3 : 9;
    }

    /** The cards that go to the bottom: each time the one without which the hand is the fastest. */
    private static CardCollection worst(final Player ai, final CardCollectionView hand, final int amount) {
        final List<String> deck = names(ai.getAllCards().stream().filter(c -> !c.isInZone(ZoneType.Sideboard)).collect(Collectors.toCollection(CardCollection::new)));
        final List<Card> kept = new ArrayList<>(hand);
        final CardCollection gone = new CardCollection();
        for (int i = 0; i < amount && !kept.isEmpty(); i++) {
            Card worst = null;
            int least = Integer.MAX_VALUE;
            for (final Card c : kept) {
                final List<String> left = new ArrayList<>();
                for (final Card other : kept) {
                    if (other != c) {
                        left.add(other.getName());
                    }
                }
                final int score = 100 * speed(left, deck) + worth(c.getName());
                if (score < least) {
                    least = score;
                    worst = c;
                }
            }
            kept.remove(worst);
            gone.add(worst);
        }
        return gone;
    }

    private static int worth(final String name) {
        switch (name) {
            case SPY: return 30;
            case DIRGE: return 25;
            case PETAL: case RITUAL: return 20;
            case ELF: case APE: case CABAL: return 16;
            case PACT: case MOX: return 14;
            case SEIZE: case "Pact of Negation": return 8;
            default: return BLACK_LANDS.contains(name) ? 15 : 1;
        }
    }

    static CardCollectionView bottoms(final Player ai, final CardCollectionView hand, final int amount) {
        return worst(ai, hand, amount);
    }

    static Boolean keeps(final Player ai, final int cardsToReturn) {
        final CardCollectionView hand = ai.getCardsIn(ZoneType.Hand);
        if (hand.size() - cardsToReturn <= Brain.number("oops.least", 4)) {
            return true;
        }
        final CardCollection gone = worst(ai, hand, cardsToReturn);
        final List<String> kept = new ArrayList<>();
        for (final Card c : hand) {
            if (!gone.contains(c)) {
                kept.add(c.getName());
            }
        }
        final List<String> deck = names(ai.getAllCards().stream().filter(c -> !c.isInZone(ZoneType.Sideboard)).collect(Collectors.toCollection(CardCollection::new)));
        return speed(kept, deck) <= Brain.number("oops.keep", 2);
    }
}
