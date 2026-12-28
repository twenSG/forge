package forge.ai.rival;

import java.util.List;
import java.util.function.Predicate;

import forge.game.card.Card;
import forge.game.card.CardCollectionView;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Aluren or Omniscience with Acererak the Archlich wins at once: Acererak comes back to the hand each time and goes through
 * Lost Mine of Phandelver, whose Dark Pool takes a life. The original AI plays that loop only with Aluren and more than four
 * life. Here: with both, and how the engine gets there. Show and Tell puts in the engine, and not Atraxa or Acererak itself;
 * Omniscience first, because all else is free then too.
 */
final class FreeEngine {
    private static final String ALUREN = "Aluren", OMNISCIENCE = "Omniscience", ACERERAK = "Acererak the Archlich", SHOW = "Show and Tell";
    private static final int MOST_CASTS = 250;

    private FreeEngine() {
    }

    private static Card named(final Iterable<Card> cards, final String name) {
        for (final Card c : cards) {
            if (c.getName().equals(name)) {
                return c;
            }
        }
        return null;
    }

    private static boolean hasEngine(final Player ai) {
        return ai.isCardInPlay(OMNISCIENCE) || named(ai.getGame().getCardsIn(ZoneType.Battlefield), ALUREN) != null;
    }

    private static boolean canLoop(final Player ai) {
        return named(ai.getCardsIn(ZoneType.Hand), ACERERAK) != null && named(ai.getCompletedDungeons(), "Tomb of Annihilation") == null;
    }

    /** Whether the loop is there, so that the dungeon has to be Lost Mine of Phandelver. */
    static boolean loops(final Player ai) {
        return hasEngine(ai) && (canLoop(ai) || ai.isCardInPlay(ACERERAK));
    }

    /** Acererak once more, for nothing, until the opponent has no life. */
    private static SpellAbility again(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final Player opponent = ai.getWeakestOpponent();
        //each way through the dungeon draws a card
        if (!canLoop(ai) || opponent == null || !opponent.canLoseLife() || ai.getCardsIn(ZoneType.Library).size() < 3
                || ai.getGame().getStack().getSpellsCastThisTurn().size() > MOST_CASTS) {
            return null;
        }
        final Card acererak = named(ai.getCardsIn(ZoneType.Hand), ACERERAK);
        final List<SpellAbility> all = new java.util.ArrayList<>(choices);
        all.addAll(acererak.getAllPossibleAbilities(ai, true));
        for (final SpellAbility sa : all) {
            if (sa.getHostCard() == null || !sa.getHostCard().equals(acererak) || !sa.isSpell()) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            final boolean free = sa.getMayPlay() != null || sa.getPayCosts() != null && (sa.getPayCosts().getTotalMana() == null || sa.getPayCosts().getTotalMana().isZero());
            if (free && sa.canPlay() && canCast.test(sa)) {
                return sa;
            }
        }
        return null;
    }

    /** Acererak in the hand, no engine in play, and Tomb of Annihilation not completed. */
    private static boolean isReady(final Player ai) {
        return !hasEngine(ai) && canLoop(ai);
    }

