package forge.ai.rival;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import forge.ai.simulation.ComboPlan;
import forge.card.CardRules;
import forge.card.ColorSet;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.item.PaperCard;

/**
 * The sideboard for games two and three, against a deck that the AI has recognized. The original only changes a creature for a
 * creature and a card for one of about the same cost: Leyline of the Void never came in.
 */
final class Sideboard {
    private static final String ONLY = System.getProperty("rival.only");

    private static Set<String> names(final String... names) {
        return new HashSet<>(Arrays.asList(names));
    }

    private static final Set<String> GRAVEYARD = names("Leyline of the Void", "Rest in Peace", "Grafdigger's Cage", "Endurance", "Surgical Extraction", "Faerie Macabre",
            "Tormod's Crypt", "Soul-Guide Lantern", "Nihil Spellbomb", "Ghost Vacuum", "Dauthi Voidwalker"),
            NO_COLORS = names("Leyline of the Void", "Leyline of Sanctity", "Surgical Extraction", "Faerie Macabre", "Dismember", "Mindbreak Trap"),
            AGAINST_BLUE = names("Pyroblast", "Red Elemental Blast"), AGAINST_RED = names("Hydroblast", "Blue Elemental Blast"),
            COUNTERS = names("Flusterstorm", "Force of Negation", "Spell Pierce", "Consign to Memory", "Mindbreak Trap", "Force of Will", "Daze", "Counterspell", "Spell Snare",
                    "Mystical Dispute", "Lavinia, Azorius Renegade", "Containment Priest", "Doorkeeper Thrull", "Deafening Silence", "Archon of Emeria", "Orim's Chant", "Silence"),
            SWEEPERS = names("Wrath of the Skies", "Brotherhood's End", "Toxic Deluge", "Pyroclasm", "Anger of the Gods", "Fury", "Massacre", "Pest Control", "Terminus"),
            ARTIFACTS = names("Force of Vigor", "Meltdown", "Null Rod", "Stony Silence", "Collector Ouphe", "Shattering Spree", "Shenanigans", "Abrade", "Haywire Mite",
                    "Serenity", "Energy Flux", "Hurkyl's Recall", "Smash to Smithereens", "Ancient Grudge"),
            REMOVAL = names("Swords to Plowshares", "Lightning Bolt", "Fatal Push", "Dismember", "Snuff Out", "Prismatic Ending", "Unholy Heat", "Erode", "Bloodchief's Thirst",
                    "Abrupt Decay", "Celestial Purge", "Cut Down", "Fire // Ice", "Galvanic Discharge", "Solitude", "Static Prison", "Leyline Binding", "Plague Engineer"),
            DISCARD = names("Thoughtseize", "Duress", "Hymn to Tourach", "Cabal Therapy", "Inquisition of Kozilek"),
            PROTECTION = names("Veil of Summer", "Carpet of Flowers", "Defense Grid", "Boseiju, Who Endures"),
            DIG = names("Brainstorm", "Ponder", "Preordain", "Stock Up", "Consider", "Flow State", "Once Upon a Time");

    /** What a deck is about: three of these and it needs its graveyard, or wins with a combo. */
    static final Set<String> GRAVE_SIGNS = names("Hogaak, Arisen Necropolis", "Reanimate", "Animate Dead", "Shallow Grave", "Exhume", "Golgari Grave-Troll", "Stinkweed Imp",
            "Golgari Thug", "Balustrade Spy", "Undercity Informer", "Cephalid Illusionist"),
            COMBO_SIGNS = names("Reanimate", "Animate Dead", "Shallow Grave", "Show and Tell", "Sneak Attack", "Doomsday", "Aluren", "Tendrils of Agony", "Gamble", "Burning Wish",
                    "Balustrade Spy", "Undercity Informer", "Cephalid Illusionist", "Creative Technique");

    private Sideboard() {
    }

    private static final class Against {
        int creatures, blue, black, red, artifacts, colorless, spells;
        boolean graveyard, combo;
    }

    private static Against read(final List<PaperCard> main) {
        final Against a = new Against();
        for (final PaperCard c : main) {
            final CardRules r = c.getRules();
            if (r.getType().isLand()) {
                continue;
            }
            final ColorSet color = r.getColor();
            a.spells++;
            a.creatures += r.getType().isCreature() ? 1 : 0;
            a.blue += color.hasBlue() ? 1 : 0;
            a.black += color.hasBlack() ? 1 : 0;
            a.red += color.hasRed() ? 1 : 0;
            a.artifacts += r.getType().isArtifact() ? 1 : 0;
            a.colorless += color.isColorless() && !r.getType().isArtifact() ? 1 : 0;
        }
        int graves = 0, combos = 0;
        for (final PaperCard c : main) {
            graves += GRAVE_SIGNS.contains(c.getName()) ? 1 : 0;
            combos += COMBO_SIGNS.contains(c.getName()) ? 1 : 0;
        }
        a.graveyard = graves >= 3;
        a.combo = combos >= 3;
        return a;
    }

