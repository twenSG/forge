package forge.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.testng.AssertJUnit;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import forge.ai.rival.Rival;
import forge.game.Game;
import forge.game.GameObject;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;

/** Positions for the AI "Rival" (forge.ai.rival), most of them from games in which it played badly. */
public class RivalTest extends AITest {
    private Game game;
    private Player ai, opponent;

    @BeforeMethod
    public void start() {
        initializeModel();
        MyRandom.setRandom(new Random(3));
        game = initAndCreateGame();
        ai = game.getPlayers().get(1);
        opponent = game.getPlayers().get(0);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile(Rival.PROFILE);
        fillLibrary(ai, 20);
        fillLibrary(opponent, 20);
        AssertJUnit.assertTrue(Rival.plays(ai));
        final String file = System.getenv("RIVAL_BRAIN"); //the rules that will be published
        if (file != null) {
            AssertJUnit.assertTrue("not a good file: " + file, forge.ai.rival.Brain.use(forge.util.FileUtil.readFile(new java.io.File(file))));
        }
    }

    @AfterMethod
    public void nothingFailed() {
        forge.ai.rival.Brain.forget();
        AssertJUnit.assertEquals("an error in Rival, see the log", 0, Rival.getFailures());
    }

    private Card hand(final String name) {
        return addCardToZone(name, ai, ZoneType.Hand);
    }

    private SpellAbility chosen() {
        final List<SpellAbility> plays = ((PlayerControllerAi) ai.getController()).getAi().chooseSpellAbilityToPlay();
        return plays == null || plays.isEmpty() ? null : plays.get(0);
    }

    /** For the message of a test that fails. */
    private String why(final Card c) {
        final StringBuilder text = new StringBuilder();
        for (final SpellAbility sa : c.getAllPossibleAbilities(ai, false)) {
            sa.setActivatingPlayer(ai);
            text.append("WHY ").append(sa).append(" play=").append(sa.canPlay()).append(" pay=").append(ComputerUtilCost.canPayCost(sa, ai, false))
                    .append(" ai=").append(((PlayerControllerAi) ai.getController()).getAi().canPlaySa(sa)).append(" convoked=").append(sa.getTappedForConvoke()).append("; ");
        }
        return text + gameStateToString(game).replaceAll("(  Runeclaw Bear.*\n)+", "  ...\n");
    }

