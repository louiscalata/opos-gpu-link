// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

/** Visibility policy for the two app flavors. */
final class PlayUiScope {
    private PlayUiScope() {}

    static boolean showsLane(boolean play, String pane) {
        return !play || "gpu".equals(pane) || PaneKeys.pc(pane);
    }

    static boolean showsRewrite(boolean play) {
        return !play;
    }
}
