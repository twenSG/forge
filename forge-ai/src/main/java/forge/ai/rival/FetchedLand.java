package forge.ai.rival;

import java.util.ArrayList;
import java.util.List;

import forge.card.MagicColor;
import forge.card.mana.ManaCostShard;
import forge.game.card.Card;
import forge.game.card.CardCollectionView;
import forge.game.phase.PhaseHandler;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Which land a fetch land finds: the one that makes the cards in the hand castable. The original AI takes the basic land type
 * that it has least of, and does not look at the colors of the hand (Savannah for a hand full of blue cards).
 */
final class FetchedLand {
    private static final String[] TYPES = {"Plains", "Island", "Swamp", "Mountain", "Forest"};

    private FetchedLand() {
    }

    static Card search(final Player ai, final CardCollectionView options) {
        if (options.size() < 2 || !options.allMatch(FetchedLand::isTyped)) {
            return null;
        }
        final List<Integer> ready = new ArrayList<>(), all = new ArrayList<>();
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            final int colors = colors(c);
            if (!c.getManaAbilities().isEmpty()) {
                all.add(colors);
                if (c.isUntapped() && !c.isSick()) {
                    ready.add(colors);
                }
            }
        }
        final List<Integer> later = new ArrayList<>(all);
        int known = 0;
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (c.isLand() && !c.getManaAbilities().isEmpty()) {
                later.add(colors(c));
            }
        }
        for (final int colors : later) {
            known |= colors;
        }
        final int[] deck = new int[5];
        for (final ZoneType zone : new ZoneType[] {ZoneType.Library, ZoneType.Hand}) {
            for (final Card c : ai.getCardsIn(zone)) {
                for (int i = 0; i < 5 && !c.isLand(); i++) {
                    deck[i] += (needed(c).stream().anyMatch(has(i)) ? 1 : 0);
                }
            }
        }
        final int most = Math.max(1, java.util.Arrays.stream(deck).max().getAsInt());
        Card best = null;
        double bestValue = 0;
        for (final Card land : options) {
            final double value = value(ai, land, ready, all, later, known, deck, most);
            if (best == null || value > bestValue) {
                best = land;
                bestValue = value;
            }
        }
        return best;
    }

    private static double value(final Player ai, final Card land, final List<Integer> ready, final List<Integer> all, final List<Integer> later, final int known, final int[] deck, final int most) {
        final int colors = colors(land);
        final boolean tapped = land.getReplacementEffects().anyMatch(r -> "Card.Self".equals(r.getParam("ValidCard")) && "Battlefield".equals(r.getParam("Destination")));
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        final boolean main = phase.isPlayerTurn(ai) && phase.getPhase().isMain();
        double value = 0;
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            final SpellAbility sa = c.isLand() ? null : c.getFirstSpellAbility();
            if (sa == null) {
                continue;
            }
            if (!tapped && (main || c.isInstant()) && c.getCMC() <= ready.size() + 1 && pays(c, ready, colors)) {
                value += 6;
            }
            if (pays(c, all, colors)) {
                value += c.getCMC() <= all.size() + 2 ? 8 : 3;
            } else if (pays(c, later, colors)) {
                value += c.getCMC() <= all.size() + 3 ? 4 : 2;
            }
        }
        for (int i = 0; i < 5; i++) {
            if ((colors & 1 << i) != 0) {
                value += ((known & 1 << i) == 0 ? 6.0 : 2.0) * deck[i] / most;
            }
        }
        if (land.isCreature()) {
            value -= 10; //Dryad Arbor
        }
        return tapped ? value - 1 : value;
    }

    private static boolean isTyped(final Card c) {
        if (c.isLand()) {
            for (final String type : TYPES) {
                if (c.getType().hasSubtype(type)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static java.util.function.Predicate<Integer> has(final int color) {
        return mask -> (mask & 1 << color) != 0;
    }

    private static int colors(final Card c) {
        int result = 0;
        for (int i = 0; i < 5; i++) {
            final String color = MagicColor.toShortString(MagicColor.WUBRG[i]);
            for (final SpellAbility sa : c.getManaAbilities()) {
                if (sa.canProduce(color)) {
                    result |= 1 << i;
                    break;
                }
            }
        }
        return result;
    }

    /** The colored symbols of the cost, each as a set of colors. */
    private static List<Integer> needed(final Card c) {
        final List<Integer> result = new ArrayList<>();
        if (c.getManaCost() != null) {
            for (final ManaCostShard shard : c.getManaCost()) {
                int mask = 0;
                for (int i = 0; i < 5; i++) {
                    mask |= (shard.getColorMask() & MagicColor.WUBRG[i]) != 0 ? 1 << i : 0;
                }
                if (mask != 0 && !shard.isPhyrexian() && !shard.isOr2Generic()) {
                    result.add(mask);
                }
            }
        }
        return result;
    }

    private static boolean pays(final Card c, final List<Integer> sources, final int land) {
        final List<Integer> with = new ArrayList<>(sources);
        with.add(land);
        return pays(needed(c), 0, with);
    }

    /** Each symbol gets a source of its own. */
    private static boolean pays(final List<Integer> needed, final int from, final List<Integer> sources) {
        if (from >= needed.size()) {
            return true;
        }
        if (needed.size() - from > sources.size()) {
            return false;
        }
        for (int i = 0; i < sources.size(); i++) {
            if ((sources.get(i) & needed.get(from)) != 0 && !sources.subList(0, i).contains(sources.get(i))) {
                final List<Integer> rest = new ArrayList<>(sources);
                rest.remove(i);
                if (pays(needed, from + 1, rest)) {
                    return true;
                }
            }
        }
        return false;
    }
}
