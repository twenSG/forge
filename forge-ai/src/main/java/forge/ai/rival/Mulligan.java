package forge.ai.rival;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardCollectionView;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Opening hands. In 10,000 test games the original AI went to three cards with fast decks: a hand of Lotus Petals and rituals has
 * too few lands for it, and it does not see that Eldrazi Temple or Cavern of Souls pays for an Eldrazi. This keeps a hand that can
 * do something; what it has no opinion about, the original AI judges.
 */
final class Mulligan {
    private static final Set<String> FREE = new HashSet<>(Arrays.asList("Lotus Petal", "Lion's Eye Diamond", "Chrome Mox", "Mox Opal", "Mox Diamond", "Mox Amber",
            "Simian Spirit Guide", "Elvish Spirit Guide"));
    private static final Set<String> RITUALS = new HashSet<>(Arrays.asList("Dark Ritual", "Rite of Flame", "Cabal Ritual", "Seething Song", "Grim Monolith"));
    private static final Set<String> FINDS = new HashSet<>(Arrays.asList("Echo of Eons", "Burning Wish", "Beseech the Mirror", "Infernal Tutor", "Gamble",
            "Wishclaw Talisman", "Peer into the Abyss", "Brainstorm", "Ponder", "Urza's Saga", "Galvanic Relay"));
    private static final Set<String> HATE = new HashSet<>(Arrays.asList("Leyline of the Void", "Rest in Peace", "Grafdigger's Cage", "Endurance", "Surgical Extraction",
            "Faerie Macabre", "Tormod's Crypt", "Soul-Guide Lantern", "Nihil Spellbomb", "Ghost Vacuum"));
    private static final String LEYLINE = "Leyline of the Void";
    /** For tests: only this player. */
    private static final String ONLY = System.getProperty("rival.only");

    private Mulligan() {
    }

    static Boolean keeps(final Player ai, final int cardsToReturn) {
        if (ONLY != null && !ai.getName().equals(ONLY)) {
            return null;
        }
        final CardCollectionView hand = ai.getCardsIn(ZoneType.Hand);
        final int size = hand.size() - cardsToReturn, mode = Brain.number("keep.mode", 2);
        if (size <= Brain.number("keep.always", 4)) {
            return Boolean.TRUE;
        }
        int lands = 0, free = 0, rituals = 0, finds = 0, spells = 0;
        for (final Card c : hand) {
            if (c.isLand()) {
                lands++;
            } else if (FREE.contains(c.getName())) {
                free++;
            } else if (RITUALS.contains(c.getName())) {
                rituals++;
            } else {
                spells++;
            }
            finds += FINDS.contains(c.getName()) ? 1 : 0;
        }
        if (EchoLine.isDeck(ai)) {
            //mana from two places and something that finds the rest
            final int mana = lands + free + rituals;
            return mana >= 2 && lands + free >= 1 && lands <= size - 2 && finds >= 1 || size <= 5 && mana >= 2 ? Boolean.TRUE : mode >= 3 ? Boolean.FALSE : null;
        }
        //game two or three against a deck that needs its graveyard: the card that stops it is worth a slower hand
        if (Brain.number("keep.hate", 1) > 0 && lands >= 1 && lands <= size - 1 && stopsTheGraveyard(ai, hand)) {
            return Boolean.TRUE;
        }
        //measured in 7,000 games: these seven cards win less than any six
        if (size == 7 && Brain.number("keep.strict", 1) > 0 && (misses(ai, hand, "Shallow Grave", "Reanimate", "Animate Dead", "Exhume")
                || misses(ai, hand, "Acererak the Archlich", "Aluren", "Show and Tell", "Brainstorm", "Ponder", "Stock Up"))) {
            return Boolean.FALSE;
        }
        if (size == 7 && isIdle(hand, lands) && Explore.idle(ai, lands + " lands", Brain.number("keep.idle", 1) == 0)) {
            return Boolean.FALSE;
        }
        final int sources = lands + (free > 0 ? 1 : 0);
        if (size == 5) {
            return lands >= 1 && sources >= 2 && spells >= 1 && isPlayable(hand, sources) ? Boolean.TRUE : null;
        }
        if (mode >= 2 && lands >= 2 && lands <= size - 2 && spells >= 2 && isPlayable(hand, sources + 1)) {
            return Boolean.TRUE;
        }
        return null;
    }

    /** Many lands, and nothing that starts the game: no spell for one or two mana that is more than an answer. */
    private static boolean isIdle(final CardCollectionView hand, final int lands) {
        if (lands < 4) {
            return false;
        }
        int early = 0;
        for (final Card c : hand) {
            if (c.isLand() || c.getCMC() > 2 || c.getManaCost().countX() > 0) {
                continue;
            }
            final SpellAbility sa = c.getFirstSpellAbility();
            final forge.game.ability.ApiType api = sa == null || c.isPermanent() ? null : sa.getApi();
            early += api == forge.game.ability.ApiType.Counter || api == forge.game.ability.ApiType.Destroy || api == forge.game.ability.ApiType.DealDamage ? 0 : 1;
        }
        return early == 0 || lands >= 5 && early == 1;
    }

