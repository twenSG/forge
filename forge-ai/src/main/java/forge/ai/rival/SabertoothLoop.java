package forge.ai.rival;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

import forge.ai.ComputerUtilCost;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.combat.CombatUtil;
import forge.game.keyword.Keyword;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Mana without end for Elves, as the user explained it: a creature that makes much mana (Priest of Titania, or Gaea's Cradle that Badgermole Cub
 * made a creature), Wirewood Symbiote, a cheap Elf and Temur Sabertooth. Tap the big one; the Symbiote takes back the Elf and untaps it;
 * the Sabertooth takes back the Symbiote; cast both again. Each round costs 2 + 1 + the Elf, so the big one must make more than that.
 * The loop starts only when it ends with a win: Craterhoof Behemoth in the hand, or Formidable Speaker, Green Sun's Zenith or Elvish Visionary that find it,
 * or the attack of Allosaurus Shepherd.
 */
final class SabertoothLoop {
    private static final String TOOTH = "Temur Sabertooth", SYMBIOTE = "Wirewood Symbiote", CUB = "Badgermole Cub", HOOF = "Craterhoof Behemoth",
            SPEAKER = "Formidable Speaker", VISIONARY = "Elvish Visionary", ZENITH = "Green Sun's Zenith", SHEPHERD = "Allosaurus Shepherd";
    private static final int HOOF_COSTS = 8, MOST_STEPS = 250, LIBRARY_TO_KEEP = 4;
    /** Steps of this turn: {turn, steps}. */
    private static final Map<Player, int[]> STEPS = Collections.synchronizedMap(new WeakHashMap<>());

    private SabertoothLoop() { }

    private static Card find(final Player ai, final ZoneType zone, final String name) {
        for (final Card c : ai.getCardsIn(zone)) {
            if (c.getName().equals(name)) {
                return c;
            }
        }
        return null;
    }

    /** The mana of this creature with one tap, now. */
    static int makes(final Player ai, final Card c) {
        int most = 0;
        for (final SpellAbility sa : c.getManaAbilities()) {
            sa.setActivatingPlayer(ai);
            most = Math.max(most, AbilityUtils.calculateAmount(c, sa.getParamOrDefault("Amount", "1"), sa));
        }
        if (most > 0 && c.isCreature()) {
            most += (int) ai.getCreaturesInPlay().stream().filter(b -> b.getName().equals(CUB)).count();
        }
        return most;
    }

    private static Card big(final Player ai) {
        Card best = null;
        for (final Card c : ai.getCreaturesInPlay()) {
            if (!c.isSick() && !c.getName().equals(SYMBIOTE) && makes(ai, c) > (best == null ? 1 : makes(ai, best))) {
                best = c;
            }
        }
        return best;
    }

    private static boolean isElf(final Card c) {
        return c.isCreature() && !c.isToken() && c.getType().hasCreatureType("Elf");
    }

    private static Card elf(final Player ai, final Card big, final boolean draws) {
        Card best = null;
        for (final ZoneType zone : new ZoneType[] {ZoneType.Battlefield, ZoneType.Hand}) {
            for (final Card c : ai.getCardsIn(zone)) {
                if (isElf(c) && c != big && c.getCMC() > 0 && (!draws || c.getName().equals(VISIONARY)) && (best == null || c.getCMC() < best.getCMC())) {
                    best = c;
                }
            }
        }
        return best;
    }

    /** What the loop is for: the mana that is needed, or 0 without a win. */
    private static int needs(final Player ai) {
        if (find(ai, ZoneType.Hand, HOOF) != null) {
            return HOOF_COSTS;
        }
        if (find(ai, ZoneType.Library, HOOF) != null) {
            if (find(ai, ZoneType.Hand, SPEAKER) != null) {
                return 3 + HOOF_COSTS;
            }
            if (find(ai, ZoneType.Battlefield, SPEAKER) != null) {
                return 2 + 3 + HOOF_COSTS;
            }
            if (find(ai, ZoneType.Hand, ZENITH) != null) {
                return 1 + HOOF_COSTS;
            }
        }
        return shepherdKills(ai) ? 6 : 0;
    }

