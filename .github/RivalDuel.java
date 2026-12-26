import java.io.File;
import java.util.*;
import java.util.concurrent.*;

import forge.GuiDesktop;
import forge.ai.rival.RivalLog;
import forge.deck.Deck;
import forge.deck.MetaDeckPack;
import forge.game.*;
import forge.game.player.RegisteredPlayer;
import forge.gui.GuiBase;
import forge.model.FModel;
import forge.player.GamePlayerUtil;
import forge.util.MyRandom;

/**
 * AI against AI, to see if a change makes the AI stronger. Each pair of decks is played twice, the second time with the
 * AIs changed, so that a better deck does not count.
 * usage: RivalDuel [seed] [minutes] [profile] [other profile] [on|off: look ahead] [format...]
 */
public class RivalDuel {
    public static void main(final String[] args) throws Exception {
        final long seed = Long.parseLong(args[0]);
        final long end = System.currentTimeMillis() + Long.parseLong(args[1]) * 60000;
        final String[] profiles = {args[2], args[3]};
        final boolean lookAhead = args[4].equals("on");
        final List<String> formats = Arrays.asList(args).subList(5, args.length);
        GuiBase.setInterface(new GuiDesktop());
        FModel.initialize(null, null);
        final Random random = new Random(seed);
        MyRandom.setRandom(new Random(seed));
        final int[] lines = {0};
        final Map<String, Integer> counts = new TreeMap<>();
        RivalLog.to(s -> {
            counts.merge(s.substring(0, 7).trim(), 1, Integer::sum);
            if (lines[0]++ < 60) { System.out.println("LOG " + s); }
        });
        final ExecutorService one = Executors.newCachedThreadPool(r -> { final Thread t = new Thread(null, r, "Game", 1 << 26); t.setDaemon(true); return t; });
        int win = 0, loss = 0, none = 0;
        for (int pair = 0; System.currentTimeMillis() < end; pair++) {
            final String format = formats.get(random.nextInt(formats.size()));
            final Deck a = MetaDeckPack.get().getRandomDeck(format, true), b = MetaDeckPack.get().getRandomDeck(format, true);
            if (a == null || b == null) { continue; }
            final long games = random.nextLong();
            final StringBuilder text = new StringBuilder();
            for (int side = 0; side < 2; side++) {
                final int side0 = side;
                final GameRules rules = new GameRules(GameType.Constructed);
                final List<RegisteredPlayer> players = new ArrayList<>();
                players.add(new RegisteredPlayer(a).setPlayer(GamePlayerUtil.createAiPlayer("A", 0, 0, null, profiles[side])));
                players.add(new RegisteredPlayer(b).setPlayer(GamePlayerUtil.createAiPlayer("B", 1, 0, null, profiles[1 - side])));
                MyRandom.setRandom(new Random(games));
                final Match match = new Match(rules, players, "Duel");
                final Game game = match.createGame();
                game.setNoGUIUser();
                game.AI_FLAT_MONTE_CARLO = lookAhead;
                game.AI_FLAT_MONTE_CARLO_LITE = lookAhead;
                final long start = System.currentTimeMillis();
                final Future<?> run = one.submit(() -> match.startGame(game));
                String result = "none";
                try {
                    run.get(240, TimeUnit.SECONDS);
                    if (game.getOutcome() != null && !game.getOutcome().isDraw()) {
                        final boolean first = game.getOutcome().getWinningLobbyPlayer().getName().equals("A");
                        result = first == (side0 == 0) ? "win" : "loss";
                    }
                } catch (TimeoutException e) {
                    game.setGameOver(GameEndReason.Draw);
                    run.cancel(true);
                } catch (ExecutionException e) {
                    System.out.println("ERROR " + e.getCause());
                    e.getCause().printStackTrace(System.out);
                }
                if (result.equals("win")) { win++; } else if (result.equals("loss")) { loss++; } else { none++; }
                text.append(' ').append(result).append(' ').append((System.currentTimeMillis() - start) / 1000).append('s');
            }
            System.out.println("PAIR " + format + " | " + MetaDeckPack.getArchetype(a) + " | " + MetaDeckPack.getArchetype(b) + " |" + text);
            System.out.println("SUM " + win + " " + loss + " " + none);
        }
        System.out.println("COUNTS " + counts);
        System.out.println("TOTAL " + win + " " + loss + " " + none);
        System.out.flush();
        Runtime.getRuntime().halt(0);
    }
}
