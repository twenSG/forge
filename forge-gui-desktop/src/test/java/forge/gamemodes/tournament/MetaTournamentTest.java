package forge.gamemodes.tournament;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertNull;
import static org.testng.Assert.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.testng.annotations.Test;

import forge.ai.AITest;
import forge.deck.Deck;
import forge.gamemodes.tournament.MetaTournament.Award;
import forge.gamemodes.tournament.MetaTournament.Outcome;
import forge.gamemodes.tournament.MetaTournament.Preset;

public class MetaTournamentTest extends AITest {
    private static Deck deck() {
        final Deck deck = new Deck("My | deck");
        deck.getMain().add("Mountain", 60);
        return deck;
    }

    /** Plays a tournament to its end, and saves and loads it before each match. */
    private static Outcome play(final int rounds, final int cut, final boolean win) {
        MetaTournament t = MetaTournament.start("Test", "Modern", rounds, cut, 3, deck());
        final List<String> players = t.toLines().stream().filter(l -> l.startsWith("player=")).toList();
        assertEquals(players.size(), MetaTournament.playersFor(rounds));
        assertEquals(players.stream().distinct().count(), players.size());
        for (int match = 1; match < 20; match++) {
            final String before = t.getStandingsText() + t.getRoundName() + t.getOpponentName();
            t = MetaTournament.load(splitLines(t.toLines()));
            assertEquals(t.getStandingsText() + t.getRoundName() + t.getOpponentName(), before);
            //a loaded deck names its type, so the text settles after the first time
            final List<String> saved = splitLines(t.toLines());
            t = MetaTournament.load(saved);
            assertEquals(splitLines(t.toLines()), saved);
            assertFalse(t.getOpponentName().isEmpty());
            assertFalse(t.getStandingsText().isEmpty());
            t.pickPairing();
            final Outcome outcome = t.finishMatch(win, win ? 2 : 1, win ? 1 : 2);
            if (outcome.over()) {
                assertEquals(match, win ? rounds + (cut == 0 ? 0 : cut == 4 ? 2 : 3) : rounds);
                return outcome;
            }
        }
        throw new AssertionError("It does not end");
    }

    private static List<String> splitLines(final List<String> lines) {
        return Arrays.asList(String.join("\n", lines).split("\\r?\\n"));
    }

    @Test
    public void winningEveryMatchWinsTheCup() {
        for (final Preset preset : Preset.values()) {
            final int before = MetaTournament.getTrophies().size();
            final Outcome outcome = play(preset.rounds, preset.cut, true);
            assertEquals(outcome.trophies().get(0).award(), Award.CHAMPION, preset + ": " + outcome.text());
            assertEquals(outcome.trophies().get(1).award(), Award.UNDEFEATED);
            assertEquals(MetaTournament.getTrophies().size(), before + 2);
            assertEquals(MetaTournament.getTrophies().get(0), outcome.trophies().get(0));
            assertNull(MetaTournament.get());
        }
    }

    @Test
    public void losingEveryMatchWinsNothing() {
        for (int rounds = MetaTournament.MIN_ROUNDS; rounds <= MetaTournament.MAX_ROUNDS; rounds++) {
            assertTrue(play(rounds, 4, false).trophies().isEmpty());
        }
    }

    @Test
    public void bracketIsSeeded() {
        assertEquals(MetaTournament.bracketOrder(4), List.of(0, 3, 1, 2));
        assertEquals(MetaTournament.bracketOrder(8), List.of(0, 7, 3, 4, 1, 6, 2, 5));
    }
}
