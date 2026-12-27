package forge.ai.rival;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

import forge.StaticData;
import forge.ai.simulation.GameCopier;
import forge.game.Game;
import forge.game.GameObject;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.zone.Zone;
import forge.game.zone.ZoneType;
import forge.item.PaperCard;

/**
 * Fair play in the look-ahead. The original one mixes the hidden cards of the opponent, so it knows which cards the deck
 * has. Rival imagines other ones: typical cards of the deck that it has recognized, or of a random recent deck. In a later
 * game of a match, with a deck that it has recognized, it may know all.
 */
final class Unknown {
    /** Enough for a look-ahead of a few turns: the hand and the next cards. */
    private static final int NEXT_CARDS = 4;

    private Unknown() {
    }

    /** Changes the copied game: the hidden cards of the hand, and the top of the library. */
    static void replace(final Game simGame, final GameCopier copier, final Player ai, final Random random) {
        for (final Player sim : simGame.getPlayers()) {
            final GameObject original = copier.reverseFind(sim);
            if (!(original instanceof Player) || !((Player) original).isOpponentOf(ai) || DeckReader.isKnown((Player) original)) {
                continue;
            }
            final DeckReader.Archetype deck = DeckReader.imagine((Player) original, ai, random);
            if (deck == null) {
                continue;
            }
            replace(sim, sim.getZone(ZoneType.Hand), Integer.MAX_VALUE, deck, copier, ai, random);
            replace(sim, sim.getZone(ZoneType.Library), NEXT_CARDS, deck, copier, ai, random);
        }
    }

    private static void replace(final Player sim, final Zone zone, final int most, final DeckReader.Archetype deck, final GameCopier copier, final Player ai, final Random random) {
        final List<Card> cards = new ArrayList<>(zone.getCards());
        boolean changed = false;
        for (int i = 0; i < cards.size() && i < most; i++) {
            final GameObject original = copier.reverseFind(cards.get(i));
            if (!(original instanceof Card) || ((Card) original).getView().canBeShownTo(ai.getView())
                    || original == ((Card) original).getOwner().getKnownTopCard() && ((Card) original).getOwner().isKnownTopCardStillOnTop()) {
                continue;
            }
            final PaperCard paper = pick(deck, random);
            if (paper != null) {
                cards.set(i, Card.fromPaperCard(paper, sim));
                changed = true;
            }
        }
        if (changed) {
            zone.setCards(cards);
        }
    }

    /** A card of the deck, more often one that most lists play. */
    private static PaperCard pick(final DeckReader.Archetype deck, final Random random) {
        int sum = 0;
        for (final int[] entry : deck.cards.values()) {
            sum += entry[0];
        }
        if (sum <= 0) {
            return null;
        }
        int at = random.nextInt(sum);
        for (final Map.Entry<String, int[]> entry : deck.cards.entrySet()) {
            at -= entry.getValue()[0];
            if (at < 0) {
                return StaticData.instance().getCommonCards().getCard(entry.getKey());
            }
        }
        return null;
    }
}
