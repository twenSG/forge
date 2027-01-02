package forge.ai.rival;

import java.util.List;
import java.util.function.Predicate;

import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardLists;
import forge.game.keyword.Keyword;
import forge.game.phase.PhaseHandler;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.zone.ZoneType;

/**
 * Tormod's Crypt, Soul-Guide Lantern, Nihil Spellbomb in play: one use, so it waits for a graveyard that matters. The original
 * AI uses it as soon as any dead creature is there, often in the turn in which it came.
 */
final class YardHate {
    private static final Keyword[] USED = {Keyword.FLASHBACK, Keyword.ESCAPE, Keyword.DREDGE, Keyword.UNEARTH, Keyword.DISTURB, Keyword.JUMP_START, Keyword.RETRACE, Keyword.EMBALM,
            Keyword.ETERNALIZE, Keyword.ENCORE};
    private static final int WORTH = 2, PILE = 9, THRESHOLD = 7;

    private YardHate() {
    }

    /** A permanent that exiles a whole graveyard, once. */
    private static boolean isHate(final SpellAbility sa) {
        return sa.getApi() == ApiType.ChangeZoneAll && sa.isActivatedAbility() && sa.getHostCard() != null && sa.getHostCard().isInPlay() && !sa.getHostCard().isCreature()
                && sa.getParamOrDefault("Origin", "").equals("Graveyard") && sa.getParamOrDefault("Destination", "").equals("Exile");
    }

    static boolean waits(final Player ai, final SpellAbility sa) {
        if (!isHate(sa)) {
            return false;
        }
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        final Player opponent = ai.getWeakestOpponent();
        if (opponent == null || !ai.getGame().getStack().isEmpty() && isReason(ai, sa, ai.getGame().getStack().peekAbility())) {
            return false;
        }
        //in the turn of the opponent: more cards are there, and nothing was cast from it yet
        return !phase.isPlayerTurn(opponent) || value(opponent) < WORTH;
    }

    /** In response: cards come back, the graveyard is about to be used, or the artifact goes away. */
    static SpellAbility answer(final Player ai, final SpellAbility top, final List<SpellAbility> choices, final Predicate<SpellAbility> canCast) {
        for (final SpellAbility sa : choices) {
            if (!isHate(sa) || !isReason(ai, sa, top)) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            if (sa.usesTargeting()) {
                sa.resetTargets();
                if (!sa.canTarget(top.getActivatingPlayer())) {
                    continue;
                }
                sa.getTargets().add(top.getActivatingPlayer());
            }
            if (sa.canPlay() && canCast.test(sa)) {
                RivalLog.time("in response to " + top.getHostCard().getName(), sa.getHostCard());
                return sa;
            }
            sa.resetTargets();
        }
        return null;
    }

    private static boolean isReason(final Player ai, final SpellAbility hate, final SpellAbility top) {
        if (top == null || top.getActivatingPlayer() == null || !top.getActivatingPlayer().isOpponentOf(ai) || top.getHostCard() == null) {
            return false;
        }
        final Player opponent = top.getActivatingPlayer();
        if (top.usesTargeting() && top.getTargets().contains(hate.getHostCard()) && (top.getApi() == ApiType.Destroy || top.getApi() == ApiType.ChangeZone)) {
            return value(opponent) > 0 || spells(opponent) > 2; //it goes away in any case
        }
        for (SpellAbility part = top; part != null; part = part.getSubAbility()) {
            if (part.getApi() == ApiType.ChangeZone && part.getParamOrDefault("Origin", "").contains("Graveyard") && part.usesTargeting()
                    && !part.getParamOrDefault("Destination", "").equals("Exile")) {
                int cards = 0;
                for (final Card c : part.getTargets().getTargetCards()) {
                    cards += c.isInZone(ZoneType.Graveyard) && c.getOwner() == opponent ? c.isCreature() ? 2 : 1 : 0;
                }
                if (cards >= 2) {
                    return true; //Life from the Loam for two lands, Reanimate
                }
            }
            if (part.getApi() == ApiType.PumpAll && part.getParamOrDefault("PumpZone", "").contains("Graveyard") && spells(opponent) >= 2) {
                return true; //Past in Flames
            }
        }
        return false;
    }

    private static int spells(final Player p) {
        return CardLists.count(p.getCardsIn(ZoneType.Graveyard), c -> !c.isLand());
    }

    /** How much the graveyard gives its owner. A dead creature that stays there gives nothing. */
    private static int value(final Player p) {
        int value = 0;
        for (final Card c : p.getCardsIn(ZoneType.Graveyard)) {
            value += comesBack(c) ? c.isCreature() ? 2 : 1 : 0;
        }
        final boolean needs = p.getCardsIn(ZoneType.Battlefield).anyMatch(c -> c.isCreature() && (c.getOracleText().contains("elirium") || c.getOracleText().contains("in your graveyard")
                || c.getOracleText().contains("in all graveyards")));
        if (needs && (p.hasDelirium() || spells(p) >= THRESHOLD)) {
            value += 2; //Dragon's Rage Channeler, Nethergoyf
        }
        return value + (p.getCardsIn(ZoneType.Graveyard).size() >= PILE ? 2 : 0); //delve, Cabal Ritual, Echo of Eons
    }

    private static boolean comesBack(final Card c) {
        for (final Keyword k : USED) {
            if (c.hasKeyword(k)) {
                return true;
            }
        }
        return c.getStaticAbilities().anyMatch(s -> s.hasParam("MayPlay") && s.getParamOrDefault("AffectedZone", "").contains("Graveyard"))
                || c.getTriggers().anyMatch(YardHate::worksFromTheGraveyard)
                || c.getSpellAbilities().anyMatch(sa -> sa.getParamOrDefault("ActivationZone", "").contains("Graveyard"));
    }

    private static boolean worksFromTheGraveyard(final Trigger t) {
        return t.getParamOrDefault("TriggerZones", "").contains("Graveyard");
    }
}
