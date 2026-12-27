package forge.ai.rival;

import java.util.function.Consumer;

import forge.game.card.Card;
import forge.game.card.CardCollectionView;
import forge.game.player.Player;

/** What Rival decided and why, for tests. Off in the app. */
public final class RivalLog {
    private static Consumer<String> out;

    private RivalLog() {
    }

    public static void to(final Consumer<String> out0) {
        out = out0;
    }

    static void counter(final Player ai, final Card spell, final int value, final int from, final boolean result) {
        if (out != null && !ai.getGame().isSimulationCopy()) {
            out.accept((result ? "COUNTER " : "LET GO ") + spell.getName() + " " + value + "/" + from + " in " + DeckReader.read(spell.getOwner()));
        }
    }

    static void answer(final Card answer, final Card threat) {
        if (out != null && !threat.getGame().isSimulationCopy()) {
            out.accept("ANSWER  " + answer.getName() + " to " + threat.getName());
        }
    }

    static void land(final Card city, final Card land, final Card spell) {
        if (out != null && !city.getGame().isSimulationCopy()) {
            out.accept("FLOAT   " + city.getName() + ", then " + land.getName() + " for " + spell.getName());
        }
    }

    static void time(final String when, final Card c) {
        if (out != null && !c.getGame().isSimulationCopy()) {
            out.accept("TIMING  " + c.getName() + " " + when);
        }
    }

    static void pile(final Card c, final int score) {
        if (out != null && !c.getGame().isSimulationCopy()) {
            out.accept("PILE    " + c.getName() + " " + score + " library " + c.getOwner().getCardsIn(forge.game.zone.ZoneType.Library).size());
        }
    }

    static void dig(final Card c, final boolean danger) {
        if (out != null) {
            out.accept("DIG     " + c.getName() + (danger ? " in danger" : ""));
        }
    }

    static void learned(final Iterable<String> cards) {
        if (out != null) {
            out.accept("LEARNED " + cards);
        }
    }

    static void discard(final Player ai, final Card best, final CardCollectionView choices) {
        if (out != null && !ai.getGame().isSimulationCopy()) {
            out.accept("DISCARD " + best.getName() + " of " + choices);
        }
    }
}
