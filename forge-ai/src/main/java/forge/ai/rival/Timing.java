package forge.ai.rival;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.function.Predicate;

import forge.ai.ComputerUtilAbility;
import forge.ai.ComputerUtilCard;
import forge.ai.ComputerUtilMana;
import forge.card.MagicColor;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardCollectionView;
import forge.game.card.CardLists;
import forge.game.card.CardPredicates;
import forge.game.cost.CostSacrifice;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.SpellAbilityStackInstance;
import forge.game.zone.ZoneType;

/**
 * When to do things: Wasteland in the upkeep of the opponent, Brainstorm in its end step or as an answer, and the mana of a
 * land that is about to be destroyed.
 */
final class Timing {
    private static final double GOOD_CHANCE = 0.2;

    /** What mana was floated for. Weak, so that it does not keep an old game in memory. */
    private static volatile WeakReference<Card> plan = new WeakReference<>(null);

    private Timing() {
    }

    /** A land that destroys a land: in the upkeep of the opponent, the mana it floats in response is lost. */
    static boolean isLandForLand(final SpellAbility sa) {
        return sa.getApi() == ApiType.Destroy && sa.isActivatedAbility() && sa.usesTargeting() && sa.getHostCard() != null && sa.getHostCard().isLand()
                && sa.getPayCosts() != null && sa.getPayCosts().hasSpecificCostType(CostSacrifice.class) && sa.getPayCosts().getTotalMana().isZero()
                && sa.getTargetRestrictions().getValidTgts()[0].startsWith("Land");
    }

