package forge.ai.rival;

import java.util.List;
import java.util.function.Predicate;

import forge.ai.ComputerUtilCombat;
import forge.card.MagicColor;
import forge.card.mana.ManaCostShard;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Thassa's Oracle of an opponent counts its own blue mana symbols when its ability resolves. Removed in response, it only
 * wins with an empty library.
 */
final class StopOracle {
    private StopOracle() {
    }

    static SpellAbility find(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final SpellAbility top = ai.getGame().getStack().peekAbility();
        if (top == null || !top.isTrigger() || top.getActivatingPlayer() == null || !top.getActivatingPlayer().isOpponentOf(ai) || !wins(top)) {
            return null;
        }
        final Card oracle = ai.getGame().getCardState(top.getHostCard());
        final Player opponent = top.getActivatingPlayer();
        if (oracle == null || !oracle.isInPlay() || !oracle.isCreature() || opponent.getCardsIn(ZoneType.Library).size() <= devotionWithout(opponent, oracle)) {
            return null;
        }
        for (final SpellAbility sa : choices) {
            if (!sa.usesTargeting() || !removes(sa, oracle)) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            sa.resetTargets();
            if (sa.canPlay() && sa.canTarget(oracle)) {
                sa.getTargets().add(oracle);
                if (sa.isTargetNumberValid() && canCast.test(sa)) {
                    RivalLog.answer(sa.getHostCard(), oracle);
                    return sa;
                }
                sa.resetTargets();
            }
        }
        return null;
    }

    private static boolean wins(final SpellAbility top) {
        for (SpellAbility part = top; part != null; part = part.getSubAbility()) {
            if (part.getApi() == ApiType.WinsGame) {
                return true;
            }
        }
        return false;
    }

    private static int devotionWithout(final Player opponent, final Card oracle) {
        int devotion = 0;
        for (final Card c : opponent.getCardsIn(ZoneType.Battlefield)) {
            if (!c.equals(oracle)) {
                for (final ManaCostShard shard : c.getManaCost()) {
                    devotion += shard.isColor(MagicColor.BLUE) ? 1 : 0;
                }
            }
        }
        return devotion;
    }

    private static boolean removes(final SpellAbility sa, final Card oracle) {
        if (sa.getApi() == ApiType.Destroy) {
            return !oracle.hasKeyword(forge.game.keyword.Keyword.INDESTRUCTIBLE);
        }
        if (sa.getApi() == ApiType.ChangeZone) {
            return sa.getParamOrDefault("Origin", "").contains("Battlefield") && !sa.getParamOrDefault("Destination", "").contains("Battlefield");
        }
        return sa.getApi() == ApiType.DealDamage && sa.hasParam("NumDmg")
                && AbilityUtils.calculateAmount(sa.getHostCard(), sa.getParam("NumDmg"), sa) >= ComputerUtilCombat.getDamageToKill(oracle, false);
    }
}
