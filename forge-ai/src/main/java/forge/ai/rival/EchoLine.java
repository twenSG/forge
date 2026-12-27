package forge.ai.rival;

import java.util.function.Predicate;

import forge.ai.ComputerUtilAbility;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * The EPIC Storm without a sure win: Lion's Eye Diamond puts Echo of Eons into the graveyard and pays for its flashback.
 * Seven new cards for both are better for the deck that is ready to go. What makes mana comes first, because the rest of the
 * hand is gone after that, and mana and storm stay for the new hand.
 */
final class EchoLine {
    private static final String ECHO = "Echo of Eons", LED = "Lion's Eye Diamond";

    private EchoLine() {
    }

    static boolean isDeck(final Player ai) {
        int echoes = 0, diamonds = 0;
        for (final Card c : ai.getAllCards()) {
            echoes += c.getName().equals(ECHO) ? 1 : 0;
            diamonds += c.getName().equals(LED) ? 1 : 0;
        }
        return echoes >= 2 && diamonds >= 3;
    }

    private static int count(final Player ai, final ZoneType zone, final String name) {
        int n = 0;
        for (final Card c : ai.getCardsIn(zone)) {
            n += c.getName().equals(name) && !(zone == ZoneType.Battlefield && c.isTapped()) ? 1 : 0;
        }
        return n;
    }

    static SpellAbility next(final Player ai, final Predicate<SpellAbility> canCast) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        if (!ai.getGame().getStack().isEmpty() || !phase.is(PhaseType.MAIN1, ai) && !phase.is(PhaseType.MAIN2, ai)
                || ai.getCardsIn(ZoneType.Library).size() < 10) {
            return null;
        }
        final boolean held = count(ai, ZoneType.Hand, ECHO) > 0, dead = count(ai, ZoneType.Graveyard, ECHO) > 0;
        if (!held && !dead) {
            return null;
        }
        SpellAbility flashback = null, free = null, ritual = null;
        //not only the choices: Lion's Eye Diamond is a card that the original AI does not play
        for (final SpellAbility sa : ComputerUtilAbility.getSpellAbilities(ComputerUtilAbility.getAvailableCards(ai.getGame(), ai), ai)) {
            final Card c = sa.getHostCard();
            if (c == null || !sa.isSpell()) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            if (c.getName().equals(ECHO) && c.isInZone(ZoneType.Graveyard)) {
                flashback = sa.canPlay() && canCast.test(sa) ? sa : flashback;
            } else if (c.isInZone(ZoneType.Hand) && c.getCMC() == 0 && c.isArtifact() && !c.getManaAbilities().isEmpty()) {
                free = free == null && sa.canPlay() && canCast.test(sa) ? sa : free;
            } else if (c.isInZone(ZoneType.Hand) && sa.getApi() == ApiType.Mana && c.getCMC() <= 1 && !c.isPermanent()) {
                ritual = ritual == null && sa.canPlay() && canCast.test(sa) ? sa : ritual;
            }
        }
        final int diamonds = count(ai, ZoneType.Battlefield, LED), more = count(ai, ZoneType.Hand, LED);
        final boolean goes = diamonds + more > 0 || dead && flashback != null;
        if (!goes) {
            return null;
        }
        if (free != null) {
            return free;
        }
        if (ritual != null) {
            return ritual;
        }
        if (flashback != null) {
            return flashback; //without another Diamond, which the new hand can use
        }
        return diamonds > 0 && (held || dead) ? crack(ai) : null;
    }

    private static SpellAbility crack(final Player ai) {
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (!c.getName().equals(LED) || c.isTapped()) {
                continue;
            }
            for (final SpellAbility sa : c.getManaAbilities()) {
                sa.setActivatingPlayer(ai);
                if (sa.canPlay()) {
                    sa.getManaPart().setExpressChoice("U");
                    return sa;
                }
            }
        }
        return null;
    }
}
