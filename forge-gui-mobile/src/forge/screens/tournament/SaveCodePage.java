package forge.screens.tournament;

import com.google.common.collect.ImmutableList;

import forge.Forge;
import forge.localinstance.achievements.SaveCode;
import forge.toolbox.FOptionPane;

/** Takes what the AI "Rival" learned and the achievements to another device, as a text to copy and paste. */
public final class SaveCodePage {
    private SaveCodePage() {
    }

    public static void show() {
        FOptionPane.showOptionDialog(Forge.getLocalizer().getMessage("lblSaveCodeHelp"), Forge.getLocalizer().getMessage("lblSaveCode"), null,
                ImmutableList.of(Forge.getLocalizer().getMessage("lblSaveCodeCopy"), Forge.getLocalizer().getMessage("lblSaveCodePaste"), Forge.getLocalizer().getMessage("lblCancel")), 0, result -> {
                    if (result != null && result == 0) {
                        copy();
                    } else if (result != null && result == 1) {
                        paste();
                    }
                });
    }

    private static void copy() {
        final String code = SaveCode.make();
        Forge.getClipboard().setContents(code);
        tell(Forge.getLocalizer().getMessage("lblSaveCodeCopied", String.valueOf(code.length())));
    }

    private static void paste() {
        final SaveCode.Result result = SaveCode.read(Forge.getClipboard().getContents());
        tell(result == null ? Forge.getLocalizer().getMessage("lblSaveCodeWrong")
                : Forge.getLocalizer().getMessage("lblSaveCodePasted", String.valueOf(result.cards), String.valueOf(result.achievements)));
    }

    private static void tell(final String text) {
        FOptionPane.showMessageDialog(text, Forge.getLocalizer().getMessage("lblSaveCode"));
    }
}
