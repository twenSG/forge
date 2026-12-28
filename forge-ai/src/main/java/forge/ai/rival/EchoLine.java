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

    private static final String GAMBLE = "Gamble";
    /** The turn of the last Gamble that this class wanted: only that one looks for the missing half. */
    private static volatile int planned = -1;

    private static final String TENDRILS = "Tendrils of Agony";
    /** The turn in which the spell that looks for something looks for Tendrils of Agony. */
    private static volatile int ends = -1;

    private static int ready(final Player ai) {
        int mana = ai.getManaPool().totalMana();
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            mana += c.isUntapped() && !c.getManaAbilities().isEmpty() ? Math.max(1, mana(c.getName())) : 0;
        }
        return mana;
    }

    /** Tendrils of Agony for the whole life of the opponent, or the card that finds it. The original search gives up after a few tries. */
    private static SpellAbility finish(final Player ai, final SpellAbility free, final SpellAbility tendrils, final SpellAbility wish, final SpellAbility gamble,
            final SpellAbility beseech) {
        final Player opponent = ai.getWeakestOpponent();
        if (opponent == null) {
            return null;
        }
        final int spells = ai.getGame().getStack().getSpellsCastThisTurn().size(), life = opponent.getLife(), mana = ready(ai);
        if (tendrils != null && 2 * (spells + 1) >= life) {
            tendrils.resetTargets();
            tendrils.getTargets().add(opponent);
            return tendrils;
        }
        final int more = free != null ? 1 : 0; //a free artifact is one spell more
        if (2 * (spells + 2 + more) < life) {
            return null;
        }
        final boolean library = count(ai, ZoneType.Library, TENDRILS) > 0;
        SpellAbility finds = wish != null && mana >= 6 && count(ai, ZoneType.Sideboard, TENDRILS) > 0 ? wish : null;
        finds = finds == null && beseech != null && library && ai.getCardsIn(ZoneType.Battlefield).anyMatch(c -> c.isArtifact() || c.isEnchantment()) ? beseech : finds;
        finds = finds == null && gamble != null && library && mana >= 5 ? gamble : finds;
        if (finds == null) {
            return null;
        }
        if (free != null) {
            return free;
        }
        ends = ai.getGame().getPhaseHandler().getTurn();
        wished = finds == wish ? ends : wished;
        return finds;
    }

    private static final String WISH = "Burning Wish";
    private static volatile int wished = -1;

    /** The rules file has a step of its own now. */
    static void forget() {
        wished = -1;
        ends = -1;
        planned = -1;
    }

    private static SpellAbility wished(final Player ai, final SpellAbility wish) {
        wished = ai.getGame().getPhaseHandler().getTurn();
        return wish;
    }

    /** All the mana of this turn: the pool, what is in play, and the rituals and free artifacts in the hand. */
    static int burst(final Player ai) {
        int mana = ai.getManaPool().totalMana();
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            mana += c.isUntapped() && !c.getManaAbilities().isEmpty() ? Math.max(1, mana(c.getName())) : 0;
        }
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            mana += mana(c.getName());
        }
        return mana;
    }

    /** The spells of this turn, with the rituals and free artifacts that are still in the hand. */
    static int fuel(final Player ai) {
        int spells = ai.getGame().getStack().getSpellsCastThisTurn().size();
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            spells += !c.isLand() && (mana(c.getName()) > 0 || c.getCMC() == 0 && c.isArtifact()) ? 1 : 0;
        }
        return spells;
    }

    /** Burning Wish, Lion's Eye Diamond in response, Echo of Eons from the sideboard: eight mana, with one Diamond in it. */
    private static boolean canWish(final Player ai) {
        return count(ai, ZoneType.Battlefield, LED) + count(ai, ZoneType.Hand, LED) > 0 && count(ai, ZoneType.Sideboard, ECHO) > 0 && burst(ai) >= Brain.number("wish.mana", 8);
    }

    /** The own Burning Wish is on the stack: now the hand may go. */
    static SpellAbility respond(final Player ai, final SpellAbility top) {
        return wished == ai.getGame().getPhaseHandler().getTurn() && top.getHostCard() != null && top.getHostCard().getName().equals(WISH)
                && (ends != wished || ready(ai) < 4 + 3 * count(ai, ZoneType.Battlefield, LED) || count(ai, ZoneType.Hand, TENDRILS) == 0) ? crack(ai, ends == wished ? "B" : "U") : null;
    }

    /** Burning Wish before its turn, and Veil of Summer that draws nothing and protects nothing. */
    static boolean waits(final Player ai, final SpellAbility sa) {
        final Card c = sa.getHostCard();
        if (c == null || !sa.isSpell() || !c.isInZone(ZoneType.Hand) || !c.getName().equals("Veil of Summer") && !c.getName().equals(WISH) || !isDeck(ai)) {
            return false;
        }
        if (c.getName().equals("Veil of Summer")) {
            if (!ai.getGame().getStack().isEmpty()) {
                return false;
            }
            for (final SpellAbility cast : ai.getGame().getStack().getSpellsCastThisTurn()) {
                if (cast.getActivatingPlayer() != null && cast.getActivatingPlayer().isOpponentOf(ai) && (cast.getHostCard().getColor().hasBlue() || cast.getHostCard().getColor().hasBlack())) {
                    return false;
                }
            }
            return true;
        }
        return c.getName().equals(WISH) && ai.getGame().getPhaseHandler().getTurn() <= Brain.number("wish.turn", 8) && !Rival.isInDanger(ai);
    }

    /** Echo of Eons or Lion's Eye Diamond is not there, but in the library. */
    private static boolean isMissing(final Player ai) {
        return wanted(ai) != null && count(ai, ZoneType.Library, wanted(ai)) > 0;
    }

    private static String wanted(final Player ai) {
        if (count(ai, ZoneType.Battlefield, LED) + count(ai, ZoneType.Hand, LED) == 0) {
            return LED;
        }
        return count(ai, ZoneType.Hand, ECHO) + count(ai, ZoneType.Graveyard, ECHO) == 0 ? ECHO : null;
    }

    /** What Gamble or Urza's Saga looks for; null for the original choice. */
    static Card search(final Player ai, final ZoneType destination, final forge.game.card.CardCollectionView options) {
        if (ends == ai.getGame().getPhaseHandler().getTurn()) {
            for (final Card c : options) {
                if (c.getName().equals(TENDRILS)) {
                    return c;
                }
            }
        }
        if (wished == ai.getGame().getPhaseHandler().getTurn() && ai.getCardsIn(ZoneType.Sideboard).contains(options.getFirst())) {
            for (final Card c : options) {
                if (c.getName().equals(ECHO)) {
                    return c;
                }
            }
            return null;
        }
        final boolean saga = destination == ZoneType.Battlefield;
        if (!saga && planned != ai.getGame().getPhaseHandler().getTurn()) {
            return null;
        }
        planned = saga ? planned : -1;
        final String name = saga ? LED : wanted(ai);
        for (final Card c : options) {
            if (c.getName().equals(name)) {
                return c;
            }
        }
        return null;
    }

    static SpellAbility next(final Player ai, final Predicate<SpellAbility> canCast) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        if (!ai.getGame().getStack().isEmpty() || !phase.is(PhaseType.MAIN1, ai) && !phase.is(PhaseType.MAIN2, ai)
                || ai.getCardsIn(ZoneType.Library).size() < 10) {
            return null;
        }
        final boolean held = count(ai, ZoneType.Hand, ECHO) > 0, dead = count(ai, ZoneType.Graveyard, ECHO) > 0;
        final boolean jams = Rival.has("J");
        if (!held && !dead && !jams) {
            return null;
        }
        SpellAbility wish = null, cast = null, tendrils = null, beseech = null;
        SpellAbility flashback = null, free = null, ritual = null, gamble = null, diamond = null;
        //not only the choices: Lion's Eye Diamond is a card that the original AI does not play
        for (final SpellAbility sa : ComputerUtilAbility.getSpellAbilities(ComputerUtilAbility.getAvailableCards(ai.getGame(), ai), ai)) {
            final Card c = sa.getHostCard();
            if (c == null || !sa.isSpell()) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            if (jams && c.isInZone(ZoneType.Hand) && c.getName().equals(TENDRILS)) {
                tendrils = tendrils == null && sa.canPlay() && canCast.test(sa) ? sa : tendrils;
            } else if (jams && c.isInZone(ZoneType.Hand) && c.getName().equals("Beseech the Mirror")) {
                beseech = beseech == null && sa.canPlay() && canCast.test(sa) ? sa : beseech;
            } else if (jams && c.isInZone(ZoneType.Hand) && c.getName().equals(WISH)) {
                wish = wish == null && sa.canPlay() && canCast.test(sa) ? sa : wish;
            } else if (jams && c.isInZone(ZoneType.Hand) && c.getName().equals(ECHO)) {
                cast = cast == null && sa.canPlay() && canCast.test(sa) ? sa : cast;
            } else if (jams && c.isInZone(ZoneType.Hand) && c.getName().equals(GAMBLE)) {
                gamble = gamble == null && sa.canPlay() && canCast.test(sa) ? sa : gamble;
            } else if (jams && c.isInZone(ZoneType.Hand) && c.getName().equals(LED)) {
                diamond = diamond == null && sa.canPlay() && canCast.test(sa) ? sa : diamond;
            } else if (c.getName().equals(ECHO) && c.isInZone(ZoneType.Graveyard)) {
                flashback = sa.canPlay() && canCast.test(sa) ? sa : flashback;
            } else if (c.isInZone(ZoneType.Hand) && c.getCMC() == 0 && c.isArtifact() && !c.getManaAbilities().isEmpty()) {
                free = free == null && sa.canPlay() && canCast.test(sa) ? sa : free;
            } else if (c.isInZone(ZoneType.Hand) && sa.getApi() == ApiType.Mana && c.getCMC() <= 1 && !c.isPermanent()) {
                ritual = ritual == null && sa.canPlay() && canCast.test(sa) ? sa : ritual;
            }
        }
        final int diamonds = count(ai, ZoneType.Battlefield, LED), more = count(ai, ZoneType.Hand, LED);
        if (jams) {
            final SpellAbility finish = finish(ai, free != null ? free : diamond, tendrils, wish, gamble, beseech);
            if (finish != null) {
                return finish;
            }
        }
        if (Brain.number("echo.blue", 1) == 0 && Plans.looksBlue(ai.getSingleOpponent())) {
            return null; //seven new cards for the opponent are also new counterspells
        }
        if (cast != null && ai.getManaPool().totalMana() >= 3) {
            return cast; //the mana is there, and it does not wait
        }
        if (gamble != null && isMissing(ai)) {
            if (diamond != null) {
                return diamond; //the random discard cannot take it
            }
            planned = ai.getGame().getPhaseHandler().getTurn();
            return gamble;
        }
        if (!held && !dead) {
            return wish != null && canWish(ai) ? free != null ? free : diamond != null ? diamond : ritual != null ? ritual : wished(ai, wish) : null;
        }
        free = diamond != null ? diamond : free;
        final boolean goes = diamonds + more > 0 || dead && flashback != null;
        //once it has begun, there is nothing to wait for
        final boolean begun = ai.getManaPool().totalMana() > 0 || ai.getGame().getStack().getSpellsCastThisTurn().size() > 1;
        if (!goes || !begun && !isTime(ai)) {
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

    //---- now, or one turn later

    private static final int SAMPLES = 300;

    /** The mana of a card in a storm turn, less its cost. */
    static int mana(final String name) {
        switch (name) {
            case LED: return 3;
            case "Dark Ritual": case "Seething Song": return 2;
            case "Cabal Ritual": case "Rite of Flame": case "Lotus Petal": case "Chrome Mox": case "Simian Spirit Guide": case "Elvish Spirit Guide": return 1;
            default: return 0;
        }
    }

    private static boolean goesOn(final String name) {
        switch (name) {
            case ECHO: case "Burning Wish": case "Beseech the Mirror": case "Infernal Tutor": case "Gamble": case "Wishclaw Talisman": case "Peer into the Abyss": return true;
            default: return false;
        }
    }

    /** Percent of the new hands that go on: a card that finds or draws more, and the mana for it. */
    static int chance(final Player ai, final int manaNow, final int cards) {
        final java.util.List<String> pool = new java.util.ArrayList<>();
        for (final ZoneType zone : new ZoneType[] {ZoneType.Library, ZoneType.Hand, ZoneType.Graveyard}) {
            for (final Card c : ai.getCardsIn(zone)) {
                pool.add(c.getName());
            }
        }
        if (pool.size() < cards) {
            return 0;
        }
        final java.util.Random random = new java.util.Random(ai.getGame().getPhaseHandler().getTurn() * 31L + pool.size());
        int good = 0;
        for (int i = 0; i < SAMPLES; i++) {
            int mana = manaNow, artifacts = 0;
            boolean more = false, opal = false;
            for (int j = 0; j < cards; j++) {
                java.util.Collections.swap(pool, j, j + random.nextInt(pool.size() - j));
                final String name = pool.get(j);
                mana += mana(name);
                more |= goesOn(name);
                opal |= name.equals("Mox Opal");
                artifacts += name.equals("Lotus Petal") || name.equals(LED) || name.equals("Chrome Mox") || name.equals("Mox Opal") ? 1 : 0;
            }
            good += more && mana + (opal && artifacts >= 3 ? 1 : 0) >= Brain.number("storm.mana", 5) ? 1 : 0;
        }
        return 100 * good / SAMPLES;
    }

    /**
     * Whether to go now. One turn later there is a land and a card more, but the opponent has a turn: to win, to find an
     * answer or to attack the hand. With few lands and a quiet board, waiting is worth more; under pressure it is not.
     */
    private static boolean isTime(final Player ai) {
        int ready = 0;
        for (final Card c : ai.getLandsInPlay()) {
            ready += c.isUntapped() && !c.getManaAbilities().isEmpty() ? 1 : 0;
        }
        int damage = 0, answers = 0;
        for (final Player opponent : ai.getOpponents()) {
            for (final Card c : opponent.getCreaturesInPlay()) {
                damage += Math.max(0, c.getNetCombatDamage());
            }
            answers = Math.max(answers, Math.min(3, opponent.getCardsIn(ZoneType.Hand).size() / 2));
        }
        if (2 * damage >= ai.getLife()) {
            return true;
        }
        final int now = chance(ai, ready, 7), later = Math.max(now, chance(ai, ready + 1, 7));
        final int reckless = Brain.number("storm.reckless", 0);
        if (reckless > 0) {
            return now >= reckless; //a fixed limit in percent
        }
        final int risk = Brain.number("storm.risk", 12) + Brain.number("storm.answer", 3) * answers + 100 * damage / Math.max(1, ai.getLife());
        return 100 * now >= later * (100 - Math.min(90, risk));
    }

    private static SpellAbility crack(final Player ai) {
        return crack(ai, "U");
    }

    private static SpellAbility crack(final Player ai, final String color) {
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (!c.getName().equals(LED) || c.isTapped()) {
                continue;
            }
            for (final SpellAbility sa : c.getManaAbilities()) {
                sa.setActivatingPlayer(ai);
                if (sa.canPlay()) {
                    sa.getManaPart().setExpressChoice(color);
                    return sa;
                }
            }
        }
        return null;
    }
}
