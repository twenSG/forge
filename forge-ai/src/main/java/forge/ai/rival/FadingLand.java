package forge.ai.rival;

import java.lang.ref.WeakReference;

import forge.ai.ComputerUtilAbility;
import forge.ai.ComputerUtilCost;
import forge.ai.ComputerUtilMana;
import forge.card.MagicColor;
import forge.card.mana.ManaCostShard;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardCollectionView;
import forge.game.card.CardLists;
import forge.game.card.CardPredicates;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;

/**
 * City of Traitors goes away when another land is played. So the other land waits, unless its mana together with that of
 * the City casts something now: then the City is tapped first, and the land comes after that.
 */
final class FadingLand {
    /** What the mana is floated for. Weak, so that it does not keep an old game in memory. */
    private static volatile WeakReference<Card> plan = new WeakReference<>(null);

    private FadingLand() {
    }

    /** Whether not to play the land. */
    static boolean keepsLand(final Player ai, final Card land) {
        final Card city = city(ai);
        if (city == null) {
            return "City of Traitors".equals(land.getName()) && isWasted(ai, land);
        }
        if (floating(ai) > 0 && city.isTapped()) {
            return false; //the second step of the plan below
        }
        //otherwise only for a land that makes as much, or if nothing in the hand needs the City
        return !(city.isTapped() && mana(land) >= mana(city)) && (Brain.number("city.keeps", 0) > 0 || needsCity(ai, city));
    }

