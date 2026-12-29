package forge.ai.rival;

import java.util.Set;

import forge.ai.ComputerUtilCard;
import forge.game.card.Card;
import forge.game.card.CardUtil;
import forge.game.card.CounterEnumType;
import forge.game.combat.CombatUtil;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Phelia, Exuberant Shepherd exiles a permanent until the end step. A token never comes back, Chalice of the Void comes back
 * without counters and Mox Diamond without mana; an own Quantum Riddler draws again, stays although it was warped, and Phelia
 * grows. A creature of the opponent only goes away as a blocker, so not one that does something when it enters.
 */
final class Phelia {
    private static final Set<String> WORSE = Set.of("Chrome Mox", "Mox Diamond");

    private Phelia() {
    }

    static boolean aims(final Player ai, final SpellAbility sa) {
        if (!sa.usesTargeting()) {
            return false;
        }
        Card best = null;
        int most = 0;
        for (final Card c : CardUtil.getValidCardsToTarget(sa)) {
            final int value = c.getController().isOpponentOf(ai) ? theirs(ai, c) : c.getController().equals(ai) && c.getOwner().equals(ai) ? own(c) : 0;
            if (value > most) {
                best = c;
                most = value;
            }
        }
        sa.resetTargets();
        if (best != null) {
            sa.getTargets().add(best);
        }
        return sa.isTargetNumberValid();
    }

    /** Chalice of the Void of the opponent stops a card in the hand, and the AI does not die without Phelia as a blocker. */
    static boolean unlocks(final Player ai) {
        int damage = 0;
        boolean stopped = false;
        for (final Player opponent : ai.getOpponents()) {
            for (final Card c : opponent.getCreaturesInPlay()) {
                damage += Math.max(0, c.getNetCombatDamage());
            }
            for (final Card chalice : opponent.getCardsIn(ZoneType.Battlefield)) {
                final int counters = chalice.getName().equals("Chalice of the Void") ? chalice.getCounters(CounterEnumType.CHARGE) : 0;
                stopped |= counters > 0 && ai.getCardsIn(ZoneType.Hand).anyMatch(c -> !c.isLand() && c.getCMC() == counters);
            }
        }
        return stopped && damage < ai.getLife();
    }

    private static int theirs(final Player ai, final Card c) {
        if (c.getOwner().equals(ai)) {
            return 500; //comes back to the AI
        }
        if (c.isToken()) {
            return c.isCreature() ? 150 + ComputerUtilCard.evaluateCreature(c) : 100;
        }
        if (c.getName().equals("Chalice of the Void")) {
            return c.getCounters(CounterEnumType.CHARGE) > 0 ? 400 : 0;
        }
        if (WORSE.contains(c.getName())) {
            return 260;
        }
        return c.isCreature() && !c.hasETBTrigger(false) && CombatUtil.canBlock(c) ? 80 + c.getNetPower() : 0;
    }

    private static int own(final Card c) {
        if (c.isToken()) {
            return 0;
        }
        if (c.isCreature() && c.hasETBTrigger(false)) {
            return 280 + 10 * c.getCMC();
        }
        if (c.isPlaneswalker() && c.getName().equals("Teferi, Time Raveler")) {
            return c.getCurrentLoyalty() < 4 ? 200 : 0;
        }
        return c.isCreature() && !c.isAttacking() ? 70 : 0; //only the counter for Phelia
    }
}
