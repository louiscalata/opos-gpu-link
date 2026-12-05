package os.opos.launcher;

import java.util.ArrayList;
import java.util.List;

/** Keeps every PC article stable while its link is absent or the backend has paused it. */
final class PcPausePolicy {
    private PcPausePolicy() {}

    static int dateline(String pane, String state, String error) {
        if (!PaneKeys.pc(pane)) return R.string.lane_paused;
        return interrupted(pane, state, error)
                ? R.string.gpu_interrupted : R.string.gpu_paused;
    }

    static boolean interrupted(String pane, String state, String error) {
        return PaneKeys.pc(pane) && "paused".equals(state) && "interrupted".equals(error);
    }

    static int header(Boolean cableConnected, boolean interrupted, boolean resumableWork,
            boolean showResumablePause) {
        if (interrupted) return R.string.gpu_interrupted;
        if (Boolean.FALSE.equals(cableConnected)) {
            return resumableWork ? R.string.paused_plug_cable : R.string.info_usb_disconnected;
        }
        return showResumablePause ? R.string.gpu_paused : 0;
    }

    static boolean showCableBanner(Boolean cableConnected, boolean interrupted,
            boolean resumableWork) {
        return !interrupted && LinkBanner.showBanner(cableConnected, resumableWork);
    }

    static int recoveryPrompt(String pane, String state, String error, Boolean cableConnected) {
        return dateline(pane, state, error) != R.string.gpu_interrupted
                && PaneKeys.pc(pane) && !Boolean.TRUE.equals(cableConnected)
                ? R.string.lane_reconnect_prompt : R.string.lane_resume_prompt;
    }

    static boolean openState(String state) {
        return "queued".equals(state) || "waiting".equals(state)
                || "loading".equals(state) || "answering".equals(state)
                || "paused".equals(state);
    }

    static boolean paused(String pane, String state, Boolean cableConnected) {
        return PaneKeys.pc(pane) && ("paused".equals(state)
                || Boolean.FALSE.equals(cableConnected) && openState(state));
    }

    static String textToDisplay(String pane, String state, boolean currentRequest,
                                String previous, String incoming) {
        if (PaneKeys.pc(pane) && currentRequest && openState(state)
                && (incoming == null || incoming.isEmpty())
                && previous != null && !previous.isEmpty()) return previous;
        return incoming == null ? "" : incoming;
    }

    static List<String> visiblePanes(List<String> shown, List<String> selected,
                                     Boolean cableConnected) {
        return new ArrayList<>(Boolean.FALSE.equals(cableConnected) ? shown : selected);
    }
}
