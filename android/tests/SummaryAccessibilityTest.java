package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

/** Host audit of Android view wiring; device TalkBack behavior still needs an install. */
public final class SummaryAccessibilityTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        int start = source.indexOf("} else {",
                source.indexOf("summaryScroll.setVisibility(summaryExpanded"));
        int end = source.indexOf("if (summaryText != null)", start);
        if (start < 0 || end < 0) throw new AssertionError("Summary binding missing");
        String binding = source.substring(start, end);
        require(source, "summaryCard.addView(summaryText");
        String row = source.substring(source.indexOf("if (tabInSummaryRow()) {"), start)
                .replaceAll("\\s+", " ");
        require(row, "summaryRow.addView(summaryHeading, new LinearLayout.LayoutParams(0, "
                + "LinearLayout.LayoutParams.MATCH_PARENT, 1f));");
        require(row, "LinearLayout.LayoutParams.MATCH_PARENT, dp(NotesSheet.SUMMARY_WIDE_DP)));");
        require(row, "LinearLayout.LayoutParams.WRAP_CONTENT, dp(NotesSheet.SUMMARY_WIDE_DP)));");
        require(row, "notesTab.setMinimumWidth(dp(48))");
        require(binding, "summaryCard.setFocusable(false)");
        require(binding, "summaryCard.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)");
        require(binding, "setSummaryHeadingCue(false)");
        require(binding, "summaryHeading.setMinimumHeight(dp(48))");
        require(binding, "summaryHeading.setAccessibilityDelegate(mastheadButtonRole())");
        require(binding, "summaryHeading.setOnClickListener(view -> showSummaryPage())");
        if (binding.contains("summaryCard.setContentDescription")) {
            throw new AssertionError("Card description hides the preview");
        }
        if (binding.contains("summaryText.setImportantForAccessibility")) {
            throw new AssertionError("Preview hidden from TalkBack");
        }
        System.out.println("SummaryAccessibilityTest: OK");
    }

    private static void require(String text, String phrase) {
        if (!text.contains(phrase)) throw new AssertionError("Missing " + phrase);
    }
}
