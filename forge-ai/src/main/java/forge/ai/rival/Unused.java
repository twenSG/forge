package forge.ai.rival;

import java.util.List;
import java.util.function.Predicate;

import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.keyword.Keyword;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/** Good cards that stayed in the hand until the game was lost, although there was mana for them. */
final class Unused {
    /** A player with more lands than this does not miss one. */
    private static final int LANDS_THAT_MATTER = 4;

    private Unused() {
    }

    /**
     * The second main phase, and the original AI has nothing to do: a creature with flash that only attacks (Phelia) is
     * better in play than in the hand. The original AI waits for the end of the turn of the opponent, where the mana is gone.
     */
    static SpellAbility next(final Player ai, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        if (!ai.getGame().getStack().isEmpty() || !ai.getGame().getPhaseHandler().is(PhaseType.MAIN2, ai)) {
            return null;
        }
        SpellAbility best = null;
        for (final SpellAbility sa : choices) {
            final Card c = sa.getHostCard();
            if (!sa.isSpell() || c == null || !c.isInZone(ZoneType.Hand) || !c.isCreature() || !c.hasKeyword(Keyword.FLASH) || c.getCMC() > 3
                    || c.hasETBTrigger(true) || c.hasSVar("AmbushAI") || c.hasSVar("AIFlashResponse") || sa.costHasManaX()
                    || c.getType().isLegendary() && ai.isCardInPlay(c.getName()) || best != null && best.getHostCard().getCMC() >= c.getCMC()) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            if (sa.canPlay() && canCast.test(sa)) {
                best = sa;
            }
        }
        return best;
    }

    /** A trigger that costs its owner something: "sacrifice it unless you pay". To counter it is a gift. */
    static boolean hurtsItsOwner(final SpellAbility target) {
        if (!target.isTrigger() || target.getApi() == null) {
            return false;
        }
        switch (target.getApi()) {
            case Sacrifice:
            case SacrificeAll:
                final String who = target.getParamOrDefault("Defined", target.getParamOrDefault("SacValid", "Self"));
                return !who.contains("Opponent") && !who.contains("Player") && !target.usesTargeting();
            case LoseLife:
            case Discard:
                return target.getParamOrDefault("Defined", "You").equals("You") && !target.usesTargeting();
            default:
                return false;
        }
    }

    /** Stifle: a fetch land of a player with few lands, or a Wasteland that goes for a land of the AI. */
    static boolean isWorthStifle(final Player ai, final SpellAbility target) {
        final Player opponent = target.getActivatingPlayer();
        if (opponent == null || !opponent.isOpponentOf(ai) || !target.isActivatedAbility()) {
            return false;
        }
        if (Timing.isFetch(target)) {
            return opponent.getLandsInPlay().size() < LANDS_THAT_MATTER;
        }
        if (target.getApi() != ApiType.Destroy || target.getTargets() == null || ai.getLandsInPlay().size() > LANDS_THAT_MATTER) {
            return false;
        }
        for (final Card c : target.getTargets().getTargetCards()) {
            if (c.isLand() && ai.equals(c.getController())) {
                return true;
            }
        }
        return false;
    }
}
