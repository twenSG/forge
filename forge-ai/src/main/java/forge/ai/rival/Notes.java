package forge.ai.rival;

import java.util.WeakHashMap;

import forge.game.player.Player;

/**
 * What the AI keeps in mind for a player. Players of two games can be equal, and a WeakHashMap keeps the first of two equal keys:
 * the notes of the second game would go away as soon as the first game is out of memory.
 */
final class Notes<V> extends WeakHashMap<Player, V> {
    @Override
    public V put(final Player player, final V value) {
        final V before = remove(player);
        super.put(player, value);
        return before;
    }

    /** The notes of a game that is over are not for the equal player of the next one. */
    @Override
    public V get(final Object player) {
        if (player instanceof Player) {
            for (final Player known : keySet()) {
                if (known != player && known.equals(player) && known.getGame() != ((Player) player).getGame() && known.getGame().isGameOver()) {
                    remove(known);
                    return null;
                }
            }
        }
        return super.get(player);
    }
}
