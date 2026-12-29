package forge.ai.rival;

import forge.ai.ComputerUtilMana;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * No spell into a Chalice of the Void that counters it. The original AI looks at this only where it judges one spell alone, not
 * in its plans and rollouts.
 */
final class Chalice {
    private Chalice() {
    }

    static boolean stops(final Player ai, final SpellAbility sa) {
        final Card host = sa.getHostCard();
        if (!sa.isSpell() || host == null || host.isInPlay()) {
            return false;
        }
        for (final Card c : ai.getGame().getCardsIn(ZoneType.Battlefield)) {
            if (c.getName().equals("Chalice of the Void") && !c.isPhasedOut() && c.getCounters(CounterEnumType.CHARGE) == value(ai, sa, host)
                    && sa.isCounterableBy(null)) {
                return true;
            }
        }
        return false;
    }

    /** The mana value on the stack, or -1 if the AI can still choose an X that is large enough. */
    private static int value(final Player ai, final SpellAbility sa, final Card host) {
        final int shards = host.getManaCost() == null ? 0 : host.getManaCost().countX();
        if (shards == 0) {
            return host.getCMC();
        }
        final Integer x = sa.getXManaCostPaid();
        if (x != null) {
            return host.getCMC() + (host.isInZone(ZoneType.Stack) ? 0 : shards * x);
        }
        return ComputerUtilMana.getAvailableManaEstimate(ai, true) >= host.getCMC() + shards ? -1 : host.getCMC();
    }
}