    private static boolean shepherdKills(final Player ai) {
        final Player opponent = ai.getSingleOpponent();
        if (find(ai, ZoneType.Battlefield, SHEPHERD) == null) {
            return false;
        }
        int attackers = 0, blockers = 0;
        for (final Card c : ai.getCreaturesInPlay()) {
            attackers += isElf(c) && !c.isTapped() && CombatUtil.canAttack(c, opponent) ? 1 : 0;
        }
        for (final Card c : opponent.getCreaturesInPlay()) {
            blockers += c.isTapped() ? 0 : 1;
        }
        return 5 * (attackers - blockers) >= opponent.getLife();
    }

    private static boolean isOn(final Player ai) {
        return ai.getGame().getPhaseHandler().is(PhaseType.MAIN1, ai) && find(ai, ZoneType.Battlefield, TOOTH) != null
                && (find(ai, ZoneType.Battlefield, SYMBIOTE) != null || find(ai, ZoneType.Hand, SYMBIOTE) != null);
    }

    /** The next step, or null. */
    static SpellAbility next(final Player ai) {
        if (!isOn(ai) || !ai.getGame().getStack().isEmpty() || ai.getSingleOpponent() == null) {
            return null;
        }
        final Card big = big(ai);
        if (big == null) {
            return null;
        }
        final int turn = ai.getGame().getPhaseHandler().getTurn(), pool = ai.getManaPool().totalMana();
        int need = needs(ai);
        final Card drawer = elf(ai, big, true);
        final boolean digs = need == 0 && drawer != null && ai.getCardsIn(ZoneType.Library).size() > LIBRARY_TO_KEEP
                && (find(ai, ZoneType.Library, HOOF) != null);
        final Card elf = digs ? drawer : elf(ai, big, false);
        if (elf == null || need == 0 && !digs) {
            return null;
        }
        final Card symbioteInPlay = find(ai, ZoneType.Battlefield, SYMBIOTE), symbioteInHand = find(ai, ZoneType.Hand, SYMBIOTE);
        int makes = makes(ai, big);
        if (big.getType().isLand()) {
            makes += (symbioteInPlay == null ? 1 : 0) + (elf.isInPlay() ? 0 : 1); //Gaea's Cradle counts them too
        } else if (!elf.isInPlay() && makes > 2) {
            makes++;
        }
        final int costs = 2 + 1 + elf.getCMC();
        if (need == 0 || pool < need) {
            if (makes <= costs) {
                return null;
            }
        }
        final int[] steps = STEPS.computeIfAbsent(ai, p -> new int[2]);
        if (steps[0] != turn) {
            steps[0] = turn;
            steps[1] = 0;
        }
        if (++steps[1] > MOST_STEPS) {
            return null;
        }
        if (need > 0 && pool >= need) {
            final SpellAbility wins = wins(ai);
            if (wins != null) {
                return wins;
            }
        }
        if (symbioteInPlay == null && symbioteInHand != null) {
            final SpellAbility sa = spell(ai, symbioteInHand);
            if (sa != null) {
                return sa;
            }
        }
        if (!elf.isInPlay()) {
            final SpellAbility sa = spell(ai, elf);
            if (sa != null) {
                return sa;
            }
        }
        if (!big.isTapped()) {
            SpellAbility best = null;
            for (final SpellAbility sa : big.getManaAbilities()) {
                sa.setActivatingPlayer(ai);
                if (sa.canPlay()) {
                    best = sa;
                }
            }
            return best;
        }
        final SpellAbility untap = Abilities.ability(ai, SYMBIOTE, ApiType.Untap);
        if (untap != null && elf.isInPlay()) {
            return Abilities.returning(ai, untap, elf, big);
        }
        return symbioteInPlay == null ? null : tooth(ai);
    }

    private static SpellAbility tooth(final Player ai) {
        final SpellAbility sa = Abilities.ability(ai, TOOTH, ApiType.ChangeZone);
        return sa != null && ComputerUtilCost.canPayCost(sa, ai, false) ? sa : null;
    }

