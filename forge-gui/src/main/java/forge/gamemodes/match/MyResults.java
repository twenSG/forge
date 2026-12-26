package forge.gamemodes.match;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.google.common.eventbus.Subscribe;

import org.tinylog.Logger;

import forge.LobbyPlayer;
import forge.ai.LobbyPlayerAi;
import forge.deck.Deck;
import forge.deck.MetaDeckPack;
import forge.game.Game;
import forge.game.event.GameEventGameOutcome;
import forge.game.player.Player;
import forge.localinstance.properties.ForgeConstants;
import forge.util.FileUtil;

/**
 * Notes who won each game of a person against one AI, with the decks of both, to see which decks do well against which.
 * One line for each game: day|own deck|other deck|W or L|turns
 */
public final class MyResults {
    private static final int MOST = 3000;
    private static final int SHORTEST = Integer.getInteger("results.turns", 3); //turns; a match that is left at once is no result

    /** Games won and lost, with or against one deck. */
    public static final class Score {
        public final String deck;
        public int won, lost;

        Score(final String deck0) {
            deck = deck0;
        }

        void add(final boolean win) {
            if (win) { won++; } else { lost++; }
        }

        public int games() {
            return won + lost;
        }

        @Override
        public String toString() {
            return deck + ": " + won + " - " + lost;
        }
    }

    private final Game game;
    private final Player person, ai;
    private boolean done;

    private MyResults(final Game game0, final Player person0, final Player ai0) {
        game = game0;
        person = person0;
        ai = ai0;
    }

    /** At the start of a game. */
    public static void watch(final Game game) {
        try {
            if (game.getPlayers().size() != 2) {
                return;
            }
            final Player a = game.getPlayers().get(0), b = game.getPlayers().get(1);
            final boolean first = a.getLobbyPlayer() instanceof LobbyPlayerAi, second = b.getLobbyPlayer() instanceof LobbyPlayerAi;
            if (first != second) {
                game.subscribeToEvents(new MyResults(game, first ? b : a, first ? a : b));
            }
        } catch (final RuntimeException e) {
            Logger.error(e, "The result of this game will not be noted");
        }
    }

    @Subscribe
    public void receiveGameEvent(final GameEventGameOutcome event) {
        if (done) {
            return;
        }
        done = true;
        try {
            final LobbyPlayer winner = game.getOutcome() == null ? null : game.getOutcome().getWinningLobbyPlayer();
            final String own = name(person), other = name(ai);
            if (winner != null && event.lastTurnNumber() >= SHORTEST && !own.isEmpty() && !other.isEmpty()) {
                add(own, other, winner.equals(person.getLobbyPlayer()), event.lastTurnNumber());
            }
        } catch (final RuntimeException e) {
            Logger.error(e, "The result of this game was not noted");
        }
    }

    private static String name(final Player p) {
        final Deck deck = p.getRegisteredPlayer() == null ? null : p.getRegisteredPlayer().getDeck();
        return deck == null || deck.getName() == null ? "" : MetaDeckPack.getArchetype(deck).replace('|', '/').replaceAll("\\s+", " ").trim();
    }

    private static File file() {
        return new File(ForgeConstants.USER_DIR, "results.txt");
    }

    private static synchronized List<String> lines() {
        try {
            return file().exists() ? FileUtil.readAllLines(file(), false) : Collections.emptyList();
        } catch (final RuntimeException e) {
            Logger.error(e, "Could not read the results");
            return Collections.emptyList();
        }
    }

    private static synchronized void add(final String own, final String other, final boolean won, final int turns) {
        final File temp = new File(file().getPath() + ".new"); //an interrupted save leaves the old file as it was
        try {
            List<String> all = file().exists() ? FileUtil.readAllLines(file(), false) : new ArrayList<>();
            all.add(new SimpleDateFormat("yyyy-MM-dd").format(new Date()) + "|" + own + "|" + other + "|" + (won ? "W" : "L") + "|" + turns);
            if (all.size() > MOST) {
                all = all.subList(all.size() - MOST, all.size());
            }
            Files.write(temp.toPath(), (String.join("\n", all) + "\n").getBytes(StandardCharsets.UTF_8));
            Files.move(temp.toPath(), file().toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (final IOException | RuntimeException e) {
            Logger.error(e, "Could not save the results");
        }
    }

    /** The decks with the most games first: the own ones, or those of the opponents. */
    public static List<Score> read(final boolean own) {
        final Map<String, Score> scores = new LinkedHashMap<>();
        for (final String line : lines()) {
            final String[] parts = line.split("\\|");
            if (parts.length >= 4 && (parts[3].equals("W") || parts[3].equals("L"))) {
                scores.computeIfAbsent(parts[own ? 1 : 2], Score::new).add(parts[3].equals("W"));
            }
        }
        final List<Score> result = new ArrayList<>(scores.values());
        Collections.reverse(result); //of those with as many games, the last played first
        result.sort((x, y) -> y.games() - x.games());
        return result;
    }
}
