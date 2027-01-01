package forge.ai.rival;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import forge.ai.ComputerUtilAbility;
import forge.ai.ComputerUtilCost;
import forge.ai.ComputerUtilMana;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Spells of the opponent for which the rollouts give a wrong answer, learned from many games with counterspells by chance:
 * "rule must +1 card=Doomsday" counters the spell whenever it can, "rule never +1 card=Lotus Petal" lets it through. Doomsday looks harmless
 * in a rollout: it costs half the life and the library, and the pile that wins is not seen.
 */
final class Must {
    private Must() { }

    /** What the AI does now, changed when a rule is about the spell on top of the stack. */
    static List<SpellAbility> change(final Player ai, final List<SpellAbility> chosen) {
        if (!Brain.hasRules("must") && !Brain.hasRules("never") || ai.getGame().isSimulationCopy() || ai.getGame().getStack().isEmpty()) {
            return chosen;
        }
        final SpellAbility top = ai.getGame().getStack().peekAbility();
        if (top == null || !top.isSpell() || top.getHostCard() == null || top.getActivatingPlayer() == null || !top.getActivatingPlayer().isOpponentOf(ai)) {
            return chosen;
        }
        final boolean counters = chosen != null && !chosen.isEmpty() && chosen.get(0).getApi() == ApiType.Counter;
        if (counters) {
            return Brain.bonus("never", ai, top.getHostCard(), top) > 0 ? null : chosen;
        }
        if (Brain.bonus("must", ai, top.getHostCard(), top) <= 0) {
            return chosen;
        }
        final SpellAbility counter = counter(ai, top);
        return counter == null ? chosen : Collections.singletonList(counter);
    }

    /** A counterspell that the AI can cast now against this spell, a free one first. */
    private static SpellAbility counter(final Player ai, final SpellAbility top) {
        final List<SpellAbility> bases = new ArrayList<>();
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            for (final SpellAbility sa : c.getSpellAbilities()) {
                if (sa.isSpell() && sa.getApi() == ApiType.Counter) {
                    bases.add(sa);
                }
            }
        }
        SpellAbility best = null;
        final int open = ComputerUtilMana.getAvailableManaEstimate(top.getActivatingPlayer(), false);
        for (final SpellAbility sa : ComputerUtilAbility.getOriginalAndAltCostAbilities(bases, ai)) {
            sa.setActivatingPlayer(ai);
            final String tax = sa.getParam("UnlessCost");
            if (tax != null && (!tax.matches("\\d+") || Integer.parseInt(tax) <= open)) {
                continue; //the opponent pays
            }
            if (!ComputerUtilAbility.checkRestrictions(sa, ai) || !sa.canPlay() || !sa.canTargetSpellAbility(top)) {
                continue;
            }
            sa.resetTargets();
            sa.getTargets().add(top);
            if (ComputerUtilCost.canPayCost(sa, ai, false) && top.isCounterableBy(sa)) {
                if (best == null || rank(sa) < rank(best)) {
                    best = sa;
                }
            } else {
                sa.resetTargets();
            }
        }
        return best;
    }

    /** Daze before Force of Will, and mana before cards. */
    private static int rank(final SpellAbility sa) {
        return sa.getParam("UnlessCost") != null ? 0 : sa.getHostCard().getName().startsWith("Force of") ? 2 : 1;
    }
}
