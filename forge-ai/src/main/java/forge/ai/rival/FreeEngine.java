package forge.ai.rival;

import java.util.List;
import java.util.function.Predicate;

import forge.game.card.Card;
import forge.game.card.CardCollectionView;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Aluren or Omniscience with Acererak the Archlich wins at once: Acererak comes back to the hand each time and goes through
 * Lost Mine of Phandelver, whose Dark Pool takes a life. The original AI plays that loop when the engine is in play. Here:
 * how the engine gets there. Show and Tell puts in the engine, and not Atraxa or Acererak itself.
 */
final class FreeEngine {
    private static final String ALUREN = "Aluren", OMNISCIENCE = "Omniscience", ACERERAK = "Acererak the Archlich", SHOW = "Show and Tell";

    private FreeEngine() {
    }

    private static Card named(final CardCollectionView cards, final String name) {
        for (final Card c : cards) {
            if (c.getName().equals(name)) {
                return c;
            }
        }
        return null;
    }

    /** Acererak in the hand, no engine in play, and Tomb of Annihilation not completed. */
    private static boolean isReady(final Player ai) {
        return named(ai.getCardsIn(ZoneType.Hand), ACERERAK) != null && !ai.isCardInPlay(ALUREN) && !ai.isCardInPlay(OMNISCIENCE)
                && named(ai.getCompletedDungeons(), "Tomb of Annihilation") == null;
    }

    /** What an effect puts from the hand onto the battlefield; null for the original choice. */
    static Card choose(final Player ai, final CardCollectionView options) {
        if (!isReady(ai)) {
            return null;
        }
        final Card aluren = named(options, ALUREN);
        return aluren != null ? aluren : named(options, OMNISCIENCE);
    }

    /** Aluren itself if there is mana for it, because Show and Tell also gives the opponent a card; else Show and Tell. */
    static SpellAbility next(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        if (!ai.getGame().getStack().isEmpty() || !phase.is(PhaseType.MAIN1, ai) && !phase.is(PhaseType.MAIN2, ai) || !isReady(ai)) {
            return null;
        }
        final CardCollectionView hand = ai.getCardsIn(ZoneType.Hand);
        final boolean held = named(hand, ALUREN) != null || named(hand, OMNISCIENCE) != null;
        SpellAbility show = null;
        for (final SpellAbility sa : choices) {
            final Card c = sa.getHostCard();
            if (c == null || !sa.isSpell() || !c.isInZone(ZoneType.Hand) || !c.getName().equals(ALUREN) && !c.getName().equals(SHOW)) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            if (!sa.canPlay() || !canCast.test(sa)) {
                continue;
            }
            if (c.getName().equals(ALUREN)) {
                return sa;
            }
            show = held ? sa : show;
        }
        return show;
    }
}
