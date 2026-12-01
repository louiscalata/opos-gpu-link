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

    private InfoSections() {}

    static List<Section> build(String computerName, String computerId, String computerStatus,
                                String pairingStatus, String pairingControls, boolean controlsError,
                                String[] modelNames, String[] modelReadiness,
                                String theme, String answerProgress, String keepScreenOn,
                                String screenTimeout, String coverLayout, String forgetLabel) {
        List<Row> computer = new ArrayList<>();
        computer.add(new Row("Name", computerName, false, false));
        if (!clean(computerId).isEmpty()) computer.add(new Row("ID", computerId, true, false));
        computer.add(new Row("Status", computerStatus, false, false));
        computer.add(new Row("Pairing", pairingStatus, false, false));
        if (controlsError && !clean(pairingControls).isEmpty()) {
            computer.add(new Row("Pairing setup", pairingControls, false, false));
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
        display.add(new Row("Theme", theme, false, false));
        display.add(new Row("Answer progress", answerProgress, false, false));
        display.add(new Row("Keep screen on", keepScreenOn, false, false));
        display.add(new Row("Screen timeout", screenTimeout, false, false));
        display.add(new Row("Cover layout", coverLayout, false, false));

        List<Section> result = new ArrayList<>();
        result.add(new Section("This MacBook", computer));
        result.add(new Section("Models", models));
        result.add(new Section("Display", display));
        return Collections.unmodifiableList(result);
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }
}
