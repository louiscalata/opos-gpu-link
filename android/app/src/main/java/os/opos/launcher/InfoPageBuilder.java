package os.opos.launcher;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

/** Builds the grouped Info content into a caller-owned vertical container. */
final class InfoPageBuilder {
    interface ReaderListener {
        void changeMode(boolean enabled);
        void selectFont(UiSettings.ReaderFont font);
        void openFontLicenses();
        boolean openPrivacyPolicy();
    }

    private InfoPageBuilder() {}

    static void build(Context context, LinearLayout container,
                      java.util.List<InfoSections.Section> sections,
                      Typography typography, int ink, int paper, int muted, int rule,
                      LayoutChoice layoutChoice, InfoDisplayLayoutRow.Listener listener,
                      ReaderListener readerListener) {
        // Rows belong inside the Info content container. (Climbing getParent() to the top
        // attached them to the window's DecorView, where they overlapped the page and took taps.)
        for (InfoSections.Section section : sections) {
            TextView heading = text(context, section.title, ink, typography.headingSp());
            heading.setContentDescription(section.title);
            heading.setAccessibilityHeading(true);
            heading.setFocusable(true);
            typography.headline(heading, typography.headingSp());
            heading.setPadding(0, dp(context, 20), 0, dp(context, 8));
            container.addView(heading);
            if (!section.credits) {
                View divider = new View(context);
                divider.setBackgroundColor(rule);
                container.addView(divider, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 1)));
            }
            LinearLayout root = container;
            if (section.credits) {
                root = new LinearLayout(context);
                root.setOrientation(LinearLayout.VERTICAL);
                root.setPadding(dp(context, 12), 0, dp(context, 12), 0);
                root.setBackground(outline(paper, rule, dp(context, 1)));
                root.setId(R.id.info_credits_card);
                container.addView(root);
            }
            for (InfoSections.Row row : section.rows) {
                if (row.readerSwitch) {
                    Switch toggle = new Switch(context);
                    toggle.setId(R.id.reader_mode_toggle);
                    toggle.setText(row.label);
                    tintSwitch(toggle, ink, muted);
                    toggle.setMinHeight(dp(context, 56));
                    toggle.setMinimumHeight(dp(context, 56));
                    toggle.setChecked(row.checked);
                    typography.body(toggle, typography.bodySp());
                    toggle.setOnCheckedChangeListener((button, enabled) ->
                            readerListener.changeMode(enabled));
                    LinearLayout setting = new LinearLayout(context);
                    setting.setId(R.id.info_reader_switch_row);
                    setting.setOrientation(LinearLayout.VERTICAL);
                    setting.setPadding(dp(context, 12), 0, dp(context, 12), 0);
                    setting.setBackground(outline(paper, rule, dp(context, 1)));
                    setting.setOnClickListener(view -> toggle.setChecked(!toggle.isChecked()));
                    setting.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    setting.addView(toggle);
                    TextView description = text(context, row.value, muted, typography.bodySp());
                    typography.body(description, typography.bodySp());
                    description.setPadding(0, 0, 0, dp(context, 8));
                    description.setId(R.id.info_reader_description);
                    description.setOnClickListener(view -> toggle.setChecked(!toggle.isChecked()));
                    description.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    toggle.setContentDescription(row.label + ". " + row.value);
                    setting.addView(description);
                    container.addView(setting);
                    continue;
                }
                if (row.readerFont != null) {
                    InfoDisplayLayoutRow.RadioRow option = InfoDisplayLayoutRow.radioRow(
                            context, row.label, ink, paper, rule, typography.bodySp(), 56);
                    option.setId(row.readerFont.viewId);
                    InfoDisplayLayoutRow.select(option, row.checked);
                    typography.body(option, typography.bodySp());
                    option.setOnClickListener(view -> readerListener.selectFont(row.readerFont));
                    container.addView(option);
                    continue;
                }
                if (row.action) {
                    TextView action = text(context, row.value, ink, typography.bodySp());
                    typography.retry(action);
                    action.setId("Pair again".equals(row.label)
                            ? R.id.info_pair_again : R.id.info_forget_pc);
                    action.setGravity(android.view.Gravity.CENTER_VERTICAL);
                    action.setPadding(dp(context, 12), 0, dp(context, 12), 0);
                    action.setMinHeight(dp(context, 48));
                    action.setMinimumHeight(dp(context, 48));
                    action.setClickable(true);
                    action.setFocusable(true);
                    action.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                        @Override public void onInitializeAccessibilityNodeInfo(View host,
                                android.view.accessibility.AccessibilityNodeInfo info) {
                            super.onInitializeAccessibilityNodeInfo(host, info);
                            info.setClassName(android.widget.Button.class.getName());
                        }
                    });
                    root.addView(action);
                    continue;
                }
                if ("Layout".equals(row.label)) {
                    TextView label = text(context, row.label, muted, typography.labelSp());
                    label.setId(R.id.info_layout_label_text);
                    typography.kicker(label);
                    label.setAccessibilityHeading(true);
                    container.addView(label);
                    LinearLayout layoutRow = InfoDisplayLayoutRow.build(context, layoutChoice,
                            ink, paper, rule, typography.bodySp(), listener);
                    container.addView(layoutRow);
                    continue;
                }
                LinearLayout line = new LinearLayout(context);
                line.setOrientation(LinearLayout.VERTICAL);
                line.setPadding(0, dp(context, 10), 0, dp(context, 10));
                line.setFocusable(true);
                line.setScreenReaderFocusable(true);
                if (!row.label.isEmpty()) {
                    TextView label = text(context, row.label, section.credits ? ink : muted,
                            typography.labelSp());
                    typography.kicker(label);
                    label.setId(labelId(row.label));
                    label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    line.addView(label);
                }
                TextView value = text(context, row.value, section.credits ? muted : ink,
                        typography.bodySp());
                if (section.credits) {
                    value.setId(R.id.info_credits_detail);
                    value.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                }
                typography.body(value, typography.bodySp());
                if (!section.credits) value.setId(valueId(row.label));
                if (row.mono) value.setTypeface(typography.metrics);
                line.addView(value);
                line.setContentDescription(row.label.isEmpty() ? row.value
                        : row.label + ": " + row.value);
                if (section.credits && root.getChildCount() > 0) {
                    View separator = new View(context);
                    separator.setId(R.id.info_credits_rule);
                    separator.setBackgroundColor(rule);
                    root.addView(separator, new LinearLayout.LayoutParams(-1, dp(context, 1)));
                }
                root.addView(line);
            }
            if (section.credits) {
                android.widget.Button licenses = new android.widget.Button(context);
                licenses.setId(R.id.info_font_licenses_button);
                licenses.setText(context.getString(R.string.info_font_licenses));
                licenses.setMinHeight(dp(context, 48));
                licenses.setAllCaps(false);
                typography.body(licenses, typography.bodySp());
                licenses.setOnClickListener(view -> readerListener.openFontLicenses());
                root.addView(licenses);

                android.widget.Button privacy = new android.widget.Button(context);
                privacy.setId(R.id.info_privacy_policy_button);
                privacy.setText(context.getString(R.string.info_privacy_policy));
                privacy.setContentDescription(context.getString(R.string.info_privacy_open_description));
                privacy.setMinHeight(dp(context, 48));
                privacy.setAllCaps(false);
                typography.body(privacy, typography.bodySp());
                TextView fallback = text(context, "", ink, typography.bodySp());
                fallback.setId(R.id.info_privacy_fallback);
                fallback.setTextIsSelectable(true);
                fallback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
                fallback.setVisibility(View.GONE);
                typography.body(fallback, typography.bodySp());
                privacy.setOnClickListener(view -> {
                    if (!readerListener.openPrivacyPolicy()) {
                        fallback.setText(context.getString(R.string.info_privacy_unavailable,
                                context.getString(R.string.info_privacy_url)));
                        fallback.setVisibility(View.VISIBLE);
                    } else {
                        fallback.setVisibility(View.GONE);
                    }
                });
                root.addView(privacy);
                root.addView(fallback);
            }
        }
    }

    static android.graphics.drawable.GradientDrawable outline(int paper, int rule, int width) {
        android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
        shape.setColor(paper);
        shape.setStroke(width, rule);
        return shape;
    }

    static void tintSwitch(Switch toggle, int ink, int muted) {
        toggle.setTextColor(ink);
        toggle.setThumbTintList(ColorStateList.valueOf(ink));
        toggle.setTrackTintList(ColorStateList.valueOf(muted));
    }

    private static int labelId(String label) {
        switch (label) {
            case "Name": return R.id.info_pc_label_text;
            case "ID": return R.id.info_pc_id_label_text;
            case "Status": return R.id.info_pc_status_label_text;
            case "Pairing": return R.id.info_pairing_label_text;
            default: return View.NO_ID;
        }
    }

    private static int valueId(String label) {
        switch (label) {
            case "Name": return R.id.info_pc;
            case "ID": return R.id.info_pc_id;
            case "Status": return R.id.info_pc_status;
            case "Pairing": return R.id.info_pairing;
            case "Theme": return R.id.info_theme_value;
            case "Keep screen on": return R.id.info_keep_screen_on;
            case "Screen timeout": return R.id.info_screen_timeout;
            case "Cover layout": return R.id.info_cover_layout;
            default: return View.NO_ID;
        }
    }

    private static TextView text(Context context, String value, int color, int sizeSp) {
        TextView text = new TextView(context);
        text.setText(value);
        text.setTextColor(color);
        text.setTextSize(sizeSp);
        text.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        return text;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
