package os.opos.launcher;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * One redesign look: its colours, type rule and Fold inner layout. Debug builds pick it
 * with a launch extra; a release build always keeps the current look ({@code active} null).
 */
final class DesignTokens {
    final String id;
    final boolean light;
    final String paper, surface, raised, ink, label, stroke, hairline, ok, error;
    final String selectionFill, selectionText;
    final float radiusDp;
    /** Fold inner: every answer in the reading pane instead of the selected one. */
    final boolean foldAllAnswers;
    final int foldAnswerColumns;
    /** Fold inner: recent questions under the scoreboard. */
    final boolean foldHistory;

    static volatile DesignTokens active;

    DesignTokens(String id, boolean light, String paper, String surface, String raised,
                 String ink, String label, String stroke, String hairline, String ok,
                 String error, String selectionFill, String selectionText, float radiusDp,
                 boolean foldAllAnswers, int foldAnswerColumns, boolean foldHistory) {
        this.id = id;
        this.light = light;
        this.paper = paper;
        this.surface = surface;
        this.raised = raised;
        this.ink = ink;
        this.label = label;
        this.stroke = stroke;
        this.hairline = hairline;
        this.ok = ok;
        this.error = error;
        this.selectionFill = selectionFill;
        this.selectionText = selectionText;
        this.radiusDp = radiusDp;
        this.foldAllAnswers = foldAllAnswers;
        this.foldAnswerColumns = foldAnswerColumns;
        this.foldHistory = foldHistory;
    }

    static final DesignTokens[] OPTIONS = {};

    static DesignTokens forId(String id) {
        for (DesignTokens option : OPTIONS) if (option.id.equals(id)) return option;
        return null;
    }

    Set<String> colors() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(paper, surface,
                raised, ink, label, stroke, hairline, ok, error, selectionFill, selectionText)));
    }

    static boolean allowed(String rgbHex) {
        for (DesignTokens option : OPTIONS) {
            for (String color : option.colors()) if (color.equalsIgnoreCase(rgbHex)) return true;
        }
        return false;
    }
}
