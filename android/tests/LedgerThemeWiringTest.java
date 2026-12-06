package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

public final class LedgerThemeWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        int start = source.indexOf("private void bindSettingsLists(");
        int end = source.indexOf("private void updateOptionRows(", start);
        if (start < 0 || end < 0) throw new AssertionError("Missing Display settings binding");
        String settings = source.substring(start, end);
        int ledger = settings.indexOf("if (DesignTokens.active == DesignTokens.OPTION_C)");
        int radio = settings.indexOf("String currentTheme = uiSettings.themePreference();");
        if (ledger < 0 || radio <= ledger) throw new AssertionError("Missing Ledger theme branch");
        String ledgerBranch = settings.substring(ledger, radio);
        if (!ledgerBranch.contains("bodyText(getString(R.string.ledger_dark_theme))")
                || !ledgerBranch.contains("themeList.addView(") || !ledgerBranch.contains("return;")
                || ledgerBranch.contains("setTheme(")
                || !settings.substring(radio).contains("uiSettings.setTheme(choice)")
                || !"Ledger uses a dark theme".equals(TestStrings.string("ledger_dark_theme"))) {
            throw new AssertionError("Show a plain Ledger theme note and keep choices for other looks");
        }
        System.out.println("LedgerThemeWiringTest: OK");
    }
}
