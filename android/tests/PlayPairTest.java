package os.opos.launcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

final class PlayPairTest {
    private static final HexFormat HEX = HexFormat.of();

    public static void main(String[] args) throws IOException {
        List<String> lines = Files.readAllLines(Path.of("tests/fixtures/play-pair-vectors.tsv"),
                StandardCharsets.UTF_8);
        int count = 0;
        for (String line : lines) {
            if (line.startsWith("#") || line.isEmpty()) continue;
            String[] fields = line.split("\t", -1);
            Map<String, String> in = new LinkedHashMap<>();
            int i = 1;
            for (; !fields[i].equals("->"); i++) {
                int eq = fields[i].indexOf('=');
                in.put(fields[i].substring(0, eq), fields[i].substring(eq + 1));
            }
            String result = fields[i + 1];
            check(fields[0], in, result, line);
            count++;
        }
        if (count < 150) throw new AssertionError("fixture too small: " + count);
        System.out.println("PlayPairTest OK (" + count + " vectors)");
    }

    private static void check(String op, Map<String, String> in, String expected, String line) {
        Function<String, byte[]> b = name -> HEX.parseHex(in.get(name));
        String actual;
        try {
            actual = "out=" + switch (op) {
                case "frame" -> HEX.formatHex(PlayPair.frame(b.apply("value")));
                case "cert_fingerprint" -> HEX.formatHex(PlayPair.certFingerprint(b.apply("der")));
                case "check_label" -> HEX.formatHex(PlayPair.checkLabel(b.apply("label"))
                        .getBytes(StandardCharsets.UTF_8));
                case "commitment" -> HEX.formatHex(PlayPair.commitment(b.apply("cert_fp"), b.apply("key"),
                        b.apply("nc"), b.apply("label")));
                case "verify_commitment" -> String.valueOf(PlayPair.verifyCommitment(b.apply("c"),
                        b.apply("cert_fp"), b.apply("key"), b.apply("nc"), b.apply("label")));
                case "code_hash" -> HEX.formatHex(PlayPair.codeHash(b.apply("cert_fp"), b.apply("key"),
                        b.apply("nc"), b.apply("np"), b.apply("label")));
                case "display_code" -> PlayPair.displayCode(b.apply("h"));
                case "confirm_tag" -> HEX.formatHex(PlayPair.confirmTag(in.get("step"), b.apply("key"),
                        b.apply("cert_fp"), b.apply("request_id"), b.apply("c"), b.apply("nc"),
                        b.apply("np"), b.apply("label")));
                case "verify_confirm_tag" -> String.valueOf(PlayPair.verifyConfirmTag(b.apply("tag"),
                        in.get("step"), b.apply("key"), b.apply("cert_fp"), b.apply("request_id"),
                        b.apply("c"), b.apply("nc"), b.apply("np"), b.apply("label")));
                default -> throw new AssertionError("unknown operation " + op);
            };
        } catch (PlayPair.PairException error) {
            actual = "error=" + error.code;
        }
        if (!expected.equals(actual)) {
            throw new AssertionError(line + "\nexpected " + expected + "\nactual   " + actual);
        }
    }
}