    private void opponentCasts(final String name, final GameObject... targets) {
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, opponent);
        final SpellAbility sa = addCardToZone(name, opponent, ZoneType.Hand).getFirstSpellAbility();
        sa.setActivatingPlayer(opponent);
        for (final GameObject target : targets) {
            sa.getTargets().add(target);
        }
        sa.setHostCard(game.getAction().moveToStack(sa.getHostCard(), sa));
        game.getStack().add(sa);
    }

    private void awake() {
        for (final Card c : game.getCardsIn(ZoneType.Battlefield)) {
            c.setSickness(false);
        }
        game.getAction().checkStateEffects(true);
    }

    @Test
    public void surgicalExtractionAnswersReanimate() {
        final Card archon = addCardToZone("Archon of Cruelty", opponent, ZoneType.Graveyard);
        final Card surgical = hand("Surgical Extraction");
        opponentCasts("Reanimate", archon);
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(surgical, sa.getHostCard());
        AssertJUnit.assertEquals(archon, sa.getTargets().getFirstTargetedCard());
    }

    @Test
    public void surgicalExtractionIsNotForASmallCreature() {
        final Card bear = addCardToZone("Runeclaw Bear", opponent, ZoneType.Graveyard);
        hand("Surgical Extraction");
        opponentCasts("Reanimate", bear);
        AssertJUnit.assertNull(chosen());
    }

    @Test
    public void enduranceIsEvokedAgainstAnimateDead() {
        final Card archon = addCardToZone("Archon of Cruelty", opponent, ZoneType.Graveyard);
        final Card endurance = hand("Endurance");
        hand("Llanowar Elves");
        opponentCasts("Animate Dead", archon);
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(endurance, sa.getHostCard());
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        playUntilStackClear(game);
        AssertJUnit.assertEquals(0, countCardsWithName(game, "Archon of Cruelty"));
        AssertJUnit.assertEquals(0, countCardsWithName(game, "Archon of Cruelty", ZoneType.Graveyard));
    }

    @Test
    public void tormodsCryptAnswersExhume() {
        addCardToZone("Archon of Cruelty", opponent, ZoneType.Graveyard);
        final Card crypt = addCard("Tormod's Crypt", ai);
        opponentCasts("Exhume");
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(crypt, sa.getHostCard());
        AssertJUnit.assertEquals(opponent, sa.getTargets().getFirstTargetedPlayer());
    }

    @Test
    public void kaitoWaitsForTheAttack() {
        final Card kaito = addCard("Kaito, Bane of Nightmares", ai);
        kaito.setCounters(forge.game.card.CounterEnumType.LOYALTY, 4);
        addCard("Baleful Strix", ai);
        awake();
        final SpellAbility before = chosen();
        AssertJUnit.assertTrue("" + before, before == null || !before.getHostCard().equals(kaito));
        opponent.loseLife(1, true, false, null);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        boolean used = false;
        for (int i = 0; i < 10 && !used; i++) { //the original rule is a matter of chance
            final SpellAbility after = chosen();
            used = after != null && after.getHostCard().equals(kaito);
        }
        AssertJUnit.assertTrue(used);
    }

    @Test
    public void hogaakIsCastWithSmallAttackers() {
        final Card hogaak = addCardToZone("Hogaak, Arisen Necropolis", ai, ZoneType.Graveyard);
        for (int i = 0; i < 6; i++) {
            addCardToZone("Ponder", ai, ZoneType.Graveyard);
        }
        addCards("Stitcher's Supplier", 2, ai);
        awake();
        final SpellAbility sa = chosen();
        if (sa == null) { AssertJUnit.fail(why(hogaak)); } //it asks the AI again, which forgets targets
        AssertJUnit.assertEquals(why(hogaak), hogaak, sa.getHostCard());
    }

    private SpellAbility hogaakPaidWith(final String big, final boolean sick) {
        addCardToZone("Hogaak, Arisen Necropolis", ai, ZoneType.Graveyard);
        for (int i = 0; i < 6; i++) {
            addCardToZone("Ponder", ai, ZoneType.Graveyard);
        }
        addCard("Stitcher's Supplier", ai);
        final Card c = addCard(big, ai);
        awake();
        c.setSickness(sick);
        return chosen();
    }

    @Test
    public void hogaakIsNotPaidWithABigAttacker() {
        final SpellAbility sa = hogaakPaidWith("Gurmag Angler", false);
        AssertJUnit.assertTrue("" + sa, sa == null || !"Hogaak, Arisen Necropolis".equals(sa.getHostCard().getName()));
    }

    @Test
    public void hogaakIsPaidWithABigSickCreature() {
        final SpellAbility sa = hogaakPaidWith("Gurmag Angler", true);
        AssertJUnit.assertTrue("" + sa, sa != null && "Hogaak, Arisen Necropolis".equals(sa.getHostCard().getName()));
    }

    private void cityOfTraitorsPaysFor(final String spell, final String result) {
        addCard("City of Traitors", ai);
        hand("Island");
        final Card c = hand(spell);
        awake();
        final SpellAbility first = chosen();
        AssertJUnit.assertTrue("" + first, first != null && first.isManaAbility());
        final StringBuilder steps = new StringBuilder();
        for (int i = 0; i < 40 && !game.getPhaseHandler().is(PhaseType.END_OF_TURN); i++) {
            game.getPhaseHandler().mainLoopStep();
            steps.append(game.getPhaseHandler().getPhase()).append(" pool=").append(ai.getManaPool().totalMana()).append(" stack=").append(game.getStack().size())
                    .append(" lands=").append(ai.getLandsInPlay()).append(c.isInZone(ZoneType.Hand) && ai.getManaPool().totalMana() > 0 ? why(c).split("Zone")[0] : "").append('\n');
        }
        AssertJUnit.assertEquals(steps + "", 1, countCardsWithName(game, result));
    }

    @Test
    public void cityOfTraitorsPaysForACreature() {
        cityOfTraitorsPaysFor("Trinket Mage", "Trinket Mage");
    }

    @Test
    public void cityOfTraitorsPaysForShowAndTell() {
        hand("Emrakul, the Aeons Torn");
        cityOfTraitorsPaysFor("Show and Tell", "Emrakul, the Aeons Torn");
    }

    @Test
    public void cityOfTraitorsStaysWithoutAReason() {
        addCard("City of Traitors", ai);
        final Card island = hand("Island");
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa == null || !sa.getHostCard().equals(island));
    }

    private SpellAbility answerToEnter(final String creature) {
        addCards("Island", 2, ai);
        hand("Consign to Memory");
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, opponent);
        final Card c = addCardToZone(creature, opponent, ZoneType.Hand);
        game.getAction().moveToPlay(c, null, new java.util.HashMap<>());
        game.getTriggerHandler().runWaitingTriggers();
        game.getStack().addAllTriggeredAbilitiesToStack();
        AssertJUnit.assertFalse(game.getStack().isEmpty());
        return chosen();
    }

    @Test
    public void consignIsForBalustradeSpy() {
        final SpellAbility sa = answerToEnter("Balustrade Spy");
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals("Consign to Memory", sa.getHostCard().getName());
    }

    @Test
    public void consignIsNotForOneCard() {
        AssertJUnit.assertNull(answerToEnter("Elvish Visionary"));
    }

    @Test
    public void ponderLooksForAnAnswer() {
        addCards("Island", 1, ai);
        final Card ponder = hand("Ponder");
        addCard("Murktide Regent", opponent);
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(ponder, sa.getHostCard());
    }

    @Test
    public void wastelandWaitsForTheUpkeepOfTheOpponent() {
        final Card wasteland = addCard("Wasteland", ai);
        addCard("Delver of Secrets", ai);
        addCards("Island", 4, ai);
        final Card tapped = addCard("Underground Sea", opponent), untapped = addCard("Underground Sea", opponent);
        tapped.setTapped(true);
        hand("Island");
        hand("Island");
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        ai.addMaxLandPlays(game.getNextTimestamp(), -1);
        final SpellAbility own = chosen();
        AssertJUnit.assertTrue("" + own, own == null || !own.getHostCard().equals(wasteland));
        game.getPhaseHandler().devModeSet(PhaseType.UPKEEP, opponent);
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(wasteland, sa.getHostCard());
        AssertJUnit.assertEquals(untapped, sa.getTargets().getFirstTargetedCard());
    }

    private void opponentWastes(final Card land) {
        final SpellAbility waste = addCard("Wasteland", opponent).getSpellAbilities().stream().filter(sa -> !sa.isManaAbility() && sa.usesTargeting()).findFirst().get();
        waste.setActivatingPlayer(opponent);
        waste.getTargets().add(land);
        game.getStack().add(waste);
    }

    @Test
    public void theManaOfALandThatDiesGoesIntoBrainstorm() {
        final Card sea = addCard("Volcanic Island", ai);
        final Card brainstorm = hand("Brainstorm");
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.UPKEEP, ai);
        opponentWastes(sea);
        final SpellAbility tap = chosen();
        AssertJUnit.assertTrue("" + tap, tap != null && tap.isManaAbility() && tap.getHostCard().equals(sea));
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, tap, null));
        AssertJUnit.assertEquals(1, ai.getManaPool().totalMana());
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(brainstorm, sa.getHostCard());
    }

    @Test
    public void brainstormWaitsForTheEndStep() {
        addCards("Island", 4, ai);
        final Card brainstorm = hand("Brainstorm");
        awake();
        final SpellAbility own = chosen();
        AssertJUnit.assertTrue("" + own, own == null || !own.getHostCard().equals(brainstorm));
        game.getPhaseHandler().devModeSet(PhaseType.END_OF_TURN, opponent);
        final SpellAbility end = chosen();
        AssertJUnit.assertNotNull(end);
        AssertJUnit.assertEquals(brainstorm, end.getHostCard());
    }

    @Test
    public void brainstormHidesTheBestCardFromThoughtseize() {
        addCards("Island", 1, ai);
        final Card brainstorm = hand("Brainstorm");
        final Card murktide = hand("Murktide Regent");
        hand("Island");
        awake();
        opponentCasts("Thoughtseize", ai);
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(brainstorm, sa.getHostCard());
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        game.getStack().resolveStack();
        AssertJUnit.assertTrue(gameStateToString(game), murktide.isInZone(ZoneType.Library));
    }

    @Test
    public void brainstormLooksForForceOfWill() {
        addCards("Island", 1, ai);
        final Card brainstorm = hand("Brainstorm");
        hand("Murktide Regent");
        hand("Island");
        for (int i = 0; i < 4; i++) {
            addCardToZone("Force of Will", ai, ZoneType.Library);
        }
        awake();
        opponentCasts("Jace, the Mind Sculptor");
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(brainstorm, sa.getHostCard());
    }

    @Test
    public void forceOfWillMayHitACheapCardThatMatters() {
        if (forge.deck.MetaDeckPack.getArchetypeCards().isEmpty()) {
            throw new org.testng.SkipException("needs meta-decks.zip");
        }
        final Card force = hand("Force of Will");
        hand("Ponder");
        for (final String shown : new String[] {"Amulet of Vigor", "Primeval Titan", "Spelunking", "Scapeshift"}) {
            addCardToZone(shown, opponent, ZoneType.Graveyard);
        }
        opponentCasts("Amulet of Vigor");
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(force, sa.getHostCard());
    }

    @Test
    public void brainstormBeforeTheFetchLandWithTooManyLands() {
        addCards("Island", 3, ai);
        final Card fetch = addCard("Flooded Strand", ai);
        final Card brainstorm = hand("Brainstorm");
        final Card first = hand("Island"), second = hand("Island");
        awake();
        ai.addMaxLandPlays(game.getNextTimestamp(), -1);
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(brainstorm, sa.getHostCard());
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        game.getStack().resolveStack();
        AssertJUnit.assertTrue(gameStateToString(game), first.isInZone(ZoneType.Library) && second.isInZone(ZoneType.Library));
        final SpellAbility next = chosen();
        AssertJUnit.assertNotNull(next);
        AssertJUnit.assertEquals(fetch, next.getHostCard());
    }

    private SpellAbility play(final SpellAbility sa) {
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        playUntilStackClear(game);
        return chosen();
    }

    private SpellAbility baubleWithAFetchLand(final String top) {
        addCards("Volcanic Island", 2, ai);
        addCard("Scalding Tarn", ai);
        for (int i = 0; i < 4; i++) {
            addCardToZone("Island", ai, ZoneType.Library);
        }
        game.getAction().moveToLibrary(addCardToZone(top, ai, ZoneType.Hand), 0, null);
        final Card bauble = addCard("Mishra's Bauble", ai);
        awake();
        ai.addMaxLandPlays(game.getNextTimestamp(), -1);
        final SpellAbility look = chosen();
        AssertJUnit.assertNotNull(look);
        AssertJUnit.assertEquals(bauble, look.getHostCard());
        AssertJUnit.assertEquals(ai, look.getTargets().getFirstTargetedPlayer());
        return play(look);
    }

    @Test
    public void baubleThenTheFetchLandShufflesABadCardAway() {
        final SpellAbility sa = baubleWithAFetchLand("Emrakul, the Aeons Torn");
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals("Scalding Tarn", sa.getHostCard().getName());
    }

    @Test
    public void baubleKeepsAGoodCardOnTop() {
        final SpellAbility sa = baubleWithAFetchLand("Lightning Bolt");
        AssertJUnit.assertTrue("" + sa, sa == null || !sa.getHostCard().getName().equals("Scalding Tarn"));
    }

    @Test
    public void baubleIsCastAndUsedAtOnce() {
        final Card bauble = hand("Mishra's Bauble");
        awake();
        final SpellAbility cast = chosen();
        AssertJUnit.assertNotNull(cast);
        AssertJUnit.assertTrue("" + cast, cast.isSpell() && cast.getHostCard().equals(bauble));
        final SpellAbility look = play(cast);
        AssertJUnit.assertNotNull(look);
        AssertJUnit.assertEquals("Mishra's Bauble", look.getHostCard().getName());
        AssertJUnit.assertEquals(opponent, look.getTargets().getFirstTargetedPlayer());
        play(look);
        AssertJUnit.assertEquals(1, countCardsWithName(game, "Mishra's Bauble", ZoneType.Graveyard));
        final int cards = ai.getCardsIn(ZoneType.Hand).size();
        playUntilPhase(game, PhaseType.DRAW);
        AssertJUnit.assertEquals(cards + 1, ai.getCardsIn(ZoneType.Hand).size());
    }

    @Test
    public void baubleStaysForUrzasSaga() {
        addCard("Urza's Saga", ai);
        final Card bauble = addCard("Mishra's Bauble", ai);
        hand("Emrakul, the Aeons Torn");
        hand("Emrakul, the Aeons Torn");
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa == null || !sa.getHostCard().equals(bauble));
    }

    @Test
    public void channelerComesBeforeBauble() {
        addCard("Mountain", ai);
        final Card bauble = hand("Mishra's Bauble");
        final Card channeler = hand("Dragon's Rage Channeler");
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(channeler, sa.getHostCard());
        final SpellAbility next = play(sa);
        AssertJUnit.assertNotNull(next);
        AssertJUnit.assertEquals(bauble, next.getHostCard());
    }

    private Card moonshadow(final int counters) {
        final Card c = addCard("Moonshadow", ai);
        c.setCounters(forge.game.card.CounterEnumType.M1M1, counters);
        for (int i = 0; i < 4; i++) {
            addCardToZone("Swamp", ai, ZoneType.Library);
        }
        return c;
    }

    @Test
    public void fetchLandBeforeMoonshadowAttacks() {
        final Card moonshadow = moonshadow(4);
        addCards("Swamp", 2, ai);
        final Card fetch = addCard("Polluted Delta", ai);
        awake();
        ai.addMaxLandPlays(game.getNextTimestamp(), -1);
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(fetch, sa.getHostCard());
        play(sa);
        AssertJUnit.assertEquals(4, moonshadow.getNetPower());
    }

    @Test
    public void streetWraithBeforeMoonshadowAttacks() {
        final Card moonshadow = moonshadow(4);
        final Card wraith = hand("Street Wraith");
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(wraith, sa.getHostCard());
        play(sa);
        AssertJUnit.assertEquals(4, moonshadow.getNetPower());
    }

    private Card opponentBolts(final int counters) {
        final Card moonshadow = moonshadow(counters);
        addCard("Wasteland", ai);
        addCard("Swamp", ai);
        addCard("Underground Sea", opponent);
        awake();
        opponentCasts("Lightning Bolt", moonshadow);
        return moonshadow;
    }

    @Test
    public void wastelandSavesMoonshadow() {
        final Card moonshadow = opponentBolts(4);
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals("Wasteland", sa.getHostCard().getName());
        AssertJUnit.assertEquals("Underground Sea", sa.getTargets().getFirstTargetedCard().getName());
        play(sa);
        AssertJUnit.assertTrue(gameStateToString(game), moonshadow.isInPlay());
    }

    @Test
    public void wastelandStaysIfItCannotSaveMoonshadow() {
        opponentBolts(5);
        AssertJUnit.assertNull(chosen());
    }

    @Test
    public void twoLandsSaveMoonshadow() {
        final Card moonshadow = opponentBolts(5);
        addCard("Polluted Delta", ai);
        final SpellAbility first = chosen();
        AssertJUnit.assertNotNull(first);
        AssertJUnit.assertEquals("Polluted Delta", first.getHostCard().getName());
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, first, null));
        while (game.getStack().size() > 1) {
            game.getStack().addAllTriggeredAbilitiesToStack();
            game.getStack().resolveStack();
            game.getStack().addAllTriggeredAbilitiesToStack();
        }
        final SpellAbility second = chosen();
        AssertJUnit.assertNotNull(gameStateToString(game), second);
        AssertJUnit.assertEquals("Wasteland", second.getHostCard().getName());
        play(second);
        AssertJUnit.assertTrue(gameStateToString(game), moonshadow.isInPlay());
    }

    /** Oops! All Spells, with the mana for the Spy, against a permanent of the opponent. */
    private SpellAbility spyAgainst(final String permanent, final boolean oracleInHand) {
        for (final Card c : new forge.game.card.CardCollection(ai.getCardsIn(ZoneType.Library))) {
            ai.getZone(ZoneType.Library).remove(c);
        }
        final Object[] deck = {"Balustrade Spy", 4, "Undercity Informer", 4, "Thassa's Oracle", 1, "Narcomoeba", 4, "Dread Return", 4, "Bridge from Below", 4,
                "Cabal Therapy", 4, "Lotus Petal", 4, "Dark Ritual", 4, "Elvish Spirit Guide", 4, "Simian Spirit Guide", 4, "Poxwalkers", 4, "Street Wraith", 3};
        for (int i = 0; i < deck.length; i += 2) {
            for (int n = 0; n < (Integer) deck[i + 1]; n++) {
                addCardToZone((String) deck[i], ai, ZoneType.Library);
            }
        }
        addCards("Swamp", 4, ai);
        addCard(permanent, opponent);
        if (oracleInHand) {
            addCards("Island", 2, ai);
            hand("Thassa's Oracle");
        }
        final SpellAbility cast = hand("Balustrade Spy").getFirstSpellAbility();
        cast.setActivatingPlayer(ai);
        awake();
        return cast;
    }

    private AiPlayDecision wantsToCast(final SpellAbility cast) {
        return ((PlayerControllerAi) ai.getController()).getAi().canPlaySa(cast);
    }

    private void spyStays(final String permanent) {
        final SpellAbility cast = spyAgainst(permanent, false);
        AssertJUnit.assertFalse("" + wantsToCast(cast), ((PlayerControllerAi) ai.getController()).getAi().deckPlan(ai).combos.libraryOutSelfMillSafe(ai, 1));
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa == null || !sa.getHostCard().getName().equals("Balustrade Spy"));
    }

    @Test
    public void spyStaysInTheHandAgainstDauthiVoidwalker() {
        spyStays("Dauthi Voidwalker");
    }

    @Test
    public void spyStaysInTheHandAgainstLeylineOfTheVoid() {
        spyStays("Leyline of the Void");
    }

    @Test
    public void spyStaysInTheHandAgainstRestInPeace() {
        spyStays("Rest in Peace");
    }

    @Test
    public void spyIsSafeAgainstABear() {
        spyAgainst("Runeclaw Bear", false);
        AssertJUnit.assertTrue(((PlayerControllerAi) ai.getController()).getAi().deckPlan(ai).combos.libraryOutSelfMillSafe(ai, 1));
    }

    @Test
    public void spyWinsThroughDauthiVoidwalkerWithTheOracleInTheHand() {
        spyAgainst("Dauthi Voidwalker", true);
        AssertJUnit.assertTrue(((PlayerControllerAi) ai.getController()).getAi().deckPlan(ai).combos.libraryOutSelfMillSafe(ai, 1));
    }

    @Test
    public void entombWaitsAgainstDauthiVoidwalker() {
        addCard("Swamp", ai);
        addCard("Dauthi Voidwalker", opponent);
        addCardToZone("Archon of Cruelty", ai, ZoneType.Library);
        hand("Entomb");
        awake();
        AssertJUnit.assertNull(chosen());
    }

    @Test
    public void nothingGrowsMoonshadowAgainstDauthiVoidwalker() {
        addCard("Dauthi Voidwalker", opponent);
        opponentBolts(4);
        AssertJUnit.assertNull(chosen());
    }

    /** A Legacy list of 2026, without the cards that a test puts elsewhere. */
    private void doomsdayDeck() {
        for (final Card c : new forge.game.card.CardCollection(ai.getCardsIn(ZoneType.Library))) {
            ai.getZone(ZoneType.Library).remove(c);
        }
        final Object[] deck = {"Doomsday", 3, "Thassa's Oracle", 1, "Street Wraith", 2, "Edge of Autumn", 1, "Lotus Petal", 3, "Lion's Eye Diamond", 1, "Dark Ritual", 3,
                "Brainstorm", 4, "Ponder", 4, "Consider", 1, "Flow State", 3, "Force of Will", 4, "Daze", 3, "Thoughtseize", 3, "Polluted Delta", 4, "Underground Sea", 2,
                "Undercity Sewers", 1, "Cavern of Souls", 1, "Island", 1, "Swamp", 1};
        for (int i = 0; i < deck.length; i += 2) {
            for (int n = 0; n < (Integer) deck[i + 1]; n++) {
                addCardToZone((String) deck[i], ai, ZoneType.Library);
            }
        }
        ai.shuffle(null);
    }

    private void aiWinsInTurns(final int turns) {
        awake();
        final int last = game.getPhaseHandler().getTurn() + turns;
        final StringBuilder steps = new StringBuilder();
        String before = "";
        for (int i = 0; i < 3000 && !game.isGameOver() && game.getPhaseHandler().getTurn() <= last; i++) {
            game.getPhaseHandler().mainLoopStep();
            final String now = game.getPhaseHandler().getTurn() + " " + game.getPhaseHandler().getPhase() + " hand=" + ai.getCardsIn(ZoneType.Hand) + " stack=" + game.getStack()
                    + (ai.getCardsIn(ZoneType.Library).size() < 6 ? " library=" + ai.getCardsIn(ZoneType.Library) : "") + " life=" + ai.getLife() + " pool=" + ai.getManaPool().totalMana();
            if (!now.equals(before)) {
                steps.append(now).append('\n');
            }
            before = now;
        }
        AssertJUnit.assertTrue(steps.toString(), game.isGameOver() && game.getOutcome().getWinningLobbyPlayer() != null && game.getOutcome().getWinningLobbyPlayer().equals(ai.getLobbyPlayer()));
    }

    @Test
    public void doomsdayWinsThisTurnWithACantrip() {
        doomsdayDeck();
        addCards("Underground Sea", 4, ai);
        hand("Doomsday");
        hand("Dark Ritual");
        hand("Ponder");
        aiWinsInTurns(0);
    }

    @Test
    public void doomsdayPassesTheTurnAndWins() {
        doomsdayDeck();
        addCards("Underground Sea", 2, ai);
        hand("Doomsday");
        hand("Dark Ritual");
        hand("Force of Will");
        aiWinsInTurns(2);
    }

    @Test
    public void doomsdayWinsWithBrainstorm() {
        doomsdayDeck();
        addCards("Underground Sea", 4, ai);
        hand("Doomsday");
        hand("Dark Ritual");
        hand("Brainstorm");
        hand("Force of Will");
        aiWinsInTurns(0);
    }

    @Test
    public void doomsdayStaysWithoutAWayToWin() {
        doomsdayDeck();
        addCards("Swamp", 3, ai);
        final Card doomsday = hand("Doomsday");
        hand("Street Wraith");
        for (int i = 0; i < 2; i++) {
            addCard("Archon of Cruelty", opponent);
        }
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa == null || !sa.getHostCard().equals(doomsday) && !sa.getHostCard().getName().equals("Street Wraith"));
    }

    @Test
    public void swordsAnswersTheAbilityOfThassasOracle() {
        addCard("Plains", ai);
        final Card swords = hand("Swords to Plowshares");
        while (opponent.getCardsIn(ZoneType.Library).size() > 1) {
            opponent.getZone(ZoneType.Library).remove(opponent.getCardsIn(ZoneType.Library).getFirst());
        }
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, opponent);
        game.getAction().moveToPlay(addCardToZone("Thassa's Oracle", opponent, ZoneType.Hand), null, new java.util.HashMap<>());
        game.getTriggerHandler().runWaitingTriggers();
        game.getStack().addAllTriggeredAbilitiesToStack();
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(swords, sa.getHostCard());
        AssertJUnit.assertEquals("Thassa's Oracle", sa.getTargets().getFirstTargetedCard().getName());
        play(sa);
        AssertJUnit.assertFalse(game.isGameOver());
    }

    @Test
    public void dazeNeedsNoOpenMana() {
        addCards("Underground Sea", 2, ai);
        hand("Daze");
        awake();
        AssertJUnit.assertFalse(forge.ai.simulation.FlatMonteCarloPicker.isHoldPossible(ai));
        hand("Counterspell");
        AssertJUnit.assertTrue(forge.ai.simulation.FlatMonteCarloPicker.isHoldPossible(ai));
    }

    @Test
    public void dazeReturnsTheTappedIsland() {
        final Card untapped = addCard("Island", ai), tapped = addCard("Underground Sea", ai);
        tapped.setTapped(true);
        final Card daze = hand("Daze");
        hand("Moonshadow");
        awake();
        opponentCasts("Jace, the Mind Sculptor");
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(daze, sa.getHostCard());
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        AssertJUnit.assertTrue(gameStateToString(game), tapped.isInZone(ZoneType.Hand) && untapped.isInPlay());
    }

    @Test
    public void ponderIsCastWithDazeInTheHand() {
        addCard("Underground Sea", ai);
        addCard("Underground Sea", ai);
        final Card ponder = hand("Ponder");
        hand("Daze");
        addCard("Murktide Regent", opponent);
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(ponder, sa.getHostCard());
    }

    private SpellAbility dazeAgainst(final String spell) {
        addCard("Island", ai);
        final Card tapped = addCard("Underground Sea", ai);
        tapped.setTapped(true);
        hand("Daze");
        hand("Swamp");
        hand("Kaito, Bane of Nightmares"); //wants the third land
        awake();
        opponentCasts(spell);
        return chosen();
    }

    @Test
    public void dazeIsNotForPonder() {
        AssertJUnit.assertNull(dazeAgainst("Ponder"));
    }

    @Test
    public void dazeIsForACardThatMatters() {
        final SpellAbility sa = dazeAgainst("Murktide Regent");
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals("Daze", sa.getHostCard().getName());
    }

    @Test
    public void dazeIsNotForAPlayerWithAnOpenLand() {
        addCard("Island", opponent);
        AssertJUnit.assertNull(dazeAgainst("Murktide Regent"));
    }

    @Test
    public void dazeIsNotForAPlayerWithALotusPetal() {
        addCard("Lotus Petal", opponent);
        AssertJUnit.assertNull(dazeAgainst("Murktide Regent"));
    }

    @Test
    public void lateDazePaysForForceOfWill() {
        final Card daze = hand("Daze"), force = hand("Force of Will");
        hand("Murktide Regent");
        hand("Ponder");
        addCards("Island", 7, opponent);
        awake();
        opponentCasts("Jace, the Mind Sculptor");
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(force, sa.getHostCard());
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        AssertJUnit.assertTrue(gameStateToString(game), daze.isInZone(ZoneType.Exile));
    }

    /** Goblin Welder and a Cam in play; the other cards of the loop where the test wants them. */
    private void welderCam() {
        addCard("Goblin Welder", ai);
        addCard("Sewer-veillance Cam", ai);
        addCards("Mountain", 2, ai);
        opponent.setLife(20, null);
        addCard("Runeclaw Bear", opponent);
    }

    @Test
    public void welderCamShootsWithTheExtruderFromTheGraveyard() {
        welderCam();
        addCardToZone("Legion Extruder", ai, ZoneType.Graveyard);
        aiWinsInTurns(0);
    }

    @Test
    public void welderCamCastsTheExtruderFirst() {
        welderCam();
        addCardToZone("Lotus Petal", ai, ZoneType.Graveyard);
        hand("Legion Extruder");
        aiWinsInTurns(0);
    }

    @Test
    public void welderCamStartsWithTheCamInTheGraveyard() {
        addCard("Goblin Welder", ai);
        addCard("Lotus Petal", ai);
        addCardToZone("Sewer-veillance Cam", ai, ZoneType.Graveyard);
        addCardToZone("Legion Extruder", ai, ZoneType.Graveyard);
        aiWinsInTurns(0);
    }

    @Test
    public void welderCamDrawsUntilItFindsTheExtruder() {
        welderCam();
        addCardToZone("Phyrexian Dragon Engine", ai, ZoneType.Graveyard);
        hand("Island");
        addCardToZone("Legion Extruder", ai, ZoneType.Library);
        ai.shuffle(null);
        aiWinsInTurns(0);
    }

    @Test
    public void goblinEngineerFindsTheExtruder() {
        welderCam();
        hand("Goblin Engineer");
        addCardToZone("Legion Extruder", ai, ZoneType.Library);
        addCardToZone("Kappa Cannoneer", ai, ZoneType.Library);
        aiWinsInTurns(0);
    }

    @Test
    public void welderCamGrowsKappaCannoneer() {
        welderCam();
        addCard("Kappa Cannoneer", ai);
        addCardToZone("Lotus Petal", ai, ZoneType.Graveyard);
        aiWinsInTurns(0);
    }

    @Test
    public void welderCamDestroysWithChaosDefiler() {
        welderCam();
        addCardToZone("Chaos Defiler", ai, ZoneType.Graveyard);
        addCards("Archon of Cruelty", 2, opponent);
        awake();
        for (int i = 0; i < 80 && !game.getPhaseHandler().is(PhaseType.END_OF_TURN); i++) {
            game.getPhaseHandler().mainLoopStep();
        }
        AssertJUnit.assertEquals(gameStateToString(game), 0, opponent.getCreaturesInPlay().size());
    }

    @Test
    public void soulCauldronTeachesTheWelderLoopToAnotherCreature() {
        addCard("Agatha's Soul Cauldron", ai);
        addCard("Emry, Lurker of the Loch", ai);
        addCard("Sewer-veillance Cam", ai);
        addCardToZone("Goblin Welder", ai, ZoneType.Graveyard);
        addCardToZone("Legion Extruder", ai, ZoneType.Graveyard);
        aiWinsInTurns(0);
    }

    @Test
    public void soulCauldronIsCastForADeadWelder() {
        addCards("Mountain", 2, ai);
        hand("Agatha's Soul Cauldron");
        addCard("Emry, Lurker of the Loch", ai);
        addCard("Sewer-veillance Cam", ai);
        addCardToZone("Goblin Welder", ai, ZoneType.Graveyard);
        addCardToZone("Legion Extruder", ai, ZoneType.Graveyard);
        aiWinsInTurns(0);
    }

    /** Emry with Lion's Eye Diamond in play, the Cam and a Welder in the graveyard, and Agatha's Soul Cauldron. */
    private void emryAndDiamond() {
        addCard("Agatha's Soul Cauldron", ai);
        addCard("Emry, Lurker of the Loch", ai);
        addCard("Lion's Eye Diamond", ai);
        addCardToZone("Sewer-veillance Cam", ai, ZoneType.Graveyard);
        addCardToZone("Goblin Welder", ai, ZoneType.Graveyard);
    }

    @Test
    public void emryAndDiamondWinWithPyriteSpellbomb() {
        emryAndDiamond();
        addCardToZone("Pyrite Spellbomb", ai, ZoneType.Graveyard);
        aiWinsInTurns(0);
    }

    @Test
    public void emryAndDiamondDrawTheExtruder() {
        emryAndDiamond();
        game.getAction().moveToLibrary(addCardToZone("Legion Extruder", ai, ZoneType.Hand), 5, null);
        aiWinsInTurns(0);
    }

    @Test
    public void welderCamStopsWithoutAWayToWin() {
        welderCam();
        addCardToZone("Lotus Petal", ai, ZoneType.Graveyard);
        addCardToZone("Sol Ring", ai, ZoneType.Graveyard);
        opponent.setLife(500, null);
        endsTheTurn(150);
    }

    @Test
    public void grimMonolithDoesNotTapAndUntapForNothing() {
        final Card monolith = addCard("Grim Monolith", ai), power = addCard("Power Artifact", ai);
        power.attachToEntity(monolith, null);
        addCards("Wastes", 3, ai);
        awake();
        final SpellAbility untap = monolith.getSpellAbilities().stream().filter(sa -> sa.isActivatedAbility() && !sa.isManaAbility()).findFirst().get();
        untap.setActivatingPlayer(ai);
        int uses = 0;
        while (uses < 30 && !Rival.waits(ai, untap)) {
            monolith.addAbilityActivated(untap);
            uses++;
        }
        AssertJUnit.assertTrue("" + uses, uses < 10);
        endsTheTurn(150);
    }

    private void endsTheTurn(final int mostSteps) {
        awake();
        final int turn = game.getPhaseHandler().getTurn();
        int steps = 0;
        while (steps < 1000 && !game.isGameOver() && game.getPhaseHandler().getTurn() == turn) {
            game.getPhaseHandler().mainLoopStep();
            steps++;
        }
        AssertJUnit.assertTrue(steps + " steps", steps < mostSteps);
    }

    @Test
    public void pheliaDoesNotStayInTheHand() {
        addCards("Plains", 2, ai);
        final Card phelia = hand("Phelia, Exuberant Shepherd");
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        awake();
        final SpellAbility sa = chosen();
        if (sa == null) { AssertJUnit.fail(why(phelia)); } //it asks the AI again, which forgets targets
        AssertJUnit.assertEquals(phelia, sa.getHostCard());
    }

    @Test
    public void karnComesWithoutAnArtifactToStop() {
        addCards("Wastes", 4, ai);
        final Card karn = hand("Karn, the Great Creator");
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        awake();
        final SpellAbility sa = chosen();
        if (sa == null) { AssertJUnit.fail(why(karn)); } //it asks the AI again, which forgets targets
        AssertJUnit.assertEquals(karn, sa.getHostCard());
    }

    private SpellAbility stifleAgainst(final String land, final int otherLands, final Card target) {
        final Card c = addCard(land, opponent);
        addCards("Island", otherLands, opponent);
        hand("Stifle");
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, opponent);
        for (final SpellAbility sa : c.getSpellAbilities()) {
            if (sa.isActivatedAbility() && !sa.isManaAbility()) {
                sa.setActivatingPlayer(opponent);
                if (target != null) { sa.getTargets().add(target); }
                game.getStack().add(sa);
                break;
            }
        }
        AssertJUnit.assertFalse(game.getStack().isEmpty());
        return chosen();
    }

    @Test
    public void stifleStopsAnEarlyFetchLand() {
        addCard("Island", ai);
        final SpellAbility sa = stifleAgainst("Flooded Strand", 1, null);
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals("Stifle", sa.getHostCard().getName());
    }

    @Test
    public void stifleIsNotForALateFetchLand() {
        addCard("Island", ai);
        AssertJUnit.assertNull(stifleAgainst("Flooded Strand", 6, null));
    }

    @Test
    public void stifleSavesALandFromWasteland() {
        addCard("Island", ai);
        final SpellAbility sa = stifleAgainst("Wasteland", 1, addCard("Tundra", ai));
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals("Stifle", sa.getHostCard().getName());
    }

    private String karnFinds(final int lands) {
        addCards("Wastes", lands, ai);
        addCard("Karn, the Great Creator", ai).setCounters(forge.game.card.CounterEnumType.LOYALTY, 5);
        for (final String name : new String[] {"Disruptor Flute", "Ensnaring Bridge", "Mycosynth Lattice", "The One Ring", "Tormod's Crypt"}) {
            addCardToZone(name, ai, ZoneType.Sideboard);
        }
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals("Karn, the Great Creator", sa.getHostCard().getName());
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        while (!game.getStack().isEmpty()) {
            game.getStack().resolveStack();
        }
        return ai.getCardsIn(ZoneType.Hand).isEmpty() ? "nothing" : ai.getCardsIn(ZoneType.Hand).getFirst().getName();
    }

    /** What a Tron player with seven mana does with a card in the hand. */
    private SpellAbility tronPlays(final PhaseType phase, final String... names) {
        for (final String land : new String[] {"Urza's Mine", "Urza's Tower", "Urza's Power Plant"}) { addCard(land, ai); }
        addCards("Plains", 3, opponent);
        addCards("Savannah Lions", 1, opponent);
        for (int i = 0; i < 30; i++) { addCardToZone("Urza's Tower", ai, ZoneType.Library); }
        for (final String name : names) { hand(name); }
        awake();
        game.getPhaseHandler().devModeSet(phase, ai);
        final SpellAbility sa = chosen();
        final StringBuilder text = new StringBuilder("TRON " + phase + " " + String.join("+", names) + " -> " + sa + " | ");
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            for (final SpellAbility own : c.getAllPossibleAbilities(ai, false)) {
                own.setActivatingPlayer(ai);
                text.append(c.getName()).append(" play=").append(own.canPlay()).append(" pay=").append(ComputerUtilCost.canPayCost(own, ai, false))
                        .append(" ai=").append(((PlayerControllerAi) ai.getController()).getAi().canPlaySa(own)).append(" waits=").append(Rival.waits(ai, own)).append("; ");
            }
        }
        System.out.println(text);
        return sa;
    }

    @Test
    public void tronRing() { tronPlays(PhaseType.MAIN2, "The One Ring"); }
    @Test
    public void tronRing1() { tronPlays(PhaseType.MAIN1, "The One Ring"); }
    @Test
    public void tronFlute() { tronPlays(PhaseType.MAIN2, "Disruptor Flute"); }
    @Test
    public void tronConfluence() { tronPlays(PhaseType.MAIN2, "Eldrazi Confluence"); }
    @Test
    public void tronUgin() { tronPlays(PhaseType.MAIN2, "Ugin, Eye of the Storms"); }
    @Test
    public void tronKarn() { tronPlays(PhaseType.MAIN2, "Karn, the Great Creator"); }
    @Test
    public void tronCommand() { tronPlays(PhaseType.MAIN2, "Kozilek's Command"); }
    @Test
    public void tronTrinisphere() { tronPlays(PhaseType.MAIN2, "Trinisphere"); }

    private static final String RING = "rule do +22 card=The One Ring; from=Hand; !ihave=The One Ring";

    private void resolveAll(final SpellAbility sa, final String what) {
        final boolean played = sa != null && ComputerUtil.handlePlayingSpellAbility(ai, sa, null);
        for (int i = 0; i < 20 && !game.getStack().isEmpty(); i++) { game.getStack().resolveStack(); }
        System.out.println("TRON after " + what + " played=" + played + " " + gameStateToString(game).replace('\n', ' '));
    }

    @Test
    public void theOneRingIsCast() {
        AssertJUnit.assertTrue(forge.ai.rival.Brain.use(brain(RING)));
        final SpellAbility sa = tronPlays(PhaseType.MAIN1, "The One Ring");
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals("The One Ring", sa.getHostCard().getName());
        resolveAll(sa, "Ring");
        AssertJUnit.assertTrue(ai.isCardInPlay("The One Ring"));
        final SpellAbility draw = chosen();
        AssertJUnit.assertNotNull(draw);
        AssertJUnit.assertEquals("The One Ring", draw.getHostCard().getName());
    }

    @Test
    public void aSecondRingWaits() {
        AssertJUnit.assertTrue(forge.ai.rival.Brain.use(brain(RING)));
        addCard("The One Ring", ai).tap(true, null, null);
        final SpellAbility sa = tronPlays(PhaseType.MAIN1, "The One Ring");
        AssertJUnit.assertFalse(sa != null && sa.isSpell());
    }

    @Test
    public void confluenceWithARule() {
        AssertJUnit.assertTrue(forge.ai.rival.Brain.use(brain("rule do +22 card=Eldrazi Confluence; from=Hand")));
        resolveAll(tronPlays(PhaseType.MAIN2, "Eldrazi Confluence"), "Confluence");
    }

    @Test
    public void fluteWithARule() {
        AssertJUnit.assertTrue(forge.ai.rival.Brain.use(brain("rule do +22 card=Disruptor Flute; from=Hand; do.name=Swords to Plowshares")));
        resolveAll(tronPlays(PhaseType.MAIN2, "Disruptor Flute"), "Flute");
    }

    @Test
    public void fluteNamesWhatTheOpponentHas() {
        AssertJUnit.assertTrue(forge.ai.rival.Brain.use(brain("rule do +16 card=Disruptor Flute; from=Hand; !ihave=Disruptor Flute; !ihave=Goblin Welder; theyhave=Goblin Welder; do.name=Goblin Welder")));
        addCard("Goblin Welder", opponent);
        resolveAll(tronPlays(PhaseType.MAIN1, "Disruptor Flute"), "Flute");
        final Card flute = ai.getCardsIn(ZoneType.Battlefield).stream().filter(c -> c.getName().equals("Disruptor Flute")).findFirst().orElse(null);
        AssertJUnit.assertNotNull(flute);
        AssertJUnit.assertEquals("Goblin Welder", flute.getNamedCard());
    }

    private SpellAbility confluence(final PhaseType phase, final Player turn) {
        addCards("Wastes", 4, ai);
        hand("Eldrazi Confluence");
        awake();
        game.getPhaseHandler().devModeSet(phase, turn);
        final SpellAbility sa = chosen();
        if (sa != null) {
            AssertJUnit.assertEquals("Eldrazi Confluence", sa.getHostCard().getName());
            resolveAll(sa, "Confluence " + phase);
            game.getAction().checkStateEffects(true);
        }
        return sa;
    }

    private Card mine(final String name) {
        return ai.getCardsIn(ZoneType.Battlefield).stream().filter(c -> c.getName().equals(name)).findFirst().orElse(null);
    }

    @Test
    public void confluenceResetsTheOneRing() {
        final Card ring = addCard("The One Ring", ai);
        ring.setCounters(forge.game.card.CounterType.getType("BURDEN"), 4);
        ring.tap(true, null, null);
        addCard("Delver of Secrets", opponent);
        AssertJUnit.assertNotNull(confluence(PhaseType.END_OF_TURN, opponent));
        AssertJUnit.assertEquals(0, mine("The One Ring").getCounters(forge.game.card.CounterType.getType("BURDEN")));
        AssertJUnit.assertTrue(opponent.getCreaturesInPlay().isEmpty());
        AssertJUnit.assertEquals(1, ai.getCreaturesInPlay().size()); //one Scion
    }

    @Test
    public void confluenceUsesAPlaneswalkerAgain() {
        final Card karn = addCard("Karn, the Great Creator", ai);
        karn.setCounters(forge.game.card.CounterEnumType.LOYALTY, 1);
        karn.addPlaneswalkerAbilityActivated();
        AssertJUnit.assertNotNull(confluence(PhaseType.MAIN2, ai));
        AssertJUnit.assertEquals(5, mine("Karn, the Great Creator").getCurrentLoyalty());
        AssertJUnit.assertEquals(0, mine("Karn, the Great Creator").getPlaneswalkerAbilityActivated());
        AssertJUnit.assertEquals(2, ai.getCreaturesInPlay().size());
    }

    @Test
    public void confluenceWaitsInTheOwnTurn() {
        addCard("Delver of Secrets", opponent);
        AssertJUnit.assertNull(confluence(PhaseType.MAIN2, ai));
    }

    private SpellAbility melts(final String metal, final int loyalty, final String... others) {
        addCard("Karn, the Great Creator", ai).setCounters(forge.game.card.CounterEnumType.LOYALTY, loyalty);
        if (metal != null) { addCard(metal, ai); }
        for (final String name : others) { addCard(name, opponent); }
        awake();
        return chosen();
    }

    private void isAimedAt(final SpellAbility sa, final String host, final String target) {
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(host, sa.getHostCard().getName());
        AssertJUnit.assertEquals(target, sa.getTargets().getFirstTargetedCard() == null ? null : sa.getTargets().getFirstTargetedCard().getName());
    }

    @Test
    public void karnKillsALandWithLiquimetalCoating() {
        addCards("Wastes", 2, ai);
        final SpellAbility coat = melts("Liquimetal Coating", 5, "Underground Sea");
        isAimedAt(coat, "Liquimetal Coating", "Underground Sea");
        resolveAll(coat, "Coating");
        final SpellAbility plus = chosen();
        isAimedAt(plus, "Karn, the Great Creator", "Underground Sea");
        resolveAll(plus, "Karn");
        game.getAction().checkStateEffects(true);
        AssertJUnit.assertTrue(opponent.getLandsInPlay().isEmpty());
    }

    @Test
    public void karnKillsAMox() {
        isAimedAt(melts(null, 2, "Mox Opal", "Lotus Petal"), "Karn, the Great Creator", "Mox Opal");
    }

    @Test
    public void karnAttacksWithTheBiggestPermanentAfterTheLock() {
        addCard("Ugin, Eye of the Storms", ai).setCounters(forge.game.card.CounterEnumType.LOYALTY, 7);
        addCard("Manifold Key", ai);
        addCard("Mycosynth Lattice", ai);
        isAimedAt(melts(null, 3, "Island"), "Karn, the Great Creator", "Ugin, Eye of the Storms");
    }

    @Test
    public void torqueStopsAPlaneswalker() {
        addCard("Karn, the Great Creator", ai).setCounters(forge.game.card.CounterEnumType.LOYALTY, 5);
        addCard("Liquimetal Torque", ai);
        addCard("Teferi, Time Raveler", opponent).setCounters(forge.game.card.CounterEnumType.LOYALTY, 4);
        addCards("Island", 2, opponent);
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.UPKEEP, opponent);
        isAimedAt(chosen(), "Liquimetal Torque", "Teferi, Time Raveler");
    }

    /** Four burden counters: the next use makes five. */
    private boolean ringIsDangerous(final int life, final String... others) {
        ai.setLife(life, null);
        final Card ring = addCard("The One Ring", ai);
        ring.setCounters(forge.game.card.CounterType.getType("BURDEN"), 4);
        for (final String name : others) {
            final Card c = addCard(name, ai);
            if (c.isPlaneswalker()) { c.setCounters(forge.game.card.CounterEnumType.LOYALTY, 5); } //else it dies
        }
        awake();
        for (final SpellAbility sa : ring.getSpellAbilities()) {
            if (sa.isActivatedAbility()) {
                sa.setActivatingPlayer(ai);
                return Rival.waits(ai, sa);
            }
        }
        throw new AssertionError("no ability");
    }

    @Test
    public void ringIsDangerousWithNineLife() { AssertJUnit.assertTrue(ringIsDangerous(9)); }

    @Test
    public void uginPaysForTheRing() { AssertJUnit.assertFalse(ringIsDangerous(9, "Ugin, Eye of the Storms")); }

    @Test
    public void noMoreCardsAfterTheLock() {
        AssertJUnit.assertTrue(ringIsDangerous(14, "Karn, the Great Creator", "Mycosynth Lattice")); //four attacks for 6, 5 life in each turn
    }

    @Test
    public void cardsAfterTheLockWithUgin() {
        AssertJUnit.assertFalse(ringIsDangerous(14, "Karn, the Great Creator", "Mycosynth Lattice", "Ugin, Eye of the Storms")); //three attacks for 7, 2 life
    }

    @Test
    public void karnFindsNoLatticeAgainstAnotherKarn() {
        addCard("Karn, the Great Creator", opponent).setCounters(forge.game.card.CounterEnumType.LOYALTY, 5);
        AssertJUnit.assertFalse("Mycosynth Lattice".equals(karnFinds(6)));
    }

    private SpellAbility latticeAgainst(final boolean karnOfTheOpponent) {
        AssertJUnit.assertTrue(forge.ai.rival.Brain.use(brain("rule wait -10 card=Mycosynth Lattice; from=Hand; theyhave=Karn, the Great Creator")));
        addCards("Wastes", 6, ai);
        addCard("Karn, the Great Creator", ai).setCounters(forge.game.card.CounterEnumType.LOYALTY, 2);
        if (karnOfTheOpponent) {
            addCard("Karn, the Great Creator", opponent).setCounters(forge.game.card.CounterEnumType.LOYALTY, 5);
        }
        hand("Mycosynth Lattice");
        awake();
        return chosen();
    }

    @Test
    public void latticeWaitsForTheKarnOfTheOpponent() {
        final SpellAbility sa = latticeAgainst(true);
        AssertJUnit.assertFalse(sa != null && sa.getHostCard().getName().equals("Mycosynth Lattice"));
    }

    @Test
    public void latticeComesWithoutAKarnOfTheOpponent() {
        final SpellAbility sa = latticeAgainst(false);
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals("Mycosynth Lattice", sa.getHostCard().getName());
    }

    @Test
    public void karnFindsMycosynthLattice() {
        AssertJUnit.assertEquals("Mycosynth Lattice", karnFinds(6));
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals("Mycosynth Lattice", sa.getHostCard().getName());
    }

    @Test
    public void karnFindsEnsnaringBridgeInDanger() {
        ai.setLife(8, null);
        addCards("Reality Smasher", 2, opponent);
        AssertJUnit.assertEquals("Ensnaring Bridge", karnFinds(3));
    }

    /** Six mana, and two more with the key. The rollouts give the key to the list, so the test does it too. */
    private SpellAbility key(final int lands, final String spell) {
        addCards("Wastes", lands, ai);
        final Card key = addCard("Manifold Key", ai);
        addCard("Grim Monolith", ai).tap(true, null, null);
        hand(spell);
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        final List<SpellAbility> choices = new ArrayList<>(key.getNonManaAbilities());
        return Rival.dig(ai, choices, sa -> ComputerUtilCost.canPayCost(sa, ai, false));
    }

    @Test
    public void aKeyUntapsGrimMonolithForUgin() {
        final SpellAbility key = key(5, "Ugin, Eye of the Storms");
        isAimedAt(key, "Manifold Key", "Grim Monolith");
        resolveAll(key, "Key");
        final SpellAbility ugin = chosen();
        AssertJUnit.assertNotNull(ugin);
        AssertJUnit.assertEquals("Ugin, Eye of the Storms", ugin.getHostCard().getName());
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, ugin, null));
    }

    @Test
    public void theKeyWaitsWhenItDoesNotHelp() {
        AssertJUnit.assertNull(key(2, "Ugin, Eye of the Storms"));
    }

    @Test
    public void karnFindsEnsnaringBridgeEarly() {
        addCard("Reality Smasher", opponent);
        AssertJUnit.assertEquals("Ensnaring Bridge", karnFinds(3));
    }

    /** The lock does not stop creatures that are in play. */
    @Test
    public void ensnaringBridgeComesBeforeTheLock() {
        addCard("Reality Smasher", opponent);
        AssertJUnit.assertEquals("Ensnaring Bridge", karnFinds(6));
    }

    private static final String[] LAGE = {"rule list.mystage +0 card=Thespian's Stage",
            "rule land +31 card=Dark Depths; ihave=$mystage; !ihave=Dark Depths; !theyhave=Karakas; mana>=3",
            "rule do +75 card=Thespian's Stage; from=Battlefield; ability~copy; ihave=Dark Depths; !theyhave=Karakas; do.target=Dark Depths",
            "rule wait -10 card=Thespian's Stage; from=Battlefield; ability~copy; ihold=Dark Depths; !ihave=Dark Depths"};

    @Test
    public void theCopyOfDarkDepthsComesFirst() {
        AssertJUnit.assertTrue(forge.ai.rival.Brain.use(brain(LAGE)));
        addCards("Forest", 2, ai);
        addCard("Thespian's Stage", ai);
        addCard("Dark Depths", ai).setCounters(forge.game.card.CounterEnumType.ICE, 10);
        hand("Exploration");
        awake();
        isAimedAt(chosen(), "Thespian's Stage", "Dark Depths");
    }

    /** Dark Depths and the Stage are in play, with this many Forests. */
    private SpellAbility lage(final PhaseType phase, final Player turn, final int forests, final String... cards) {
        addCards("Forest", forests, ai);
        addCard("Thespian's Stage", ai);
        addCard("Dark Depths", ai).setCounters(forge.game.card.CounterEnumType.ICE, 10);
        addCardToZone("Life from the Loam", ai, ZoneType.Library);
        for (final String card : cards) { hand(card); }
        awake();
        game.getPhaseHandler().devModeSet(phase, turn);
        return chosen();
    }

    @Test
    public void maritLageComesInTheEndStep() {
        isAimedAt(lage(PhaseType.END_OF_TURN, opponent, 2), "Thespian's Stage", "Dark Depths");
    }

    @Test
    public void aTappedWastelandDoesNot() {
        addCard("Wasteland", opponent).tap(true, null, null);
        isAimedAt(lage(PhaseType.END_OF_TURN, opponent, 2), "Thespian's Stage", "Dark Depths");
    }

    /** Dark Depths without counters: with the trigger on the stack Wasteland takes the land, and there is no Marit Lage. */
    @Test
    public void wastelandInResponseToMaritLage() {
        AssertJUnit.assertTrue(forge.ai.rival.Brain.use(brain("rule respond +95 card=Wasteland|Strip Mine|Ghost Quarter; from=Battlefield; ability~estroy; stack=Dark Depths; stack.mine=0; do.target=Dark Depths")));
        addCard("Wasteland", ai);
        addCard("Thespian's Stage", opponent);
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, opponent);
        addCard("Dark Depths", opponent);
        game.getTriggerHandler().resetActiveTriggers();
        game.getAction().checkStateEffects(true);
        game.getStack().addAllTriggeredAbilitiesToStack();
        AssertJUnit.assertFalse(game.getStack().isEmpty());
        final SpellAbility sa = chosen();
        isAimedAt(sa, "Wasteland", "Dark Depths");
        resolveAll(sa, "Wasteland");
        AssertJUnit.assertTrue(opponent.getCreaturesInPlay().isEmpty());
        AssertJUnit.assertEquals(1, opponent.getLandsInPlay().size());
    }

    @Test
    public void wastelandStaysUntappedAgainstMaritLage() {
        final Card wasteland = addCard("Wasteland", ai);
        addCards("Island", 2, ai);
        addCard("Dark Depths", opponent).setCounters(forge.game.card.CounterEnumType.ICE, 10);
        addCard("Thespian's Stage", opponent);
        final Card key = hand("Manifold Key");
        awake();
        final SpellAbility sa = key.getFirstSpellAbility();
        sa.setActivatingPlayer(ai);
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        AssertJUnit.assertTrue(wasteland.isUntapped());
    }

    @Test
    public void theStageWaitsForDarkDepthsInTheHand() {
        AssertJUnit.assertTrue(forge.ai.rival.Brain.use(brain(LAGE)));
        addCards("Forest", 2, ai);
        addCard("Ancient Tomb", ai);
        addCard("Thespian's Stage", ai);
        hand("Dark Depths");
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertFalse(sa != null && sa.getHostCard().getName().equals("Thespian's Stage"));
    }

    @Test
    public void karnFindsCityscapeLeveler() {
        addCards("Reality Smasher", 2, opponent);
        addCardToZone("Cityscape Leveler", ai, ZoneType.Sideboard);
        AssertJUnit.assertEquals("Cityscape Leveler", karnFinds(8));
    }

    /** It costs 8: with less mana Karn takes something else. */
    @Test
    public void cityscapeLevelerNeedsTheMana() {
        addCards("Reality Smasher", 2, opponent);
        addCardToZone("Cityscape Leveler", ai, ZoneType.Sideboard);
        AssertJUnit.assertEquals("Ensnaring Bridge", karnFinds(7));
    }

    /** Cast it with a creature to destroy, and from the graveyard. */
    @Test
    public void cityscapeLevelerDestroysACreature() {
        addCards("Wastes", 8, ai);
        addCard("Reality Smasher", opponent);
        hand("Cityscape Leveler");
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals("Cityscape Leveler", sa.getHostCard().getName());
    }

    @Test
    public void cityscapeLevelerComesBack() {
        addCards("Wastes", 8, ai);
        addCard("Reality Smasher", opponent);
        addCardToZone("Cityscape Leveler", ai, ZoneType.Graveyard);
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals("Cityscape Leveler", sa.getHostCard().getName());
    }

    @Test
    public void theLockWinsTheRace() {
        addCard("Savannah Lions", opponent);
        AssertJUnit.assertEquals("Mycosynth Lattice", karnFinds(6));
    }

    @Test
    public void karnFindsTheOneRingEarly() {
        AssertJUnit.assertEquals("The One Ring", karnFinds(4));
    }

    @Test
    public void cavernOfSoulsPaysForThassasOracle() {
        doomsdayDeck();
        while (ai.getCardsIn(ZoneType.Library).size() > 2) {
            ai.getZone(ZoneType.Library).remove(ai.getCardsIn(ZoneType.Library).getFirst());
        }
        addCards("Island", 3, ai);
        for (int i = 0; i < 2; i++) {
            addCardToZone("Doomsday", ai, ZoneType.Graveyard); //the deck is known by its cards
        }
        final Card oracle = hand("Thassa's Oracle");
        final Card cavern = game.getAction().moveToPlay(addCardToZone("Cavern of Souls", ai, ZoneType.Hand), null, new java.util.HashMap<>());
        AssertJUnit.assertEquals("Wizard", cavern.getChosenType());
        awake();
        SpellAbility sa = chosen();
        if (sa == null) { AssertJUnit.fail(why(oracle)); } //it asks the AI again, which forgets targets
        AssertJUnit.assertEquals(cavern, sa.getHostCard());
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        AssertJUnit.assertEquals(1, ai.getManaPool().totalMana());
        sa = chosen();
        if (sa == null) { AssertJUnit.fail(why(oracle)); } //it asks the AI again, which forgets targets
        AssertJUnit.assertEquals(oracle, sa.getHostCard());
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        AssertJUnit.assertEquals(0, ai.getManaPool().totalMana());
    }

    @Test
    public void doomsdayFindsCavernOfSouls() {
        doomsdayDeck();
        addCards("Underground Sea", 2, ai);
        hand("Doomsday");
        hand("Dark Ritual");
        hand("Force of Will");
        awake();
        final int last = game.getPhaseHandler().getTurn() + 2;
        for (int i = 0; i < 3000 && !game.isGameOver() && game.getPhaseHandler().getTurn() <= last; i++) {
            game.getPhaseHandler().mainLoopStep();
        }
        AssertJUnit.assertTrue(gameStateToString(game), game.isGameOver() && ai.isCardInPlay("Cavern of Souls"));
    }

    @Test
    public void doomsdayDrawsAForceOfWillAndACardToPitch() {
        doomsdayDeck();
        addCards("Underground Sea", 6, ai);
        hand("Doomsday");
        hand("Dark Ritual");
        hand("Ponder");
        hand("Street Wraith");
        hand("Daze");
        awake();
        String before = "";
        for (int i = 0; i < 3000 && !game.isGameOver() && game.getPhaseHandler().getTurn() <= 2; i++) {
            if (!game.getStack().isEmpty() && game.getStack().peekAbility().getHostCard().getName().equals("Thassa's Oracle")) { before = ai.getCardsIn(ZoneType.Hand).toString(); }
            game.getPhaseHandler().mainLoopStep();
        }
        AssertJUnit.assertTrue(before, game.isGameOver() && before.contains("Force of Will") && before.contains("Daze"));
    }

    @Test
    public void doomsdayWinsWithLionsEyeDiamond() {
        doomsdayDeck();
        addCards("Underground Sea", 3, ai); //all for Doomsday, and then no mana for Thassa's Oracle without the Diamond
        hand("Doomsday");
        hand("Street Wraith");
        hand("Street Wraith");
        hand("Lion's Eye Diamond");
        aiWinsInTurns(0);
    }

    @Test
    public void doomsdayDoesNotPlanWithACardThatIsGone() {
        doomsdayDeck();
        for (final Card c : new forge.game.card.CardCollection(ai.getCardsIn(ZoneType.Library))) {
            if (c.getName().equals("Lion's Eye Diamond") || c.getName().equals("Cavern of Souls") || c.getName().equals("Lotus Petal")) {
                ai.getZone(ZoneType.Library).remove(c);
            }
        }
        addCards("Underground Sea", 3, ai);
        hand("Doomsday");
        hand("Force of Will");
        hand("Ponder");
        aiWinsInTurns(4);
    }

    private static List<String> brain(final String... lines) {
        final List<String> result = new java.util.ArrayList<>();
        result.add("brain 1 test");
        result.addAll(java.util.Arrays.asList(lines));
        result.add("end");
        return result;
    }

    @Test
    public void aDamagedBrainFileChangesNothing() {
        final List<String> good = brain("number target 6", "rule target +60 card=Ocelot Pride; mylife<=10", "# a note");
        AssertJUnit.assertTrue(forge.ai.rival.Brain.isGood(good));
        AssertJUnit.assertFalse(forge.ai.rival.Brain.isGood(good.subList(0, 3))); //only a part of it came
        AssertJUnit.assertFalse(forge.ai.rival.Brain.isGood(brain("number target six")));
        AssertJUnit.assertFalse(forge.ai.rival.Brain.isGood(brain("rule target")));
        AssertJUnit.assertFalse(forge.ai.rival.Brain.isGood(brain("<html>")));
        AssertJUnit.assertFalse(forge.ai.rival.Brain.isGood(java.util.Arrays.asList("brain 99 new", "end")));
        AssertJUnit.assertFalse(forge.ai.rival.Brain.use(brain("nonsense")));
        AssertJUnit.assertFalse("test".equals(forge.ai.rival.Brain.getName()));
        final Random random = new Random(1);
        for (int i = 0; i < 500; i++) {
            final StringBuilder text = new StringBuilder("rule ");
            for (int j = random.nextInt(30); j > 0; j--) { text.append((char) (32 + random.nextInt(95))); }
            forge.ai.rival.Brain.isGood(brain(text.toString()));
        }
    }

    @Test
    public void aRuleChangesTheValueOfATarget() {
        final Card pride = addCard("Ocelot Pride", opponent), guide = addCard("Guide of Souls", opponent);
        final int before = Rival.targetBonus(ai, pride), other = Rival.targetBonus(ai, guide);
        AssertJUnit.assertTrue(forge.ai.rival.Brain.use(brain("rule target +200 card=Ocelot Pride; mylife>=10", "rule target +300 card=Guide of Souls; unknown=1")));
        AssertJUnit.assertEquals(before + 200, Rival.targetBonus(ai, pride));
        AssertJUnit.assertEquals(other, Rival.targetBonus(ai, guide));
    }

    @Test
    public void aRuleSaysWhatToCastFirst() {
        addCard("Forest", ai);
        final Card exploration = hand("Exploration");
        hand("Llanowar Elves");
        AssertJUnit.assertTrue(forge.ai.rival.Brain.use(brain("rule play +5 card=Exploration; turn<=4")));
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(exploration, sa.getHostCard());
        AssertJUnit.assertTrue(forge.ai.rival.Brain.use(brain("rule play -5 card=Exploration")));
        final SpellAbility other = chosen();
        AssertJUnit.assertTrue("" + other, other == null || !exploration.equals(other.getHostCard()));
    }

    @Test
    public void karnDoesNotFindEnsnaringBridgeWithAFullHand() {
        ai.setLife(8, null);
        addCards("Amped Raptor", 3, opponent);
        for (int i = 0; i < 5; i++) {
            addCardToZone("Cityscape Leveler", ai, ZoneType.Hand);
        }
        addCards("Wastes", 3, ai);
        addCard("Karn, the Great Creator", ai).setCounters(forge.game.card.CounterEnumType.LOYALTY, 5);
        addCardToZone("Ensnaring Bridge", ai, ZoneType.Sideboard);
        addCardToZone("The One Ring", ai, ZoneType.Sideboard);
        awake();
        final Card found = Rival.putBack(ai, ZoneType.Hand, java.util.Arrays.asList(ZoneType.Sideboard), ai.getCardsIn(ZoneType.Sideboard));
        AssertJUnit.assertNotNull(found);
        AssertJUnit.assertEquals("The One Ring", found.getName());
    }

    @Test
    public void stifleIsNotAGiftForStaticPrison() {
        addCards("Island", 2, ai);
        hand("Stifle");
        addCard("Static Prison", opponent);
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.UPKEEP, opponent);
        for (int i = 0; i < 20 && game.getStack().isEmpty() && !game.getPhaseHandler().is(PhaseType.MAIN2); i++) {
            game.getPhaseHandler().mainLoopStep();
        }
        AssertJUnit.assertFalse(gameStateToString(game), game.getStack().isEmpty());
        AssertJUnit.assertTrue(game.getStack().peekAbility().isTrigger());
        AssertJUnit.assertNull(chosen());
    }

    private void riddlerStays(final String counter, final int lands, final boolean stays) {
        addCards("Island", lands, ai);
        final Card riddler = hand("Quantum Riddler");
        hand(counter);
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        final int turn = game.getPhaseHandler().getTurn();
        for (int i = 0; i < 300 && game.getPhaseHandler().getTurn() == turn; i++) {
            game.getPhaseHandler().mainLoopStep();
        }
        AssertJUnit.assertEquals(gameStateToString(game), stays, ai.isCardInPlay("Quantum Riddler"));
        AssertJUnit.assertEquals(stays, ai.getCardsIn(ZoneType.Graveyard).anyMatch(c -> c.getName().equals(counter)));
    }

    @Test
    public void stifleKeepsAWarpedCreature() {
        riddlerStays("Stifle", 3, true);
    }

    @Test
    public void consignKeepsAWarpedCreature() {
        riddlerStays("Consign to Memory", 3, true);
    }

    @Test
    public void swordsAnswersASmallCreatureUnderPressure() {
        addCard("Plains", ai);
        final Card swords = hand("Swords to Plowshares");
        ai.setLife(9, null);
        addCard("Ocelot Pride", opponent);
        addCard("Voice of Victory", opponent);
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        final SpellAbility sa = chosen();
        if (sa == null) { AssertJUnit.fail(why(swords)); } //it asks the AI again, which forgets targets
        AssertJUnit.assertEquals(swords, sa.getHostCard());
        AssertJUnit.assertNotNull(sa.getTargets().getFirstTargetedCard());
    }

    @Test
    public void wrathOfTheSkiesComesInTime() {
        addCards("Plains", 4, ai);
        final Card wrath = hand("Wrath of the Skies");
        addCard("Ocelot Pride", opponent);
        addCard("Guide of Souls", opponent);
        addCard("Amped Raptor", opponent);
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        final SpellAbility sa = chosen();
        if (sa == null) { AssertJUnit.fail(why(wrath)); } //it asks the AI again, which forgets targets
        AssertJUnit.assertEquals(wrath, sa.getHostCard());
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        while (!game.getStack().isEmpty()) {
            game.getStack().resolveStack();
        }
        game.getAction().checkStateEffects(true);
        AssertJUnit.assertTrue(gameStateToString(game), opponent.getCreaturesInPlay().isEmpty());
    }

    private Card resolvesCommand() {
        addCards("Wastes", 5, ai);
        final Card command = hand("Kozilek's Command");
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        final SpellAbility sa = chosen();
        if (sa == null) { AssertJUnit.fail(why(command)); } //it asks the AI again, which forgets targets
        AssertJUnit.assertEquals(command, sa.getHostCard());
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        while (!game.getStack().isEmpty()) {
            game.getStack().resolveStack();
        }
        return command;
    }

    @Test
    public void kozileksCommandExilesACreature() {
        final Card raptor = addCard("Amped Raptor", opponent);
        resolvesCommand();
        AssertJUnit.assertTrue(gameStateToString(game), raptor.isInZone(ZoneType.Exile) || !raptor.isInPlay());
        AssertJUnit.assertEquals(1, ai.getCardsIn(ZoneType.Hand).size());
    }

    @Test
    public void kozileksCommandMakesTokens() {
        resolvesCommand();
        AssertJUnit.assertEquals(gameStateToString(game), 3, ai.getCreaturesInPlay().size());
        AssertJUnit.assertEquals(1, ai.getCardsIn(ZoneType.Hand).size());
    }

    @Test
    public void karakasGoesBeforeMaritLage() {
        addCard("Dark Depths", ai).setCounters(forge.game.card.CounterEnumType.ICE, 10);
        addCard("Thespian's Stage", ai);
        addCards("Forest", 3, ai);
        final Card wasteland = addCard("Wasteland", ai), karakas = addCard("Karakas", opponent);
        awake();
        SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(wasteland, sa.getHostCard());
        AssertJUnit.assertEquals(karakas, sa.getTargets().getFirstTargetedCard());
        wasteland.setTapped(true);
        sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa == null || sa.getApi() != forge.game.ability.ApiType.Clone);
    }

    private Game imagined(final long seed) {
        final forge.ai.simulation.GameCopier copier = new forge.ai.simulation.GameCopier(game);
        final Game copy = copier.makeCopy();
        Rival.playsFair(copy, copier, ai, new Random(seed));
        return copy;
    }

    @Test
    public void theLookAheadDoesNotKnowTheHandOrTheDeck() {
        if (forge.deck.MetaDeckPack.getArchetypeCards().isEmpty()) {
            throw new org.testng.SkipException("needs meta-decks.zip");
        }
        for (int i = 0; i < 3; i++) {
            addCardToZone("Storm Crow", opponent, ZoneType.Hand); //no tournament deck has it
        }
        hand("Ponder");
        final long start = System.nanoTime();
        for (int i = 0; i < 100; i++) {
            final Player copy = imagined(i).getPlayers().get(0);
            AssertJUnit.assertEquals(3, copy.getCardsIn(ZoneType.Hand).size());
            AssertJUnit.assertFalse(copy.getCardsIn(ZoneType.Hand).anyMatch(c -> c.getName().equals("Storm Crow")));
            AssertJUnit.assertEquals(20, copy.getCardsIn(ZoneType.Library).size());
        }
        System.out.println("TIME 100 copies with other cards: " + (System.nanoTime() - start) / 1000000 + " ms");
        AssertJUnit.assertEquals("Ponder", imagined(1).getPlayers().get(1).getCardsIn(ZoneType.Hand).getFirst().getName());
    }

    @Test
    public void echoOfEonsWithLionsEyeDiamond() {
        final Object[] deck = {"Echo of Eons", 2, "Lion's Eye Diamond", 3, "Burning Wish", 4, "Gamble", 4, "Beseech the Mirror", 3, "Lotus Petal", 3, "Chrome Mox", 3,
                "Mox Opal", 4, "Dark Ritual", 3, "Tendrils of Agony", 1, "Badlands", 4};
        for (int i = 0; i < deck.length; i += 2) {
            for (int n = 0; n < (Integer) deck[i + 1]; n++) { addCardToZone((String) deck[i], ai, ZoneType.Library); }
        }
        addCard("Badlands", ai);
        addCards("Reality Smasher", 2, opponent); //no time to wait
        hand("Echo of Eons");
        hand("Lion's Eye Diamond");
        hand("Dark Ritual");
        hand("Veil of Summer");
        awake();
        final StringBuilder steps = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            final SpellAbility sa = chosen();
            if (sa == null) { break; }
            steps.append(sa.getHostCard().getName()).append(sa.isSpell() ? "" : " (ability)").append("; ");
            AssertJUnit.assertTrue(steps + gameStateToString(game), ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
            final boolean echo = sa.getHostCard().getName().equals("Echo of Eons");
            while (!game.getStack().isEmpty()) { game.getStack().resolveStack(); }
            if (echo) { break; }
        }
        AssertJUnit.assertTrue(steps.toString(), steps.toString().contains("Dark Ritual") && steps.toString().endsWith("Lion's Eye Diamond (ability); Echo of Eons; "));
        AssertJUnit.assertEquals(steps.toString(), 7, ai.getCardsIn(ZoneType.Hand).size());
        AssertJUnit.assertTrue(steps + " " + ai.getManaPool().totalMana(), ai.getManaPool().totalMana() >= 3);
    }

    @Test
    public void aRuleSaysWhatToSearchFor() {
        addCardToZone("Mox Diamond", ai, ZoneType.Library);
        addCardToZone("Exploration", ai, ZoneType.Library);
        AssertJUnit.assertTrue(forge.ai.rival.Brain.use(brain("rule search.hand +5 card=Exploration; mylands<=2", "rule search.hand +9 card=Mox Diamond; mylands>=5")));
        final Card found = Rival.putBack(ai, ZoneType.Hand, java.util.Arrays.asList(ZoneType.Library), ai.getCardsIn(ZoneType.Library));
        AssertJUnit.assertNotNull(found);
        AssertJUnit.assertEquals("Exploration", found.getName());
        AssertJUnit.assertTrue(Rival.knowsItsDeck(ai));
        AssertJUnit.assertNull(Rival.putBack(ai, ZoneType.Graveyard, java.util.Arrays.asList(ZoneType.Library), ai.getCardsIn(ZoneType.Library)));
        AssertJUnit.assertFalse(Rival.knowsItsDeck(ai));
    }

    @Test
    public void aRuleUsesAnAbilityOnceInATurn() {
        addCards("Wastes", 8, ai);
        final Card map = addCard("Walking Ballista", ai);
        map.setCounters(forge.game.card.CounterEnumType.P1P1, 2);
        AssertJUnit.assertTrue(forge.ai.rival.Brain.use(brain("rule use +5 card=Walking Ballista; ability~Put a +1/+1 counter; mana>=4")));
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(map, sa.getHostCard());
        final String first = sa.getDescription();
        for (int i = 0; i < 5; i++) {
            final SpellAbility again = Rival.first(ai, new java.util.ArrayList<>(map.getSpellAbilities()), x -> true);
            AssertJUnit.assertTrue("" + again, again == null || !again.getDescription().equals(first));
        }
    }

    @Test
    public void aRuleSaysWhichHandToKeep() {
        for (int i = 0; i < 5; i++) {
            hand("Mountain");
        }
        hand("Lion's Eye Diamond");
        hand("Gamble");
        AssertJUnit.assertNull("" + Rival.keepsHand(ai, 0), Rival.keepsHand(ai, 0));
        AssertJUnit.assertTrue(forge.ai.rival.Brain.use(brain("rule keep -5 hand.lands>=5", "rule keep +9 ihold=Gamble|Burning Wish; hand.fast>=1; hand.size<=6", "rule keep +50 card=Gamble")));
        AssertJUnit.assertEquals(Boolean.FALSE, Rival.keepsHand(ai, 0));
        AssertJUnit.assertEquals(Boolean.TRUE, Rival.keepsHand(ai, 1));
        AssertJUnit.assertTrue(forge.ai.rival.Brain.use(brain("rule keep -5 hand.lands>=5")));
        AssertJUnit.assertFalse("not below five cards", Boolean.FALSE.equals(Rival.keepsHand(ai, 2)));
    }

    @Test
    public void showAndTellPutsInAluren() {
        addCards("Tropical Island", 3, ai);
        hand("Atraxa, Grand Unifier");
        final Card aluren = hand("Aluren");
        final Card show = hand("Show and Tell");
        final List<ZoneType> origin = java.util.Arrays.asList(ZoneType.Hand);
        AssertJUnit.assertNull(Rival.putBack(ai, ZoneType.Battlefield, origin, ai.getCardsIn(ZoneType.Hand)));
        hand("Acererak the Archlich");
        AssertJUnit.assertEquals(aluren, Rival.putBack(ai, ZoneType.Battlefield, origin, ai.getCardsIn(ZoneType.Hand)));
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(show, sa.getHostCard());
    }

    @Test
    public void alurenIsCastWithFourLands() {
        addCards("Tropical Island", 4, ai);
        hand("Show and Tell");
        final Card aluren = hand("Aluren");
        hand("Acererak the Archlich");
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(aluren, sa.getHostCard());
    }

    @Test
    public void omniscienceGoesInBeforeAlurenAndAtraxa() {
        hand("Atraxa, Grand Unifier");
        final Card omniscience = hand("Omniscience");
        final List<ZoneType> origin = java.util.Arrays.asList(ZoneType.Hand);
        AssertJUnit.assertEquals(omniscience, Rival.putBack(ai, ZoneType.Battlefield, origin, ai.getCardsIn(ZoneType.Hand)));
        hand("Aluren");
        hand("Acererak the Archlich");
        AssertJUnit.assertEquals(omniscience, Rival.putBack(ai, ZoneType.Battlefield, origin, ai.getCardsIn(ZoneType.Hand)));
    }

    private void acererakLoops(final String engine) {
        ai.setLife(2, null);
        opponent.setLife(3, null);
        addCard(engine, ai);
        final Card acererak = hand("Acererak the Archlich");
        for (int i = 0; i < 20; i++) {
            addCardToZone("Island", ai, ZoneType.Library);
        }
        awake();
        int casts = 0;
        while (!game.isGameOver() && casts < 40) {
            final SpellAbility sa = Rival.first(ai, new java.util.ArrayList<>(), x -> true);
            AssertJUnit.assertNotNull("cast " + casts + " life " + opponent.getLife() + (casts > 40 ? "" : gameStateToString(game).replaceAll("(  (Runeclaw Bear|Island).*\n)+", "")), sa);
            AssertJUnit.assertEquals("Acererak the Archlich", sa.getHostCard().getName());
            AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
            casts++;
            do {
                game.getStack().resolveStack();
                game.getAction().checkStateEffects(true);
                game.getTriggerHandler().runWaitingTriggers();
                game.getStack().addAllTriggeredAbilitiesToStack();
            } while (!game.isGameOver() && !game.getStack().isEmpty());
        }
        AssertJUnit.assertTrue("life " + opponent.getLife() + " after " + casts, opponent.getLife() <= 0 || game.isGameOver());
    }

    @Test
    public void acererakLoopsWithOmniscience() {
        acererakLoops("Omniscience");
    }

    @Test
    public void acererakLoopsWithAlurenAtTwoLife() {
        acererakLoops("Aluren");
    }

    @Test
    public void sneakAttackTwiceForTheWin() {
        addCards("Volcanic Island", 2, ai);
        final Card sneak = addCard("Sneak Attack", ai);
        hand("Emrakul, the Aeons Torn");
        hand("Atraxa, Grand Unifier");
        hand("Ponder");
        fillLibrary(ai, 20);
        awake();
        opponent.setLife(20, null);
        for (int i = 0; i < 2; i++) {
            final SpellAbility sa = chosen();
            AssertJUnit.assertNotNull("activation " + i + " " + (sa == null ? why(sneak) : ""), sa);
            AssertJUnit.assertEquals("activation " + i + " " + sa, sneak, sa.getHostCard());
            AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
            game.getStack().resolveStack();
            game.getAction().checkStateEffects(true);
        }
        AssertJUnit.assertEquals(gameStateToString(game), 2, ai.getCreaturesInPlay().size());
    }

    @Test
    public void omniscienceLooksForTheWin() {
        addCard("Omniscience", ai);
        hand("Force of Will");
        final Card ponder = hand("Ponder");
        fillLibrary(ai, 20);
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(why(ponder), sa);
        AssertJUnit.assertEquals(ponder, sa.getHostCard());
    }

    @Test
    public void omniscienceCastsEmrakul() {
        addCard("Omniscience", ai);
        final Card emrakul = hand("Emrakul, the Aeons Torn");
        hand("Ponder");
        fillLibrary(ai, 20);
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(why(emrakul), sa);
        AssertJUnit.assertEquals(emrakul, sa.getHostCard());
    }

    @Test
    public void theOneRingDrawsMoreThanSeven() {
        fillLibrary(ai, 30);
        for (int i = 0; i < 6; i++) {
            hand("Kozilek's Command");
        }
        AssertJUnit.assertTrue(Rival.drawsWithTheRing(ai, 2));
        AssertJUnit.assertFalse("the hand is much too large", Rival.drawsWithTheRing(ai, 6));
        ai.setLife(9, null);
        AssertJUnit.assertFalse("too little life", Rival.drawsWithTheRing(ai, 2));
    }

    @Test
    public void eldraziLandsPayForEldrazi() {
        hand("Eldrazi Temple");
        hand("Cavern of Souls");
        hand("Ancient Tomb");
        hand("Thought-Knot Seer");
        hand("Glaring Fleshraker");
        hand("Reality Smasher");
        hand("Chalice of the Void");
        AssertJUnit.assertEquals(Boolean.TRUE, Rival.keepsHand(ai, 0));
    }

    @Test
    public void aHandWithoutItsColorIsNotKept() {
        hand("Plains");
        hand("Plains");
        for (int i = 0; i < 5; i++) {
            hand("Ponder");
        }
        AssertJUnit.assertNull(Rival.keepsHand(ai, 0));
    }

    @Test
    public void aStormHandNeedsManaAndSomethingThatFinds() {
        for (int i = 0; i < 3; i++) {
            addCardToZone("Echo of Eons", ai, ZoneType.Library);
            addCardToZone("Lion's Eye Diamond", ai, ZoneType.Library);
        }
        hand("Badlands");
        hand("Lotus Petal");
        hand("Dark Ritual");
        hand("Burning Wish");
        hand("Veil of Summer");
        hand("Mox Opal");
        hand("Tendrils of Agony");
        AssertJUnit.assertEquals(Boolean.TRUE, Rival.keepsHand(ai, 0));
    }

    @Test
    public void gambleFindsTheMissingHalf() {
        addCard("Badlands", ai);
        for (int i = 0; i < 3; i++) {
            addCardToZone("Echo of Eons", ai, ZoneType.Library);
            addCardToZone("Lotus Petal", ai, ZoneType.Library);
            addCardToZone("Lion's Eye Diamond", ai, ZoneType.Library);
        }
        for (int i = 0; i < 12; i++) {
            addCardToZone("Dark Ritual", ai, ZoneType.Library);
        }
        final Card gamble = hand("Gamble");
        final Card diamond = hand("Lion's Eye Diamond");
        awake();
        SpellAbility sa = Rival.withoutASureWin(ai, x -> ComputerUtilCost.canPayCost(x, ai, false));
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(diamond, sa.getHostCard());
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        game.getStack().resolveStack();
        sa = Rival.withoutASureWin(ai, x -> ComputerUtilCost.canPayCost(x, ai, false));
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(gamble, sa.getHostCard());
        final Card found = Rival.putBack(ai, ZoneType.Hand, java.util.Arrays.asList(ZoneType.Library), ai.getCardsIn(ZoneType.Library));
        AssertJUnit.assertEquals("Echo of Eons", found.getName());
        AssertJUnit.assertNull("only for its own Gamble", Rival.putBack(ai, ZoneType.Hand, java.util.Arrays.asList(ZoneType.Library), ai.getCardsIn(ZoneType.Library)));
    }

    @Test
    public void maritLageComesOnTopOfWasteland() {
        addCards("Forest", 2, ai);
        final Card stage = addCard("Thespian's Stage", ai);
        final Card depths = addCard("Dark Depths", ai);
        depths.setCounters(forge.game.card.CounterType.getType("ICE"), 10);
        final SpellAbility waste = addCard("Wasteland", opponent).getSpellAbilities().stream().filter(sa -> !sa.isManaAbility() && sa.usesTargeting()).findFirst().get();
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, opponent);
        waste.setActivatingPlayer(opponent);
        waste.getTargets().add(depths);
        game.getStack().add(waste);
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(stage, sa.getHostCard());
        AssertJUnit.assertEquals(depths, sa.getTargetCard());
    }

    @Test
    public void lifeFromTheLoamTakesTheBestLands() {
        addCards("Forest", 2, ai);
        final Card loam = hand("Life from the Loam");
        final Card wasteland = addCardToZone("Wasteland", ai, ZoneType.Graveyard);
        addCardToZone("Forest", ai, ZoneType.Graveyard);
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(loam, sa.getHostCard());
        AssertJUnit.assertTrue(sa.getTargets().contains(wasteland));
    }

    @Test
    public void cropRotationFindsTheTabernacle() {
        addCards("Forest", 3, ai);
        final Card rotation = hand("Crop Rotation");
        addCardToZone("The Tabernacle at Pendrell Vale", ai, ZoneType.Library);
        addCardToZone("Life from the Loam", ai, ZoneType.Library);
        addCardToZone("Wasteland", ai, ZoneType.Library);
        addCards("Llanowar Elves", 4, opponent);
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(rotation, sa.getHostCard());
        AssertJUnit.assertEquals("The Tabernacle at Pendrell Vale",
                Rival.putBack(ai, ZoneType.Battlefield, java.util.Arrays.asList(ZoneType.Library), ai.getCardsIn(ZoneType.Library)).getName());
    }

    @Test
    public void burningWishForEchoOfEons() {
        AssertJUnit.assertTrue(forge.ai.rival.Brain.use(java.util.Arrays.asList("brain 1 before", "number storm.solver 0", "end")));
        addCards("Volcanic Island", 5, ai);
        for (int i = 0; i < 12; i++) {
            addCardToZone(i < 2 ? "Lion's Eye Diamond" : "Dark Ritual", ai, ZoneType.Library);
        }
        addCardToZone("Echo of Eons", ai, ZoneType.Library);
        final Card echo = addCardToZone("Echo of Eons", ai, ZoneType.Sideboard);
        addCardToZone("Tendrils of Agony", ai, ZoneType.Sideboard);
        final Card led = addCard("Lion's Eye Diamond", ai);
        final Card wish = hand("Burning Wish");
        hand("Veil of Summer");
        awake();
        SpellAbility sa = Rival.withoutASureWin(ai, x -> ComputerUtilCost.canPayCost(x, ai, false));
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(wish, sa.getHostCard());
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        AssertJUnit.assertFalse(led.isTapped());
        final SpellAbility crack = Rival.goesOn(ai, game.getStack().peekAbility());
        AssertJUnit.assertNotNull(crack);
        AssertJUnit.assertEquals(led, crack.getHostCard());
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, crack, null));
        AssertJUnit.assertEquals(3, ai.getManaPool().totalMana());
        game.getStack().resolveStack();
        AssertJUnit.assertTrue(gameStateToString(game), echo.isInZone(ZoneType.Hand) || ai.getCardsIn(ZoneType.Hand).anyMatch(c -> c.getName().equals("Echo of Eons")));
        sa = Rival.withoutASureWin(ai, x -> ComputerUtilCost.canPayCost(x, ai, false));
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals("Echo of Eons", sa.getHostCard().getName());
    }

    /** The library of a black storm deck. */
    private void blackStorm() {
        final String[] deck = {"Dark Ritual", "Dark Ritual", "Dark Ritual", "Dark Ritual", "Infernal Tutor", "Infernal Tutor", "Infernal Tutor", "Lion's Eye Diamond", "Lion's Eye Diamond",
                "Lion's Eye Diamond", "Lotus Petal", "Lotus Petal", "Lotus Petal", "Chrome Mox", "Chrome Mox", "Beseech the Mirror", "Gaea's Will", "Tendrils of Agony", "Cabal Ritual", "Cabal Ritual",
                "Mishra's Bauble", "Mishra's Bauble", "Thoughtseize", "Duress", "Swamp", "Swamp", "Swamp", "Swamp", "Swamp", "Swamp"};
        for (final String name : deck) { addCardToZone(name, ai, ZoneType.Library); }
        for (int i = 0; i < 20; i++) { addCardToZone("Island", opponent, ZoneType.Library); }
    }

    /** Plays the own turn to its end, as the game does. */
    private String playsOn() {
        final StringBuilder did = new StringBuilder();
        for (int i = 0; i < 60 && !game.isGameOver(); i++) {
            final SpellAbility sa = Rival.first(ai, new ArrayList<>(), x -> ComputerUtilCost.canPayCost(x, ai, false));
            if (sa == null) {
                break;
            }
            did.append(sa.getHostCard().getName()).append("; ");
            if (sa.isLandAbility()) {
                sa.resolve(); //as PlayerControllerAi does it
            } else if (!ComputerUtil.handlePlayingSpellAbility(ai, sa, null)) {
                return did + "NOT PAID";
            }
            for (int k = 0; k < 40 && !game.getStack().isEmpty() && !game.isGameOver(); k++) {
                final SpellAbility more = Rival.goesOn(ai, game.getStack().peekAbility());
                if (more != null) {
                    did.append("+").append(more.getHostCard().getName()).append("; ");
                    ComputerUtil.handlePlayingSpellAbility(ai, more, null);
                    continue;
                }
                game.getStack().resolveStack();
                game.getStack().addAllTriggeredAbilitiesToStack();
                game.getAction().checkStateEffects(true);
            }
        }
        System.out.println("STORM " + did + " life " + opponent.getLife() + " own " + ai.getLife() + " hand " + ai.getCardsIn(ZoneType.Hand));
        return did.toString();
    }

    @Test
    public void infernalTutorWinsWithLionsEyeDiamond() {
        blackStorm();
        addCards("Swamp", 2, ai);
        for (final String name : new String[] {"Dark Ritual", "Dark Ritual", "Infernal Tutor", "Lion's Eye Diamond", "Lotus Petal"}) { hand(name); }
        awake();
        final String did = playsOn();
        AssertJUnit.assertTrue(did, opponent.getLife() <= 0);
    }

    @Test
    public void adNauseamDrawsManyCards() {
        blackStorm();
        addCards("Swamp", 5, ai);
        hand("Ad Nauseam");
        hand("Dark Ritual");
        hand("Dark Ritual");
        awake();
        final String did = playsOn();
        AssertJUnit.assertTrue(did, did.contains("Ad Nauseam"));
        AssertJUnit.assertTrue(did, ai.getLife() < 14 && ai.getLife() > 0);
    }

    @Test
    public void tendrilsGainsLifeWhenTheNextAttackKills() {
        blackStorm();
        addCards("Swamp", 4, ai);
        addCard("Runeclaw Bear", opponent);
        ai.setLife(2, null);
        for (final String name : new String[] {"Dark Ritual", "Lotus Petal", "Beseech the Mirror"}) { hand(name); }
        awake();
        final String did = playsOn();
        AssertJUnit.assertTrue(did, opponent.getLife() <= 0 || ai.getLife() > 2);
    }

    @Test
    public void twoInfernalTutors() {
        blackStorm();
        addCards("Swamp", 5, ai);
        addCard("Runeclaw Bear", opponent);
        ai.setLife(6, null);
        opponent.setLife(17, null);
        for (final String name : new String[] {"Dark Ritual", "Lotus Petal", "Chrome Mox", "Lion's Eye Diamond", "Infernal Tutor", "Infernal Tutor"}) { hand(name); }
        awake();
        final String did = playsOn();
        AssertJUnit.assertTrue(did, opponent.getLife() < 17);
    }

    @Test
    public void infernalTutorDoublesARitual() {
        blackStorm();
        addCards("Swamp", 3, ai);
        for (final String name : new String[] {"Dark Ritual", "Infernal Tutor", "Beseech the Mirror", "Lotus Petal", "Lion's Eye Diamond"}) { hand(name); }
        awake();
        playsOn();
    }

    private String oops(final String... hand) {
        final java.util.List<String> deck = new ArrayList<>(java.util.Arrays.asList("Agadeem's Awakening", "Agadeem's Awakening", "Agadeem's Awakening", "Agadeem's Awakening", "Balustrade Spy", "Balustrade Spy",
                "Balustrade Spy", "Balustrade Spy", "Boggart Trawler", "Boggart Trawler", "Bridge from Below", "Cabal Ritual", "Cabal Ritual", "Cabal Therapy", "Cabal Therapy", "Dark Ritual", "Dark Ritual",
                "Dread Return", "Elvish Spirit Guide", "Elvish Spirit Guide", "Fell the Profane", "Fell the Profane", "Lively Dirge", "Lively Dirge", "Lotus Petal", "Lotus Petal", "Memory's Journey", "Narcomoeba",
                "Narcomoeba", "Poxwalkers", "Poxwalkers", "Simian Spirit Guide", "Simian Spirit Guide", "Thassa's Oracle", "Thoughtseize", "Chrome Mox"));
        for (final String name : hand) {
            deck.remove(name);
            hand(name);
        }
        for (final String name : deck) { addCardToZone(name, ai, ZoneType.Library); }
        for (int i = 0; i < 20; i++) { addCardToZone("Island", opponent, ZoneType.Library); }
        awake();
        return playsOn() + " | " + game.getOutcome();
    }

    @Test
    public void oopsSpyOnTurnOne() {
        final String did = oops("Agadeem's Awakening", "Dark Ritual", "Elvish Spirit Guide", "Balustrade Spy", "Boggart Trawler");
        AssertJUnit.assertTrue(did, game.isGameOver() && !ai.hasLost());
    }

    @Test
    public void oopsLivelyDirgeOnTurnOne() {
        final String did = oops("Fell the Profane", "Dark Ritual", "Lotus Petal", "Simian Spirit Guide", "Lively Dirge");
        AssertJUnit.assertTrue(did, game.isGameOver() && !ai.hasLost());
    }

    @Test
    public void oopsWithTheOracleInHand() {
        final String did = oops("Boggart Trawler", "Dark Ritual", "Lotus Petal", "Thassa's Oracle", "Balustrade Spy", "Narcomoeba");
        AssertJUnit.assertTrue(did, game.isGameOver() && !ai.hasLost());
    }

    @Test
    public void oopsChromeMoxAndCabalRitual() {
        final String did = oops("Chrome Mox", "Boggart Trawler", "Cabal Ritual", "Balustrade Spy", "Elvish Spirit Guide", "Boggart Trawler");
        AssertJUnit.assertTrue(did, game.isGameOver() && !ai.hasLost());
    }

    @Test
    public void oopsPactOfNegation() {
        oops("Thoughtseize");
        addCards("Swamp", 1, ai);
        final Card pact = hand("Pact of Negation");
        final SpellAbility spy = hand("Balustrade Spy").getFirstSpellAbility();
        spy.setActivatingPlayer(ai);
        spy.setHostCard(game.getAction().moveToStack(spy.getHostCard(), spy));
        game.getStack().add(spy);
        opponentCasts("Force of Will", spy);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        final SpellAbility sa = Rival.answer(ai, new ArrayList<>(), x -> ComputerUtilCost.canPayCost(x, ai, false));
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(pact, sa.getHostCard());
    }

    @Test
    public void oopsWaits() {
        final String did = oops("Dark Ritual", "Elvish Spirit Guide", "Lotus Petal", "Thoughtseize", "Narcomoeba");
        AssertJUnit.assertFalse(did, did.contains("Lotus Petal"));
        AssertJUnit.assertEquals(Boolean.FALSE, Rival.keepsHand(ai, 0));
    }

    @Test
    public void wishclawTalismanFindsTheWin() {
        blackStorm();
        addCards("Swamp", 3, ai);
        addCard("Wishclaw Talisman", ai).setCounters(forge.game.card.CounterEnumType.WISH, 3);
        for (final String name : new String[] {"Dark Ritual", "Dark Ritual", "Lotus Petal", "Lion's Eye Diamond"}) { hand(name); }
        awake();
        final String did = playsOn();
        AssertJUnit.assertTrue(did, opponent.getLife() <= 0);
    }

    @Test
    public void burningWishWaitsForTheBigTurn() {
        addCards("Volcanic Island", 2, ai);
        for (int i = 0; i < 6; i++) {
            addCardToZone(i < 3 ? "Lion's Eye Diamond" : "Echo of Eons", ai, ZoneType.Library);
        }
        final Card wish = hand("Burning Wish");
        AssertJUnit.assertTrue(Rival.waits(ai, wish.getFirstSpellAbility()));
        final Card veil = hand("Veil of Summer");
        AssertJUnit.assertTrue(Rival.waits(ai, veil.getFirstSpellAbility()));
    }

    @Test
    public void theStormTurnEndsWithTendrils() {
        AssertJUnit.assertTrue(forge.ai.rival.Brain.use(java.util.Arrays.asList("brain 1 before", "number storm.solver 0", "end")));
        addCards("Badlands", 6, ai);
        for (int i = 0; i < 12; i++) {
            addCardToZone(i < 3 ? "Lion's Eye Diamond" : i < 6 ? "Echo of Eons" : "Dark Ritual", ai, ZoneType.Library);
        }
        addCardToZone("Echo of Eons", ai, ZoneType.Sideboard);
        addCardToZone("Tendrils of Agony", ai, ZoneType.Sideboard);
        final Card wish = hand("Burning Wish");
        opponent.setLife(4, null);
        awake();
        SpellAbility sa = Rival.withoutASureWin(ai, x -> ComputerUtilCost.canPayCost(x, ai, false));
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(wish, sa.getHostCard());
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        game.getStack().resolveStack();
        AssertJUnit.assertTrue(gameStateToString(game), ai.getCardsIn(ZoneType.Hand).anyMatch(c -> c.getName().equals("Tendrils of Agony")));
        sa = Rival.withoutASureWin(ai, x -> ComputerUtilCost.canPayCost(x, ai, false));
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals("Tendrils of Agony", sa.getHostCard().getName());
        AssertJUnit.assertTrue(sa.getTargets().contains(opponent));
    }

    @Test
    public void reanimatorNeedsAReanimationSpell() {
        for (int i = 0; i < 4; i++) {
            addCardToZone("Shallow Grave", ai, ZoneType.Library);
        }
        for (final String name : new String[] {"Swamp", "Swamp", "Badlands", "Griselbrand", "Dark Ritual", "Thoughtseize"}) {
            hand(name);
        }
        final Card last = hand("Unmask");
        AssertJUnit.assertEquals(Boolean.FALSE, Rival.keepsHand(ai, 0));
        ai.getZone(ZoneType.Hand).remove(last);
        hand("Reanimate");
        AssertJUnit.assertFalse(Boolean.FALSE.equals(Rival.keepsHand(ai, 0)));
    }

    private void discardsItsOwn(final String outlet, final String... lands) {
        for (final String land : lands) {
            addCard(land, ai);
        }
        for (int i = 0; i < 4; i++) {
            for (final String name : new String[] {"Griselbrand", "Reanimate", "Animate Dead", "Shallow Grave", "Dark Ritual"}) {
                addCardToZone(name, ai, ZoneType.Library);
            }
        }
        final Card spell = hand(outlet);
        hand("Reanimate");
        hand("Griselbrand");
        hand("Atraxa, Grand Unifier");
        awake();
        if (later != null) {
            game.getPhaseHandler().devModeSet(later, ai);
            later = null;
        }
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(why(spell), sa);
        AssertJUnit.assertEquals(spell, sa.getHostCard());
    }

    private PhaseType later;

    @Test
    public void cabalTherapyOnItself() {
        discardsItsOwn("Cabal Therapy", "Swamp", "Swamp");
    }

    @Test
    public void thoughtseizeOnItself() {
        later = PhaseType.MAIN2;
        discardsItsOwn("Thoughtseize", "Swamp", "Swamp");
    }

    @Test
    public void faithlessLootingForReanimate() {
        AssertJUnit.assertTrue(forge.ai.rival.Brain.use(brain("rule play +6 card=Faithless Looting; ihold=Griselbrand|Archon of Cruelty")));
        discardsItsOwn("Faithless Looting", "Badlands", "Swamp");
    }

    @Test
    public void aFreshOneRing() {
        AssertJUnit.assertTrue(forge.ai.rival.Brain.use(brain("rule play +9 card=The One Ring; ihave=The One Ring; mylife<=12")));
        addCards("Wastes", 5, ai);
        fillLibrary(ai, 30);
        final Card old = addCard("The One Ring", ai);
        old.setCounters(forge.game.card.CounterType.getType("BURDEN"), 3);
        old.setTapped(true);
        final Card fresh = hand("The One Ring");
        awake();
        ai.setLife(10, null);
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(why(fresh), sa);
        AssertJUnit.assertEquals(fresh, sa.getHostCard());
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        do {
            game.getStack().resolveStack();
            game.getAction().checkStateEffects(true);
            game.getTriggerHandler().runWaitingTriggers();
            game.getStack().addAllTriggeredAbilitiesToStack();
        } while (!game.getStack().isEmpty());
        final List<Card> rings = new java.util.ArrayList<>();
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (c.getName().equals("The One Ring")) {
                rings.add(c);
            }
        }
        AssertJUnit.assertEquals(1, rings.size());
        AssertJUnit.assertEquals("the fresh one stays", 0, rings.get(0).getCounters(forge.game.card.CounterType.getType("BURDEN")));
        AssertJUnit.assertTrue("protected", ai.hasKeyword("Protection from everything"));
    }

    private Card sneaked(final String name) {
        final Card c = addCard(name, ai);
        c.addChangedSVars(java.util.Collections.singletonMap("EndOfTurnLeavePlay", "AtEOT"), game.getNextTimestamp(), 0);
        return c;
    }

    @Test
    public void afterTheAttackTheNextOneWaitsForSneakAttack() {
        for (final String name : new String[] {"Atraxa, Grand Unifier", "Emrakul, the Aeons Torn"}) {
            start();
            addCards("Volcanic Island", 3, ai);
            addCard("Sneak Attack", ai);
            fillLibrary(ai, 20);
            sneaked("Atraxa, Grand Unifier").setTapped(true); //it has attacked
            hand(name);
            final Card show = hand("Show and Tell");
            awake();
            game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
            final SpellAbility sa = chosen();
            AssertJUnit.assertFalse(name + ": " + sa, sa != null && show.equals(sa.getHostCard()));
        }
    }

    @Test
    public void sneaksTheEmrakulThatAtraxaFound() {
        addCards("Volcanic Island", 1, ai);
        final Card sneak = addCard("Sneak Attack", ai);
        fillLibrary(ai, 20);
        sneaked("Atraxa, Grand Unifier");
        hand("Emrakul, the Aeons Torn");
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && sneak.equals(sa.getHostCard()));
    }

    @Test
    public void noSecondSneakAttackForTheSameLegend() {
        addCards("Volcanic Island", 2, ai);
        final Card sneak = addCard("Sneak Attack", ai);
        fillLibrary(ai, 20);
        sneaked("Emrakul, the Aeons Torn");
        hand("Emrakul, the Aeons Torn");
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertFalse("" + sa, sa != null && sneak.equals(sa.getHostCard()));
    }

    @Test
    public void atraxaAgainForEmrakul() {
        AssertJUnit.assertTrue(forge.ai.rival.Brain.use(brain("rule play +9 card=Emrakul, the Aeons Torn; ihave=Omniscience",
                "rule play +6 card=Atraxa, Grand Unifier; ihave=Omniscience; library>=15; phase=Main2")));
        addCard("Omniscience", ai);
        fillLibrary(ai, 30);
        addCard("Atraxa, Grand Unifier", ai);
        final Card again = hand("Atraxa, Grand Unifier");
        awake();
        SpellAbility sa = chosen();
        AssertJUnit.assertTrue("attack first: " + sa, sa == null || !again.equals(sa.getHostCard()));
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        sa = chosen();
        AssertJUnit.assertNotNull(why(again), sa);
        AssertJUnit.assertEquals(again, sa.getHostCard());
        final Card emrakul = hand("Emrakul, the Aeons Torn");
        awake();
        sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals("Emrakul first", emrakul, sa.getHostCard());
    }

    /** The rules of a file under test, for every deck. */
    private void plan(final String file) {
        final List<String> lines = new java.util.ArrayList<>();
        for (final String line : forge.util.FileUtil.readFile(new java.io.File("../.github/brain-tests/" + file + ".txt"))) {
            lines.add(line.replaceAll("mydeck~[^;]*; (own=[^;]*; )?", ""));
        }
        AssertJUnit.assertFalse(lines.isEmpty());
        AssertJUnit.assertTrue(forge.ai.rival.Brain.use(lines));
    }

    private Card buried(final String name) {
        return addCardToZone(name, ai, ZoneType.Graveyard);
    }

    /** Plays the turn as the AI wants, and writes down what it did. */
    private String steps(final int most) {
        final StringBuilder text = new StringBuilder();
        for (int i = 0; i < most; i++) {
            final SpellAbility sa = chosen();
            if (sa == null) {
                break;
            }
            text.append(sa.getHostCard().getName()).append('/').append(sa.getHostCard().getZone().getZoneType()).append("; ");
            if (!ComputerUtil.handlePlayingSpellAbility(ai, sa, null)) {
                text.append("(failed) ");
                break;
            }
            if (!sa.isManaAbility()) {
                playUntilStackClear(game); //which would empty the mana pool
            }
        }
        return text.toString();
    }

    @Test
    public void dredgeTurnOneWithTheDiamond() {
        plan("dredgeplan");
        addCard("Volcanic Island", ai);
        hand("Faithless Looting");
        hand("Golgari Grave-Troll");
        hand("Stinkweed Imp");
        hand("Lion's Eye Diamond");
        fillLibrary(ai, 30);
        awake();
        final String steps = steps(4);
        AssertJUnit.assertEquals("Faithless Looting/Hand; Lion's Eye Diamond/Hand; Lion's Eye Diamond/Battlefield; Faithless Looting/Graveyard; ", steps);
        AssertJUnit.assertTrue(gameStateToString(game), ai.getCardsIn(ZoneType.Graveyard).size() >= 12);
    }

    @Test
    public void therapyPutsTheOwnDredgerIntoTheGraveyard() {
        plan("dredgeplan");
        addCard("Underground Sea", ai);
        hand("Cabal Therapy");
        final Card imp = hand("Stinkweed Imp");
        fillLibrary(ai, 30);
        awake();
        AssertJUnit.assertEquals("Cabal Therapy/Hand; ", steps(1));
        AssertJUnit.assertEquals(gameStateToString(game), 1, countCardsWithName(game, "Stinkweed Imp", ZoneType.Graveyard));
    }

    @Test
    public void therapyEatsPoxwalkersWhichComeBack() {
        plan("dredgeplan");
        buried("Cabal Therapy");
        addCard("Poxwalkers", ai);
        addCard("Narcomoeba", ai);
        fillLibrary(ai, 30);
        awake();
        AssertJUnit.assertEquals("Cabal Therapy/Graveyard; ", steps(1));
        AssertJUnit.assertEquals(gameStateToString(game), 1, countCardsWithName(game, "Poxwalkers"));
        AssertJUnit.assertEquals(1, countCardsWithName(game, "Narcomoeba"));
    }

    private void dreadReturnTakes(final int life, final String wanted) {
        plan("dredgeplan");
        addCard("Volcanic Island", ai);
        buried("Anger");
        buried("Dread Return");
        buried("Ox of Agonas");
        buried("Ashen Rider");
        addCards("Narcomoeba", 3, ai);
        addCards("Poxwalkers", 2, ai);
        opponent.setLife(life, null);
        fillLibrary(ai, 30);
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals("Dread Return", sa.getHostCard().getName());
        AssertJUnit.assertEquals(wanted, sa.getTargets().getFirstTargetedCard().getName());
    }

    @Test
    public void dreadReturnTakesAshenRiderForTheKill() {
        dreadReturnTakes(12, "Ashen Rider");
    }

    @Test
    public void dreadReturnTakesOxOfAgonasForMoreCards() {
        dreadReturnTakes(20, "Ox of Agonas");
    }

    @Test
    public void anOldAppReadsAFileWithAPlan() {
        AssertJUnit.assertTrue(forge.ai.rival.Brain.use(brain("rule do +5 card=Ponder; !unknown=1", "rule list.a +0 card=Ponder|Opt", "rule do +5 card=$a; unknown=1")));
        addCard("Island", ai);
        hand("Ponder");
        awake();
        chosen();
    }

    @Test
    public void stormMakesGoblinsWithoutAKill() {
        plan("storm"); //the solver; the rules of teswarrens are out
        for (final String card : new String[] {"Lion's Eye Diamond", "Lion's Eye Diamond", "Lion's Eye Diamond", "Echo of Eons", "Tendrils of Agony"}) {
            addCardToZone(card, ai, ZoneType.Library);
        }
        addCard("Badlands", ai);
        addCard("Badlands", ai);
        hand("Burning Wish");
        hand("Lotus Petal");
        hand("Lotus Petal");
        hand("Rite of Flame");
        hand("Lion's Eye Diamond");
        addCardToZone("Empty the Warrens", ai, ZoneType.Sideboard);
        awake();
        final StringBuilder text = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            final SpellAbility sa = chosen();
            if (sa == null) {
                if (game.getStack().isEmpty()) {
                    break;
                }
                while (!game.getStack().isEmpty()) {
                    game.getStack().resolveStack();
                }
                continue;
            }
            text.append(sa.getHostCard().getName()).append("; ");
            AssertJUnit.assertTrue(text.toString(), ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
            if (!game.getStack().isEmpty() && game.getStack().peekAbility().getHostCard().getName().equals("Burning Wish")) {
                continue; //the Diamond answers it
            }
            while (!game.getStack().isEmpty()) {
                game.getStack().resolveStack();
            }
        }
        AssertJUnit.assertTrue(text + gameStateToString(game), text.toString().endsWith("Empty the Warrens; "));
    }

    @Test
    public void taxesPutsKarakasInWithShowAndTell() {
        final List<String> lines = new java.util.ArrayList<>();
        for (final String line : forge.util.FileUtil.readFile(new java.io.File("../.github/brain-tests/taxes.txt"))) {
            lines.add(line.replaceAll("(my|their)deck~[^;]*; ", ""));
        }
        AssertJUnit.assertTrue(forge.ai.rival.Brain.use(lines));
        hand("Stoneforge Mystic");
        hand("Karakas");
        addCardToZone("Emrakul, the Aeons Torn", opponent, ZoneType.Hand);
        opponentCasts("Show and Tell");
        playUntilStackClear(game);
        AssertJUnit.assertEquals(gameStateToString(game), 1, countCardsWithName(game, "Karakas"));
    }

    private static final String[] TES = {"Burning Wish", "Burning Wish", "Burning Wish", "Lotus Petal", "Lotus Petal", "Lotus Petal", "Lotus Petal",
        "Lion's Eye Diamond", "Lion's Eye Diamond", "Lion's Eye Diamond", "Lion's Eye Diamond", "Chrome Mox", "Chrome Mox", "Chrome Mox", "Mox Opal", "Mox Opal", "Mox Opal",
        "Dark Ritual", "Dark Ritual", "Dark Ritual", "Dark Ritual", "Echo of Eons", "Echo of Eons", "Echo of Eons", "Tendrils of Agony", "Gamble", "Gamble", "Gamble", "Gamble",
        "Beseech the Mirror", "Beseech the Mirror", "Beseech the Mirror", "Beseech the Mirror", "Gaea's Will", "Hexing Squelcher", "Hexing Squelcher", "Song of Creation",
        "Badlands", "Badlands", "Underground Sea", "Volcanic Island", "Taiga", "Bloodstained Mire", "Bloodstained Mire", "Scalding Tarn", "Urza's Saga", "Runehorn Hellkite", "Veil of Summer"};

    /** Turn one of The EPIC Storm with this hand: every step until the AI stops. */
    private String storm(final String... cards) {
        plan("storm");
        for (final Card c : new CardCollection(ai.getCardsIn(ZoneType.Library))) {
            game.getAction().moveTo(ZoneType.None, c, null, null);
        }
        final List<String> rest = new java.util.ArrayList<>(java.util.Arrays.asList(TES));
        for (final String card : cards) {
            rest.remove(card);
            hand(card);
        }
        for (final String card : rest) {
            addCardToZone(card, ai, ZoneType.Library);
        }
        for (final String card : new String[] {"Tendrils of Agony", "Echo of Eons", "Empty the Warrens", "Beseech the Mirror", "Peer into the Abyss"}) {
            addCardToZone(card, ai, ZoneType.Sideboard);
        }
        ai.shuffle(null);
        ((PlayerControllerAi) ai.getController()).getAi();
        awake();
        return turn();
    }

    /** The rest of this turn, step by step. */
    private String turn() {
        final StringBuilder text = new StringBuilder();
        for (int i = 0; i < 60 && !game.isGameOver(); i++) {
            final SpellAbility sa = chosen();
            if (sa == null) {
                if (game.getStack().isEmpty()) {
                    break;
                }
                game.getStack().resolveStack();
                game.getTriggerHandler().runWaitingTriggers();
                game.getStack().addAllTriggeredAbilitiesToStack();
                continue;
            }
            text.append(sa.getHostCard().getName()).append(sa.isManaAbility() ? " (crack)" : sa.getHostCard().isInZone(ZoneType.Graveyard) ? " (graveyard)" : "").append("; ");
            if (!(sa.isLandAbility() ? ((PlayerControllerAi) ai.getController()).playChosenSpellAbility(sa) : ComputerUtil.handlePlayingSpellAbility(ai, sa, null))) {
                text.append("(failed) ");
                break;
            }
        }
        return text + "| life " + opponent.getLife() + " hand " + ai.getCardsIn(ZoneType.Hand);
    }

    @Test
    public void stormHandOne() {
        final String steps = storm("Lotus Petal", "Bloodstained Mire", "Taiga", "Burning Wish", "Gamble", "Lion's Eye Diamond", "Chrome Mox");
        System.out.println("[ERROR] STORM ONE " + steps);
        AssertJUnit.assertTrue(steps, steps.contains("Echo of Eons (graveyard)"));
    }

    @Test
    public void stormHandTwo() {
        final String steps = storm("Lion's Eye Diamond", "Lion's Eye Diamond", "Chrome Mox", "Urza's Saga", "Volcanic Island", "Burning Wish", "Beseech the Mirror");
        System.out.println("[ERROR] STORM TWO " + steps);
        AssertJUnit.assertTrue(steps, steps.contains("Echo of Eons (graveyard)") || opponent.getLife() <= 0);
    }

    @Test
    public void stormHandThree() {
        final String steps = storm("Lotus Petal", "Lotus Petal", "Lotus Petal", "Dark Ritual", "Dark Ritual", "Thoughtseize", "Beseech the Mirror");
        System.out.println("[ERROR] STORM THREE " + steps);
        AssertJUnit.assertTrue(steps, opponent.getLife() <= 0);
    }

    @Test
    public void mysticForgeHandOne() {
        plan("mystic");
        for (final String card : new String[] {"Urza's Saga", "The One Ring", "Grim Monolith", "Tezzeret, Cruel Captain", "Planar Nexus", "Lotus Petal", "Ancient Tomb"}) {
            hand(card);
        }
        fillLibrary(ai, 30);
        awake();
        final String steps = turn();
        System.out.println("[ERROR] FORGE ONE " + steps);
        AssertJUnit.assertEquals(steps, 1, countCardsWithName(game, "The One Ring"));
        AssertJUnit.assertEquals(steps, 1, countCardsWithName(game, "Tezzeret, Cruel Captain"));
    }

    @Test
    public void mysticForgeHandTwo() {
        plan("mystic");
        for (final String card : new String[] {"Lotus Petal", "Lotus Petal", "Mystic Forge", "Manifold Key", "Voltaic Key", "Ancient Tomb", "Urza's Saga"}) {
            hand(card);
        }
        fillLibrary(ai, 30);
        awake();
        final String steps = turn();
        System.out.println("[ERROR] FORGE TWO " + steps);
        AssertJUnit.assertEquals(steps, 1, countCardsWithName(game, "Mystic Forge"));
    }

    private String landsTurn(final String... cards) {
        plan("lands2");
        for (final String card : cards) {
            hand(card);
        }
        addCardToZone("Thespian's Stage", ai, ZoneType.Library);
        addCardToZone("Dark Depths", ai, ZoneType.Library);
        fillLibrary(ai, 30);
        awake();
        return turn();
    }

    @Test
    public void landsHandOne() {
        final String steps = landsTurn("Mox Diamond", "Mox Diamond", "Exploration", "Crop Rotation", "Dark Depths", "Thespian's Stage", "Bojuka Bog");
        System.out.println("[ERROR] LANDS ONE " + steps);
        AssertJUnit.assertEquals(steps, 1, countCardsWithName(game, "Dark Depths"));
        AssertJUnit.assertEquals(steps, 1, countCardsWithName(game, "Thespian's Stage"));
        AssertJUnit.assertEquals(steps, 1, countCardsWithName(game, "Bojuka Bog", ZoneType.Graveyard));
    }

    @Test
    public void landsHandTwo() {
        final String steps = landsTurn("Urza's Saga", "Crop Rotation", "Yavimaya, Cradle of Growth", "Mox Diamond", "Life from the Loam", "Dark Depths", "Riftstone Portal");
        System.out.println("[ERROR] LANDS TWO " + steps);
        AssertJUnit.assertEquals(steps, 1, countCardsWithName(game, "Dark Depths"));
        AssertJUnit.assertEquals(steps, 1, countCardsWithName(game, "Riftstone Portal", ZoneType.Graveyard));
    }

    @Test
    public void landsTurnTwoMaritLage() {
        addCard("Dark Depths", ai).setCounters(forge.game.card.CounterType.getType("ICE"), 10);
        addCard("Mox Diamond", ai);
        buried("Riftstone Portal");
        final String steps = landsTurn("Crop Rotation", "Yavimaya, Cradle of Growth");
        System.out.println("[ERROR] LANDS THREE " + steps + gameStateToString(game).replaceAll("(?s)Runeclaw Bear.*", ""));
        AssertJUnit.assertTrue(steps, steps.contains("Crop Rotation"));
    }

    @Test
    public void stormFindsTheKillWithBeseech() {
        addCard("Badlands", ai);
        addCards("Lotus Petal", 1, ai);
        addCard("Mox Opal", ai);
        opponent.setLife(12, null);
        final String steps = storm("Dark Ritual", "Beseech the Mirror", "Lotus Petal", "Lion's Eye Diamond", "Chrome Mox");
        System.out.println("[ERROR] STORM FOUR " + steps);
        AssertJUnit.assertTrue(steps, opponent.getLife() <= 0);
    }

    @Test
    public void theOneRingDoesNotKillItsOwner() {
        final Card ring = addCard("The One Ring", ai);
        ring.setCounters(forge.game.card.CounterType.getType("BURDEN"), 4);
        fillLibrary(ai, 30);
        awake();
        ai.setLife(9, null);
        SpellAbility sa = chosen();
        AssertJUnit.assertFalse("" + sa, sa != null && ring.equals(sa.getHostCard()));
        ring.setCounters(forge.game.card.CounterType.getType("BURDEN"), 1);
        sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && ring.equals(sa.getHostCard()));
    }

    @Test
    public void bowmastersKillASmallCreature() {
        addCards("Swamp", 2, ai);
        addCard("Dragon's Rage Channeler", opponent);
        hand("Orcish Bowmasters");
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        playUntilStackClear(game);
        playUntilStackClear(game); //the triggers
        playUntilStackClear(game);
        AssertJUnit.assertEquals(gameStateToString(game), 0, countCardsWithName(game, "Dragon's Rage Channeler"));
    }

    @Test
    public void bowmastersAnswerBrainstormAndKillTogether() {
        addCards("Swamp", 2, ai);
        addCard("Trinket Mage", opponent); //2/2
        addCard("Island", opponent);
        final Card archers = hand("Orcish Bowmasters");
        awake();
        opponentCasts("Brainstorm");
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && archers.equals(sa.getHostCard()));
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        playUntilStackClear(game);
        playUntilStackClear(game); //the triggers
        playUntilStackClear(game);
        AssertJUnit.assertEquals(gameStateToString(game), 0, countCardsWithName(game, "Trinket Mage"));
    }

    private String reanimates(final String... cards) {
        plan("reanimator3");
        for (final String card : cards) {
            hand(card);
        }
        fillLibrary(ai, 45);
        awake();
        return turn();
    }

    @Test
    public void reanimatorHandTwo() {
        final String steps = reanimates("Atraxa, Grand Unifier", "Archon of Cruelty", "Reanimate", "Dark Ritual", "Cabal Therapy", "Badlands", "Raucous Theater");
        System.out.println("[ERROR] REANIMATOR TWO " + steps);
        AssertJUnit.assertEquals(steps, 1, countCardsWithName(game, "Atraxa, Grand Unifier"));
    }

    @Test
    public void reanimatorHandThree() {
        final String steps = reanimates("Faithless Looting", "Shallow Grave", "Lotus Petal", "Dark Ritual", "Griselbrand", "Badlands", "Unmask");
        System.out.println("[ERROR] REANIMATOR THREE " + steps + " own life " + ai.getLife());
        AssertJUnit.assertEquals(steps, 1, countCardsWithName(game, "Griselbrand"));
        AssertJUnit.assertEquals(steps, 6, ai.getLife());
    }

    @Test
    public void blueReanimatorTurnOne() {
        final String steps = reanimates("Careful Study", "Atraxa, Grand Unifier", "Force of Will", "Reanimate", "Lotus Petal", "Underground Sea", "Brainstorm");
        System.out.println("[ERROR] REANIMATOR BLUE " + steps);
        AssertJUnit.assertEquals(steps, 1, countCardsWithName(game, "Atraxa, Grand Unifier"));
    }

    @Test
    public void reanimatorDoesNotKillItself() {
        ai.setLife(2, null);
        addCard("Atraxa, Grand Unifier", ai);
        addCards("Swamp", 3, ai);
        buried("Archon of Cruelty");
        final String steps = reanimates("Thoughtseize", "Reanimate", "Griselbrand", "Cabal Therapy");
        System.out.println("[ERROR] REANIMATOR LOW " + steps);
        AssertJUnit.assertEquals(steps, 2, ai.getLife());
    }

    /** The AI casts a creature with its last mana, the opponent answers, and the AI plays until the stack is empty. */
    private Card castInto(final String counter, final int fetchLands, final String... library) {
        for (int i = 0; i < fetchLands; i++) {
            addCard("Polluted Delta", ai);
        }
        for (final String name : library) {
            addCardToZone(name, ai, ZoneType.Library);
        }
        final Card goyf = hand("Nethergoyf");
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        final SpellAbility own = goyf.getFirstSpellAbility();
        own.setActivatingPlayer(ai);
        own.setHostCard(game.getAction().moveToStack(goyf, own));
        game.getStack().add(own);
        final SpellAbility sa = addCardToZone(counter, opponent, ZoneType.Hand).getFirstSpellAbility();
        sa.setActivatingPlayer(opponent);
        sa.getTargets().add(own);
        sa.setHostCard(game.getAction().moveToStack(sa.getHostCard(), sa));
        game.getStack().add(sa);
        for (int i = 0; i < 10 && !game.getStack().isEmpty(); i++) {
            final SpellAbility answer = chosen();
            if (answer == null) {
                game.getStack().resolveStack();
            } else {
                AssertJUnit.assertTrue("" + answer, ComputerUtil.handlePlayingSpellAbility(ai, answer, null));
                game.getStack().resolveStack();
            }
        }
        return goyf;
    }

    @Test
    public void aFetchLandPaysForDaze() {
        castInto("Daze", 1, "Undercity Sewers", "Underground Sea", "Swamp");
        AssertJUnit.assertEquals(gameStateToString(game), 1, countCardsWithName(game, "Nethergoyf"));
        AssertJUnit.assertEquals(19, ai.getLife());
    }

    @Test
    public void threeFetchLandsPayForManaLeak() {
        castInto("Mana Leak", 3, "Underground Sea", "Swamp", "Island", "Island");
        AssertJUnit.assertEquals(gameStateToString(game), 1, countCardsWithName(game, "Nethergoyf"));
    }

    @Test
    public void aLandPaysForDaze() {
        addCard("Swamp", ai);
        castInto("Daze", 1, "Underground Sea", "Swamp");
        AssertJUnit.assertEquals(gameStateToString(game), 1, countCardsWithName(game, "Nethergoyf"));
    }

    private boolean usesTheCrypt(final PhaseType phase, final Player turn, final String... graveyard) {
        final Card crypt = addCard("Tormod's Crypt", ai);
        for (final String name : graveyard) {
            addCardToZone(name, opponent, ZoneType.Graveyard);
        }
        awake();
        game.getPhaseHandler().devModeSet(phase, turn);
        final SpellAbility sa = chosen();
        return sa != null && sa.getHostCard().equals(crypt);
    }

    @Test
    public void cryptIsNotForADeadCreature() {
        AssertJUnit.assertFalse(usesTheCrypt(PhaseType.MAIN1, ai, "Delver of Secrets", "Orcish Bowmasters", "Ponder"));
        game.getPhaseHandler().devModeSet(PhaseType.UPKEEP, opponent);
        AssertJUnit.assertNull(chosen());
    }

    @Test
    public void cryptWaitsForTheTurnOfTheOpponent() {
        AssertJUnit.assertFalse(usesTheCrypt(PhaseType.MAIN1, ai, "Hogaak, Arisen Necropolis", "Bloodghast", "Ponder"));
    }

    @Test
    public void cryptIsForHogaak() {
        AssertJUnit.assertTrue(usesTheCrypt(PhaseType.UPKEEP, opponent, "Hogaak, Arisen Necropolis", "Bloodghast", "Ponder"));
    }

    @Test
    public void cryptAnswersLifeFromTheLoam() {
        final Card crypt = addCard("Tormod's Crypt", ai);
        final Card one = addCardToZone("Wasteland", opponent, ZoneType.Graveyard), two = addCardToZone("Urza's Saga", opponent, ZoneType.Graveyard);
        awake();
        opponentCasts("Life from the Loam", one, two);
        final SpellAbility sa = chosen();
        AssertJUnit.assertNotNull(sa);
        AssertJUnit.assertEquals(crypt, sa.getHostCard());
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        playUntilStackClear(game);
        AssertJUnit.assertEquals(ZoneType.Exile, one.getGame().getCardState(one).getZone().getZoneType());
    }

    @Test
    public void theFetchLandWaitsForTheEndStep() {
        final Card fetch = addCard("Polluted Delta", ai);
        addCard("Swamp", ai);
        hand("Griselbrand");
        addCardToZone("Undercity Sewers", ai, ZoneType.Library);
        addCardToZone("Underground Sea", ai, ZoneType.Library);
        awake();
        SpellAbility sa = chosen();
        AssertJUnit.assertFalse("" + sa, sa != null && fetch.equals(sa.getHostCard()));
        game.getPhaseHandler().devModeSet(PhaseType.END_OF_TURN, opponent);
        sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && fetch.equals(sa.getHostCard()));
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        while (!game.getStack().isEmpty()) {
            game.getStack().resolveStack();
        }
        AssertJUnit.assertEquals(gameStateToString(game), 1, countCardsWithName(game, "Undercity Sewers"));
    }

    @Test
    public void theFetchLandDoesNotWaitForASpellThatNeedsIt() {
        final Card fetch = addCard("Polluted Delta", ai);
        hand("Thoughtseize");
        addCard("Island", opponent);
        addCardToZone("Force of Will", opponent, ZoneType.Hand);
        addCardToZone("Undercity Sewers", ai, ZoneType.Library);
        addCardToZone("Underground Sea", ai, ZoneType.Library);
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && fetch.equals(sa.getHostCard()));
    }

    @Test
    public void alurenKeepsForceOfWillForWhatMatters() {
        plan("aluren2");
        addCard("Tropical Island", ai);
        hand("Force of Will");
        hand("Show and Tell");
        hand("Atraxa, Grand Unifier");
        opponentCasts("Quirion Ranger");
        AssertJUnit.assertNull(chosen());
    }

    @Test
    public void alurenCastsShowAndTellFirst() {
        plan("aluren2");
        addCard("Tropical Island", ai);
        addCard("Island", ai);
        addCard("Ancient Tomb", ai);
        hand("Stock Up");
        hand("Ponder");
        final Card show = hand("Show and Tell");
        hand("Atraxa, Grand Unifier");
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && show.equals(sa.getHostCard()));
    }

    @Test
    public void cityOfTraitorsGoesIfNothingNeedsIt() {
        addCard("City of Traitors", ai);
        addCard("Ancient Tomb", ai);
        hand("Brainstorm");
        hand("Emrakul, the Aeons Torn");
        final Card land = hand("Volcanic Island");
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && land.equals(sa.getHostCard()));
    }

    private void fetches(final String result) {
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && "Flooded Strand".equals(sa.getHostCard().getName()));
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        while (!game.getStack().isEmpty()) {
            game.getStack().resolveStack();
        }
        AssertJUnit.assertEquals(gameStateToString(game), 1, countCardsWithName(game, result));
    }

    @Test
    public void theFetchLandFindsTheColorOfTheHand() {
        addCard("Ancient Tomb", ai);
        addCard("Flooded Strand", ai);
        hand("Ancient Tomb");
        hand("Boseiju, Who Endures");
        hand("Ponder");
        hand("Brainstorm");
        hand("Atraxa, Grand Unifier");
        for (final String land : new String[] {"Savannah", "Plains", "Tundra", "Tropical Island"}) {
            addCardToZone(land, ai, ZoneType.Library);
        }
        addCardToZone("Aluren", ai, ZoneType.Library);
        awake();
        ai.addMaxLandPlays(game.getNextTimestamp(), -1);
        fetches("Tropical Island");
    }

    @Test
    public void theFetchLandFindsTheSecondColor() {
        addCard("Island", ai);
        addCard("Flooded Strand", ai);
        hand("Swords to Plowshares");
        hand("Ponder");
        for (final String land : new String[] {"Island", "Plains", "Volcanic Island"}) {
            addCardToZone(land, ai, ZoneType.Library);
        }
        addCard("Grizzly Bears", opponent);
        awake();
        ai.addMaxLandPlays(game.getNextTimestamp(), -1);
        SpellAbility sa = chosen();
        for (int i = 0; i < 3 && sa != null && !sa.getHostCard().isLand(); i++) {
            sa = play(sa);
        }
        fetches("Plains");
    }

    private void selesnyaDepths() {
        for (final String c : new String[] {"Dark Depths", "Dark Depths", "Mox Diamond", "Mox Diamond", "Once Upon a Time", "Once Upon a Time", "Thespian's Stage", "Crop Rotation", "Crop Rotation", "Crop Rotation", "Elvish Reclaimer", "Elvish Reclaimer", "Knight of the Reliquary",
                "Swords to Plowshares", "Swords to Plowshares", "Green Sun's Zenith", "Green Sun's Zenith", "Savannah", "Savannah", "Windswept Heath", "Wasteland"}) {
            addCardToZone(c, ai, ZoneType.Library);
        }
    }

    @Test
    public void darkDepthsComesWithThreeCropRotations() {
        addCards("Savannah", 2, ai);
        addCard("Thespian's Stage", ai);
        final Card depths = hand("Dark Depths");
        hand("Sejiri Steppe");
        hand("Bojuka Bog");
        selesnyaDepths();
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && depths.equals(sa.getHostCard()));
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        ai.getLandsInPlay().stream().filter(c -> c.getName().equals("Dark Depths")).forEach(c -> c.setCounters(forge.game.card.CounterType.getType("ICE"), 10));
        game.AI_FLAT_MONTE_CARLO = true; //as in the app: without it the original AI leaves the Stage out
        game.AI_FLAT_MONTE_CARLO_LITE = true;
        final SpellAbility next = chosen();
        AssertJUnit.assertTrue("" + next, next != null && "Thespian's Stage".equals(next.getHostCard().getName()));
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, next, null));
        playUntilStackClear(game);
        for (int i = 0; i < 3; i++) {
            game.getAction().checkStateEffects(true); //the legend rule
            game.getTriggerHandler().runWaitingTriggers();
            game.getStack().addAllTriggeredAbilitiesToStack();
            playUntilStackClear(game);
        }
        //the Stage is a Dark Depths without ice, the real one goes to the graveyard, and the Stage is sacrificed for the token
        AssertJUnit.assertEquals(gameStateToString(game), 1, countCardsWithName(game, "Marit Lage"));
        AssertJUnit.assertTrue(ai.getCardsIn(ZoneType.Graveyard).anyMatch(c -> c.getName().equals("Dark Depths")));
    }

    @Test
    public void elvishReclaimerFindsDarkDepths() {
        plan("depths");
        addCards("Savannah", 4, ai);
        addCard("Thespian's Stage", ai);
        addCard("Elvish Reclaimer", ai);
        selesnyaDepths();
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue(sa + " " + why(ai.getCreaturesInPlay().get(0)), sa != null && "Elvish Reclaimer".equals(sa.getHostCard().getName()));
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        while (!game.getStack().isEmpty()) {
            game.getStack().resolveStack();
        }
        AssertJUnit.assertEquals(gameStateToString(game), 1, countCardsWithName(game, "Dark Depths"));
    }

    private void slams(final String... cards) {
        plan("sneakfast");
        for (final String card : cards) {
            hand(card);
        }
        fillLibrary(ai, 20);
        awake();
        final String steps = turn();
        AssertJUnit.assertEquals(steps, 1, countCardsWithName(game, "Emrakul, the Aeons Torn"));
    }

    @Test
    public void showAndTellOnTurnOne() {
        slams("Volcanic Island", "Ancient Tomb", "Lotus Petal", "Show and Tell", "Emrakul, the Aeons Torn", "Ponder");
    }

    @Test
    public void showAndTellOnTurnTwo() {
        addCard("Volcanic Island", ai);
        slams("Island", "Ancient Tomb", "Show and Tell", "Emrakul, the Aeons Torn", "Ponder");
    }

    private Card ending(final String target, final String... lands) {
        for (final String land : lands) {
            addCard(land, ai);
        }
        final Card ending = hand("Prismatic Ending");
        final Card c = addCard(target, opponent);
        awake();
        final SpellAbility sa = chosen();
        if (sa == null || !ending.equals(sa.getHostCard())) {
            return null;
        }
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        playUntilStackClear(game);
        AssertJUnit.assertEquals(gameStateToString(game), 0, countCardsWithName(game, target));
        return c;
    }

    @Test
    public void prismaticEndingForOneMana() {
        AssertJUnit.assertNotNull(ending("Ocelot Pride", "Tundra", "Island"));
    }

    @Test
    public void prismaticEndingWithTwoColors() {
        AssertJUnit.assertNotNull(ending("Orcish Bowmasters", "Tundra", "Island"));
    }

    @Test
    public void prismaticEndingNeedsTheColors() {
        AssertJUnit.assertNull(ending("Orcish Bowmasters", "Plains", "Plains", "Plains"));
    }

    @Test
    public void nethergoyfIsCast() {
        addCard("Swamp", ai);
        addCardToZone("Thoughtseize", ai, ZoneType.Graveyard);
        addCardToZone("Marsh Flats", ai, ZoneType.Graveyard);
        addCardToZone("Fatal Push", ai, ZoneType.Graveyard);
        final Card goyf = hand("Nethergoyf");
        awake();
        final String why = why(goyf), steps = turn();
        AssertJUnit.assertEquals(why + steps, 1, countCardsWithName(game, "Nethergoyf"));
    }

    @Test
    public void safekeeperSavesTheBigOne() {
        addCards("Forest", 2, ai);
        final Card keeper = addCard("Sylvan Safekeeper", ai), big = addCard("Ghalta, Primal Hunger", ai);
        awake();
        opponentCasts("Swords to Plowshares", big);
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && keeper.equals(sa.getHostCard()));
        AssertJUnit.assertEquals(big, sa.getTargetCard());
    }

    private Boolean elvesHand(final String... cards) {
        plan("mull");
        addCardToZone("Heritage Druid", ai, ZoneType.Library);
        for (final String card : cards) {
            hand(card);
        }
        return Rival.keepsHand(ai, 0);
    }

    @Test
    public void theHandThatLosesGoesBack() {
        AssertJUnit.assertEquals(Boolean.FALSE, elvesHand("Quirion Ranger", "Atraxa, Grand Unifier", "Craterhoof Behemoth", "Green Sun's Zenith", "Once Upon a Time", "Misty Rainforest", "Dryad Arbor"));
    }

    @Test
    public void theHandThatWinsIsForTheOtherRules() {
        AssertJUnit.assertFalse(Boolean.FALSE.equals(elvesHand("Gaea's Cradle", "Forest", "Llanowar Elves", "Natural Order", "Badgermole Cub", "Elvish Mystic", "Wirewood Symbiote")));
    }

    @Test
    public void allRulesTogetherAreAFile() {
        plan("all7");
        AssertJUnit.assertTrue(Rival.plays(ai));
    }

    @Test
    public void quirionRangerIsPlayedAndMakesMana() {
        final Card forest = addCard("Forest", ai), elf = addCard("Llanowar Elves", ai);
        addCard("Quirion Ranger", ai);
        hand("Elvish Mystic");
        hand("Natural Order");
        awake();
        forest.setTapped(true);
        elf.setTapped(true);
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && "Quirion Ranger".equals(sa.getHostCard().getName()));
        AssertJUnit.assertEquals(elf, sa.getTargetCard());
    }

    private String therapy() {
        addCard("Swamp", ai);
        final Card therapy = hand("Cabal Therapy");
        for (final String card : new String[] {"Show and Tell", "Brainstorm", "Ponder"}) {
            addCardToZone(card, opponent, ZoneType.Hand);
        }
        awake();
        final SpellAbility sa = therapy.getFirstSpellAbility();
        sa.setActivatingPlayer(ai);
        sa.getSubAbility().getTargets().add(opponent);
        return Rival.names(ai, sa);
    }

    @Test
    public void cabalTherapyDoesNotLookIntoTheLibrary() {
        addCardToZone("Emrakul, the Aeons Torn", opponent, ZoneType.Library);
        AssertJUnit.assertEquals("Force of Will", therapy());
    }

    @Test
    public void cabalTherapyKnowsTheDeckThatIsShown() {
        if (forge.deck.MetaDeckPack.getArchetypeCards().isEmpty()) {
            throw new org.testng.SkipException("needs meta-decks.zip");
        }
        for (final String card : new String[] {"Volcanic Island", "Ancient Tomb", "Stock Up", "Atraxa, Grand Unifier", "Lotus Petal", "Emrakul, the Aeons Torn"}) {
            addCardToZone(card, opponent, ZoneType.Graveyard);
        }
        final String name = therapy();
        AssertJUnit.assertTrue(name, "Sneak Attack".equals(name) || "Show and Tell".equals(name) || "Omniscience".equals(name));
    }

    @Test
    public void theEngineDiesFirst() {
        plan("early");
        addCards("Tundra", 2, ai);
        final Card pride = addCard("Ocelot Pride", opponent);
        final Card swords = hand("Swords to Plowshares");
        hand("Quantum Riddler");
        hand("Ponder");
        fillLibrary(ai, 20);
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && swords.equals(sa.getHostCard()));
        AssertJUnit.assertEquals(pride, sa.getTargetCard());
    }

    @Test
    public void theBoltDoesNotGoToWhatItCannotKill() {
        plan("early");
        addCards("Volcanic Island", 2, ai);
        final Card frog = addCard("Voice of Victory", opponent);
        frog.addPTBoost(3, 3, game.getNextTimestamp(), 0);
        hand("Lightning Bolt");
        fillLibrary(ai, 20);
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertFalse("" + sa, sa != null && frog.equals(sa.getTargetCard()));
    }

    @Test
    public void cephalidIllusionistTurnsTheLibraryOver() {
        plan("early");
        addCard("Tundra", ai);
        addCard("Nomads en-Kor", ai);
        addCard("Cephalid Illusionist", ai);
        for (int i = 0; i < 24; i++) {
            addCardToZone(i == 0 ? "Thassa's Oracle" : i == 1 ? "Dread Return" : i < 5 ? "Narcomoeba" : "Island", ai, ZoneType.Library);
        }
        awake();
        final String steps = turn();
        AssertJUnit.assertTrue(steps + " library " + ai.getCardsIn(ZoneType.Library).size(), game.isGameOver() || ai.getCardsIn(ZoneType.Library).size() <= 3 && countCardsWithName(game, "Thassa's Oracle") > 0);
    }

    @Test
    public void flusterstormAsksForEachSpell() {
        addCard("Island", ai);
        final Card fluster = hand("Flusterstorm");
        addCard("Swamp", opponent);
        awake();
        opponentCasts("Reanimate", addCardToZone("Griselbrand", opponent, ZoneType.Graveyard));
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && fluster.equals(sa.getHostCard()));
    }

    @Test
    public void cityOfTraitorsGoesUnderASphere() {
        addCard("City of Traitors", ai);
        addCard("Tropical Island", ai);
        addCard("Sphere of Resistance", opponent);
        hand("Stock Up");
        final Card island = hand("Island");
        fillLibrary(ai, 10);
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && island.equals(sa.getHostCard()));
    }

    @Test
    public void mazeOfIthStopsTheBigOne() {
        plan("lands3");
        landsLibrary();
        addCards("Forest", 2, ai);
        addCard("Ghalta, Primal Hunger", opponent);
        hand("Urza's Saga");
        final Card maze = hand("Maze of Ith");
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && maze.equals(sa.getHostCard()));
    }

    @Test
    public void cropRotationFindsTheOtherHalf() {
        plan("lands3");
        landsLibrary();
        addCards("Forest", 3, ai);
        addCard("Thespian's Stage", ai);
        final Card crop = hand("Crop Rotation");
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && crop.equals(sa.getHostCard()));
    }

    private void landsLibrary() {
        for (final String c : new String[] {"Life from the Loam", "Life from the Loam", "Exploration", "Mox Diamond", "Thespian's Stage", "Dark Depths", "Wasteland", "Ghost Quarter", "Boseiju, Who Endures",
                "Yavimaya, Cradle of Growth", "Malevolent Rumble", "Sphere of Resistance", "The Tabernacle at Pendrell Vale", "Carnivorous Cultivator"}) {
            addCardToZone(c, ai, ZoneType.Library);
        }
    }

    @Test
    public void cityOfTraitorsWaitsUntilItCastsSomething() {
        addCard("Tropical Island", ai);
        hand("City of Traitors");
        final Card island = hand("Island");
        hand("Atraxa, Grand Unifier");
        fillLibrary(ai, 10);
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && island.equals(sa.getHostCard()));
    }

    @Test
    public void cityOfTraitorsForStockUp() {
        addCard("Tropical Island", ai);
        final Card city = hand("City of Traitors");
        hand("Island");
        hand("Stock Up");
        fillLibrary(ai, 10);
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && city.equals(sa.getHostCard()));
    }

    @Test
    public void wastelandForTheTemple() {
        plan("all7");
        addCard("Tundra", ai);
        final Card waste = hand("Wasteland");
        hand("Island");
        addCard("Eldrazi Temple", opponent);
        fillLibrary(ai, 10);
        awake();
        SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && waste.equals(sa.getHostCard()));
        AssertJUnit.assertTrue(((PlayerControllerAi) ai.getController()).playChosenSpellAbility(sa));
        sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && "Wasteland".equals(sa.getHostCard().getName()) && "Eldrazi Temple".equals(sa.getTargetCard().getName()));
    }

    @Test
    public void unholyHeatForTheLinebreaker() {
        plan("all7");
        addCards("Volcanic Island", 3, ai);
        final Card heat = hand("Unholy Heat");
        hand("Force of Will");
        for (final String c : new String[] {"Lightning Bolt", "Mishra's Bauble", "Dragon's Rage Channeler", "Scalding Tarn"}) {
            addCardToZone(c, ai, ZoneType.Graveyard);
        }
        final Card breaker = addCard("Eldrazi Linebreaker", opponent);
        fillLibrary(ai, 10);
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && heat.equals(sa.getHostCard()));
        AssertJUnit.assertEquals(breaker, sa.getTargetCard());
    }

    /** Both players can have the creature that the rule names. */
    @Test
    public void removalNeverHitsTheOwnCreature() {
        plan("all7");
        addCard("Plains", ai);
        final Card swords = hand("Swords to Plowshares");
        addCard("Tamiyo, Inquisitive Student", ai);
        addCard("Phelia, Exuberant Shepherd", ai);
        addCard("It That Heralds the End", opponent);
        final Card seer = addCard("Thought-Knot Seer", opponent);
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && swords.equals(sa.getHostCard()));
        AssertJUnit.assertEquals(seer, sa.getTargetCard());
    }

    @Test
    public void wastelandNeverHitsTheOwnLand() {
        plan("all7");
        addCard("Ancient Tomb", ai);
        addCard("Island", ai);
        final Card wasteland = addCard("Wasteland", ai);
        final Card temple = addCard("Eldrazi Temple", opponent);
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && wasteland.equals(sa.getHostCard()));
        AssertJUnit.assertEquals(temple, sa.getTargetCard());
    }

    /** The own creature is worth less than the game. */
    @Test
    public void swordsOnTheOwnCreatureAgainstLethalBurn() {
        addCard("Plains", ai);
        final Card swords = hand("Swords to Plowshares");
        final Card own = addCard("Grizzly Bears", ai);
        addCard("Serra Angel", ai);
        addCard("Hill Giant", opponent);
        awake();
        ai.setLife(3, null);
        opponentCasts("Lightning Bolt", ai);
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && swords.equals(sa.getHostCard()));
        AssertJUnit.assertEquals(own, sa.getTargetCard());
        play(sa);
        AssertJUnit.assertFalse(game.isGameOver());
    }

    @Test
    public void swordsStaysWhenTheBurnDoesNotKill() {
        addCard("Plains", ai);
        hand("Swords to Plowshares");
        final Card own = addCard("Grizzly Bears", ai);
        awake();
        ai.setLife(4, null);
        opponentCasts("Lightning Bolt", ai);
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa == null || !own.equals(sa.getTargetCard()));
    }

    private void attackedBy(final Card... attackers) {
        awake();
        final forge.game.combat.Combat combat = new forge.game.combat.Combat(opponent);
        for (final Card c : attackers) {
            combat.addAttacker(c, ai);
        }
        game.getPhaseHandler().devModeSet(PhaseType.COMBAT_DECLARE_BLOCKERS, opponent);
        game.getPhaseHandler().setCombat(combat);
    }

    @Test
    public void swordsOnTheOwnCreatureAgainstALethalAttack() {
        addCard("Plains", ai);
        final Card swords = hand("Swords to Plowshares");
        final Card own = addCard("Colossal Dreadmaw", ai);
        own.setTapped(true);
        ai.setLife(4, null);
        attackedBy(addCard("Serra Angel", opponent), addCard("Serra Angel", opponent));
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && swords.equals(sa.getHostCard()));
        AssertJUnit.assertEquals(own, sa.getTargetCard());
    }

    @Test
    public void swordsOnTheAttackerWhenThatIsEnough() {
        addCard("Plains", ai);
        final Card swords = hand("Swords to Plowshares");
        final Card own = addCard("Colossal Dreadmaw", ai);
        own.setTapped(true);
        ai.setLife(4, null);
        final Card angel = addCard("Serra Angel", opponent);
        attackedBy(angel);
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && swords.equals(sa.getHostCard()));
        AssertJUnit.assertEquals(angel, sa.getTargetCard());
    }

    private Card pheliaTakes() {
        final Card phelia = addCard("Phelia, Exuberant Shepherd", ai);
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.COMBAT_DECLARE_ATTACKERS, ai);
        final forge.game.combat.Combat combat = new forge.game.combat.Combat(ai);
        combat.addAttacker(phelia, opponent);
        game.getPhaseHandler().setCombat(combat);
        final SpellAbility sa = phelia.getTriggers().get(0).ensureAbility();
        sa.setActivatingPlayer(ai);
        AssertJUnit.assertTrue(((PlayerControllerAi) ai.getController()).getAi().doTrigger(sa, true));
        return sa.getTargetCard();
    }

    @Test
    public void pheliaTurnsOffChalice() {
        final Card chalice = addCard("Chalice of the Void", opponent);
        chalice.setCounters(forge.game.card.CounterEnumType.CHARGE, 1);
        addCard("Thought-Knot Seer", opponent);
        AssertJUnit.assertEquals(chalice, pheliaTakes());
    }

    @Test
    public void pheliaDrawsWithQuantumRiddler() {
        final Card riddler = addCard("Quantum Riddler", ai);
        addCard("Thought-Knot Seer", opponent);
        AssertJUnit.assertEquals(riddler, pheliaTakes());
    }

    @Test
    public void pheliaDoesNotRepeatThoughtKnotSeer() {
        addCard("Thought-Knot Seer", opponent);
        AssertJUnit.assertNull(pheliaTakes());
    }

    private void chalice(final int counters) {
        addCard("Chalice of the Void", opponent).setCounters(forge.game.card.CounterEnumType.CHARGE, counters);
    }

    @Test
    public void noSpellIntoChalice() {
        plan("all7");
        addCards("Tundra", 3, ai);
        for (final String c : new String[] {"Swords to Plowshares", "Brainstorm", "Ponder"}) {
            hand(c);
        }
        for (int i = 0; i < 10; i++) {
            addCardToZone("Island", ai, ZoneType.Library);
        }
        addCard("It That Heralds the End", opponent);
        chalice(1);
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa == null || !sa.isSpell());
    }

    @Test
    public void swordsWithChaliceOnTwo() {
        plan("all7");
        addCards("Tundra", 2, ai);
        final Card swords = hand("Swords to Plowshares");
        addCard("It That Heralds the End", opponent);
        chalice(2);
        awake();
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && swords.equals(sa.getHostCard()));
    }

    private SpellAbility stifleAgainstTrigger(final String name, final int number, final GameObject target) {
        addCards("Island", 2, ai);
        hand("Stifle");
        hand("Quantum Riddler");
        final Card source = addCard(name, opponent);
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, opponent);
        final forge.game.trigger.Trigger trigger = source.getTriggers().get(number);
        final SpellAbility sa = trigger.ensureAbility();
        sa.setActivatingPlayer(opponent);
        sa.getTargets().add(target);
        game.getStack().add(new forge.game.trigger.WrappedAbility(trigger, sa, opponent));
        return chosen();
    }

    @Test
    public void stifleStopsDevourerOfDestiny() {
        final SpellAbility sa = stifleAgainstTrigger("Devourer of Destiny", 0, addCard("Tamiyo, Inquisitive Student", ai));
        AssertJUnit.assertTrue("" + sa, sa != null && sa.getHostCard().getName().equals("Stifle"));
    }

    @Test
    public void stifleStopsThoughtKnotSeer() {
        final SpellAbility sa = stifleAgainstTrigger("Thought-Knot Seer", 0, ai);
        AssertJUnit.assertTrue("" + sa, sa != null && sa.getHostCard().getName().equals("Stifle"));
    }

    private boolean pheliaAttacks() {
        final Card phelia = addCard("Phelia, Exuberant Shepherd", ai);
        addCard("Hill Giant", opponent);
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.COMBAT_DECLARE_ATTACKERS, ai);
        final forge.game.combat.Combat combat = new forge.game.combat.Combat(ai);
        ((PlayerControllerAi) ai.getController()).getAi().declareAttackers(ai, combat);
        return combat.isAttacking(phelia);
    }

    @Test
    public void pheliaAttacksIntoABlockerToUnlockChalice() {
        hand("Swords to Plowshares");
        chalice(1);
        AssertJUnit.assertTrue(pheliaAttacks());
    }

    @Test
    public void pheliaStaysAtHomeWithoutAReason() {
        hand("Quantum Riddler");
        chalice(1);
        ai.setLife(3, null);
        AssertJUnit.assertFalse(pheliaAttacks());
    }

    @Test
    public void enoughManaKeepsQuantumRiddler() {
        addCards("Island", 5, ai);
        final Card riddler = hand("Quantum Riddler");
        for (int i = 0; i < 5; i++) {
            addCardToZone("Island", ai, ZoneType.Library);
        }
        addCard("Hill Giant", opponent);
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        final SpellAbility sa = chosen();
        if (sa == null) { AssertJUnit.fail(why(riddler)); }
        AssertJUnit.assertTrue("" + sa, sa != null && riddler.equals(sa.getHostCard()) && !sa.isWarp());
    }

    @Test
    public void theRulesFileCanChangeTheProfile() {
        final AiController brains = ((PlayerControllerAi) ai.getController()).getAi();
        final int danger = brains.getIntProperty(AiProps.AI_IN_DANGER_THRESHOLD);
        final boolean trades = brains.getBoolProperty(AiProps.RANDOMLY_TRADE_EVEN_WHEN_HAVE_LESS_CREATS);
        AssertJUnit.assertTrue(forge.ai.rival.Brain.use(List.of("brain 1 test", "number ai.AI_IN_DANGER_THRESHOLD " + (danger + 5),
                "number ai.RANDOMLY_TRADE_EVEN_WHEN_HAVE_LESS_CREATS " + (trades ? 0 : 1), "end")));
        AssertJUnit.assertEquals(danger + 5, brains.getIntProperty(AiProps.AI_IN_DANGER_THRESHOLD));
        AssertJUnit.assertEquals(!trades, brains.getBoolProperty(AiProps.RANDOMLY_TRADE_EVEN_WHEN_HAVE_LESS_CREATS));
    }

    @Test
    public void theCompanionWaits() {
        addCards("Plains", 3, ai);
        final Card mystic = hand("Stoneforge Mystic");
        final Card yorion = addCardToZone("Yorion, Sky Nomad", ai, ZoneType.Command);
        ai.getZone(ZoneType.Command).add(Player.createCompanionEffect(yorion));
        addCardToZone("Batterskull", ai, ZoneType.Library);
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        SpellAbility sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && mystic.equals(sa.getHostCard()));
        ai.getZone(ZoneType.Hand).remove(mystic);
        sa = chosen();
        AssertJUnit.assertTrue("" + sa, sa != null && yorion.equals(sa.getHostCard()));
    }

    /** What each mode of a modal spell says. */
    private String modes(final Card c) {
        final StringBuilder text = new StringBuilder();
        for (final SpellAbility sa : c.getSpellAbilities()) {
            sa.setActivatingPlayer(ai);
            text.append("MODES ").append(sa.getApi()).append(" play=").append(sa.canPlay()).append(" pay=").append(ComputerUtilCost.canPayCost(sa, ai, false))
                    .append(" ai=").append(((PlayerControllerAi) ai.getController()).getAi().canPlaySa(sa)).append(": ");
            for (final forge.game.spellability.AbilitySub sub : forge.game.ability.effects.CharmEffect.makePossibleOptions(sa)) {
                sub.setActivatingPlayer(ai);
                text.append(sub.getApi()).append(" ").append(SpellApiToAi.Converter.get(sub).canPlayWithSubs(ai, sub)).append(" targets=").append(sub.getTargets())
                        .append(" met=").append(sub.metConditions()).append("; ");
            }
        }
        return text.toString();
    }

    private void blastCounters(final String blast, final String land, final String spell) {
        addCards(land, 2, ai);
        addCards("Mountain", 2, opponent);
        final Card c = hand(blast);
        awake();
        opponentCasts(spell);
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue(blast + " " + spell + " " + sa + " " + modes(c), sa != null && c.equals(sa.getHostCard()));
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        playUntilStackClear(game);
        AssertJUnit.assertEquals(gameStateToString(game), 1, countCardsWithName(game, spell, ZoneType.Graveyard));
    }

    @Test
    public void hydroblastCountersARedSpell() {
        blastCounters("Hydroblast", "Island", "Fury");
    }

    @Test
    public void pyroblastCountersABlueSpell() {
        blastCounters("Pyroblast", "Mountain", "Jace, the Mind Sculptor");
    }

    @Test
    public void redElementalBlastCountersABlueSpell() {
        blastCounters("Red Elemental Blast", "Mountain", "Jace, the Mind Sculptor");
    }

    private void blastDestroys(final String blast, final String land, final String permanent) {
        addCards(land, 2, ai);
        addCard(permanent, opponent);
        final Card c = hand(blast);
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue(blast + " " + permanent + " " + sa + " " + modes(c), sa != null && c.equals(sa.getHostCard()));
    }

    @Test
    public void hydroblastDestroysARedCreature() {
        blastDestroys("Hydroblast", "Island", "Fury");
    }

    @Test
    public void pyroblastDestroysABlueCreature() {
        blastDestroys("Pyroblast", "Mountain", "Murktide Regent");
    }

    @Test
    public void redElementalBlastDestroysABlueCreature() {
        blastDestroys("Red Elemental Blast", "Mountain", "Murktide Regent");
    }

    private SpellAbility deadCard(final String name, final String land, final String... theirs) {
        addCards(land, 4, ai);
        for (final String s : theirs) { addCard(s, opponent); }
        final Card c = hand(name);
        for (int i = 0; i < 20; i++) { addCardToZone(land, ai, ZoneType.Library); addCardToZone("Island", opponent, ZoneType.Library); }
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        final SpellAbility sa = chosen();
        AssertJUnit.assertTrue("DEAD " + name + ": " + sa + " " + why(c).split("\n")[0], sa != null && c.equals(sa.getHostCard()));
        return sa;
    }

    @Test public void nullRodIsCast() { deadCard("Null Rod", "Island", "Mox Opal", "Grim Monolith", "Mystic Forge"); }
    @Test public void carpetOfFlowersIsCast() { AssertJUnit.assertTrue(forge.ai.rival.Brain.use(brain("rule do +22 card=Carpet of Flowers; from=Hand; !ihave=Carpet of Flowers; count them battlefield @Island>=1"))); deadCard("Carpet of Flowers", "Forest", "Island", "Island", "Underground Sea"); }
    @Test public void forceOfVigorIsCast() { deadCard("Force of Vigor", "Forest", "Mox Opal", "Grim Monolith", "Mystic Forge"); }
    @Test public void restInPeaceIsCast() { deadCard("Rest in Peace", "Plains", "Hogaak, Arisen Necropolis"); }
    @Test public void omniscienceIsCast() { addCards("Island", 8, ai); hand("Emrakul, the Aeons Torn"); deadCard("Omniscience", "Island", "Island"); }

    @Test
    public void carpetOfFlowersPays() {
        addCard("Carpet of Flowers", ai);
        addCards("Forest", 1, ai);
        addCards("Island", 3, opponent);
        hand("Giant Spider");
        for (int i = 0; i < 5; i++) { addCardToZone("Forest", ai, ZoneType.Library); }
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.DRAW, ai);
        playUntilPhase(game, PhaseType.END_OF_TURN);
        AssertJUnit.assertEquals("CARPET " + gameStateToString(game), 1, countCardsWithName(game, "Giant Spider"));
    }

    @Test
    public void mindbreakTrapExilesTheStormSpell() {
        AssertJUnit.assertTrue(forge.ai.rival.Brain.use(brain("rule trap +1 storm>=3")));
        addCards("Island", 1, ai);
        final Card trap = hand("Mindbreak Trap");
        awake();
        opponentCasts("Lotus Petal");
        opponentCasts("Dark Ritual");
        opponentCasts("Dark Ritual");
        opponentCasts("Ad Nauseam");
        final List<SpellAbility> plays = ai.getController().chooseSpellAbilityToPlay();
        final SpellAbility sa = plays == null || plays.isEmpty() ? null : plays.get(0);
        AssertJUnit.assertTrue("DEAD Mindbreak Trap: " + sa + " " + why(trap).split("\n")[0], sa != null && trap.equals(sa.getHostCard()));
    }

    private SpellAbility plays() {
        final List<SpellAbility> plays = ai.getController().chooseSpellAbilityToPlay();
        return plays == null || plays.isEmpty() ? null : plays.get(0);
    }

    private void library() {
        for (int i = 0; i < 10; i++) { addCardToZone("Forest", ai, ZoneType.Library); addCardToZone("Island", opponent, ZoneType.Library); }
    }

    @Test
    public void anElfBlocksAndTheSymbioteTakesItBack() {
        addCard("Wirewood Symbiote", ai);
        addCard("Llanowar Elves", ai);
        addCard("Craw Wurm", opponent);
        library();
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, opponent);
        playUntilPhase(game, PhaseType.END_OF_TURN);
        AssertJUnit.assertEquals("ABILITY " + gameStateToString(game), 20, ai.getLife());
        AssertJUnit.assertEquals("ABILITY " + gameStateToString(game), 1, ai.getCardsIn(ZoneType.Hand).size());
    }

    @Test
    public void theSymbioteSavesAnElf() {
        addCard("Wirewood Symbiote", ai);
        final Card elf = addCard("Formidable Speaker", ai);
        addCard("Swamp", opponent);
        awake();
        opponentCasts("Murder", elf);
        final SpellAbility sa = plays();
        AssertJUnit.assertTrue("ABILITY " + sa, sa != null && "Wirewood Symbiote".equals(sa.getHostCard().getName()));
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        AssertJUnit.assertTrue("ABILITY " + gameStateToString(game), ai.getCardsIn(ZoneType.Hand).anyMatch(c -> c.getName().equals("Formidable Speaker")));
    }

    @Test
    public void theSymbioteMakesMana() {
        addCard("Wirewood Symbiote", ai);
        addCard("Badgermole Cub", ai);
        final Card a = addCard("Llanowar Elves", ai), b = addCard("Elvish Mystic", ai);
        addCard("Forest", ai);
        addCard("Forest", ai);
        hand("Natural Order");
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        a.setTapped(true);
        b.setTapped(true);
        final SpellAbility sa = plays();
        AssertJUnit.assertTrue("ABILITY " + sa, sa != null && "Wirewood Symbiote".equals(sa.getHostCard().getName()));
    }

    @Test
    public void theShepherdWins() {
        addCard("Allosaurus Shepherd", ai);
        addCards("Llanowar Elves", 4, ai);
        addCard("Gaea's Cradle", ai);
        addCards("Forest", 1, ai);
        addCard("Grizzly Bears", opponent);
        opponent.setLife(20, null);
        library();
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.UPKEEP, ai);
        playUntilPhase(game, PhaseType.END_OF_TURN);
        AssertJUnit.assertTrue("ABILITY life " + opponent.getLife() + " turn " + game.getPhaseHandler().getPlayerTurn(), game.isGameOver() || opponent.getLife() <= 0);
    }

    @Test
    public void theVoidwalkerTakesAndCasts() {
        addCard("Dauthi Voidwalker", ai);
        addCards("Swamp", 1, ai);
        final Card fat = addCardToZone("Griselbrand", opponent, ZoneType.Exile), small = addCardToZone("Grizzly Bears", opponent, ZoneType.Exile);
        fat.addCounterInternal(forge.game.card.CounterType.getType("VOID"), 1, null, false, null, null);
        small.addCounterInternal(forge.game.card.CounterType.getType("VOID"), 1, null, false, null, null);
        library();
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.UPKEEP, ai);
        playUntilPhase(game, PhaseType.END_OF_TURN);
        AssertJUnit.assertTrue("VOID " + llog() + gameStateToString(game), ai.getCreaturesInPlay().anyMatch(c -> c.getName().equals("Griselbrand")));
    }

    private void sabertoothLoop(final String big, final String elf, final String finisher, final ZoneType zone) {
        addCard("Temur Sabertooth", ai);
        addCard("Wirewood Symbiote", ai);
        addCard(big, ai);
        addCards(elf, 1, ai);
        addCards("Llanowar Elves", 3, ai);
        addCards("Grizzly Bears", 2, opponent);
        addCardToZone(finisher, ai, zone);
        if (zone == ZoneType.Library) { addCard("Formidable Speaker", ai); hand("Forest"); }
        library();
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.UPKEEP, ai);
        playUntilPhase(game, PhaseType.END_OF_TURN);
        final StringBuilder log = new StringBuilder();
        game.getGameLog().getLogEntries(null).stream().limit(400).forEach(e -> log.insert(0, "LL " + e.message() + "\n"));
        AssertJUnit.assertTrue(log + "LOOP life " + opponent.getLife() + " turn " + game.getPhaseHandler().getPlayerTurn() + " hand " + ai.getCardsIn(ZoneType.Hand) + " play " + ai.getCardsIn(ZoneType.Battlefield),
                game.isGameOver() || opponent.getLife() <= 0);
    }

    @Test
    public void theSabertoothLoopCastsCraterhoof() {
        sabertoothLoop("Priest of Titania", "Elvish Mystic", "Craterhoof Behemoth", ZoneType.Hand);
    }

    @Test
    public void theSabertoothLoopFindsCraterhoof() {
        sabertoothLoop("Priest of Titania", "Elvish Mystic", "Craterhoof Behemoth", ZoneType.Library);
    }

    @Test
    public void theCubWakesTheCradle() {
        addCard("Gaea's Cradle", ai);
        addCards("Forest", 2, ai);
        hand("Badgermole Cub");
        library();
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.UPKEEP, ai);
        playUntilPhase(game, PhaseType.END_OF_TURN);
        AssertJUnit.assertTrue("LOOP " + ai.getCreaturesInPlay(), ai.getCreaturesInPlay().anyMatch(c -> c.getName().equals("Gaea's Cradle")));
    }

    @Test
    public void noLoopWithoutAWin() {
        addCard("Temur Sabertooth", ai);
        addCard("Wirewood Symbiote", ai);
        addCard("Priest of Titania", ai);
        addCards("Llanowar Elves", 4, ai);
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        final SpellAbility sa = plays();
        AssertJUnit.assertTrue("LOOP " + sa, sa == null || !sa.isManaAbility());
    }

    @Test
    public void theSpeakerFindsACreatureForASmallCard() {
        addCards("Forest", 4, ai);
        hand("Formidable Speaker");
        hand("Natural Order");
        hand("Llanowar Elves");
        addCardToZone("Craterhoof Behemoth", ai, ZoneType.Library);
        addCardToZone("Badgermole Cub", ai, ZoneType.Library);
        library();
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        playUntilPhase(game, PhaseType.END_OF_TURN);
        AssertJUnit.assertTrue("LOOP " + ai.getCardsIn(ZoneType.Hand) + ai.getCardsIn(ZoneType.Graveyard) + ai.getCreaturesInPlay(),
                ai.getCardsIn(ZoneType.Hand).anyMatch(c -> c.getName().equals("Natural Order")) && ai.getCardsIn(ZoneType.Hand).anyMatch(c -> c.getName().equals("Badgermole Cub")));
    }

    private Card voided(final String name) {
        final Card c = addCardToZone(name, opponent, ZoneType.Exile);
        c.addCounterInternal(forge.game.card.CounterType.getType("VOID"), 1, null, false, null, null);
        return c;
    }

    private boolean voidwalkerWalks() {
        library();
        awake();
        game.getPhaseHandler().devModeSet(PhaseType.UPKEEP, ai);
        playUntilPhase(game, PhaseType.END_OF_TURN);
        return countCardsWithName(game, "Dauthi Voidwalker") + 1 == walkers;
    }

    private int walkers;

    @Test
    public void theVoidwalkerTakesARemovalSpell() {
        walkers = 1;
        addCard("Dauthi Voidwalker", ai);
        addCard("Murktide Regent", opponent).setCounters(forge.game.card.CounterEnumType.P1P1, 4);
        voided("Swords to Plowshares");
        { final boolean walks = voidwalkerWalks(); AssertJUnit.assertTrue("VOID " + ai.getCardsIn(ZoneType.Battlefield) + opponent.getCardsIn(ZoneType.Exile), walks); }
        AssertJUnit.assertEquals("VOID " + opponent.getCreaturesInPlay(), 0, opponent.getCreaturesInPlay().size());
    }

    @Test
    public void theVoidwalkerStaysForSmallCards() {
        walkers = 1;
        addCard("Dauthi Voidwalker", ai);
        voided("Ponder");
        voided("Dark Ritual");
        voided("Doomsday");
        voided("Lotus Petal");
        voided("Llanowar Elves");
        AssertJUnit.assertFalse("VOID", voidwalkerWalks());
    }

    @Test
    public void oneOfTwoVoidwalkersIsCheaper() {
        walkers = 2;
        addCard("Dauthi Voidwalker", ai);
        addCard("Dauthi Voidwalker", ai);
        voided("Orcish Bowmasters");
        voided("Ancestral Recall");
        { final boolean walks = voidwalkerWalks(); AssertJUnit.assertTrue("VOID " + llog() + ai.getCardsIn(ZoneType.Battlefield) + opponent.getCardsIn(ZoneType.Exile), walks); }
    }

    private String llog() {
        final StringBuilder log = new StringBuilder();
        game.getGameLog().getLogEntries(null).stream().limit(60).forEach(e -> log.insert(0, "LL " + e.message() + "\n"));
        return log.toString();
    }
}
