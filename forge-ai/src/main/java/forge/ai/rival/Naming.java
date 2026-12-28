package forge.ai.rival;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import forge.StaticData;
import forge.ai.AiCardMemory;
import forge.ai.NamedDiscard;
import forge.ai.PlayerControllerAi;
import forge.ai.simulation.DeckPlan;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.item.PaperCard;

/**
 * The name for Cabal Therapy. The original AI looks through the library of the opponent, which no player can. This one knows the
 * cards of the hand that were shown, and else what the deck that the opponent shows usually plays.
 */
final class Naming {
    private static final String FORCE = "Force of Will";

    private Naming() {
    }

    static String name(final Player ai, final SpellAbility sa) {
        if (!NamedDiscard.LOGIC.equals(sa.getParam("AILogic"))) {
            return null;
        }
        final Player opponent = NamedDiscard.discardTarget(sa);
        if (opponent == null || opponent.equals(ai)) {
            return null; //its own plan
        }
        final String known = known(ai, opponent);
        if (known != null) {
            return known;
        }
        final DeckReader.Reading reading = DeckReader.read(opponent);
        final boolean combo = ai.getController() instanceof PlayerControllerAi
                && ((PlayerControllerAi) ai.getController()).getAi().deckPlan(ai).archetype == DeckPlan.Archetype.COMBO;
        if (reading.archetype == null || reading.confidence < Brain.number("sure", 40)) {
            return FORCE; //more than half of the decks play it
        }
        final int[] force = reading.archetype.cards.get(FORCE);
        if (combo && force != null && force[0] >= 70 && seen(opponent, FORCE) < 2) {
            return FORCE;
        }
        String best = null;
        double most = 0;
        for (final Map.Entry<String, int[]> entry : reading.archetype.cards.entrySet()) {
            final double value = entry.getValue()[0] * (30 + entry.getValue()[1]) * Math.pow(0.6, seen(opponent, entry.getKey()));
            if (value > most && !isLand(entry.getKey())) {
                most = value;
                best = entry.getKey();
            }
        }
        return best == null ? FORCE : best;
    }

    /** The best name among the cards of the hand that were revealed. */
    private static String known(final Player ai, final Player opponent) {
        final Set<Card> revealed = AiCardMemory.getMemorySet(ai, AiCardMemory.MemorySet.REVEALED_CARDS);
        if (revealed == null) {
            return null;
        }
        final Map<String, Integer> values = new HashMap<>();
        for (final Card c : opponent.getCardsIn(ZoneType.Hand)) {
            if (!c.isLand() && revealed.contains(c)) {
                values.merge(c.getName(), 20 + Rival.importance(ai, c) + Brain.bonus("discard", ai, c), Integer::sum);
            }
        }
        return values.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
    }

    private static int seen(final Player opponent, final String name) {
        int result = 0;
        for (final ZoneType zone : new ZoneType[] {ZoneType.Battlefield, ZoneType.Graveyard, ZoneType.Exile}) {
            for (final Card c : opponent.getCardsIn(zone)) {
                result += name.equals(c.getName()) ? 1 : 0;
            }
        }
        return result;
    }

    private static boolean isLand(final String name) {
        final PaperCard card = StaticData.instance().getCommonCards().getCard(name);
        return card == null || card.getRules().getType().isLand();
    }
}
