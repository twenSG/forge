package forge.localinstance.achievements;

import java.io.File;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import javax.xml.parsers.DocumentBuilderFactory;

import org.testng.AssertJUnit;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;
import org.w3c.dom.Element;

import forge.ai.AITest;
import forge.ai.rival.Lessons;
import forge.game.GameType;
import forge.item.PaperCard;
import forge.model.FModel;

/** The text that takes the lessons of Rival and the achievements to another device. */
public class SaveCodeTest extends AITest {
    private final Map<Achievement, Integer> before = new HashMap<>();
    private File phone, computer;

    @BeforeMethod
    public void start() throws Exception {
        initAndCreateGame(); //loads the cards
        phone = File.createTempFile("phone", ".txt");
        computer = File.createTempFile("computer", ".txt");
        phone.delete();
        computer.delete();
        Lessons.keepIn(phone);
        for (final AchievementCollection c : SaveCode.collections()) {
            for (final Achievement a : c) {
                before.put(a, a.getBest());
            }
        }
    }

    @AfterMethod
    public void end() throws Exception {
        for (final Map.Entry<Achievement, Integer> e : before.entrySet()) {
            set(e.getKey(), e.getValue());
        }
        for (final AchievementCollection c : SaveCode.collections()) {
            c.save();
        }
        Lessons.keepIn(null);
        phone.delete();
        computer.delete();
    }

    private static void set(final Achievement a, final int best) throws Exception {
        final Element el = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument().createElement("a");
        a.saveToXml(el);
        el.setAttribute("best", String.valueOf(best));
        a.loadFromXml(el);
    }

    private static Achievement find(final GameType type, final String key) {
        for (final Achievement a : FModel.getAchievements(type)) {
            if (a.getKey().equals(key)) {
                return a;
            }
        }
        throw new AssertionError(key);
    }

    private static void learned(final int cards) {
        final List<PaperCard> all = new ArrayList<>(FModel.getMagicDb().getCommonCards().getUniqueCards());
        final Random random = new Random(5);
        final Map<String, int[]> lessons = new HashMap<>();
        while (lessons.size() < cards) {
            final int value = random.nextInt(24) - 8;
            lessons.put(all.get(random.nextInt(all.size())).getRules().getMainPart().getName(), new int[] {value == 0 ? 3 : value, 1 + random.nextInt(20)});
        }
        Lessons.take(lessons, 30, 25);
    }

    @Test
    public void lessonsGoToTheOtherDevice() {
        learned(200);
        final Map<String, int[]> given = Lessons.give();
        final String code = SaveCode.make();
        System.out.println("SAVE CODE 200 cards: " + code.length() + " characters: " + code);
        AssertJUnit.assertTrue("" + code.length(), code.length() < 1100);

        Lessons.keepIn(computer);
        AssertJUnit.assertTrue(Lessons.give().isEmpty());
        final SaveCode.Result result = SaveCode.read("My save:\n" + code.substring(0, 60) + "\r\n " + code.substring(60) + " bye");
        AssertJUnit.assertNotNull(result);
        AssertJUnit.assertTrue("" + result.cards, result.cards >= 195); //some numbers fit two cards
        AssertJUnit.assertEquals(30, Lessons.getPlayerWins());
        AssertJUnit.assertEquals(25, Lessons.getRivalWins());
        for (final Map.Entry<String, int[]> e : Lessons.give().entrySet()) {
            AssertJUnit.assertEquals(e.getKey(), given.get(e.getKey())[0], e.getValue()[0]);
            AssertJUnit.assertEquals(e.getKey(), given.get(e.getKey())[1], e.getValue()[1]);
        }
        AssertJUnit.assertEquals(0, SaveCode.read(code).cards); //twice changes nothing
        Lessons.keepIn(computer); //reads the file again
        AssertJUnit.assertEquals(result.cards, Lessons.give().size());
    }