    private static SpellAbility spell(final Player ai, final Card c) {
        final SpellAbility sa = c.getFirstSpellAbility();
        if (sa == null) {
            return null;
        }
        sa.setActivatingPlayer(ai);
        return sa.canPlay() && ComputerUtilCost.canPayCost(sa, ai, false) ? sa : null;
    }

    private static SpellAbility wins(final Player ai) {
        final Card hoof = find(ai, ZoneType.Hand, HOOF);
        if (hoof != null) {
            return spell(ai, hoof);
        }
        if (find(ai, ZoneType.Library, HOOF) != null) {
            final Card speaker = find(ai, ZoneType.Hand, SPEAKER), zenith = find(ai, ZoneType.Hand, ZENITH);
            //the Speaker discards a card: the Elf that the Symbiote takes back will do
            if (speaker != null) {
                return ai.getCardsIn(ZoneType.Hand).size() > 1 ? spell(ai, speaker) : null;
            }
            if (find(ai, ZoneType.Battlefield, SPEAKER) != null) {
                return ai.getCardsIn(ZoneType.Hand).size() > 0 ? tooth(ai) : null;
            }
            if (zenith != null) {
                final SpellAbility sa = zenith.getFirstSpellAbility();
                sa.setActivatingPlayer(ai);
                sa.setXManaCostPaid(HOOF_COSTS);
                return sa.canPlay() && ComputerUtilCost.canPayCost(sa, ai, false) ? sa : null;
            }
        }
        return Abilities.ability(ai, SHEPHERD, ApiType.AnimateAll);
    }

    /** What Temur Sabertooth takes back and what Formidable Speaker and Green Sun's Zenith find, or null for the original choice. */
    static String finds(final Player ai, final SpellAbility sa) {
        final String name = sa.getHostCard() == null ? "" : sa.getHostCard().getName();
        if (!isOn(ai) || big(ai) == null) {
            return name.equals(SPEAKER) ? wanted(ai) : null;
        }
        if (name.equals(TOOTH)) {
            final int pool = ai.getManaPool().totalMana();
            return find(ai, ZoneType.Hand, HOOF) == null && find(ai, ZoneType.Library, HOOF) != null && find(ai, ZoneType.Hand, SPEAKER) == null
                    && find(ai, ZoneType.Battlefield, SPEAKER) != null && ai.getCardsIn(ZoneType.Hand).size() > 0 && pool >= 3 + HOOF_COSTS ? SPEAKER : SYMBIOTE;
        }
        //the Zenith finds it only with enough mana: else the Behemoth is not among the choices
        return (name.equals(ZENITH) || name.equals(SPEAKER) && ai.getManaPool().totalMana() >= HOOF_COSTS) && find(ai, ZoneType.Hand, HOOF) == null ? HOOF
                : name.equals(SPEAKER) ? wanted(ai) : null;
    }

    private static boolean has(final Player ai, final String name) {
        return find(ai, ZoneType.Battlefield, name) != null || find(ai, ZoneType.Hand, name) != null;
    }

    /** What Formidable Speaker finds: the win when the mana is there, else the next part of the engine. Natural Order wants the Behemoth in the library. */
    private static String wanted(final Player ai) {
        final boolean free = find(ai, ZoneType.Library, HOOF) != null && !has(ai, HOOF) && find(ai, ZoneType.Hand, "Natural Order") == null;
        int mana = 0;
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            mana += makes(ai, c);
        }
        if (free && mana >= 7 && ai.getCreaturesInPlay().size() >= 3) {
            return HOOF;
        }
        for (final String part : new String[] {CUB, SYMBIOTE, TOOTH, SHEPHERD}) {
            if (!has(ai, part) && find(ai, ZoneType.Library, part) != null && (!part.equals(TOOTH) || mana >= 4)) {
                return part;
            }
        }
        return free ? HOOF : null;
    }

    /** Badgermole Cub makes Gaea's Cradle a creature: then Wirewood Symbiote and Formidable Speaker untap it. */
    static Card earth(final Player ai) {
        final Card cradle = find(ai, ZoneType.Battlefield, "Gaea's Cradle");
        return cradle != null && !cradle.isCreature() && !cradle.hasKeyword(Keyword.SHROUD) ? cradle : null;
    }
}
