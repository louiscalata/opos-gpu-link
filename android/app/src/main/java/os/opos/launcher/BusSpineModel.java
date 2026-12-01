package os.opos.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Ordered content for the Bus spine. */
final class BusSpineModel {
    enum Kind { MAC_MODEL, CABLE, PHONE_LABEL, PHONE_MODEL, MORE }

    static final class Stop {
        final Kind kind;
        final String model;
        final String state;
        final String time;
        final int words;
        final String fullAnswer;
        final String excerpt;
        final boolean selected;
        final FrameStatePolicy.State frameState;

        Stop(Kind kind, String model, String state, String time, int words,
             String excerpt, boolean selected, FrameStatePolicy.State frameState) {
            this(kind, model, state, time, words, excerpt, excerpt, selected, frameState);
        }

        Stop(Kind kind, String model, String state, String time, int words,
             String fullAnswer, String excerpt, boolean selected,
             FrameStatePolicy.State frameState) {
            this.kind = kind;
            this.model = clean(model);
            this.state = clean(state);
            this.time = clean(time);
            this.words = Math.max(0, words);
            this.fullAnswer = clean(fullAnswer);
            this.excerpt = clean(excerpt);
            this.selected = selected;
            this.frameState = frameState == null ? FrameStatePolicy.State.QUEUED : frameState;
        }

        String contentDescription() {
            FrameStatePolicy.Frame frame = FrameStatePolicy.resolve(frameState, false, false, 0, 0);
            String spokenState = frame.accessibilityState.isEmpty() ? state : frame.accessibilityState;
            return model + ", " + spokenState + ", " + time + ", " + words + " words";
        }
    }

    private BusSpineModel() {}

    static List<Stop> full(Stop mac, String phoneName, List<Stop> phones,
                           boolean connected, String pairingCode, boolean pairing,
                           boolean selectedCable) {
        List<Stop> result = new ArrayList<>();
        result.add(mac);
        result.add(cable(connected, pairingCode, pairing, selectedCable));
        result.add(new Stop(Kind.PHONE_LABEL, "Phone " + clean(phoneName), "Ready", "—",
                0, "", false, FrameStatePolicy.State.QUEUED));
        if (phones != null) for (Stop phone : phones) if (phone != null) result.add(phone);
        return Collections.unmodifiableList(result);
    }

    static List<Stop> cover(Stop mac, List<Stop> phones,
                            boolean connected, String pairingCode, boolean pairing,
                            int availableHeightDp, float fontScale) {
        int rowHeight = coverRowHeightDp(fontScale);
        int fitRows = Math.max(0, availableHeightDp / rowHeight);
        List<Stop> result = new ArrayList<>();
        List<Stop> models = new ArrayList<>();
        if (phones != null) for (Stop phone : phones) if (phone != null) models.add(phone);
        if (fitRows >= 1) result.add(mac);
        if (fitRows == 2) {
            if (!models.isEmpty()) result.add(models.get(0));
            return Collections.unmodifiableList(result);
        }
        if (fitRows >= 3) result.add(cable(connected, pairingCode, pairing, false));
        if (fitRows >= 3 && !models.isEmpty()) result.add(models.get(0));
        int hidden = Math.max(0, models.size() - (fitRows >= 3 && !models.isEmpty() ? 1 : 0));
        if (hidden > 0 && fitRows >= 4) {
            result.add(new Stop(Kind.MORE, "+" + hidden, "Queued", "—", 0,
                    "", false, FrameStatePolicy.State.QUEUED));
        }
        return Collections.unmodifiableList(result);
    }

    static int coverRowHeightDp(float fontScale) {
        float scale = Math.max(0.8f, Math.min(1.5f, fontScale));
        return Math.max(48, (int) Math.ceil(32f * scale));
    }

    static int minimumCoverHeightDp(float fontScale) {
        return coverRowHeightDp(fontScale) * 3;
    }

    private static Stop cable(boolean connected, String pairingCode, boolean pairing,
                              boolean selected) {
        String code = clean(pairingCode).replaceAll("[^0-9]", "");
        if (code.length() == 6) code = code.substring(0, 3) + " " + code.substring(3);
        String label = pairing ? "Pairing… " + code : connected ? "USB-C" : "Paused";
        FrameStatePolicy.State frame = connected || pairing
                ? FrameStatePolicy.State.CONNECTED : FrameStatePolicy.State.PAUSED;
        return new Stop(Kind.CABLE, label, pairing ? "Pairing" : connected ? "Connected" : "Paused",
                "—", 0, "", selected, frame);
    }

    static String elapsed(long millis) {
        return String.format(Locale.US, "%.1fs", Math.max(0L, millis) / 1000f);
    }

    private static String clean(String value) { return value == null ? "" : value.trim(); }
}
