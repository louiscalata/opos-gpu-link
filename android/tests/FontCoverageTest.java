package os.opos.launcher;

import java.awt.Font;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilderFactory;

public final class FontCoverageTest {
    private static final Path RES = Path.of("app/src/main/res");
    private static final String UI_GLYPHS =
            "°±·×÷ΔΣΩαβγδεθλμπσω–—’•…←↑→↓↔↦⇐⇒⇔∀∂∃∈∏∑√∞∼≈≠≡≤≥⋯⌄─━■●○◐✓✕‖−";
    private static final Pattern ANDROID_ESCAPE = Pattern.compile("\\\\(u[0-9a-fA-F]{4}|.)");

    public static void main(String[] args) throws Exception {
        List<Font> fonts = new ArrayList<>();
        try (var files = Files.list(RES.resolve("font"))) {
            for (Path path : files.filter(file -> file.toString().endsWith(".ttf")).toList()) {
                Font font = Font.createFont(Font.TRUETYPE_FONT, path.toFile());
                for (int codepoint = 0x20; codepoint <= 0x7e; codepoint++) {
                    if (!font.canDisplay(codepoint)) {
                        throw new AssertionError("%s lacks U+%04X".formatted(path, codepoint));
                    }
                }
                fonts.add(font);
            }
        }

        var xml = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(RES.resolve("values/strings.xml").toFile());
        String strings = ANDROID_ESCAPE.matcher(xml.getDocumentElement().getTextContent())
                .replaceAll(match -> Matcher.quoteReplacement(decodeEscape(match.group(1))));

        (strings + UI_GLYPHS).codePoints().distinct()
                .filter(codepoint -> !Character.isISOControl(codepoint))
                .forEach(codepoint -> {
                    if (fonts.stream().noneMatch(font -> font.canDisplay(codepoint))) {
                        throw new AssertionError("No bundled font covers U+%04X".formatted(codepoint));
                    }
                });
    }

    private static String decodeEscape(String escape) {
        return switch (escape) {
            case "n" -> "\n";
            case "r" -> "\r";
            case "t" -> "\t";
            default -> escape.length() == 5
                    ? Character.toString(Integer.parseInt(escape.substring(1), 16))
                    : escape;
        };
    }
}
