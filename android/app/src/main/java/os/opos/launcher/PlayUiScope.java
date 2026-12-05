// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.util.ArrayList;
import java.util.List;

/** Visibility policy from docs/PLAY-FLAVOR.md, "Play scope and compliance". */
final class PlayUiScope {
    private PlayUiScope() {}

    static boolean showsLane(boolean play, String pane) {
        return !play || PaneKeys.pc(pane);
    }

    static List<String> visiblePanes(boolean play, List<String> panes) {
        List<String> visible = new ArrayList<>();
        for (String pane : panes) {
            if (showsLane(play, pane)) visible.add(pane);
        }
        return visible;
    }

    static boolean showsRewrite(boolean play) {
        return !play;
    }
}
