package forge.ai.rival;

import java.util.List;
import java.util.function.Predicate;

import forge.ai.ComputerUtilMana;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardCollectionView;
import forge.game.card.CardLists;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * A fetch land that is not needed for mana now waits, and finds a land that surveils (Undercity Sewers) in the end step of the
 * opponent: the next draw is looked at, and the land that comes into play tapped costs nothing (a player's advice).
 */
final class SurveilLand {
    /** The turn in which the next land from the library is one that surveils. */
    private static volatile int turn = -1;

    private SurveilLand() {
    }

    private static boolean surveils(final Card c) {
        return c.isLand() && c.getOracleText().toLowerCase(java.util.Locale.ROOT).contains("surveil 1");
    }

    /** Whether the fetch land finds one. */
    private static boolean finds(final Player ai, final SpellAbility sa) {
        if (sa == null || !Timing.isFetch(sa) || !sa.hasParam("ChangeType")) {
            return false;
        }
        final CardCollection lands = CardLists.getValidCards(ai.getCardsIn(ZoneType.Library), sa.getParam("ChangeType").split(","), ai, sa.getHostCard(), sa);
        return lands.anyMatch(SurveilLand::surveils);
    }

    /** Whether one more land that is untapped would make a spell possible that is not possible now. */
    private static boolean needsManaNow(final Player ai) {
        final int mana = ComputerUtilMana.getAvailableManaEstimate(ai, true);
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            final SpellAbility sa = c.isLand() ? null : c.getFirstSpellAbility();
            if (sa == null || c.getCMC() > mana + 1) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            if (!ComputerUtilMana.canPayManaCost(sa, ai, 0, false)) {
                return true;
            }
        }
        return false;
    }

    private static boolean feedsACreature(final Player ai) {
        return ai.getCreaturesInPlay().anyMatch(c -> c.getName().equals("Moonshadow") || c.getOracleText().contains("Landfall"));
    }

    static boolean waits(final Player ai, final SpellAbility sa) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        return phase.isPlayerTurn(ai) && ai.getGame().getStack().isEmpty() && ai.getLife() > 2 && finds(ai, sa) && !needsManaNow(ai) && !feedsACreature(ai);
    }

    static SpellAbility next(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        if (!phase.is(PhaseType.END_OF_TURN) || !phase.getPlayerTurn().isOpponentOf(ai) || !ai.getGame().getStack().isEmpty() || ai.getLife() <= 2) {
            return null;
        }
        for (final SpellAbility sa : choices) {
            if (finds(ai, sa)) {
                sa.setActivatingPlayer(ai);
                if (sa.canPlay() && canCast.test(sa)) {
                    turn = phase.getTurn();
                    return sa;
                }
            }
        }
        return null;
    }

    static Card search(final Player ai, final CardCollectionView options) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        if (turn != phase.getTurn() || phase.isPlayerTurn(ai)) {
            return null;
        }
        for (final Card c : options) {
            if (surveils(c)) {
                return c;
            }
        }
        return null;
    }
}
