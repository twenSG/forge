package forge.ai.rival;

import java.util.Map;

import forge.ai.PlayerControllerAi;
import forge.ai.simulation.ComboPlan;
import forge.game.ability.AbilityKey;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollectionView;
import forge.game.player.Player;
import forge.game.replacement.ReplacementEffect;
import forge.game.replacement.ReplacementType;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Dauthi Voidwalker, Leyline of the Void, Rest in Peace: the own cards go to exile and not to the graveyard. Then a deck
 * must not empty its library to win from the graveyard, and what only fills the graveyard waits.
 */
final class ShutGraveyard {
    private ShutGraveyard() {
    }

    /** Whether the cards of the library are lost instead of put into the graveyard. */
    static boolean isShut(final Player ai) {
        final CardCollectionView library = ai.getCardsIn(ZoneType.Library);
        return !library.isEmpty() && isShut(library.getFirst(), ZoneType.Library);
    }

    static boolean isShut(final Card moved, final ZoneType from) {
        return moved.getGame().getCardsIn(ZoneType.Battlefield).anyMatch(c -> exiles(c, moved, from));
    }

    private static boolean exiles(final Card c, final Card moved, final ZoneType from) {
        for (final ReplacementEffect re : c.getReplacementEffects()) {
            if (re.getMode() != ReplacementType.Moved || !re.getParamOrDefault("Destination", "").contains("Graveyard") || re.hasParam("EffectOnly")
                    || re.isSuppressed() || !re.requirementsCheck(c.getGame())) {
                continue;
            }
            final SpellAbility instead = re.ensureAbility();
            if (instead == null || instead.getApi() != ApiType.ChangeZone || !"Exile".equals(instead.getParam("Destination"))) {
                continue;
            }
            final Map<AbilityKey, Object> move = AbilityKey.mapFromAffected(moved);
            move.put(AbilityKey.CardLKI, moved);
            move.put(AbilityKey.Origin, from);
            move.put(AbilityKey.Destination, ZoneType.Graveyard);
            if (re.canReplace(move)) {
                return true;
            }
        }
        return false;
    }

    /** Entomb, or a card that only mills its own player. */
    static boolean waits(final Player ai, final SpellAbility sa) {
        return onlyFillsTheGraveyard(sa) && isShut(ai);
    }

    private static boolean onlyFillsTheGraveyard(final SpellAbility sa) {
        for (SpellAbility part = sa; part != null; part = part.getSubAbility()) {
            final boolean search = part.getApi() == ApiType.ChangeZone && "Library".equals(part.getParam("Origin")) && "Graveyard".equals(part.getParam("Destination"));
            final boolean mill = part.getApi() == ApiType.Mill && !part.usesTargeting() && "You".equals(part.getParamOrDefault("Defined", "You"));
            if (!search && !mill && part.getApi() != ApiType.Cleanup) {
                return false;
            }
        }
        return true;
    }

    /** The permanent of the opponent that stops the own deck: the first one to remove. */
    static boolean stopsTheDeck(final Player ai, final Card c) {
        final CardCollectionView library = ai.getCardsIn(ZoneType.Library);
        if (library.isEmpty() || !exiles(c, library.getFirst(), ZoneType.Library) || !(ai.getController() instanceof PlayerControllerAi)) {
            return false;
        }
        final ComboPlan plan = ((PlayerControllerAi) ai.getController()).getAi().deckPlan(ai).combos;
        return plan.has(ComboPlan.Kind.LIBRARY_OUT) || plan.has(ComboPlan.Kind.REANIMATOR) || plan.has(ComboPlan.Kind.MASS_REANIMATION)
                || plan.has(ComboPlan.Kind.DREDGE) || plan.has(ComboPlan.Kind.REPLENISH);
    }
}
