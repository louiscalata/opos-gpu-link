package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

/** Host audit of Android view wiring; device TalkBack behavior still needs an install. */
public final class SummaryAccessibilityTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        int start = source.indexOf("private void pinSummaryBar()");
        int end = source.indexOf("private void setupNotesDock()", start);
        if (start < 0 || end < 0) throw new AssertionError("Summary binding missing");
        String binding = source.substring(start, end);
        require(source, "summaryCard.addView(summaryText");
        require(binding, "summaryRow.addView(summaryHeading");
        require(binding, "dp(NotesSheet.SUMMARY_ROW_DP)");
        require(binding, "notesTab.setMinimumWidth(dp(48))");
        int rowClick = binding.indexOf("summaryHeading.setOnClickListener(view -> {");
        int rowEnd = binding.indexOf("LinearLayout tabRow", rowClick);
        if (rowClick < 0 || rowEnd < 0) throw new AssertionError("Summary row action missing");
        String action = binding.substring(rowClick, rowEnd);
        require(action, "NotesSheet.summaryOpensFullPage(landscapeLayout)");
        require(action, "showSummaryPage()");
        require(binding, "summaryScroll.setVisibility(summaryExpanded ? View.VISIBLE : View.GONE)");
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
        if (!text.replaceAll("\\s+", "").contains(phrase.replaceAll("\\s+", ""))) {
            throw new AssertionError("Missing " + phrase);
        }
    }
}