    /** Whether another land can come first: the City would cast nothing this turn, and go away with the next land. */
    private static boolean isWasted(final Player ai, final Card city) {
        final CardCollectionView hand = ai.getCardsIn(ZoneType.Hand);
        if (Brain.number("city.first", 0) > 0 || !hand.anyMatch(c -> c.isLand() && !c.getName().equals(city.getName()))) {
            return false;
        }
        int open = 0;
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            open += c.isUntapped() && !(c.isCreature() && c.isSick()) ? mana(c) : 0;
        }
        final CardCollection lands = new CardCollection(ai.getLandsInPlay());
        for (final Card c : hand) {
            final SpellAbility sa = c.isLand() ? null : c.getFirstSpellAbility();
            if (sa != null && sa.getApi() != ApiType.Counter && c.getCMC() > open + 1 && c.getCMC() <= open + 2 && hasColors(c, lands)) {
                return false;
            }
        }
        return true;
    }

    /** Whether a card in the hand can be cast with the City, now or in the next turn, but not with another land in its place. */
    private static boolean needsCity(final Player ai, final Card city) {
        final CardCollectionView hand = ai.getCardsIn(ZoneType.Hand);
        if (hand.size() == 1 && hand.get(0).isLand()) {
            return true; //nothing to cast yet, and the City makes more than the only land in its place
        }
        int all = 0;
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            all += mana(c);
        }
        final CardCollection others = new CardCollection(ai.getLandsInPlay());
        others.remove(city);
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            final SpellAbility sa = c.isLand() ? null : c.getFirstSpellAbility();
            if (sa != null && sa.getApi() != ApiType.Counter && c.getCMC() <= all && c.getCMC() > all - mana(city) + 1 && hasColors(c, others) && !isStuck(ai, sa)) {
                return true;
            }
        }
        return false;
    }

    /** Everything is untapped, and the spell still costs too much (Sphere of Resistance): waiting for it would last the whole game. */
    private static boolean isStuck(final Player ai, final SpellAbility sa) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        if (!phase.is(PhaseType.MAIN1, ai) || ai.getLandsInPlay().anyMatch(Card::isTapped)) {
            return false;
        }
        sa.setActivatingPlayer(ai);
        return !forge.ai.ComputerUtilMana.canPayManaCost(sa, ai, 0, false);
    }

    /** The first step, the mana ability of the City, or the last one, the spell. Null if there is no plan. */
    static SpellAbility next(final Player ai) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        if (!ai.getGame().getStack().isEmpty() || !phase.is(PhaseType.MAIN1, ai) && !phase.is(PhaseType.MAIN2, ai)) {
            return null;
        }
        if (floating(ai) > 0) {
            final Card planned = plan.get();
            final SpellAbility spell = planned == null || !ai.equals(planned.getOwner()) || planned.getGame() != ai.getGame() || !planned.isInZone(ZoneType.Hand) ? null : planned.getFirstSpellAbility();
            if (spell != null) {
                spell.setActivatingPlayer(ai);
                if (spell.canPlay() && ComputerUtilCost.canPayCost(spell, ai, false)) {
                    plan = new WeakReference<>(null);
                    return spell;
                }
            }
            return null;
        }
        final Card city = city(ai);
        if (city == null || city.isTapped()) {
            return null;
        }
        final CardCollectionView lands = ComputerUtilAbility.getAvailableLandsToPlay(ai.getGame(), ai);
        if (lands == null || lands.isEmpty()) {
            return null;
        }
        final int now = ComputerUtilMana.getAvailableManaEstimate(ai, true);
        for (final Card land : lands) {
            if (mana(land) == 0 || entersTapped(land)) {
                continue;
            }
            for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
                //worth it for a real spell that needs exactly this
                if (c.isLand() || c.getCMC() < 3 || c.getCMC() <= now || c.getCMC() > now + mana(land) || !isWorthIt(ai, c) || !hasColors(ai, c, land, city)) {
                    continue;
                }
                for (final SpellAbility sa : city.getManaAbilities()) {
                    sa.setActivatingPlayer(ai);
                    if (sa.canPlay()) {
                        RivalLog.land(city, land, c);
                        plan = new WeakReference<>(c);
                        return sa;
                    }
                }
            }
        }
        return null;
    }

    /** A permanent, or Show and Tell with something big to show. */
    private static boolean isWorthIt(final Player ai, final Card c) {
        final SpellAbility sa = c.getFirstSpellAbility();
        if (sa == null || !sa.isSpell() || sa.usesTargeting() || sa.costHasManaX()) {
            return false;
        }
        if (c.isPermanent()) {
            return !c.isAura() && !c.isEquipment();
        }
        return sa.getApi() == ApiType.ChangeZone && sa.getParamOrDefault("Origin", "").contains("Hand") && sa.getParamOrDefault("Destination", "").contains("Battlefield")
                && ai.getCardsIn(ZoneType.Hand).anyMatch(big -> big.isPermanent() && big.getCMC() >= 6);
    }

    private static Card city(final Player ai) {
        for (final Card c : ai.getLandsInPlay()) {
            for (final Trigger t : c.getTriggers()) {
                if (t.getMode() == TriggerType.LandPlayed && t.getParamOrDefault("ValidCard", "").contains("Other")) {
                    final SpellAbility effect = t.ensureAbility();
                    if (effect != null && effect.getApi() == ApiType.Sacrifice && !effect.hasParam("SacValid") && !effect.hasParam("Defined")) {
                        return c;
                    }
                }
            }
        }
        return null;
    }

    private static int floating(final Player ai) {
        return ai.getManaPool().totalMana();
    }

    private static int mana(final Card land) {
        int most = 0;
        for (final SpellAbility sa : land.getManaAbilities()) {
            final String amount = sa.getParamOrDefault("Amount", "1");
            most = Math.max(most, amount.length() == 1 && Character.isDigit(amount.charAt(0)) ? amount.charAt(0) - '0' : 1);
        }
        return most;
    }

    private static boolean entersTapped(final Card land) {
        return land.getReplacementEffects().anyMatch(r -> "Card.Self".equals(r.getParam("ValidCard")) && "Battlefield".equals(r.getParam("Destination")));
    }

    /** Each color of the card comes from the new land or from another one than the City. */
    private static boolean hasColors(final Player ai, final Card c, final Card land, final Card city) {
        final CardCollection others = CardLists.filter(ai.getLandsInPlay(), CardPredicates.UNTAPPED);
        others.remove(city);
        others.add(land);
        return hasColors(c, others);
    }

    private static boolean hasColors(final Card c, final CardCollection others) {
        for (final byte color : MagicColor.WUBRG) {
            final int needed = c.getManaCost() == null ? 0 : c.getManaCost().getShardCount(ManaCostShard.valueOf(color));
            final int sources = CardLists.count(others, l -> l.getManaAbilities().stream().anyMatch(sa -> sa.canProduce(MagicColor.toShortString(color))));
            if (needed > sources) {
                return false;
            }
        }
        return true;
    }
}
