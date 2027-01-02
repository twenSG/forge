package forge.ai.rival;

import forge.game.ability.ApiType;
import forge.game.spellability.AbilitySub;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.SpellAbilityCondition;

/**
 * Pyroblast and Hydroblast: "counter target spell if it's blue". The AI asks each mode of a modal spell before the mode is a part of the spell.
 * The condition then looks for the targets in the spell, does not find those of the mode, and is never met: the AI never cast these cards.
 */
public final class Modes {
    /** For a duel: the player with this name plays as before. */
    private static final String BLIND = System.getProperty("rival.blind");

    private Modes() { }

    /** Whether the condition is met, for a mode that is not chosen yet with its own targets. */
    public static boolean areMet(final SpellAbilityCondition condition, final SpellAbility sa) {
        if (sa instanceof AbilitySub && sa.usesTargeting() && sa.getParent() != null && sa.getParent().getApi() == ApiType.Charm && !isPart(sa)
                && (BLIND == null || sa.getActivatingPlayer() == null || !BLIND.equals(sa.getActivatingPlayer().getLobbyPlayer().getName()))) {
            final AbilitySub mode = (AbilitySub) sa;
            final SpellAbility parent = mode.getParent();
            mode.setParent(null);
            try {
                return condition.areMet(mode);
            } finally {
                mode.setParent(parent);
            }
        }
        return condition.areMet(sa);
    }

    private static boolean isPart(final SpellAbility mode) {
        for (SpellAbility sa = mode.getRootAbility(); sa != null; sa = sa.getSubAbility()) {
            if (sa == mode) {
                return true;
            }
        }
        return false;
    }
}