    @Test
    public void moreGamesWin() {
        Lessons.take(Map.of("Brainstorm", new int[] {5, 10}, "Ponder", new int[] {-3, 2}), 1, 0);
        final String code = SaveCode.make();
        Lessons.keepIn(computer);
        Lessons.take(Map.of("Brainstorm", new int[] {2, 11}, "Ponder", new int[] {4, 1}), 5, 5);
        AssertJUnit.assertEquals(1, SaveCode.read(code).cards);
        AssertJUnit.assertEquals(2, Lessons.give().get("Brainstorm")[0]);
        AssertJUnit.assertEquals(-3, Lessons.give().get("Ponder")[0]);
        AssertJUnit.assertEquals(5, Lessons.getRivalWins());
    }

    @Test
    public void damagedCodesChangeNothing() {
        learned(40);
        final String code = SaveCode.make();
        Lessons.keepIn(computer);
        final Random random = new Random(1);
        for (int i = 0; i < 300; i++) {
            final int at = 7 + random.nextInt(code.length() - 8);
            final char c = code.charAt(at) == 'a' ? 'b' : 'a';
            AssertJUnit.assertNull(SaveCode.read(code.substring(0, at) + c + code.substring(at + 1)));
            AssertJUnit.assertNull(SaveCode.read(code.substring(0, at) + code.substring(at + 1)));
            AssertJUnit.assertNull(SaveCode.read(code.substring(0, at)));
        }
        for (final String text : new String[] {null, "", "Brainstorm", "Rival1()", "Rival1(0000000000)", "Rival1(zzzzzzzzzz)"}) {
            AssertJUnit.assertNull(text, SaveCode.read(text));
        }
        AssertJUnit.assertTrue(Lessons.give().isEmpty());
    }

    @Test
    public void betterAchievementsStay() throws Exception {
        final Achievement wins = find(GameType.Constructed, "TotalGameWins"), fast = find(GameType.Constructed, "NeedForSpeed"),
                damage = find(GameType.Draft, "Overkill"), streak = find(GameType.Sealed, "GameWinStreak"), adventure = find(GameType.Adventure, "TotalGameWins");
        set(wins, 260);
        set(fast, 3);
        set(damage, -60);
        set(streak, 12);
        set(adventure, 77);
        final String code = SaveCode.make();
        System.out.println("SAVE CODE only achievements: " + code.length() + " characters");
        set(wins, 300);
        set(fast, 5);
        set(damage, -10);
        set(streak, 0);
        set(adventure, 1);
        AssertJUnit.assertEquals(3, SaveCode.read(code).achievements);
        AssertJUnit.assertEquals(300, wins.getBest());
        AssertJUnit.assertEquals(3, fast.getBest());
        AssertJUnit.assertEquals(-60, damage.getBest());
        AssertJUnit.assertEquals(12, streak.getBest());
        AssertJUnit.assertEquals(1, adventure.getBest());
        AssertJUnit.assertEquals(0, SaveCode.read(code).achievements);
    }

    @Test
    public void everyAchievementHasItsNumberAndDirection() throws Exception {
        final Field greater = Achievement.class.getDeclaredField("checkGreaterThan");
        greater.setAccessible(true);
        final Set<Long> numbers = new HashSet<>();
        for (final AchievementCollection c : SaveCode.collections()) {
            for (final Achievement a : c) {
                AssertJUnit.assertTrue("two achievements have one number: " + c.getClass() + " " + a.getKey(), numbers.add(SaveCode.id(c, a)));
                AssertJUnit.assertEquals(a.getKey(), !greater.getBoolean(a), SaveCode.lowerIsBetter(a));
            }
        }
        AssertJUnit.assertTrue("" + numbers.size(), numbers.size() > 100);
    }

    /** What the app wrote before there were save codes. */
    @Test
    public void readsTheOldFile() throws Exception {
        java.nio.file.Files.write(phone.toPath(), List.of("rival 1", "|12|9", "Brainstorm|10|900|12|9", "Ponder|10|0|12|2"));
        Lessons.keepIn(phone);
        AssertJUnit.assertEquals(9, Lessons.getPlayerWins());
        AssertJUnit.assertEquals(12, Lessons.give().get("Brainstorm")[1]);
        AssertJUnit.assertTrue(Lessons.give().get("Brainstorm")[0] > 0);
        AssertJUnit.assertNotNull(SaveCode.read(SaveCode.make()));
        AssertJUnit.assertEquals(12, Lessons.give().get("Brainstorm")[1]);
    }
}