    /** A deck with the first card, and a hand with none of the names (the first card itself counts only if it is a spell to cast). */
    private static boolean misses(final Player ai, final CardCollectionView hand, final String sign, final String... needed) {
        if (ai.getAllCards().stream().filter(c -> c.getName().equals(sign)).count() < 3) {
            return false;
        }
        final Set<String> names = new HashSet<>(Arrays.asList(needed));
        return !hand.anyMatch(c -> names.contains(c.getName()) || c.getName().equals(sign) && !c.isCreature());
    }

    /**
     * Game two or three against a deck that does nothing without its graveyard: a Leyline of the Void in the opening hand wins
     * 80 to 98 games in 100, and a hand without it about half. So the AI keeps such a hand, and looks for it.
     */
    static Boolean forHate(final Player ai, final int cardsToReturn) {
        final String name = needsItsGraveyard(ai);
        if (name == null) {
            return null;
        }
        final CardCollectionView hand = ai.getCardsIn(ZoneType.Hand);
        final int size = hand.size() - cardsToReturn;
        if (hand.anyMatch(c -> LEYLINE.equals(c.getName()))) {
            return hand.anyMatch(c -> c.isLand() || FREE.contains(c.getName())) ? Boolean.TRUE : null;
        }
        if (size < 6 || hand.anyMatch(c -> HATE.contains(c.getName()))
                || ai.getCardsIn(ZoneType.Library).stream().filter(c -> LEYLINE.equals(c.getName())).count() < 3) {
            return null;
        }
        return Explore.idle(ai, "leyline " + size + " " + name, Brain.number("keep.search", 0) >= 8 - size) ? Boolean.FALSE : null;
    }

    /** The name of the deck of the opponent, known from an earlier game, if it is such a deck. */
    private static String needsItsGraveyard(final Player ai) {
        final Player opponent = ai.getSingleOpponent();
        if (opponent == null || ai.getGame().getMatch().getOutcomes().isEmpty() || !DeckReader.isKnown(opponent)) {
            return null;
        }
        final DeckReader.Reading reading = DeckReader.read(opponent);
        final String name = reading.archetype == null ? "" : reading.archetype.name;
        return name.contains("Oops") || name.contains("Dredge") || name.contains("Reanimator") ? name : null;
    }

    /** The cards for the bottom after a mulligan: one Leyline of the Void stays against such a deck, the rest as before. */
    static CardCollectionView bottoms(final Player ai, final CardCollectionView hand, final int amount) {
        final Card leyline = hand.stream().filter(c -> LEYLINE.equals(c.getName())).findFirst().orElse(null);
        if (leyline == null || amount >= hand.size() || needsItsGraveyard(ai) == null) {
            return null;
        }
        final CardCollection rest = new CardCollection(hand), gone = new CardCollection();
        rest.remove(leyline);
        for (final Card c : hand) {
            if (rest.contains(c) && LEYLINE.equals(c.getName()) && gone.size() < amount) {
                gone.add(c);
                rest.remove(c);
            }
        }
        if (gone.size() < amount) {
            gone.addAll(forge.ai.simulation.OpeningHand.toBottom(ai, rest, amount - gone.size(), ai.getGame().getStartingPlayer() == ai,
                    ((forge.ai.PlayerControllerAi) ai.getController()).getAi().deckPlan(ai)));
        }
        return gone.size() == amount ? gone : null;
    }

    private static boolean stopsTheGraveyard(final Player ai, final CardCollectionView hand) {
        final Player opponent = ai.getSingleOpponent();
        if (opponent == null || !DeckReader.isKnown(opponent)) {
            return false;
        }
        final DeckReader.Reading reading = DeckReader.read(opponent);
        return reading.archetype != null && reading.archetype.cards.entrySet().stream().anyMatch(e -> e.getValue()[0] >= 50 && Sideboard.GRAVE_SIGNS.contains(e.getKey()))
                && hand.anyMatch(c -> HATE.contains(c.getName()));
    }

    /** Two of the spells (one, if there is only one) cost no more than that and have a land for their colors. */
    private static boolean isPlayable(final CardCollectionView hand, final int mana) {
        int spells = 0, good = 0;
        for (final Card c : hand) {
            if (c.isLand() || FREE.contains(c.getName()) || RITUALS.contains(c.getName())) {
                continue;
            }
            spells++;
            good += c.getCMC() <= mana && hasColors(c, hand) ? 1 : 0;
        }
        return good >= Math.min(2, spells);
    }

    private static boolean hasColors(final Card spell, final CardCollectionView hand) {
        for (final String color : new String[] {"W", "U", "B", "R", "G"}) {
            if (!spell.getManaCost().toString().contains("{" + color + "}")) {
                continue;
            }
            boolean found = false;
            for (final Card c : hand) {
                if (c == spell || !c.isLand() && !FREE.contains(c.getName())) {
                    continue;
                }
                if (c.getManaAbilities().isEmpty()) {
                    found |= c.isLand(); //a fetch land finds it
                    continue;
                }
                for (final SpellAbility sa : c.getManaAbilities()) {
                    found |= sa.getManaPart() != null && sa.getManaPart().canProduce(color, sa);
                }
            }
            if (!found) {
                return false;
            }
        }
        return true;
    }
}
