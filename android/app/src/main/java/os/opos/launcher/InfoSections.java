package os.opos.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Display-ready grouping for the Info page; values come from the existing Info state. */
final class InfoSections {
    static final class Row {
        final String label;
        final String value;
        final boolean mono;
        final boolean action;

        Row(String label, String value, boolean mono, boolean action) {
            this.label = clean(label);
            this.value = clean(value);
            this.mono = mono;
            this.action = action;
        }
    }

    static final class Section {
        final String title;
        final List<Row> rows;

        Section(String title, List<Row> rows) {
            this.title = clean(title);
            this.rows = Collections.unmodifiableList(new ArrayList<>(rows));
        }
    }

    static final class Copy {
        final String computer, models, display, name, id, status, pairing, pairingSetup;
        final String theme, answerProgress, keepScreenOn, screenTimeout, coverLayout;

        Copy(String computer, String models, String display, String name, String id,
             String status, String pairing, String pairingSetup, String theme,
             String answerProgress, String keepScreenOn, String screenTimeout,
             String coverLayout) {
            this.computer = computer; this.models = models; this.display = display;
            this.name = name; this.id = id; this.status = status; this.pairing = pairing;
            this.pairingSetup = pairingSetup; this.theme = theme;
            this.answerProgress = answerProgress; this.keepScreenOn = keepScreenOn;
            this.screenTimeout = screenTimeout; this.coverLayout = coverLayout;
        }
    }

    private InfoSections() {}

    static List<Section> build(String computerName, String computerId, String computerStatus,
                                String pairingStatus, String pairingControls, boolean controlsError,
                                String[] modelNames, String[] modelReadiness,
                                String theme, String answerProgress, String keepScreenOn,
                                String screenTimeout, String coverLayout, String forgetLabel) {
        return build(computerName, computerId, computerStatus, pairingStatus, pairingControls,
                controlsError, modelNames, modelReadiness, theme, answerProgress, keepScreenOn,
                screenTimeout, coverLayout, forgetLabel, new Copy("This MacBook", "Models",
                        "Display", "Name", "ID", "Status", "Pairing", "Pairing setup",
                        "Theme", "Answer progress", "Keep screen on", "Screen timeout",
                        "Cover layout"));
    }

    static List<Section> build(String computerName, String computerId, String computerStatus,
                                String pairingStatus, String pairingControls, boolean controlsError,
                                String[] modelNames, String[] modelReadiness,
                                String theme, String answerProgress, String keepScreenOn,
                                String screenTimeout, String coverLayout, String forgetLabel,
                                Copy copy) {
        List<Row> computer = new ArrayList<>();
        computer.add(new Row(copy.name, computerName, false, false));
        if (!clean(computerId).isEmpty()) computer.add(new Row(copy.id, computerId, true, false));
        computer.add(new Row(copy.status, computerStatus, false, false));
        computer.add(new Row(copy.pairing, pairingStatus, false, false));
        if (controlsError && !clean(pairingControls).isEmpty()) {
            computer.add(new Row(copy.pairingSetup, pairingControls, false, false));
        }
        computer.add(new Row("", forgetLabel, false, true));

        List<Row> models = new ArrayList<>();
        int count = Math.max(modelNames == null ? 0 : modelNames.length,
                modelReadiness == null ? 0 : modelReadiness.length);
        for (int i = 0; i < count; i++) {
            String name = modelNames != null && i < modelNames.length ? modelNames[i] : "";
            String readiness = modelReadiness != null && i < modelReadiness.length
                    ? modelReadiness[i] : "";
            models.add(new Row(name, readiness, false, false));
        }

        List<Row> display = new ArrayList<>();
        display.add(new Row(copy.theme, theme, false, false));
        display.add(new Row(copy.answerProgress, answerProgress, false, false));
        display.add(new Row(copy.keepScreenOn, keepScreenOn, false, false));
        display.add(new Row(copy.screenTimeout, screenTimeout, false, false));
        display.add(new Row(copy.coverLayout, coverLayout, false, false));

        List<Section> result = new ArrayList<>();
        result.add(new Section(copy.computer, computer));
        result.add(new Section(copy.models, models));
        result.add(new Section(copy.display, display));
        return Collections.unmodifiableList(result);
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }
}