    /** What an effect puts from the hand onto the battlefield; null for the original choice. */
    static Card choose(final Player ai, final CardCollectionView options) {
        if (hasEngine(ai)) {
            return null;
        }
        final Card omniscience = named(options, OMNISCIENCE);
        if (omniscience != null) {
            for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
                if (!c.isLand() && !c.getName().equals(OMNISCIENCE) && (c.getCMC() >= 5 || c.getName().equals(ACERERAK) && isReady(ai))) {
                    return omniscience;
                }
            }
        }
        return isReady(ai) ? named(options, ALUREN) : null;
    }

    /** After the attack: Show and Tell with something huge that stays, while the creature of Sneak Attack leaves at end of turn anyway. */
    private static SpellAbility stays(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        if (!ai.getGame().getPhaseHandler().is(PhaseType.MAIN2, ai) || !ai.getCreaturesInPlay().anyMatch(c -> c.hasSVar("EndOfTurnLeavePlay") && c.getNetPower() >= 7)
                || !ai.getCardsIn(ZoneType.Hand).anyMatch(c -> c.isCreature() && c.getNetPower() >= 7 && !isForNextTurn(ai, c))) {
            return null;
        }
        for (final SpellAbility sa : choices) {
            final Card c = sa.getHostCard();
            if (c != null && sa.isSpell() && c.isInZone(ZoneType.Hand) && c.getName().equals(SHOW)) {
                sa.setActivatingPlayer(ai);
                if (sa.canPlay() && canCast.test(sa)) {
                    return sa;
                }
            }
        }
        return null;
    }

    /** The second copy of a sneaked legend is better with Sneak Attack in the next turn (it only digs for Emrakul with Omniscience). */
    private static boolean isForNextTurn(final Player ai, final Card c) {
        return c.getType().isLegendary() && ai.isCardInPlay("Sneak Attack") && ai.isCardInPlay(c.getName());
    }

    /** Show and Tell would only put such a second copy into play. */
    private static boolean showsNothingNew(final Player ai) {
        boolean copy = false;
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (c.isCreature() && c.getNetPower() >= 7) {
                if (!isForNextTurn(ai, c)) {
                    return false;
                }
                copy = true;
            } else if (c.getName().equals(OMNISCIENCE)) {
                return false;
            }
        }
        return copy;
    }

    /** Sneak Attack with something huge in the hand: before the attack, and before the mana goes into other cards. */
    private static SpellAbility sneak(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        if (!ai.getGame().getPhaseHandler().is(PhaseType.MAIN1, ai) || !ai.isCardInPlay("Sneak Attack")) {
            return null;
        }
        boolean huge = false;
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            //never a second copy of the same legend: both would be sacrificed
            huge |= c.isCreature() && c.getNetPower() >= 7 && !(c.getType().isLegendary() && ai.isCardInPlay(c.getName()));
        }
        if (!huge) {
            return null;
        }
        for (final SpellAbility sa : choices) {
            final Card c = sa.getHostCard();
            if (c != null && sa.isActivatedAbility() && c.isInPlay() && c.getName().equals("Sneak Attack")) {
                sa.setActivatingPlayer(ai);
                if (sa.canPlay() && canCast.test(sa)) {
                    return sa;
                }
            }
        }
        return null;
    }

    /** Aluren without Acererak only gives the opponent free creatures. */
    static boolean waits(final Player ai, final SpellAbility sa) {
        final Card c = sa.getHostCard();
        if (c != null && sa.isSpell() && c.getName().equals(SHOW) && !hasEngine(ai) && showsNothingNew(ai)) {
            return true;
        }
        return c != null && sa.isSpell() && c.getName().equals(ALUREN) && Brain.number("aluren.waits", 1) > 0 && named(ai.getCardsIn(ZoneType.Hand), ACERERAK) == null
                && ai.getAllCards().anyMatch(x -> x.getName().equals(ACERERAK)) && !Rival.isInDanger(ai);
    }

    /** Aluren itself if there is mana for it, because Show and Tell also gives the opponent a card; else Show and Tell. */
    static SpellAbility next(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        if (!ai.getGame().getStack().isEmpty() || !phase.is(PhaseType.MAIN1, ai) && !phase.is(PhaseType.MAIN2, ai)) {
            return null;
        }
        if (hasEngine(ai)) {
            return again(ai, choices, canCast);
        }
        final SpellAbility stays = stays(ai, choices, canCast);
        if (stays != null) {
            return stays;
        }
        final SpellAbility sneak = sneak(ai, choices, canCast);
        if (sneak != null) {
            return sneak;
        }
        if (!isReady(ai)) {
            return null;
        }
        final CardCollectionView hand = ai.getCardsIn(ZoneType.Hand);
        final boolean held = named(hand, ALUREN) != null || named(hand, OMNISCIENCE) != null;
        SpellAbility show = null;
        for (final SpellAbility sa : choices) {
            final Card c = sa.getHostCard();
            if (c == null || !sa.isSpell() || !c.isInZone(ZoneType.Hand) || !c.getName().equals(ALUREN) && !c.getName().equals(SHOW)) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            if (!sa.canPlay() || !canCast.test(sa)) {
                continue;
            }
            if (c.getName().equals(ALUREN)) {
                return sa;
            }
            show = held ? sa : show;
        }
        return show;
    }
}
