package os.opos.launcher;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class LinkProtoTest {
    private static final HexFormat HEX = HexFormat.of();

    private record Bytes(String hex) {}

    public static void main(String[] args) throws IOException {
        Object raw = new FixtureReader(Files.readString(Path.of("tests/fixtures/link-proto-vectors.json"))).read();
        Map<?, ?> vectors = (Map<?, ?>) raw;
        checkConstants((Map<?, ?>) vectors.get("constants"));
        int count = 0;
        for (Map.Entry<?, ?> group : vectors.entrySet()) {
            String operation = (String) group.getKey();
            if (operation.equals("constants")) {
                continue;
            }
            List<?> cases = (List<?>) group.getValue();
            for (int i = 0; i < cases.size(); i++) {
                check(operation, i, (Map<?, ?>) cases.get(i));
                count++;
            }
        }
        if (count == 0) {
            throw new AssertionError("Empty protocol fixture");
        }
        System.out.println("LinkProtoTest: OK (" + count + " vectors)");
    }

    private static void checkConstants(Map<?, ?> expected) {
        Map<String, Object> actual = Map.ofEntries(
                Map.entry("LEGACY_PROTO", LinkProto.LEGACY_PROTO),
                Map.entry("PROTO", LinkProto.PROTO),
                Map.entry("CODE_PREFIX", LinkProto.CODE_PREFIX),
                Map.entry("REQUEST_PREFIX", LinkProto.REQUEST_PREFIX),
                Map.entry("REPLY_PREFIX", LinkProto.REPLY_PREFIX),
                Map.entry("KEY_BYTES", LinkProto.KEY_BYTES),
                Map.entry("NONCE_BYTES", LinkProto.NONCE_BYTES),
                Map.entry("EPOCH_BYTES", LinkProto.EPOCH_BYTES),
                Map.entry("LEASE_BYTES", LinkProto.LEASE_BYTES),
                Map.entry("PC_ID_BYTES", LinkProto.PC_ID_BYTES),
                Map.entry("ENROL_BODY_LIMIT", LinkProto.ENROL_BODY_LIMIT),
                Map.entry("STATUS_BODY_LIMIT", LinkProto.STATUS_BODY_LIMIT),
                Map.entry("TEXT_BODY_LIMIT", LinkProto.TEXT_BODY_LIMIT),
                Map.entry("WORK_REPLY_LIMIT", LinkProto.WORK_REPLY_LIMIT),
                Map.entry("MAX_QUESTION_BYTES", LinkProto.MAX_QUESTION_BYTES),
                Map.entry("MAX_ANSWER_BYTES", LinkProto.MAX_ANSWER_BYTES),
                Map.entry("MAX_WHOLE", LinkProto.MAX_WHOLE),
                Map.entry("NONCES_PER_PC", LinkProto.NONCES_PER_PC));
        if (expected == null || !expected.keySet().equals(actual.keySet())) {
            throw new AssertionError("Missing or unexpected protocol constants in fixture");
        }
        expected.forEach((name, value) -> equal("constant " + name,
                canonical(fixtureValue(value)), canonical(actual.get(name))));
    }

    private static void check(String operation, int index, Map<?, ?> test) {
        String label = operation + "[" + index + "]";
        boolean expectsError = test.containsKey("error_code");
        if (expectsError == test.containsKey("output")) {
            throw new AssertionError(label + " must declare one outcome");
        }
        List<?> inputs = ((List<?>) test.get("input")).stream().map(LinkProtoTest::fixtureValue).toList();
        try {
            Object actual = canonical(run(operation, inputs));
            if (expectsError) {
                throw new AssertionError(label + " expected error " + test.get("error_code"));
            }
            Object expected = canonical(fixtureValue(test.get("output")));
            equal(label, expected, actual);
            if (operation.equals("hello_body") && Objects.equals(inputs.get(2), 1L)) {
                equal(label + " default version", actual,
                        canonical(LinkProto.hello_body(inputs.get(0), inputs.get(1))));
            }
            if (operation.equals("status_reply") && Objects.equals(inputs.get(1), 1L)) {
                equal(label + " default version", actual, canonical(LinkProto.status_reply(inputs.get(0))));
            }
        } catch (LinkProto.ProtoError error) {
            if (!expectsError || !Objects.equals(test.get("error_code"), error.code)) {
                throw new AssertionError(label + " unexpected error " + error.code, error);
            }
        }
    }

    private static void equal(String label, Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(label + " expected <" + expected + "> but was <" + actual + ">");
        }
    }

    private static Object run(String operation, List<?> args) {
        return switch (operation) {
            case "frame" -> LinkProto.frame((byte[]) args.get(0));
            case "valid_label" -> LinkProto.valid_label(args.get(0));
            case "code" -> LinkProto.code((String) args.get(0), (byte[]) args.get(1));
            case "pc_id" -> LinkProto.pc_id((byte[]) args.get(0));
            case "unhex" -> LinkProto.unhex(args.get(0), args.get(1));
            case "request_mac" -> LinkProto.request_mac(args.get(0), args.get(1), args.get(2), args.get(3), args.get(4),
                    args.get(5), args.get(6));
            case "reply_mac" -> LinkProto.reply_mac(args.get(0), args.get(1), args.get(2), args.get(3), args.get(4));
            case "same_mac" -> LinkProto.same_mac(args.get(0), args.get(1));
            case "dumps" -> LinkProto.dumps(args.get(0));
            case "loads" -> LinkProto.loads(args.get(0), args.get(1));
            case "parse_target" -> LinkProto.parse_target(args.get(0), args.get(1));
            case "parse_range" -> LinkProto.parse_range(args.get(0), args.get(1));
            case "content_range" -> LinkProto.content_range((long) args.get(0), (long) args.get(1), (long) args.get(2));
            case "parse_enrol" -> LinkProto.parse_enrol(args.get(0));
            case "parse_status" -> LinkProto.parse_status(args.get(0));
            case "valid_model_id" -> LinkProto.valid_model_id(args.get(0));
            case "valid_model_label" -> LinkProto.valid_model_label(args.get(0));
            case "parse_advertise" -> LinkProto.parse_advertise(args.get(0));
            case "parse_text" -> LinkProto.parse_text(args.get(0));
            case "hello_body" -> LinkProto.hello_body(args.get(0), args.get(1), args.get(2));
            case "app_control_body" -> LinkProto.app_control_body(args.get(0));
            case "status_reply" -> LinkProto.status_reply(args.get(0), args.get(1));
            case "work_reply" -> LinkProto.work_reply(args.get(0), args.get(1), args.get(2), args.get(3));
            case "extra_work_reply" -> LinkProto.extra_work_reply(args.get(0), args.get(1), args.get(2), args.get(3));
            case "text_reply" -> LinkProto.text_reply(args.get(0));
            case "stored_reply" -> LinkProto.stored_reply(args.get(0));
            case "error_reply" -> LinkProto.error_reply(args.get(0));
            default -> throw new AssertionError("Unknown protocol fixture operation " + operation);
        };
    }

    private static Object fixtureValue(Object value) {
        if (value instanceof List<?> list) {
            return list.stream().map(LinkProtoTest::fixtureValue).toList();
        }
        if (value instanceof Map<?, ?> map) {
            if (map.size() == 1 && map.containsKey("$bytes")) {
                return HEX.parseHex((String) map.get("$bytes"));
            }
            if (map.size() == 1 && map.containsKey("$float")) {
                return switch ((String) map.get("$float")) {
                    case "nan" -> Double.NaN;
                    case "inf" -> Double.POSITIVE_INFINITY;
                    case "-inf" -> Double.NEGATIVE_INFINITY;
                    default -> throw new AssertionError("Unknown fixture special float " + map.get("$float"));
                };
            }
            Map<Object, Object> result = new LinkedHashMap<>();
            map.forEach((key, item) -> result.put(key, fixtureValue(item)));
            return result;
        }
        return value;
    }

    private static Object canonical(Object value) {
        if (value instanceof byte[] bytes) {
            return new Bytes(HEX.formatHex(bytes));
        }
        if (value instanceof List<?> list) {
            return list.stream().map(LinkProtoTest::canonical).toList();
        }
        if (value instanceof Map<?, ?> map) {
            Map<Object, Object> result = new LinkedHashMap<>();
            map.forEach((key, item) -> result.put(key, canonical(item)));
            return result;
        }
        if (value instanceof Float || value instanceof Double || value instanceof BigDecimal) {
            return new BigDecimal(value.toString()).stripTrailingZeros();
        }
        if (value instanceof Number number) {
            return new BigInteger(number.toString());
        }
        return value;
    }

    // Keep fixture decoding independent of the wire codec under test.
    private static final class FixtureReader {
        private static final Pattern NUMBER = Pattern.compile("-?[0-9]+(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?");
        private final String source;
        private int offset;

        FixtureReader(String source) {
            this.source = source;
        }

        Object read() {
            Object result = value();
            space();
            if (offset != source.length()) {
                throw new AssertionError("Trailing fixture input at " + offset);
            }
            return result;
        }

        private void space() {
            while (offset < source.length() && Character.isWhitespace(source.charAt(offset))) {
                offset++;
            }
        }

        private boolean take(String expected) {
            space();
            if (!source.startsWith(expected, offset)) {
                return false;
            }
            offset += expected.length();
            return true;
        }

        private void require(String expected) {
            if (!take(expected)) {
                throw new AssertionError("Expected fixture token " + expected + " at " + offset);
            }
        }

        private Object value() {
            if (take("{")) {
                Map<String, Object> entries = new LinkedHashMap<>();
                if (!take("}")) {
                    do {
                        String name = string();
                        require(":");
                        if (entries.containsKey(name)) {
                            throw new AssertionError("Duplicate fixture key " + name + " at " + offset);
                        }
                        entries.put(name, value());
                    } while (take(","));
                    require("}");
                }
                return entries;
            }
            if (take("[")) {
                List<Object> entries = new ArrayList<>();
                if (!take("]")) {
                    do {
                        entries.add(value());
                    } while (take(","));
                    require("]");
                }
                return entries;
            }
            if (source.startsWith("\"", offset)) {
                return string();
            }
            if (take("true")) {
                return true;
            }
            if (take("false")) {
                return false;
            }
            if (take("null")) {
                return null;
            }
            Matcher matcher = NUMBER.matcher(source).region(offset, source.length());
            if (matcher.lookingAt()) {
                offset = matcher.end();
                String number = matcher.group();
                if (number.indexOf('.') >= 0 || number.indexOf('e') >= 0 || number.indexOf('E') >= 0) {
                    return Double.valueOf(number);
                }
                BigInteger integer = new BigInteger(number);
                return integer.bitLength() <= 63 ? integer.longValue() : integer;
            }
            throw new AssertionError("Expected fixture value at " + offset);
        }

        private String string() {
            require("\"");
            StringBuilder result = new StringBuilder();
            while (offset < source.length()) {
                char ch = source.charAt(offset++);
                if (ch == '"') {
                    return result.toString();
                }
                if (ch != '\\') {
                    result.append(ch);
                    continue;
                }
                ch = source.charAt(offset++);
                switch (ch) {
                    case '"', '\\', '/' -> result.append(ch);
                    case 'b' -> result.append('\b');
                    case 'f' -> result.append('\f');
                    case 'n' -> result.append('\n');
                    case 'r' -> result.append('\r');
                    case 't' -> result.append('\t');
                    case 'u' -> {
                        result.append((char) Integer.parseInt(source.substring(offset, offset + 4), 16));
                        offset += 4;
                    }
                    default -> throw new AssertionError("Invalid fixture string escape at " + offset);
                }
            }
            throw new AssertionError("Unterminated fixture string");
        }
    }
}
