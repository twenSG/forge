package forge.ai.rival;

import java.util.List;
import java.util.function.Predicate;

import forge.ai.ComputerUtilCard;
import forge.ai.ComputerUtilCombat;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.combat.Combat;
import forge.game.keyword.Keyword;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.SpellAbilityStackInstance;

/**
 * Swords to Plowshares against a lethal attack or lethal burn: exiles the attacker if that is enough, else an own creature
 * for the life. Only if the AI loses otherwise.
 */
final class LastLife {
    private LastLife() {
    }

    static SpellAbility find(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        if (ai.cantLoseForZeroOrLessLife()) {
            return null;
        }
        final Combat combat = ai.getGame().getPhaseHandler().is(PhaseType.COMBAT_DECLARE_BLOCKERS) ? ai.getGame().getCombat() : null;
        final boolean attacked = combat != null && !combat.getAttackersOf(ai).isEmpty();
        final SpellAbility top = ai.getGame().getStack().isEmpty() ? null : ai.getGame().getStack().peekAbility();
        final int left;
        if (top == null) {
            left = attacked ? ComputerUtilCombat.lifeThatWouldRemain(ai, combat) : ai.getLife();
        } else if (top.getActivatingPlayer() != null && top.getActivatingPlayer().isOpponentOf(ai)) {
            left = ai.getLife() - burn(ai);
        } else {
            return null;
        }
        if (left > 0) {
            return null;
        }
        for (final SpellAbility sa : choices) {
            if (!paysLife(sa)) {
                continue;
            }
            Card best = null;
            if (top == null) {
                int most = 0;
                for (final Card c : combat.getAttackersOf(ai)) {
                    final int damage = combat.isBlocked(c) ? 0 : ComputerUtilCombat.sumDamageIfUnblocked(List.of(c), ai);
                    if (left + damage > 0 && ComputerUtilCard.evaluateCreature(c) > most && aim(ai, sa, c, canCast)) {
                        best = c;
                        most = ComputerUtilCard.evaluateCreature(c);
                    }
                }
            }
            if (best == null && ai.canGainLife()) {
                int least = Integer.MAX_VALUE;
                for (final Card c : ai.getCreaturesInPlay()) {
                    if (left + c.getNetPower() > 0 && ComputerUtilCard.evaluateCreature(c) < least && !holdsBack(combat, c) && aim(ai, sa, c, canCast)) {
                        best = c;
                        least = ComputerUtilCard.evaluateCreature(c);
                    }
                }
            }
            if (best != null && aim(ai, sa, best, canCast)) {
                RivalLog.answer(sa.getHostCard(), best);
                return sa;
            }
            sa.resetTargets();
        }
        return null;
    }

    private static boolean aim(final Player ai, final SpellAbility sa, final Card c, final Predicate<SpellAbility> canCast) {
        sa.setActivatingPlayer(ai);
        sa.resetTargets();
        if (!sa.canPlay() || !sa.canTarget(c)) {
            return false;
        }
        sa.getTargets().add(c);
        return sa.isTargetNumberValid() && canCast.test(sa);
    }

    /** Exile target creature; its controller gains life equal to its power. */
    private static boolean paysLife(final SpellAbility sa) {
        final SpellAbility gain = sa.getSubAbility();
        return sa.getApi() == ApiType.ChangeZone && sa.usesTargeting() && "Battlefield".equals(sa.getParam("Origin")) && gain != null
                && gain.getApi() == ApiType.GainLife && "TargetedController".equals(gain.getParam("Defined"))
                && sa.getHostCard().getSVar(gain.getParamOrDefault("LifeAmount", "")).endsWith("CardPower");
    }

    /** It blocks a creature with trample, whose damage would come through without it. */
    private static boolean holdsBack(final Combat combat, final Card c) {
        if (combat != null && combat.isBlocking(c)) {
            for (final Card attacker : combat.getAttackersBlockedBy(c)) {
                if (attacker.hasKeyword(Keyword.TRAMPLE)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** What the spells and abilities of the opponent on the stack take from the AI. */
    private static int burn(final Player ai) {
        int sum = 0;
        for (final SpellAbilityStackInstance entry : ai.getGame().getStack()) {
            final SpellAbility sa = entry.getSpellAbility();
            if (sa.getActivatingPlayer() == null || !sa.getActivatingPlayer().isOpponentOf(ai)) {
                continue;
            }
            for (SpellAbility part = sa; part != null; part = part.getSubAbility()) {
                final String amount = part.getApi() == ApiType.DealDamage ? "NumDmg" : part.getApi() == ApiType.LoseLife ? "LifeAmount" : null;
                if (amount == null || !part.hasParam(amount)) {
                    continue;
                }
                final String who = part.getParamOrDefault("Defined", "");
                if (part.usesTargeting() ? part.getTargets().contains(ai) : who.equals("Opponent") || who.equals("Player.Opponent") || who.equals("Player")) {
                    sum += Math.max(0, AbilityUtils.calculateAmount(part.getHostCard(), part.getParam(amount), part));
                }
            }
        }
        return sum;
    }
}
