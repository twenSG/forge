package forge.ai.rival;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.function.Predicate;

import forge.ai.ComputerUtilAbility;
import forge.ai.ComputerUtilMana;
import forge.card.MagicColor;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollectionView;
import forge.game.card.CardLists;
import forge.game.card.CardPredicates;
import forge.game.cost.CostSacrifice;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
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
        return phase.isPlayerTurn(ai) && isInstantDraw(sa) && !needsCardsNow(ai);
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
        final SpellAbility top = ai.getGame().getStack().isEmpty() ? null : ai.getGame().getStack().peekAbility();
        final boolean hides = isDiscard(ai, top);
        final boolean fights = top != null && top.isSpell() && top.getActivatingPlayer() != null && top.getActivatingPlayer().isOpponentOf(ai);
        final int landsInHand = CardLists.count(options, CardPredicates.LANDS), landsInPlay = ai.getLandsInPlay().size();
        Card best = null;
        int least = Integer.MAX_VALUE;
        for (final Card c : options) {
            int keep;
            if (c.isLand()) {
                keep = landsInPlay + landsInHand > 4 ? 5 : landsInHand > 1 ? 30 : 60;
            } else {
                keep = Rival.importance(ai, c);
                final SpellAbility sa = c.getFirstSpellAbility();
                if (fights && !hides && sa != null && sa.getApi() == ApiType.Counter) {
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
        return target != null && target.getHostCard() != null && Rival.importance(ai, target.getHostCard()) >= 55;
    }
}
