package forge.screens.tournament;

import java.util.List;

import com.badlogic.gdx.utils.Align;

import forge.Forge;
import forge.Graphics;
import forge.assets.FSkinFont;
import forge.assets.FSkinImage;
import forge.gamemodes.tournament.MetaTournament;
import forge.gamemodes.tournament.MetaTournament.Trophy;
import forge.screens.FScreen;
import forge.toolbox.FDisplayObject;
import forge.toolbox.FLabel;
import forge.toolbox.FScrollPane;
import forge.util.Utils;

/** The cups and badges won in tournaments. */
public class MetaTrophyScreen extends FScreen {
    private static final float PADDING = Utils.scale(8);
    private static final FSkinFont FONT = FSkinFont.get(14);
    private static final FSkinFont SMALL_FONT = FSkinFont.get(11);

    private final FScrollPane scroller = add(new FScrollPane() {
        @Override
        protected ScrollBounds layoutAndGetScrollBounds(float visibleWidth, float visibleHeight) {
            final int columns = Math.max(1, (int) (visibleWidth / Utils.scale(150)));
            final float w = (visibleWidth - PADDING * (columns + 1)) / columns;
            final float h = Utils.scale(90);
            int i = 0;
            for (final FDisplayObject child : getChildren()) {
                if (child instanceof FLabel) {
                    child.setBounds(PADDING, PADDING, visibleWidth - 2 * PADDING, visibleHeight - 2 * PADDING);
                    return new ScrollBounds(visibleWidth, visibleHeight);
                }
                child.setBounds(PADDING + (i % columns) * (w + PADDING), PADDING + (i / columns) * (h + PADDING), w, h);
                i++;
            }
            return new ScrollBounds(visibleWidth, PADDING + (i + columns - 1) / columns * (h + PADDING));
        }
    });

    public MetaTrophyScreen() {
        super(Forge.getLocalizer().getMessage("lblTourneyTrophies"));
        final List<Trophy> trophies = MetaTournament.getTrophies();
        if (trophies.isEmpty()) {
            scroller.add(new FLabel.Builder().text(Forge.getLocalizer().getMessage("lblTourneyNoTrophies")).font(FONT).align(Align.center).build());
        }
        for (final Trophy trophy : trophies) {
            scroller.add(new TrophyPanel(trophy));
        }
    }

    @Override
    protected void doLayout(float startY, float width, float height) {
        scroller.setBounds(0, startY, width, height - startY);
    }

    private static class TrophyPanel extends FDisplayObject {
        private final Trophy trophy;
        private final FSkinImage image;

        private TrophyPanel(final Trophy trophy0) {
            trophy = trophy0;
            image = switch (trophy.award()) {
                case CHAMPION -> FSkinImage.MYTHIC_TROPHY;
                case FINALIST -> FSkinImage.RARE_TROPHY;
                case SEMIFINALIST -> FSkinImage.UNCOMMON_TROPHY;
                case TOP_CUT -> FSkinImage.COMMON_TROPHY;
                case UNDEFEATED -> FSkinImage.SPECIAL_TROPHY;
            };
        }

        @Override
        public void draw(Graphics g) {
            final float h = getHeight();
            final float imageWidth = h * image.getWidth() / image.getHeight();
            g.drawImage(image, 0, 0, imageWidth, h);
            final float x = imageWidth + PADDING / 2;
            final float w = getWidth() - x;
            g.drawText(trophy.award().toString(), FONT, FLabel.getInlineLabelColor(), x, 0, w, h * 0.3f, false, Align.left, true);
            g.drawText(trophy.event() + "\n" + trophy.format() + "  " + trophy.record() + "\n" + trophy.deck() + "\n" + trophy.date(),
                    SMALL_FONT, FLabel.getInlineLabelColor(), x, h * 0.3f, w, h * 0.7f, true, Align.left, false);
        }
    }
}
