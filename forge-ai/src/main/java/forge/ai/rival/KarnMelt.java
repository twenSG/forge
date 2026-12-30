package forge.ai.rival;

import java.util.List;
import java.util.function.Predicate;

import forge.ai.ComputerUtilCard;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CounterEnumType;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * The first ability of Karn, the Great Creator (a player's advice): an artifact with mana value 0 becomes a 0/0 creature and dies.
 * Liquimetal Coating or Mycosynth Lattice makes a land of the opponent such an artifact. After the lock Karn makes the biggest own
 * permanent a creature that attacks. Liquimetal Torque in the upkeep of the opponent stops a planeswalker for a turn.
 */
final class KarnMelt {
    private static final String KARN = "Karn, the Great Creator", LATTICE = "Mycosynth Lattice", METAL = "Liquimetal ";

    private KarnMelt() {
    }

    private static boolean isMetal(final SpellAbility sa) {
        return sa.getApi() == ApiType.Animate && sa.isActivatedAbility() && sa.getHostCard().getName().startsWith(METAL) && sa.getHostCard().isInPlay();
    }

    private static SpellAbility plus(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        for (final SpellAbility sa : choices) {
            if (sa.getHostCard() != null && sa.isPwAbility() && sa.getApi() == ApiType.Animate && sa.getHostCard().getName().equals(KARN) && sa.getHostCard().isInPlay()) {
                sa.setActivatingPlayer(ai);
                sa.resetTargets();
                if (sa.canPlay() && canCast.test(sa)) {
                    return sa;
                }
            }
        }
        return null;
    }

    private static SpellAbility aim(final SpellAbility sa, final Card target) {
        sa.resetTargets();
        sa.getTargets().add(target);
        return sa;
    }

    /** What dies as a 0/0 creature. */
    private static Card victim(final Player ai, final SpellAbility plus, final boolean landsOnly) {
        Card best = null;
        int most = 0;
        for (final Card c : ai.getOpponents().getCardsIn(ZoneType.Battlefield)) {
            if (c.getCMC() != 0 || c.isCreature() || !plus.canTarget(c)) {
                continue;
            }
            final int value = c.isLand() ? 20 + (c.isBasicLand() ? 0 : 2) : landsOnly ? 0
                    : c.getCounters(CounterEnumType.CHARGE) > 0 ? 9 : c.isToken() ? 2 : c.getManaAbilities().isEmpty() ? 3 : 6;
            if (value > most) {
                best = c;
                most = value;
            }
        }
        return best;
    }

    /** The biggest own permanent that can attack now. The pieces of the lock stay at home if something can block. */
    private static Card attacker(final Player ai, final SpellAbility plus) {
        final boolean blockers = ai.getOpponents().getCreaturesInPlay().anyMatch(Card::isUntapped);
        Card best = null;
        int most = 1;
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (c.isCreature() || c.isTapped() || c.isFirstTurnControlled() || !plus.canTarget(c)) {
                continue;
            }
            if (ai.getGame().isCardInPlay("Ensnaring Bridge") && c.getCMC() > ai.getCardsIn(ZoneType.Hand).size()) {
                continue;
            }
            final int power = c.getCMC() - (blockers && (c.getName().equals(KARN) || c.getName().equals(LATTICE)) ? 4 : 0);
            if (power > most) {
                best = c;
                most = power;
            }
        }
        return best;
    }

    static SpellAbility next(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        if (!ai.getGame().getStack().isEmpty()) {
            return null;
        }
        final boolean locked = ai.getGame().isCardInPlay(LATTICE);
        if (!phase.isPlayerTurn(ai)) {
            return phase.is(PhaseType.UPKEEP) && !locked ? stop(ai, choices, canCast) : null;
        }
        if (!phase.is(PhaseType.MAIN1) && !phase.is(PhaseType.MAIN2)) {
            return null;
        }
        final SpellAbility plus = plus(ai, choices, canCast);
        if (plus == null) {
            return null;
        }
        if (locked) {
            final Card attacker = phase.is(PhaseType.MAIN1) ? attacker(ai, plus) : null;
            final Card victim = attacker == null ? victim(ai, plus, false) : null;
            return attacker != null ? aim(plus, attacker) : victim != null ? aim(plus, victim) : null;
        }
        if (KarnWish.locksNow(ai)) {
            return null; //Mycosynth Lattice is better
        }
        final boolean wishes = KarnWish.wishes(ai);
        final Card land = victim(ai, plus, true);
        if (land != null) {
            return aim(plus, land);
        }
        for (final SpellAbility sa : choices) {
            if (sa.getHostCard() == null || !isMetal(sa)) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            sa.resetTargets();
            final CardCollection lands = new CardCollection();
            for (final Card c : ai.getOpponents().getCardsIn(ZoneType.Battlefield)) {
                if (c.isLand() && !c.isCreature() && c.getCMC() == 0 && sa.canTarget(c) && c.canBeTargetedBy(plus)) {
                    lands.add(c);
                }
            }
            if (!lands.isEmpty() && sa.canPlay() && canCast.test(sa)) {
                return aim(sa, ComputerUtilCard.getBestLandAI(lands));
            }
        }
        final Card victim = wishes ? null : victim(ai, plus, false);
        return victim == null ? null : aim(plus, victim);
    }

    /** The upkeep of the opponent: a planeswalker, or a creature with an ability, that is an artifact now does nothing in this turn. */
    private static SpellAbility stop(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        for (final SpellAbility sa : choices) {
            if (sa.getHostCard() == null || !isMetal(sa)) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            sa.resetTargets();
            Card best = null;
            int most = 0;
            for (final Card c : ai.getOpponents().getCardsIn(ZoneType.Battlefield)) {
                if (c.isArtifact() || !sa.canTarget(c)) {
                    continue;
                }
                int value = c.isPlaneswalker() ? 20 + c.getCMC() : c.isLand() ? c.isTapped() ? 0 : 5 : 0;
                for (final SpellAbility own : c.getSpellAbilities()) {
                    value += own.isActivatedAbility() && !c.isPlaneswalker() && !c.isLand() ? own.isManaAbility() ? 6 : 8 : 0;
                }
                if (value > most) {
                    best = c;
                    most = value;
                }
            }
            if (best != null && sa.canPlay() && canCast.test(sa)) {
                return aim(sa, best);
            }
        }
        return null;
    }
}
