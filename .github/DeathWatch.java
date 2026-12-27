import java.util.*;

import com.google.common.eventbus.Subscribe;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CardView;
import forge.game.event.*;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/** What a player dies to: the cards that took the life, the last one of them, and the answers that stayed in the hand. */
public final class DeathWatch {
    private final Game game;
    private final Map<Player, Map<String, Integer>> lost = new HashMap<>();
    private final Map<Player, String> last = new HashMap<>();
    private Player open;
    private String openKey;
    private int openAmount;

    DeathWatch(final Game game0) { game = game0; }

    private Player find(final int id) {
        for (final Player p : game.getRegisteredPlayers()) { if (p.getId() == id) { return p; } }
        return null;
    }

    private void add(final Player p, final String key, final int n) {
        lost.computeIfAbsent(p, k -> new TreeMap<>()).merge(key, n, Integer::sum);
        last.put(p, key);
    }

    private void flush() {
        if (open != null) { add(open, openKey, openAmount); open = null; }
    }

    @Subscribe
    public void receive(final GameEvent event) {
        try {
            if (event instanceof GameEventPlayerLivesChanged) {
                flush();
                final GameEventPlayerLivesChanged e = (GameEventPlayerLivesChanged) event;
                if (e.newLives() >= e.oldLives()) { return; }
                open = find(e.player().getId());
                openAmount = e.oldLives() - e.newLives();
                openKey = "own:cost";
                final SpellAbility sa = game.getStack().isResolving() ? game.getStack().peekAbility() : null;
                if (sa != null && sa.getHostCard() != null) {
                    openKey = (open.equals(sa.getActivatingPlayer()) ? "own:" : "") + sa.getHostCard().getName();
                }
            } else if (event instanceof GameEventPlayerDamaged) {
                final GameEventPlayerDamaged e = (GameEventPlayerDamaged) event;
                final CardView source = e.source();
                if (open != null && source != null) {
                    final Card c = game.findByView(source);
                    final boolean own = c != null && open.equals(c.getController());
                    add(open, (own ? "own:" : "") + source.getName() + (c != null && c.isToken() ? " token" : ""), e.amount());
                    open = null;
                }
            }
        } catch (final RuntimeException e) {
            System.out.println("ERROR DeathWatch " + e);
        }
    }

    /** loser reason | last | card:life, ... | what stayed in the hand, with the lands of the loser */
    String describe() {
        flush();
        if (game.getOutcome() == null || game.getOutcome().isDraw()) { return "none"; }
        for (final Player p : game.getRegisteredPlayers()) {
            if (game.getOutcome().isWinner(p.getRegisteredPlayer())) { continue; }
            final Player w = p.getSingleOpponent() != null ? p.getSingleOpponent() : null;
            String reason = p.getOutcome() == null ? "?" : p.getOutcome().lossState + (p.getOutcome().loseConditionSpell == null ? "" : ":" + p.getOutcome().loseConditionSpell);
            for (final Player o : game.getRegisteredPlayers()) {
                if (o != p && o.getOutcome() != null && o.getOutcome().altWinSourceName != null) { reason += ":" + o.getOutcome().altWinSourceName; }
            }
            final StringBuilder hand = new StringBuilder();
            for (final Card c : p.getCardsIn(ZoneType.Hand)) { hand.append(hand.length() == 0 ? "" : ", ").append(c.getName()); }
            int lands = 0;
            for (final Card c : p.getCardsIn(ZoneType.Battlefield)) { if (c.isLand()) { lands++; } }
            final StringBuilder cards = new StringBuilder();
            for (final Map.Entry<String, Integer> e : lost.getOrDefault(p, new TreeMap<>()).entrySet()) {
                cards.append(cards.length() == 0 ? "" : ", ").append(e.getKey()).append(':').append(e.getValue());
            }
            return reason + " | " + last.get(p) + " | " + cards + " | lands " + lands + " hand " + hand;
        }
        return "none";
    }
}
