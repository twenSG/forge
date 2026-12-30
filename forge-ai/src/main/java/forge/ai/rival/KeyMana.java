package forge.ai.rival;

import java.util.List;
import java.util.function.Predicate;

import forge.ai.ComputerUtilMana;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Manifold Key or Voltaic Key untaps Grim Monolith: two more mana for each key (a player's question). The original AI does it
 * often, but does not see that a spell in the hand needs just this mana.
 */
final class KeyMana {
    private static final int GAIN = 2;

    private KeyMana() {
    }

    private static boolean isKey(final Card c) {
        return c.getName().equals("Manifold Key") || c.getName().equals("Voltaic Key");
    }

    private static boolean isMonolith(final Card c) {
        return c.getName().equals("Grim Monolith") || c.getName().equals("Basalt Monolith");
    }

    static SpellAbility next(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        if (!ai.getGame().getStack().isEmpty() || !phase.is(PhaseType.MAIN1, ai) && !phase.is(PhaseType.MAIN2, ai)) {
            return null;
        }
        int keys = 0, others = 0;
        Card tapped = null, untapped = null;
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            keys += isKey(c) && c.isUntapped() ? 1 : 0;
            if (isMonolith(c)) {
                tapped = c.isTapped() ? c : tapped;
                untapped = c.isTapped() ? untapped : c;
            } else {
                others += c.isUntapped() && !c.getManaAbilities().isEmpty() ? 1 : 0;
            }
        }
        //with an untapped one its own mana must pay for the key, so nothing else may be able to
        final Card monolith = tapped != null ? tapped : others == 0 && ai.getManaPool().totalMana() == 0 ? untapped : null;
        if (keys == 0 || monolith == null) {
            return null;
        }
        final int mana = ComputerUtilMana.getAvailableManaEstimate(ai, true);
        boolean helps = false;
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            helps |= !c.isLand() && c.isColorless() && c.getCMC() > mana && c.getCMC() <= mana + GAIN * keys && !(c.getType().isLegendary() && ai.isCardInPlay(c.getName()));
        }
        if (!helps) {
            return null;
        }
        for (final SpellAbility sa : choices) {
            if (sa.getHostCard() == null || !isKey(sa.getHostCard()) || !sa.isActivatedAbility() || sa.getApi() != ApiType.Untap) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            sa.resetTargets();
            if (sa.canTarget(monolith)) {
                sa.getTargets().add(monolith);
                if (sa.canPlay() && canCast.test(sa)) {
                    return sa;
                }
            }
        }
        return null;
    }
}
