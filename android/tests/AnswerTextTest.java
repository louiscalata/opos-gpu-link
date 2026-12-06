package os.opos.launcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;

final class AnswerTextTest {
    private static final HexFormat HEX = HexFormat.of();

    public static void main(String[] args) throws IOException {
        List<String> lines = Files.readAllLines(Path.of("tests/fixtures/answer-text-vectors.tsv"),
                StandardCharsets.UTF_8);
        int count = 0;
        for (String line : lines) {
            if (line.startsWith("#") || line.isEmpty()) continue;
            String[] f = line.split("\t", -1);
            if (f.length != 4 || !f[2].equals("->")) throw new AssertionError("bad row: " + line);
            String actual = switch (f[0]) {
                case "text_ok" -> String.valueOf(AnswerText.textOk(HEX.parseHex(f[1])));
                case "clean" -> u16(AnswerText.clean(text(f[1])));
                case "valid_request_id" -> String.valueOf(AnswerText.validRequestId(text(f[1])));
                case "complete_sentences" -> u16(AnswerText.completeSentences(text(f[1])));
                case "digit_ranges" -> digitRanges();
                case "constant" -> switch (f[1]) {
                    case "MAX_QUESTION_BYTES" -> String.valueOf(AnswerText.MAX_QUESTION_BYTES);
                    case "MAX_ANSWER_BYTES" -> String.valueOf(AnswerText.MAX_ANSWER_BYTES);
                    default -> throw new AssertionError("unknown constant " + f[1]);
                };
                default -> throw new AssertionError("unknown operation " + f[0]);
            };
            if (!actual.equals(f[3])) {
                throw new AssertionError(f[0] + " mismatch for " + f[1] + ": expected " + f[3] + " got " + actual);
            }
            count++;
        }
        if (count < 350) throw new AssertionError("fixture too small: " + count);
        if (AnswerText.textOk(null)) throw new AssertionError("null bytes accepted");
        if (AnswerText.validRequestId(null)) throw new AssertionError("null request ID accepted");
        System.out.println("AnswerTextTest OK (" + count + " vectors)");
    }

    private static String digitRanges() {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < AnswerText.DIGIT_RANGES.length; i += 2) {
            if (i > 0) out.append(',');
            out.append(Integer.toHexString(AnswerText.DIGIT_RANGES[i])).append('-')
                    .append(Integer.toHexString(AnswerText.DIGIT_RANGES[i + 1]));
        }
        return out.toString();
    }

    /** UTF-16BE hex to a Java string, keeping lone surrogates. */
    private static String text(String hex) {
        byte[] raw = HEX.parseHex(hex);
        char[] chars = new char[raw.length / 2];
        for (int i = 0; i < chars.length; i++) chars[i] = (char) (((raw[2 * i] & 0xff) << 8) | (raw[2 * i + 1] & 0xff));
        return new String(chars);
    }

    private static String u16(String text) {
        byte[] raw = new byte[text.length() * 2];
        for (int i = 0; i < text.length(); i++) {
            raw[2 * i] = (byte) (text.charAt(i) >> 8);
            raw[2 * i + 1] = (byte) text.charAt(i);
        }
        return HEX.formatHex(raw);
    }
}