    static boolean waits(final Player ai, final SpellAbility sa) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        if (!ai.getGame().getStack().isEmpty()) {
            return false;
        }
        if (isLandForLand(sa)) {
            return !(phase.is(PhaseType.UPKEEP) && phase.getPlayerTurn().isOpponentOf(ai));
        }
        if (!phase.isPlayerTurn(ai)) {
            return false;
        }
        if (isFetch(sa)) {
            return unlocks(ai);
        }
        return isInstantDraw(sa) && !needsCardsNow(ai) && !(putsBack(sa) && unlocks(ai));
    }

    /**
     * The upkeep of the opponent, with a Wasteland: against few lands, while the AI has a creature that attacks. The original
     * rule only looks at how good the land is.
     */
    static SpellAbility wasteland(final Player ai, final List<SpellAbility> choices) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        if (!ai.getGame().getStack().isEmpty() || !phase.is(PhaseType.UPKEEP) || !phase.getPlayerTurn().isOpponentOf(ai)) {
            return null;
        }
        final Player opponent = phase.getPlayerTurn();
        final int lands = opponent.getLandsInPlay().size();
        final int own = CardLists.count(ai.getLandsInPlay(), c -> !c.getManaAbilities().isEmpty()) - 1;
        final boolean loam = Rival.has("L") && LandsLine.hasLoam(ai);
        if (loam ? lands > 6 || own < 2 : lands > 4 || own < 2 || Rival.has("D") && own < 3 && lands > 2 || lands > own + 1 || lands > 2 && !ai.getCreaturesInPlay().anyMatch(c -> c.getNetCombatDamage() > 0)) {
            return null;
        }
        for (final SpellAbility sa : choices) {
            if (!isLandForLand(sa)) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            final CardCollection targets = CardLists.filter(opponent.getLandsInPlay(), c -> sa.canTarget(c) && !c.getManaAbilities().isEmpty());
            final Card best = ComputerUtilCard.getBestLandToRemoveAI(ai, targets, sa);
            if (best != null && sa.canPlay()) {
                sa.resetTargets();
                sa.getTargets().add(best);
                RivalLog.time("in the upkeep on " + best.getName(), sa.getHostCard());
                return sa;
            }
        }
        return null;
    }

    //---- Brainstorm, two lands back, then a fetch land

    static boolean isFetch(final SpellAbility sa) {
        return sa.getApi() == ApiType.ChangeZone && sa.isActivatedAbility() && sa.getHostCard() != null && sa.getHostCard().isLand()
                && sa.getParamOrDefault("Origin", "").equals("Library") && sa.getParamOrDefault("Destination", "").equals("Battlefield");
    }

    private static boolean putsBack(final SpellAbility sa) {
        for (SpellAbility part = sa.getSubAbility(); part != null; part = part.getSubAbility()) {
            if (part.getApi() == ApiType.ChangeZone && part.getParamOrDefault("Origin", "").equals("Hand") && part.getParamOrDefault("Destination", "").equals("Library")) {
                return true;
            }
        }
        return false;
    }

    /** Too many lands in the hand, a Brainstorm that can be paid for, and a fetch land that shuffles them away. */
    private static boolean unlocks(final Player ai) {
        final CardCollectionView hand = ai.getCardsIn(ZoneType.Hand);
        if (CardLists.count(hand, CardPredicates.LANDS) < 2 || ai.getLandsInPlay().size() + CardLists.count(hand, CardPredicates.LANDS) < 5) {
            return false;
        }
        final int mana = ComputerUtilMana.getAvailableManaEstimate(ai, true);
        return hand.anyMatch(c -> !c.isLand() && c.getFirstSpellAbility() != null && isInstantDraw(c.getFirstSpellAbility()) && putsBack(c.getFirstSpellAbility()) && c.getCMC() <= mana && (!Rival.has("N", ai) || canPay(ai, c.getFirstSpellAbility())))
                && ai.getLandsInPlay().anyMatch(c -> c.isUntapped() && c.getSpellAbilities().anyMatch(Timing::isFetch));
    }

    /** With the right colors: Ancient Tomb does not pay for a Brainstorm. */
    private static boolean canPay(final Player ai, final SpellAbility sa) {
        sa.setActivatingPlayer(ai);
        return ComputerUtilMana.canPayManaCost(sa, ai, 0, false);
    }

    private static boolean isInstantDraw(final SpellAbility sa) {
        final Card c = sa.getHostCard();
        return sa.isSpell() && c != null && c.isInstant() && c.isInZone(ZoneType.Hand) && c.getCMC() <= 2 && Rival.looksForCards(sa);
    }

    /** No land to play, or it is about to lose. */
    private static boolean needsCardsNow(final Player ai) {
        return Rival.isInDanger(ai) || ai.getLandsInPlay().size() < 3 && !ai.getCardsIn(ZoneType.Hand).anyMatch(CardPredicates.LANDS)
                || ai.getCardsIn(ZoneType.Hand).size() >= ai.getMaxHandSize() && ai.getGame().getPhaseHandler().is(PhaseType.MAIN2);
    }

    /** What to do with the top of the stack, or null: the mana of a land, or a Brainstorm. */
    static SpellAbility answer(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final SpellAbility top = ai.getGame().getStack().peekAbility();
        if (top == null || top.getActivatingPlayer() == null || !top.getActivatingPlayer().isOpponentOf(ai)) {
            return null;
        }
        if (ai.getManaPool().totalMana() > 0) {
            final Card planned = plan.get();
            if (planned != null && ai.equals(planned.getOwner()) && planned.getGame() == ai.getGame()) {
                for (final SpellAbility sa : choices) {
                    if (planned.equals(sa.getHostCard()) && sa.isSpell() && castable(ai, sa, canCast)) {
                        plan = new WeakReference<>(null);
                        return sa;
                    }
                }
            }
        }
        final SpellAbility mana = floats(ai, top, choices, canCast);
        if (mana != null) {
            return mana;
        }
        if (!isWorthAnAnswer(ai, top, choices, canCast)) {
            return null;
        }
        for (final SpellAbility sa : choices) {
            if (isInstantDraw(sa) && castable(ai, sa, canCast)) {
                RivalLog.time("in response to " + top.getHostCard().getName(), sa.getHostCard());
                return sa;
            }
        }
        return null;
    }

    /** A creature or planeswalker in the hand that the mana is enough for. */
    static boolean hasSpellToCast(final Player ai) {
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            final SpellAbility sa = c.isCreature() || c.isPlaneswalker() ? c.getFirstSpellAbility() : null;
            if (sa != null) {
                sa.setActivatingPlayer(ai);
                if (sa.canPlay() && forge.ai.ComputerUtilCost.canPayCost(sa, ai, false)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean castable(final Player ai, final SpellAbility sa, final Predicate<SpellAbility> canCast) {
        sa.setActivatingPlayer(ai);
        return sa.canPlay() && canCast.test(sa);
    }

    //---- a land that is about to be destroyed

    private static SpellAbility floats(final Player ai, final SpellAbility top, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        if (top.getApi() != ApiType.Destroy && top.getApi() != ApiType.ChangeZone || !top.usesTargeting()) {
            return null;
        }
        Card land = null;
        for (final Card c : top.getTargets().getTargetCards()) {
            if (c.isLand() && c.isInPlay() && c.isUntapped() && ai.equals(c.getController()) && !c.getManaAbilities().isEmpty()) {
                land = c;
            }
        }
        if (land == null) {
            return null;
        }
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        final boolean main = phase.is(PhaseType.MAIN1, ai) || phase.is(PhaseType.MAIN2, ai);
        final int mana = ComputerUtilMana.getAvailableManaEstimate(ai, true);
        for (final SpellAbility sa : choices) {
            final Card c = sa.getHostCard();
            if (!sa.isSpell() || c == null || !c.isInZone(ZoneType.Hand) || c.getCMC() == 0 || c.getCMC() > mana || sa.getApi() == ApiType.Counter
                    || !(main ? c.isPermanent() || isInstantDraw(sa) || Rival.looksForCards(sa) : isInstantDraw(sa) && castable(ai, sa, canCast))) {
                continue;
            }
            for (final SpellAbility tap : land.getManaAbilities()) {
                tap.setActivatingPlayer(ai);
                if (tap.canPlay() && (c.isColorless() || gives(tap, c)) && tap.getPayCosts() != null && !tap.getPayCosts().hasSpecificCostType(CostSacrifice.class)) {
                    plan = new WeakReference<>(isInstantDraw(sa) ? c : null);
                    RivalLog.time("with the mana of " + land.getName(), c);
                    return tap;
                }
            }
        }
        return null;
    }

    private static boolean gives(final SpellAbility tap, final Card c) {
        for (final byte color : MagicColor.WUBRG) {
            if (c.getColor().hasAnyColor(color) && tap.canProduce(MagicColor.toShortString(color))) {
                return true;
            }
        }
        return false;
    }

    //---- Brainstorm as an answer

    static boolean isDiscard(final Player ai, final SpellAbility top) {
        return top != null && top.getApi() == ApiType.Discard && top.getActivatingPlayer() != null && top.getActivatingPlayer().isOpponentOf(ai)
                && (!top.usesTargeting() || top.getTargets().contains(ai));
    }

    private static boolean isWorthAnAnswer(final Player ai, final SpellAbility top, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        if (isDiscard(ai, top)) {
            return ai.getCardsIn(ZoneType.Hand).anyMatch(c -> !c.isLand() && !(c.isInstant() && Rival.looksForCards(c.getFirstSpellAbility())) && Rival.importance(ai, c) >= 35);
        }
        if (!top.isSpell() || top.getHostCard() == null || Rival.importance(ai, top.getHostCard()) < 50) {
            return false;
        }
        for (final SpellAbility sa : ComputerUtilAbility.getOriginalAndAltCostAbilities(choices, ai)) {
            if (sa.getApi() == ApiType.Counter && castable(ai, sa, canCast)) {
                return false; //it has an answer
            }
        }
        return chanceOfACounterspell(ai, 3) >= GOOD_CHANCE;
    }

    /** To draw a counterspell that can be cast at once. The AI knows its own deck, but not the order of the library. */
    static double chanceOfACounterspell(final Player ai, final int cards) {
        final int mana = ComputerUtilMana.getAvailableManaEstimate(ai, true) - 1;
        final CardCollectionView library = ai.getCardsIn(ZoneType.Library);
        final long blue = ai.getCardsIn(ZoneType.Hand).stream().filter(c -> c.isBlue() && !c.isLand()).count() - 1; //without the Brainstorm
        int good = 0;
        for (final Card c : library) {
            final SpellAbility sa = c.getFirstSpellAbility();
            if (sa != null && sa.getApi() == ApiType.Counter && (c.getCMC() <= mana || blue > 0 && c.getName().startsWith("Force of "))) {
                good++;
            }
        }
        double none = 1;
        for (int i = 0; i < cards && i < library.size(); i++) {
            none *= Math.max(0, (double) (library.size() - good - i) / (library.size() - i));
        }
        return 1 - none;
    }

    /** The card that goes back to the library, or null for the original choice. The first one is chosen again without it. */
    static Card putBack(final Player ai, final CardCollectionView options) {
        boolean hides = false, fights = false;
        for (final SpellAbilityStackInstance si : ai.getGame().getStack()) { //the spell that draws is still on top
            final SpellAbility sa = si.getSpellAbility();
            hides |= isDiscard(ai, sa);
            fights |= sa != null && sa.isSpell() && sa.getActivatingPlayer() != null && sa.getActivatingPlayer().isOpponentOf(ai);
        }
        final int landsInHand = CardLists.count(options, CardPredicates.LANDS), landsInPlay = ai.getLandsInPlay().size();
        Card best = null;
        int least = Integer.MAX_VALUE;
        for (final Card c : options) {
            int keep;
            if (c.isLand()) {
                keep = landsInPlay + landsInHand > 4 ? 5 : landsInHand > 1 ? 30 : 60;
            } else {
                keep = Rival.isTooLate(ai, c) ? 8 : Rival.importance(ai, c);
                final SpellAbility sa = c.getFirstSpellAbility();
                if (fights && !hides && sa != null && sa.getApi() == ApiType.Counter && keep > 8) {
                    keep += 60;
                } else if (c.getCMC() > landsInPlay + 2) {
                    keep -= 20;
                }
                if (hides) {
                    keep = 100 - keep; //what they would take is safe on top of the library
                }
            }
            if (keep < least) {
                least = keep;
                best = c;
            }
        }
        return best;
    }

    /** Whether a cheap spell is worth Force of Will or Daze, which the cards themselves keep for expensive ones. */
    static boolean isWorthAFreeCounterspell(final Player ai, final SpellAbility target) {
        return target != null && target.getHostCard() != null && Rival.importance(ai, target.getHostCard()) >= Brain.number("free.from", 55);
    }
}
