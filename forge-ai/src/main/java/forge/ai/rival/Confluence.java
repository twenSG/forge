package forge.ai.rival;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

import forge.ai.ComputerUtilCombat;
import forge.game.ability.ApiType;
import forge.game.ability.effects.CharmEffect;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.AbilitySub;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Eldrazi Confluence. The original AI cannot choose three modes. A player's advice: the exile resets The One Ring, so that it
 * burns less, and a planeswalker comes back and can be used again in the same turn. It also ends tokens, and -3 toughness kills.
 */
final class Confluence {
    private static final String NAME = "Eldrazi Confluence", RING = "The One Ring", CHALICE = "Chalice of the Void";
    private static final int MODES = 3, SCION = 3;

    private Confluence() {
    }

    private static final class Use {
        final Card target;
        final boolean exile;
        final int modes, value;
        final boolean walker;

        Use(final Card target0, final boolean exile0, final int modes0, final int value0, final boolean walker0) {
            target = target0;
            exile = exile0;
            modes = modes0;
            value = value0;
            walker = walker0;
        }
    }

    /** What to do with the planeswalker that was used in this turn: it comes back with its first loyalty and can be used again. */
    private static int again(final Card c) {
        int first;
        try {
            first = Integer.parseInt(c.getCurrentState().getBaseLoyalty());
        } catch (final RuntimeException e) {
            return 0;
        }
        return c.getPlaneswalkerAbilityActivated() < 1 ? 0 : 6 + c.getCMC() + 2 * (first - c.getCurrentLoyalty());
    }

    private static List<Use> uses(final Player ai, final AbilitySub smaller, final AbilitySub exile, final boolean ownMain, final boolean attack) {
        final List<Use> uses = new ArrayList<>();
        if (exile != null && !attack) {
            for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
                if (!exile.canTarget(c) || c.isToken()) {
                    continue;
                }
                final int burden = c.getName().equals(RING) ? Plans.burden(c) : 0;
                if (burden >= 2 && (c.isTapped() || Plans.ringKills(ai, burden))) {
                    uses.add(new Use(c, true, 1, 3 * burden + (ai.getLife() <= 3 * burden ? 10 : 0), false));
                }
                if (ownMain && c.isPlaneswalker() && again(c) >= 8) {
                    uses.add(new Use(c, true, 1, again(c), true));
                }
            }
        }
        for (final Player opponent : ai.getOpponents()) {
            for (final Card c : opponent.getCardsIn(ZoneType.Battlefield)) {
                if (attack && (ai.getGame().getCombat() == null || !ai.getGame().getCombat().isAttacking(c))) {
                    continue;
                }
                if (exile != null && exile.canTarget(c) && (c.isToken() && c.isCreature() || c.getName().equals(CHALICE) && c.getCounters(CounterEnumType.CHARGE) > 0)) {
                    uses.add(new Use(c, true, 1, c.isToken() ? 3 + 3 * Math.max(0, c.getNetPower()) : 8, false));
                } else if (smaller != null && c.isCreature() && smaller.canTarget(c)) {
                    final int left = Math.min(c.getNetToughness(), c.getNetToughness() - c.getDamage()), modes = (left + 2) / 3;
                    if (modes >= 1 && modes <= MODES) {
                        uses.add(new Use(c, false, modes, 3 + 2 * Math.max(0, c.getNetPower()) + 2 * c.getCMC(), false));
                    }
                }
            }
        }
        uses.sort(Comparator.comparingInt((Use u) -> u.value / u.modes).reversed());
        return uses;
    }

    static SpellAbility next(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        final boolean ownMain = phase.is(PhaseType.MAIN1, ai) || phase.is(PhaseType.MAIN2, ai);
        final boolean end = !phase.isPlayerTurn(ai) && phase.is(PhaseType.END_OF_TURN);
        final boolean attack = !phase.isPlayerTurn(ai) && phase.is(PhaseType.COMBAT_DECLARE_ATTACKERS);
        if (!ai.getGame().getStack().isEmpty() || !ownMain && !end && !attack) {
            return null;
        }
        for (final SpellAbility sa : choices) {
            if (!sa.isSpell() || sa.getApi() != ApiType.Charm || sa.getHostCard() == null || !sa.getHostCard().getName().equals(NAME)) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            AbilitySub smaller = null, exile = null, scion = null;
            for (final AbilitySub mode : CharmEffect.makePossibleOptions(sa)) {
                mode.setActivatingPlayer(ai);
                mode.resetTargets();
                smaller = mode.getApi() == ApiType.Pump ? mode : smaller;
                exile = mode.getApi() == ApiType.ChangeZone ? mode : exile;
                scion = mode.getApi() == ApiType.Token ? mode : scion;
            }
            if (scion == null) {
                continue;
            }
            final List<AbilitySub> modes = new ArrayList<>();
            int value = 0;
            boolean walker = false;
            for (final Use use : uses(ai, smaller, exile, ownMain, attack)) {
                if (use.modes <= MODES - modes.size() && use.value > SCION * use.modes) {
                    for (int i = 0; i < use.modes; i++) {
                        final AbilitySub mode = (AbilitySub) (use.exile ? exile : smaller).copy(ai);
                        mode.resetTargets();
                        mode.getTargets().add(use.target);
                        modes.add(mode);
                    }
                    value += use.value;
                    walker |= use.walker;
                }
            }
            //in the own turn only for a planeswalker; all else is as good later, when the opponent has shown more
            final boolean danger = attack && ComputerUtilCombat.lifeInDanger(ai, ai.getGame().getCombat());
            if (ownMain && !walker || attack && value < (danger ? 1 : 12)) {
                continue;
            }
            while (modes.size() < MODES) {
                modes.add(scion);
            }
            sa.setSubAbility(null);
            sa.setChosenList(modes);
            CharmEffect.chainAbilities(sa, modes);
            if (sa.canPlay() && canCast.test(sa)) {
                return sa;
            }
            sa.setChosenList(null);
            sa.setSubAbility(null);
        }
        return null;
    }
}
