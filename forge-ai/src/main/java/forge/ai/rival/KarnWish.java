package forge.ai.rival;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import forge.ai.ComputerUtilMana;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollectionView;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Karn, the Great Creator: his second ability finds the card that wins or the answer in the sideboard. With Mycosynth
 * Lattice the lands of the opponent are artifacts too, and Karn stops them.
 */
final class KarnWish {
    private static final String KARN = "Karn, the Great Creator", LATTICE = "Mycosynth Lattice", BRIDGE = "Ensnaring Bridge";
    private static final List<String> GRAVEYARD_HATE = Arrays.asList("Tormod's Crypt", "Soul-Guide Lantern", "Unlicensed Hearse", "Silent Gravestone", "Grafdigger's Cage");
    private static final List<String> REMOVAL = Arrays.asList("Portable Hole", "Perilous Snare", "Walking Ballista", "Engineered Explosives");
    /** To go on with, the best first. */
    private static final List<String> VALUE = Arrays.asList("The One Ring", "Paradox Engine", "Mystic Forge", "Cityscape Leveler", "Extinguisher Battleship",
            "Trinisphere", "Disruptor Flute", "Liquimetal Coating");
    private static final Set<String> GRAVEYARD_DECKS = new HashSet<>(Arrays.asList("Hogaak", "Reanimator", "Dredge", "Oops", "Reanimate", "Doomsday"));

    private KarnWish() {
    }

