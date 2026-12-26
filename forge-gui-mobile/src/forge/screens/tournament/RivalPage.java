package forge.screens.tournament;

import java.util.List;

import forge.Forge;
import forge.ai.rival.Lessons;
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
        final String title = Forge.getLocalizer().getMessage("lblRival");
        FOptionPane.showOptionDialog(text.toString(), title, null,
                ImmutableList.of(Forge.getLocalizer().getMessage("lblOK"), Forge.getLocalizer().getMessage("lblRivalReset")), 0, result -> {
                    if (result != null && result == 1) {
                        FOptionPane.showConfirmDialog(Forge.getLocalizer().getMessage("lblRivalResetSure"), title, confirmed -> {
                            if (confirmed) {
                                Lessons.reset();
                            }
                        });
                    }
                });
    }
}