    /** What a card is worth in this matchup: 1 for an ordinary card, up to 3. */
    private static double value(final String name, final Against a) {
        double value = -1;
        if (GRAVEYARD.contains(name)) {
            value = Math.max(value, a.graveyard ? name.equals("Surgical Extraction") ? 2.4 : 3 : 0.2);
        }
        if (AGAINST_BLUE.contains(name)) {
            value = Math.max(value, a.blue / 7.0);
        }
        if (AGAINST_RED.contains(name)) {
            value = Math.max(value, a.red / 7.0);
        }
        if (COUNTERS.contains(name)) {
            final double spells = a.combo ? 2.6 : a.creatures >= 18 ? 0.5 : 1.2;
            value = Math.max(value, name.equals("Consign to Memory") && a.colorless + a.artifacts >= 14 ? 2.8 : spells);
        }
        if (SWEEPERS.contains(name)) {
            value = Math.max(value, a.creatures >= 18 ? 2.5 : 0.2);
        }
        if (ARTIFACTS.contains(name)) {
            value = Math.max(value, a.artifacts >= 12 ? 2.7 : a.artifacts >= 7 ? 1.3 : 0.2);
        }
        if (REMOVAL.contains(name)) {
            value = Math.max(value, a.creatures >= 16 ? 2.1 : a.creatures >= 10 ? 1.4 : 0.2);
        }
        if (DISCARD.contains(name)) {
            value = Math.max(value, a.combo ? 2 : a.creatures >= 20 ? 0.6 : 1.1);
        }
        if (PROTECTION.contains(name)) {
            value = Math.max(value, a.blue >= 12 ? 2 : name.equals("Veil of Summer") && a.black >= 14 ? 1.4 : 0.2);
        }
        return value;
    }

    /** The new main deck, or null for the original plan. */
    static List<PaperCard> plan(final Player ai, final List<PaperCard> main, final List<PaperCard> sideboard) {
        final Player opponent = ai.getSingleOpponent();
        if (ONLY != null && !ai.getName().equals(ONLY) || opponent == null || sideboard == null || sideboard.isEmpty() || !DeckReader.isKnown(opponent)) {
            return null;
        }
        final RegisteredPlayer other = opponent.getRegisteredPlayer();
        List<PaperCard> theirs = ai.getGame().getMatch().getPlayedMain(other);
        theirs = theirs == null && other.getDeck() != null ? other.getDeck().getMain().toFlatList() : theirs;
        if (theirs == null || theirs.isEmpty()) {
            return null;
        }
        final Against against = read(theirs);
        final Set<String> keys = keys(ai, main);
        final Map<String, Integer> copies = new HashMap<>();
        ColorSet colors = ColorSet.C;
        for (final PaperCard c : main) {
            copies.merge(c.getName(), 1, Integer::sum);
            if (!c.getRules().getType().isLand()) {
                colors = ColorSet.combine(colors, c.getRules().getColor());
            }
        }
        final List<PaperCard> result = new ArrayList<>(main), left = new ArrayList<>(sideboard);
        final Set<String> came = new HashSet<>();
        final Map<String, Double> drawn = new HashMap<>();
        for (int i = 0; i < Brain.number("side.most", 8); i++) {
            PaperCard in = null, out = null;
            double most = 0, least = 9;
            for (final PaperCard c : left) {
                final double value = value(c.getName(), against) + Explore.noise(drawn, c.getName());
                if (value > most && !c.getRules().getType().isLand() && (NO_COLORS.contains(c.getName()) || c.getRules().getColor().hasNoColorsExcept(colors))) {
                    most = value;
                    in = c;
                }
            }
            for (final PaperCard c : result) {
                final CardRules r = c.getRules();
                if (r.getType().isLand() || came.contains(c.getName()) || r.getOracleText() != null && r.getOracleText().contains("Add ")) {
                    continue;
                }
                double value = value(c.getName(), against);
                if (value < 0) {
                    value = keys.contains(c.getName()) ? 2.5 : DIG.contains(c.getName()) ? 1.6 : copies.get(c.getName()) >= 3 ? 1.4 : r.getType().isCreature() ? 1.2 : 1;
                }
                value += Explore.noise(drawn, c.getName());
                if (value < least) {
                    least = value;
                    out = c;
                }
            }
            if (in == null || out == null || most - least < Brain.number("side.gain", 60) / 100.0) {
                break;
            }
            result.remove(out);
            left.remove(in);
            result.add(in);
            left.add(out);
            came.add(in.getName());
            came.remove(out.getName());
        }
        Explore.sides(ai, main, sideboard, result);
        return result;
    }

    private static Set<String> keys(final Player ai, final List<PaperCard> main) {
        final Set<String> result = new HashSet<>();
        final List<Card> cards = new ArrayList<>();
        for (final PaperCard c : main) {
            cards.add(Card.fromPaperCard(c, ai));
        }
        final ComboPlan plan = ComboPlan.scan(cards);
        for (final Card c : cards) {
            if (plan.isKeyCard(c)) {
                result.add(c.getName());
            }
        }
        return result;
    }
}
