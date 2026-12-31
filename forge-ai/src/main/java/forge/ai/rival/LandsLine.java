package forge.ai.rival;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;

import forge.ai.ComputerUtilMana;
import forge.ai.ComputerUtilCombat;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollectionView;
import forge.game.card.CounterType;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Decks that win with their lands: Life from the Loam each turn, Wasteland with it, Marit Lage in the end step of the opponent or
 * on top of its Wasteland, and Crop Rotation for The Tabernacle at Pendrell Vale.
 */
final class LandsLine {
    private static final String LOAM = "Life from the Loam", STAGE = "Thespian's Stage", DEPTHS = "Dark Depths", ROTATION = "Crop Rotation",
            TABERNACLE = "The Tabernacle at Pendrell Vale";
    private static final List<String> BEST = Arrays.asList("Wasteland", STAGE, DEPTHS, "Urza's Saga", "Boseiju, Who Endures");
    /** What the next Crop Rotation looks for, and the turn it was cast in. */
    private static volatile String wanted;
    private static volatile int turn = -1;

    private LandsLine() {
    }

    private static Card find(final CardCollectionView cards, final String name) {
        for (final Card c : cards) {
            if (c.getName().equals(name)) {
                return c;
            }
        }
        return null;
    }

    private static Card depths(final Player ai) {
        for (final Card c : ai.getLandsInPlay()) {
            if (c.getName().equals(DEPTHS) && c.getCounters(CounterType.getType("ICE")) > 0) {
                return c;
            }
        }
        return null;
    }

    static boolean hasLoam(final Player ai) {
        return find(ai.getCardsIn(ZoneType.Hand), LOAM) != null || find(ai.getCardsIn(ZoneType.Graveyard), LOAM) != null;
    }

    private static SpellAbility lage(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final Card depths = depths(ai);
        if (depths == null) {
            return null;
        }
        for (final SpellAbility sa : choices) {
            final Card c = sa.getHostCard();
            if (c != null && sa.isActivatedAbility() && sa.getApi() == ApiType.Clone && c.isLand() && c.isInPlay() && sa.usesTargeting()) {
                sa.setActivatingPlayer(ai);
                sa.resetTargets();
                if (sa.canTarget(depths) && sa.canPlay() && canCast.test(sa)) {
                    sa.getTargets().add(depths);
                    return sa;
                }
            }
        }
        return null;
    }

    /** The opponent destroys one half: Marit Lage comes first, on top of it. */
    static SpellAbility answer(final Player ai, final SpellAbility top, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final Card depths = depths(ai);
        if (depths == null || top == null || top.getActivatingPlayer() == null || !top.getActivatingPlayer().isOpponentOf(ai) || !top.usesTargeting()) {
            return null;
        }
        for (final Card c : top.getTargets().getTargetCards()) {
            if (c.equals(depths) || c.getController().equals(ai) && c.getName().equals(STAGE)) {
                return lage(ai, choices, canCast);
            }
        }
        return null;
    }

    /**
     * Marit Lage comes in the end step of the opponent (a player's advice): Prismatic Ending and all else that is slow comes too late,
     * and she attacks as early as if she came now. The mana for her stays there until then.
     */
    static boolean holds(final Player ai) {
        final Card depths = depths(ai);
        if (depths == null || Defence.karakas(ai) != null || !ai.getAllCards().anyMatch(c -> c.getName().equals(LOAM))) {
            return false;
        }
        return ai.getLandsInPlay().anyMatch(c -> c.getName().equals(STAGE) && c.isUntapped()) && ComputerUtilMana.getAvailableManaEstimate(ai, true) >= 3;
    }

    /**
     * An untapped Wasteland of the opponent keeps her in check (a player's advice): used with the trigger on the stack, it takes both
     * lands. Pithing Needle or Disruptor Flute with its name ends that.
     */
    static Card check(final Player ai) {
        for (final Player opponent : ai.getOpponents()) {
            for (final Card c : opponent.getLandsInPlay()) {
                if (c.isUntapped() && (c.getName().equals("Wasteland") || c.getName().equals("Strip Mine") || c.getName().equals("Ghost Quarter"))
                        && !ai.getCardsIn(ZoneType.Battlefield).anyMatch(own -> c.getName().equals(own.getNamedCard()))) {
                    return c;
                }
            }
        }
        return null;
    }

