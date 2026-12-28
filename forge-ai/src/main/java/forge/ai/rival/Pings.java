package forge.ai.rival;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import forge.ai.ComputerUtilCard;
import forge.ai.ComputerUtilCombat;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.SpellAbilityStackInstance;
import forge.game.trigger.WrappedAbility;
import forge.game.zone.ZoneType;

/**
 * Many small damage triggers at once (Orcish Bowmasters after Brainstorm): together they kill a creature that each of them alone
 * does not kill. The original AI looks at one after the other, and sends them to the player.
 */
final class Pings {
    private static final String BOWMASTERS = "Orcish Bowmasters";
    /** The triggers that go on the stack together now. */
    private static volatile List<SpellAbility> batch = new ArrayList<>();

    private Pings() {
    }

    static void together(final List<SpellAbility> triggers) {
        final List<SpellAbility> all = new ArrayList<>();
        for (final SpellAbility sa : triggers) {
            all.add(inner(sa));
        }
        batch = all;
    }

    private static SpellAbility inner(final SpellAbility sa) {
        return sa instanceof WrappedAbility ? ((WrappedAbility) sa).getWrappedAbility() : sa;
    }

    private static boolean isSame(final SpellAbility a, final SpellAbility b) {
        return a.isTrigger() && a.getApi() == ApiType.DealDamage && a.getHostCard() != null && a.getHostCard().getName().equals(b.getHostCard().getName());
    }

    /** The damage that the own triggers on the stack already send to the card. */
    private static int aimed(final Player ai, final Card c) {
        int damage = 0;
        for (final SpellAbilityStackInstance si : ai.getGame().getStack()) {
            final SpellAbility sa = inner(si.getSpellAbility());
            if (sa != null && ai.equals(sa.getActivatingPlayer()) && sa.getApi() == ApiType.DealDamage && sa.usesTargeting() && !sa.isDividedAsYouChoose()
                    && sa.getTargets().contains(c)) {
                damage += AbilityUtils.calculateAmount(sa.getHostCard(), sa.getParam("NumDmg"), sa);
            }
        }
        return damage;
    }

    /** The creature that this trigger and the ones that follow kill together, or null for the original choice. */
    static Card aim(final Player ai, final SpellAbility aimed, final int damage) {
        final SpellAbility sa = inner(aimed);
        if (!sa.isTrigger() || damage <= 0 || sa.isDividedAsYouChoose() || !sa.usesTargeting() || sa.getMaxTargets() != 1) {
            return null;
        }
        int left = 0;
        boolean here = false;
        for (final SpellAbility other : batch) {
            here |= other == sa;
            left += isSame(other, sa) && (other == sa || other.getTargets().isEmpty()) ? 1 : 0;
        }
        left = here ? left : 1;
        final Player opponent = ai.getWeakestOpponent();
        if (opponent == null || opponent.getLife() <= left * damage && sa.canTarget(opponent)) {
            return null;
        }
        Card best = null;
        int most = 0;
        for (final Card c : opponent.getCreaturesInPlay()) {
            if (!sa.canTarget(c)) {
                continue;
            }
            final int before = aimed(ai, c);
            final int need = ComputerUtilCombat.getEnoughDamageToKill(c, 99, sa.getHostCard(), false, false) - before;
            if (need <= 0 || need > left * damage) {
                continue;
            }
            final int triggers = (need + damage - 1) / damage;
            final int value = (ComputerUtilCard.evaluateCreature(c) + 2 * Rival.importance(ai, c)) / triggers;
            //for one trigger alone the original AI knows more exceptions
            if (value > most && (triggers > 1 || before > 0) && (triggers == 1 || value >= Brain.number("pings.value", 60))) {
                best = c;
                most = value;
            }
        }
        if (best != null && here && left > 1) {
            //first what one trigger kills, if that is worth more
            for (final Card c : opponent.getCreaturesInPlay()) {
                if (sa.canTarget(c) && aimed(ai, c) == 0 && ComputerUtilCombat.getEnoughDamageToKill(c, damage, sa.getHostCard(), false, false) <= damage
                        && ComputerUtilCard.evaluateCreature(c) + 2 * Rival.importance(ai, c) > most) {
                    return c;
                }
            }
        }
        return best;
    }

    /** Orcish Bowmasters in response to a spell or ability with which the opponent draws two cards or more. */
    static SpellAbility answer(final Player ai, final SpellAbility top, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        if (top == null || top.getActivatingPlayer() == null || !top.getActivatingPlayer().isOpponentOf(ai)) {
            return null;
        }
        int draws = 0;
        for (SpellAbility part = top; part != null; part = part.getSubAbility()) {
            if (part.getApi() == ApiType.Draw && !part.usesTargeting()) {
                draws += AbilityUtils.calculateAmount(part.getHostCard(), part.getParamOrDefault("NumCards", "1"), part);
            }
        }
        if (draws < Brain.number("bowmasters.draws", 2)) {
            return null;
        }
        for (final SpellAbility sa : choices) {
            final Card c = sa.getHostCard();
            if (c != null && sa.isSpell() && c.getName().equals(BOWMASTERS) && c.isInZone(ZoneType.Hand)) {
                sa.setActivatingPlayer(ai);
                if (sa.canPlay() && canCast.test(sa)) {
                    return sa;
                }
            }
        }
        return null;
    }
}