    private static Card karn(final Player ai) {
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (c.getName().equals(KARN)) {
                return c;
            }
        }
        return null;
    }

    static boolean isIn(final Player ai) {
        return karn(ai) != null;
    }

    /** With Mycosynth Lattice his Karn stops the own lands too: nobody can do anything until a library is empty. */
    private static boolean locksBoth(final Player ai) {
        return named(ai.getOpponents().getCardsIn(ZoneType.Battlefield), KARN) != null;
    }

    /** Whether Mycosynth Lattice can come in this turn, from the hand or with the second ability of Karn. */
    static boolean locksNow(final Player ai) {
        final int mana = ComputerUtilMana.getAvailableManaEstimate(ai, true);
        final Card karn = karn(ai);
        return !locksBoth(ai) && mana >= 6 && (named(ai.getCardsIn(ZoneType.Hand), LATTICE) != null
                || karn != null && karn.getCurrentLoyalty() >= 2 && named(ai.getCardsIn(ZoneType.Sideboard), LATTICE) != null);
    }

    /** Whether Karn takes a card in this turn. */
    static boolean wishes(final Player ai) {
        final Card karn = karn(ai);
        return karn != null && karn.getCurrentLoyalty() >= 3 && named(ai.getCardsIn(ZoneType.Hand), LATTICE) == null
                && choose(ai, ai.getCardsIn(ZoneType.Sideboard)) != null;
    }

    private static Card named(final CardCollectionView cards, final String name) {
        for (final Card c : cards) {
            if (c.getName().equals(name)) {
                return c;
            }
        }
        return null;
    }

    private static int damage(final Player ai) {
        int damage = 0;
        for (final Player opponent : ai.getOpponents()) {
            for (final Card c : opponent.getCreaturesInPlay()) {
                damage += Math.max(0, c.getNetCombatDamage());
            }
        }
        return damage;
    }

    private static boolean usesTheGraveyard(final Player ai) {
        for (final Player opponent : ai.getOpponents()) {
            final DeckReader.Reading reading = DeckReader.read(opponent);
            for (final String word : GRAVEYARD_DECKS) {
                if (reading.archetype != null && reading.confidence >= 50 && reading.archetype.name.contains(word)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The card from the sideboard or from exile, or null for the original choice. */
    static Card choose(final Player ai, final CardCollectionView options) {
        if (karn(ai) == null) {
            return null;
        }
        final int mana = ComputerUtilMana.getAvailableManaEstimate(ai, true), lands = ComputerUtilMana.getAvailableManaEstimate(ai, false);
        final int damage = damage(ai);
        final Card lattice = locksBoth(ai) ? null : named(options, LATTICE);
        if (lattice != null && mana >= lattice.getCMC() && ai.getLife() > 2 * damage) {
            return lattice; //now; it does not stop creatures that are in play
        }
        if (damage > 0 && ai.getLife() <= 2 * damage + 1) { //two more attacks
            for (final String name : REMOVAL) {
                final Card c = named(options, name);
                if (c != null && c.getCMC() <= mana && ai.getOpponents().getCreaturesInPlay().size() == 1 && canCast(ai, c)) {
                    return c;
                }
            }
            final Card bridge = named(options, BRIDGE);
            if (bridge != null && bridgeHolds(ai)) {
                return bridge;
            }
        }
        if (usesTheGraveyard(ai)) {
            for (final String name : GRAVEYARD_HATE) {
                final Card c = named(options, name);
                if (c != null && named(ai.getCardsIn(ZoneType.Battlefield), name) == null && c.getCMC() <= mana) {
                    return c;
                }
            }
        }
        if (lattice != null && lands + 1 >= lattice.getCMC()) {
            return lattice; //next turn
        }
        for (final String name : VALUE) {
            final Card c = named(options, name);
            if (c != null && c.getCMC() <= lands + 1 && named(ai.getCardsIn(ZoneType.Battlefield), name) == null && named(ai.getCardsIn(ZoneType.Hand), name) == null) {
                return c;
            }
        }
        return lattice;
    }

    /** Ensnaring Bridge stops only creatures with more power than the AI has cards. */
    private static boolean bridgeHolds(final Player ai) {
        final int cards = ai.getCardsIn(ZoneType.Hand).size();
        int stopped = 0;
        for (final Player opponent : ai.getOpponents()) {
            for (final Card c : opponent.getCreaturesInPlay()) {
                stopped += c.getNetPower() > cards ? c.getNetPower() : 0;
            }
        }
        return 2 * stopped > damage(ai);
    }

    /** Whether the AI has the colors. */
    private static boolean canCast(final Player ai, final Card c) {
        final SpellAbility sa = c.getFirstSpellAbility();
        if (sa == null) {
            return false;
        }
        sa.setActivatingPlayer(ai);
        return ComputerUtilMana.canPayManaCost(sa, ai, 0, false);
    }

    /** In an own main phase: Lattice if Karn is in play, and his second ability while there is something to find. */
    static SpellAbility next(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        final Card karn = karn(ai);
        if (karn == null || !ai.getGame().getStack().isEmpty() || !phase.is(PhaseType.MAIN1, ai) && !phase.is(PhaseType.MAIN2, ai)) {
            return null;
        }
        final boolean locked = named(ai.getCardsIn(ZoneType.Battlefield), LATTICE) != null;
        final boolean ready = named(ai.getCardsIn(ZoneType.Hand), LATTICE) != null;
        for (final SpellAbility sa : choices) {
            final Card c = sa.getHostCard();
            if (c == null) {
                continue;
            }
            final boolean lattice = !locked && !locksBoth(ai) && sa.isSpell() && c.isInZone(ZoneType.Hand) && c.getName().equals(LATTICE);
            final boolean bridge = sa.isSpell() && c.isInZone(ZoneType.Hand) && c.getName().equals(BRIDGE) && ai.getLife() <= 2 * damage(ai) + 1 && bridgeHolds(ai);
            //he stays in play with one counter
            final boolean wish = !locked && !ready && c.equals(karn) && sa.isPwAbility() && sa.getApi() == ApiType.ChangeZone
                    && karn.getCurrentLoyalty() >= 3 && choose(ai, ai.getCardsIn(ZoneType.Sideboard)) != null;
            if (lattice || bridge || wish) {
                sa.setActivatingPlayer(ai);
                if (sa.canPlay() && canCast.test(sa)) {
                    return sa;
                }
            }
        }
        return null;
    }
}