    /** What must wait for her: the copy in the own turn, and all that takes its two mana. */
    static boolean reserves(final Player ai, final SpellAbility sa) {
        if (sa.getHostCard() == null || sa.isManaAbility() || sa.isLandAbility() || !holds(ai)) {
            return false;
        }
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        if (sa.getApi() == ApiType.Clone && sa.isActivatedAbility() && sa.getHostCard().getName().equals(STAGE)) {
            return ai.getGame().getStack().isEmpty() && (!phase.is(PhaseType.END_OF_TURN) || phase.isPlayerTurn(ai) || check(ai) != null) && !blocks(ai);
        }
        if (check(ai) != null) {
            return false; //that can take long, so the mana is for other things
        }
        final int cost = ComputerUtilMana.calculateManaCost(sa.getPayCosts(), sa, ai, true, 0, false).getConvertedManaCost();
        return cost > 0 && ComputerUtilMana.getAvailableManaEstimate(ai, true) - 1 - cost < 2;
    }

    /** She comes earlier when she must block. */
    private static boolean blocks(final Player ai) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        return phase.getPlayerTurn().isOpponentOf(ai) && phase.is(PhaseType.COMBAT_DECLARE_ATTACKERS) && ai.getGame().getCombat() != null
                && ComputerUtilCombat.lifeInDanger(ai, ai.getGame().getCombat());
    }

    /** In the own turn, Marit Lage gives the opponent a turn to answer; in its end step she attacks at once. */
    static boolean waits(final Player ai, final SpellAbility sa) {
        return Brain.number("lage.wait", 0) > 0 && sa.isActivatedAbility() && sa.getApi() == ApiType.Clone && sa.getHostCard() != null && sa.getHostCard().isLand()
                && ai.getGame().getPhaseHandler().isPlayerTurn(ai) && ai.getGame().getStack().isEmpty() && depths(ai) != null && !Rival.isInDanger(ai);
    }

    static SpellAbility next(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        //in decks without the card (Selesnya Depths) this lost some games in the tests
        if (!ai.getGame().getStack().isEmpty() || !ai.getAllCards().anyMatch(c -> c.getName().equals(LOAM))) {
            return null;
        }
        if (Rival.has("X") && blocks(ai) && Defence.karakas(ai) == null) {
            return lage(ai, choices, canCast);
        }
        if (phase.is(PhaseType.END_OF_TURN) && phase.getPlayerTurn().isOpponentOf(ai)) {
            return Defence.karakas(ai) == null && (!Rival.has("X") || check(ai) == null) ? lage(ai, choices, canCast) : null;
        }
        if (!phase.is(PhaseType.MAIN1, ai) && !phase.is(PhaseType.MAIN2, ai)) {
            return null;
        }
        for (final SpellAbility sa : choices) {
            final Card c = sa.getHostCard();
            if (c == null || !sa.isSpell() || !c.isInZone(ZoneType.Hand)) {
                continue;
            }
            if (c.getName().equals(LOAM)) {
                final SpellAbility loam = loam(ai, sa, canCast);
                if (loam != null) {
                    return loam;
                }
            } else if (c.getName().equals(ROTATION) && needsTabernacle(ai)) {
                sa.setActivatingPlayer(ai);
                if (sa.canPlay() && canCast.test(sa)) {
                    wanted = TABERNACLE;
                    turn = phase.getTurn();
                    return sa;
                }
            }
        }
        return null;
    }

    private static int value(final Card c) {
        final int i = BEST.indexOf(c.getName());
        return i >= 0 ? 10 - i : c.getManaAbilities().isEmpty() ? 2 : 3;
    }

    private static SpellAbility loam(final Player ai, final SpellAbility sa, final Predicate<SpellAbility> canCast) {
        final List<Card> lands = new ArrayList<>();
        for (final Card c : ai.getCardsIn(ZoneType.Graveyard)) {
            if (c.isLand()) {
                lands.add(c);
            }
        }
        final boolean held = ai.getCardsIn(ZoneType.Hand).anyMatch(Card::isLand);
        if (lands.size() < (held ? Brain.number("loam.from", 2) : 1) || !sa.usesTargeting()) {
            return null;
        }
        sa.setActivatingPlayer(ai);
        sa.resetTargets();
        lands.sort((a, b) -> value(b) - value(a));
        for (final Card c : lands) {
            if (sa.getTargets().size() < 3 && sa.canTarget(c)) {
                sa.getTargets().add(c);
            }
        }
        return !sa.getTargets().isEmpty() && sa.canPlay() && canCast.test(sa) ? sa : null;
    }

    private static boolean needsTabernacle(final Player ai) {
        final Player opponent = ai.getWeakestOpponent();
        return opponent != null && find(ai.getCardsIn(ZoneType.Library), TABERNACLE) != null && depths(ai) == null && ai.getLandsInPlay().size() >= 2
                && ai.getCreaturesInPlay().size() <= 1 && opponent.getCreaturesInPlay().size() >= Brain.number("tabernacle.from", 3);
    }

    static Card search(final Player ai, final CardCollectionView options) {
        if (wanted == null || turn != ai.getGame().getPhaseHandler().getTurn()) {
            return null;
        }
        final Card result = find(options, wanted);
        wanted = null;
        return result;
    }
}
