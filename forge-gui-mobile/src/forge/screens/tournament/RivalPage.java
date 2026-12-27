package forge.screens.tournament;

import java.util.List;

import forge.Forge;
import forge.ai.rival.Lessons;
import forge.gamemodes.match.MyResults;
import forge.toolbox.FOptionPane;

import com.google.common.collect.ImmutableList;

/** What the AI "Rival" learned, with a way to make it forget that. */
public final class RivalPage {
    private static final int CARDS = 10;

    private RivalPage() {
    }

    public static String getRecord() {
        return Lessons.getPlayerWins() + " - " + Lessons.getRivalWins();
    }

    public static void show() {
        final StringBuilder text = new StringBuilder(Forge.getLocalizer().getMessage("lblRivalRecord", getRecord()));
        final List<String> lessons = Lessons.describe(CARDS);
        text.append("\n\n").append(Forge.getLocalizer().getMessage(lessons.isEmpty() ? "lblRivalNothing" : "lblRivalLessons"));
        for (final String lesson : lessons) {
            text.append('\n').append(lesson);
        }
        final String rules = forge.ai.rival.Brain.getName();
        text.append("\n\n").append(Forge.getLocalizer().getMessage("lblRivalRules", rules.isEmpty() ? "-" : rules));
        final boolean tester = forge.deck.BrainUpdate.isTester();
        final String title = Forge.getLocalizer().getMessage("lblRival");
        FOptionPane.showOptionDialog(text.toString(), title, null,
                ImmutableList.of(Forge.getLocalizer().getMessage("lblOK"), Forge.getLocalizer().getMessage("lblMyResults"), Forge.getLocalizer().getMessage("lblRivalReset"),
                        Forge.getLocalizer().getMessage(tester ? "lblRivalStable" : "lblRivalTester")), 0, result -> {
                    if (result != null && result == 1) {
                        showResults();
                    } else if (result != null && result == 2) {
                        FOptionPane.showConfirmDialog(Forge.getLocalizer().getMessage("lblRivalResetSure"), title, confirmed -> {
                            if (confirmed) {
                                Lessons.reset();
                            }
                        });
                    } else if (result != null && result == 3) {
                        forge.deck.BrainUpdate.setTester(!tester);
                    }
                });
    }

    /** The person's games won and lost, by deck. */
    private static void showResults() {
        final List<MyResults.Score> own = MyResults.read(true), other = MyResults.read(false);
        final StringBuilder text = new StringBuilder();
        if (own.isEmpty()) {
            text.append(Forge.getLocalizer().getMessage("lblMyResultsNone"));
        } else {
            int won = 0, lost = 0;
            for (final MyResults.Score score : own) {
                won += score.won;
                lost += score.lost;
            }
            text.append(Forge.getLocalizer().getMessage("lblMyResultsTotal", String.valueOf(won), String.valueOf(lost), String.valueOf(100 * won / (won + lost))));
            list(text, "lblMyResultsOwn", own, 5);
            list(text, "lblMyResultsOther", other, 8);
        }
        FOptionPane.showMessageDialog(text.toString(), Forge.getLocalizer().getMessage("lblMyResults"));
    }

    private static void list(final StringBuilder text, final String title, final List<MyResults.Score> scores, final int most) {
        text.append("\n\n").append(Forge.getLocalizer().getMessage(title));
        for (final MyResults.Score score : scores.subList(0, Math.min(most, scores.size()))) {
            text.append('\n').append(score);
        }
    }
}
