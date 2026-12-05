package os.opos.launcher;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

final class LinkProto {
    static final int LEGACY_PROTO = 1;
    static final int PROTO = 2;
    static final byte[] CODE_PREFIX = "opos-link-v1-code".getBytes(StandardCharsets.US_ASCII);
    static final byte[] REQUEST_PREFIX = "opos-link-v1".getBytes(StandardCharsets.US_ASCII);
    static final byte[] REPLY_PREFIX = "opos-link-v1-reply".getBytes(StandardCharsets.US_ASCII);
    static final int KEY_BYTES = 32;
    static final int NONCE_BYTES = 12;
    static final int EPOCH_BYTES = 16;
    static final int LEASE_BYTES = 16;
    static final int PC_ID_BYTES = 8;
    static final int ENROL_BODY_LIMIT = 1024;
    static final int STATUS_BODY_LIMIT = 2048;
    static final int TEXT_BODY_LIMIT = 8192;
    static final int WORK_REPLY_LIMIT = 65536;
    static final int MAX_QUESTION_BYTES = 4096;
    static final int MAX_ANSWER_BYTES = 12288;
    static final long MAX_WHOLE = 9007199254740991L;
    static final int NONCES_PER_PC = 4096;

    private static final Pattern LABEL = Pattern.compile("[A-Za-z0-9](?:[A-Za-z0-9 -]{0,22}[A-Za-z0-9])?");
    private static final Pattern HEX = Pattern.compile("[0-9a-f]*");
    private static final Pattern WORK = Pattern.compile("/v1/work\\?wait=(0|[1-9]|1[0-9]|20)");
    private static final Pattern LANE_WORK = Pattern.compile("/v1/lanes/(g[1-3])/work\\?wait=(0|[1-9]|1[0-9]|20)");
    private static final Pattern LANE_STATUS = Pattern.compile("/v1/lanes/(g[1-3])/status");
    private static final Pattern TEXT = Pattern.compile("/v1/runs/([0-9a-f]{32})/text");
    private static final Pattern MODEL = Pattern.compile("/v1/models/([0-9a-f]{64})");
    private static final Pattern RANGE = Pattern.compile("bytes=(0|[1-9][0-9]*)-(0|[1-9][0-9]*)");
    private static final Pattern ERROR = Pattern.compile("[a-z0-9_-]{1,32}");
    private static final Pattern MODEL_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._/-]{0,127}");
    private static final Pattern INTEGER = Pattern.compile("0|[1-9][0-9]{0,15}");
    private static final Pattern DECIMAL = Pattern.compile("(0|[1-9][0-9]{0,5})\\.[0-9]{1,3}");
    private static final Set<String> STATES = new HashSet<>(Arrays.asList(
            "idle", "copying", "loading", "ready", "busy", "stopping", "error"));
    private static final Set<String> ERROR_CODES = new HashSet<>(Arrays.asList(
            "lease", "state", "text", "too_long", "rate", "range", "model", "request"));

    static final class ProtoError extends IllegalArgumentException {
        final String code;

        ProtoError(String code) {
            super(code);
            this.code = code;
        }
    }

    private LinkProto() {}

    static byte[] frame(byte[] value) {
        ByteBuffer buffer = ByteBuffer.allocate(4 + value.length);
        buffer.putInt(value.length);
        buffer.put(value);
        return buffer.array();
    }

    static boolean valid_label(Object label) {
        return label instanceof String text && LABEL.matcher(text).matches();
    }

    static String code(String pc_label, byte[] key) {
        byte[] digest = sha256(join(frame(CODE_PREFIX), frame(utf8(pc_label)), frame(key)));
        int number = new BigInteger(1, digest).mod(BigInteger.valueOf(1000000)).intValue();
        String digits = Integer.toString(number);
        return zeros(6 - digits.length()) + digits;
    }

    static String pc_id(byte[] key) {
        return hex(Arrays.copyOf(sha256(key), PC_ID_BYTES));
    }

    static byte[] unhex(Object value, Object size) {
        if (!(value instanceof String text) || !(size instanceof Number || size instanceof Boolean)) return null;
        double bytes = size instanceof Boolean flag ? (flag ? 1 : 0) : ((Number) size).doubleValue();
        if (text.length() != bytes * 2 || !HEX.matcher(text).matches()) return null;
        byte[] result = new byte[text.length() / 2];
        for (int i = 0; i < result.length; i++) {
            result[i] = (byte) ((Character.digit(text.charAt(2 * i), 16) << 4)
                    | Character.digit(text.charAt(2 * i + 1), 16));
        }
        return result;
    }

    static String request_mac(Object key, Object epoch, Object method, Object target,
            Object range_value, Object nonce, Object body) {
        if (!(key instanceof byte[] keyBytes) || keyBytes.length != KEY_BYTES
                || !(epoch instanceof byte[] epochBytes) || epochBytes.length != EPOCH_BYTES
                || !(nonce instanceof byte[] nonceBytes) || nonceBytes.length != NONCE_BYTES
                || !(method instanceof String verb) || !(verb.equals("GET") || verb.equals("POST"))
                || !(target instanceof String path) || !ascii(path)
                || !(range_value instanceof String range) || !ascii(range)
                || !(body instanceof byte[] bodyBytes)) throw new ProtoError("request");
        return hmac(keyBytes, REQUEST_PREFIX, epochBytes, asciiBytes(verb), asciiBytes(path),
                asciiBytes(range), nonceBytes, sha256(bodyBytes));
    }

    static String reply_mac(Object key, Object nonce, Object status, Object content_range, Object body) {
        if (!(key instanceof byte[] keyBytes) || keyBytes.length != KEY_BYTES
                || !(nonce instanceof byte[] nonceBytes) || nonceBytes.length != NONCE_BYTES
                || !integer(status) || number(status).compareTo(BigInteger.valueOf(100)) < 0
                || number(status).compareTo(BigInteger.valueOf(599)) > 0
                || !(content_range instanceof String range) || !ascii(range)
                || (body != null && !(body instanceof byte[]))
                || (body == null && !((number(status).intValue() == 200 && range.isEmpty())
                        || (number(status).intValue() == 206 && !range.isEmpty())))
                || (body != null && !range.isEmpty())) throw new ProtoError("request");
        byte[] hash = body == null ? new byte[0] : sha256((byte[]) body);
        return hmac(keyBytes, REPLY_PREFIX, nonceBytes,
                asciiBytes(number(status).toString()), asciiBytes(range), hash);
    }

    static boolean same_mac(Object a, Object b) {
        byte[] first = unhex(a, 32);
        byte[] second = unhex(b, 32);
        return first != null && second != null && MessageDigest.isEqual(first, second);
    }

    static byte[] dumps(Object obj) {
        validateJson(obj);
        StringBuilder out = new StringBuilder();
        writeJson(obj, 0, out);
        return utf8(out.toString());
    }

    static Map<String, Object> loads(Object raw, Object limit) {
        if (!(raw instanceof byte[] bytes) || !integer(limit) || number(limit).signum() < 0) {
            throw new ProtoError("request");
        }
        if (BigInteger.valueOf(bytes.length).compareTo(number(limit)) > 0) throw new ProtoError("too_long");
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (byte value : bytes) {
            int current = value & 255;
            if (inString) {
                if (escaped) escaped = false;
                else if (current == 92) escaped = true;
                else if (current == 34) inString = false;
            } else if (current == 34) inString = true;
            else if (current == 123 || current == 91) {
                if (++depth > 4) throw new ProtoError("request");
            } else if (current == 125 || current == 93) depth--;
        }
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException invalid) {
            throw new ProtoError("request");
        }
        Object result = new JsonReader(text).read();
        if (!(result instanceof Map<?, ?> map)) throw new ProtoError("request");
        return castMap(map);
    }

    static List<Object> parse_target(Object method, Object target) {
        if (!(method instanceof String verb) || !(target instanceof String path)) throw new ProtoError("request");
        for (String[] route : new String[][] {{"GET", "/v1/hello", "hello"},
                {"POST", "/v1/enrol", "enrol"}, {"POST", "/v1/status", "status"},
                {"POST", "/v1/advertise", "advertise"}, {"GET", "/v1/app-control", "app_control"}}) {
            if (verb.equals(route[0]) && path.equals(route[1])) return tuple(route[2]);
        }
        Matcher match;
        if (verb.equals("GET")) {
            match = LANE_WORK.matcher(path);
            if (match.matches()) return tuple("lane_work", match.group(1), Long.parseLong(match.group(2)));
            match = WORK.matcher(path);
            if (match.matches()) return tuple("work", Long.parseLong(match.group(1)));
            match = MODEL.matcher(path);
            if (match.matches()) return tuple("model", match.group(1));
        }
        if (verb.equals("POST")) {
            match = LANE_STATUS.matcher(path);
            if (match.matches()) return tuple("lane_status", match.group(1));
            match = TEXT.matcher(path);
            if (match.matches()) return tuple("text", unhex(match.group(1), LEASE_BYTES));
        }
        throw new ProtoError("request");
    }

    static List<Object> parse_range(Object value, Object total) {
        if (!(value instanceof String text) || !integer(total)) throw new ProtoError("range");
        Matcher match = RANGE.matcher(text);
        if (!match.matches()) throw new ProtoError("range");
        BigInteger size = number(total);
        int width = size.toString().length();
        if (size.signum() <= 0 || match.group(1).length() > width || match.group(2).length() > width) {
            throw new ProtoError("range");
        }
        BigInteger start = new BigInteger(match.group(1));
        BigInteger end = new BigInteger(match.group(2));
        if (start.compareTo(end) > 0 || end.compareTo(size) >= 0) throw new ProtoError("range");
        return tuple(compact(start), compact(end));
    }

    static String content_range(long start, long end, long total) {
        return "bytes " + start + "-" + end + "/" + total;
    }

    static List<Object> parse_enrol(Object raw) {
        Map<String, Object> obj = loads(raw, ENROL_BODY_LIMIT);
        keys(obj, "pc_label", "key");
        byte[] key = unhex(obj.get("key"), KEY_BYTES);
        if (!valid_label(obj.get("pc_label")) || key == null) throw new ProtoError("request");
        return tuple(obj.get("pc_label"), key);
    }

    static Map<String, Object> parse_status(Object raw) {
        Map<String, Object> obj = loads(raw, STATUS_BODY_LIMIT);
        if (obj.containsKey("lead_label")) {
            keys(obj, "state", "lease", "copied", "total", "gpu", "tokens", "tps", "error", "lead_label");
        } else {
            keys(obj, "state", "lease", "copied", "total", "gpu", "tokens", "tps", "error");
        }
        if (obj.get("lead_label") != null && !valid_model_label(obj.get("lead_label"))) throw new ProtoError("request");
        if (!STATES.contains(obj.get("state"))) throw new ProtoError("request");
        if (obj.get("lease") != null) {
            byte[] lease = unhex(obj.get("lease"), LEASE_BYTES);
            if (lease == null) throw new ProtoError("request");
            obj.put("lease", lease);
        }
        for (String field : Arrays.asList("copied", "total", "tokens")) {
            if (obj.get(field) != null && !whole(obj.get(field))) throw new ProtoError("request");
        }
        Object copied = obj.get("copied");
        Object total = obj.get("total");
        if ((copied == null) != (total == null)
                || (copied != null && number(copied).compareTo(number(total)) > 0)) throw new ProtoError("request");
        if (obj.get("gpu") != null && !gpu(obj.get("gpu"))) throw new ProtoError("request");
        Object tps = obj.get("tps");
        if (tps != null && !(tps instanceof Number) || tps instanceof Number
                && (tps instanceof Double && !Double.isFinite((Double) tps)
                        || ((Number) tps).doubleValue() < 0 || ((Number) tps).doubleValue() > 100000)) {
            throw new ProtoError("request");
        }
        Object error = obj.get("error");
        if (error != null && (!(error instanceof String text) || !ERROR.matcher(text).matches())) {
            throw new ProtoError("request");
        }
        if ((error != null) != "error".equals(obj.get("state"))) throw new ProtoError("request");
        return obj;
    }

    static boolean valid_model_id(Object value) {
        return value instanceof String text && MODEL_ID.matcher(text).matches();
    }

    static boolean valid_model_label(Object value) {
        return value instanceof String text && text.codePointCount(0, text.length()) >= 1
                && text.codePointCount(0, text.length()) <= 64 && printable(text);
    }

    static List<Object> parse_advertise(Object raw) {
        Map<String, Object> obj = loads(raw, STATUS_BODY_LIMIT);
        keys(obj, "models");
        if (!(obj.get("models") instanceof List<?> models) || models.size() > 3) throw new ProtoError("request");
        Set<String> seen = new HashSet<>();
        for (Object model : models) {
            if (!(model instanceof Map<?, ?> map)) throw new ProtoError("request");
            Map<String, Object> item = castMap(map);
            keys(item, "id", "label", "maker", "gpu");
            Object id = item.get("id");
            if (!valid_model_id(id) || !seen.add((String) id)) throw new ProtoError("request");
            for (String field : Arrays.asList("label", "maker")) {
                Object value = item.get(field);
                int limit = field.equals("label") ? 64 : 32;
                if (!(value instanceof String text) || text.isEmpty() || text.length() > limit || !printable(text)) {
                    throw new ProtoError("request");
                }
            }
            if (item.get("gpu") != null && !gpu(item.get("gpu"))) throw new ProtoError("request");
        }
        return new ArrayList<>(models);
    }

    static Map<String, Object> parse_text(Object raw) {
        Map<String, Object> obj = loads(raw, TEXT_BODY_LIMIT);
        keys(obj, "offset", "text", "done", "finish");
        if (!whole(obj.get("offset")) || number(obj.get("offset")).compareTo(BigInteger.valueOf(MAX_ANSWER_BYTES)) > 0
                || !(obj.get("text") instanceof String) || !(obj.get("done") instanceof Boolean done)) {
            throw new ProtoError("request");
        }
        Object finish = obj.get("finish");
        if (done && !("stop".equals(finish) || "length".equals(finish)) || !done && finish != null) {
            throw new ProtoError("request");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("offset", obj.get("offset"));
        result.put("data", utf8((String) obj.get("text")));
        result.put("done", done);
        result.put("finish", finish);
        return result;
    }

    static byte[] hello_body(Object label, Object epoch, Object proto_version) {
        if (!version(proto_version) || !valid_label(label)
                || !(epoch instanceof byte[] bytes) || bytes.length != EPOCH_BYTES) throw new ProtoError("request");
        Map<String, Object> obj = new LinkedHashMap<>();
        obj.put("proto", proto_version);
        obj.put("label", label);
        obj.put("epoch", hex(bytes));
        return dumps(obj);
    }

    static byte[] hello_body(Object label, Object epoch) {
        return hello_body(label, epoch, LEGACY_PROTO);
    }

    static byte[] app_control_body(Object key) {
        if (unhex(key, KEY_BYTES) == null) throw new ProtoError("request");
        return dumps(single("key", key));
    }

    static byte[] status_reply(Object cancel, Object proto_version) {
        if (!version(proto_version) || cancel != null && (!(cancel instanceof byte[] bytes) || bytes.length != LEASE_BYTES)) {
            throw new ProtoError("request");
        }
        Map<String, Object> obj = new LinkedHashMap<>();
        obj.put("cancel", cancel == null ? null : hex((byte[]) cancel));
        if (number(proto_version).intValue() >= 2) obj.put("proto", proto_version);
        return dumps(obj);
    }

    static byte[] status_reply(Object cancel) {
        return status_reply(cancel, LEGACY_PROTO);
    }

    static byte[] work_reply(Object lease, Object model_sha256, Object question, Object partial) {
        if (!(lease instanceof byte[] bytes) || bytes.length != LEASE_BYTES
                || unhex(model_sha256, 32) == null || !(question instanceof String)
                || !(partial instanceof String)) throw new ProtoError("request");
        boundedText((String) question, MAX_QUESTION_BYTES);
        boundedText((String) partial, MAX_ANSWER_BYTES);
        Map<String, Object> obj = new LinkedHashMap<>();
        obj.put("lease", hex(bytes));
        obj.put("model_sha256", model_sha256);
        obj.put("question", question);
        obj.put("partial", partial);
        byte[] raw = dumps(obj);
        if (raw.length > WORK_REPLY_LIMIT) throw new ProtoError("too_long");
        return raw;
    }

    static byte[] extra_work_reply(Object lease, Object model_id, Object question, Object partial) {
        if (!valid_model_id(model_id)) throw new ProtoError("request");
        work_reply(lease, zeros(64), question, partial);
        Map<String, Object> obj = new LinkedHashMap<>();
        obj.put("lease", hex((byte[]) lease));
        obj.put("model_id", model_id);
        obj.put("question", question);
        obj.put("partial", partial);
        byte[] raw = dumps(obj);
        if (raw.length > WORK_REPLY_LIMIT) throw new ProtoError("too_long");
        return raw;
    }

    static byte[] text_reply(Object acked) {
        if (!whole(acked) || number(acked).compareTo(BigInteger.valueOf(MAX_ANSWER_BYTES)) > 0) {
            throw new ProtoError("request");
        }
        return dumps(single("acked", acked));
    }

    static byte[] stored_reply(Object stored) {
        if (!whole(stored) || number(stored).compareTo(BigInteger.valueOf(MAX_ANSWER_BYTES)) > 0) {
            throw new ProtoError("request");
        }
        return dumps(single("stored", stored));
    }

    static byte[] error_reply(Object code) {
        if (!(code instanceof String text) || !ERROR_CODES.contains(text)) throw new ProtoError("request");
        return dumps(single("error", text));
    }

    private static byte[] sha256(byte[] value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value);
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException(missing);
        }
    }

    private static String hmac(byte[] key, byte[]... values) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            for (byte[] value : values) mac.update(frame(value));
            return hex(mac.doFinal());
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private static byte[] join(byte[]... values) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] value : values) out.write(value, 0, value.length);
        return out.toByteArray();
    }

    private static byte[] utf8(String value) {
        try {
            ByteBuffer encoded = StandardCharsets.UTF_8.newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .encode(CharBuffer.wrap(value));
            byte[] bytes = new byte[encoded.remaining()];
            encoded.get(bytes);
            return bytes;
        } catch (CharacterCodingException invalid) {
            throw new ProtoError("text");
        }
    }

    private static byte[] asciiBytes(String value) {
        return value.getBytes(StandardCharsets.US_ASCII);
    }

    private static boolean ascii(String value) {
        for (int i = 0; i < value.length(); i++) if (value.charAt(i) > 127) return false;
        return true;
    }

    private static boolean printable(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) < ' ' || value.charAt(i) > '~') return false;
        }
        return true;
    }

    private static String hex(byte[] bytes) {
        char[] digits = "0123456789abcdef".toCharArray();
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            out[i * 2] = digits[(bytes[i] >>> 4) & 15];
            out[i * 2 + 1] = digits[bytes[i] & 15];
        }
        return new String(out);
    }

    private static String zeros(int count) {
        StringBuilder out = new StringBuilder(count);
        for (int i = 0; i < count; i++) out.append('0');
        return out.toString();
    }

    private static List<Object> tuple(Object... values) {
        return new ArrayList<>(Arrays.asList(values));
    }

    private static Map<String, Object> single(String name, Object value) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(name, value);
        return out;
    }

    private static boolean integer(Object value) {
        return value instanceof Byte || value instanceof Short || value instanceof Integer
                || value instanceof Long || value instanceof BigInteger;
    }

    private static BigInteger number(Object value) {
        return value instanceof BigInteger big ? big : BigInteger.valueOf(((Number) value).longValue());
    }

    private static Object compact(BigInteger value) {
        return value.bitLength() <= 63 ? value.longValue() : value;
    }

    private static boolean whole(Object value) {
        return integer(value) && number(value).signum() >= 0
                && number(value).compareTo(BigInteger.valueOf(MAX_WHOLE)) <= 0;
    }

    private static boolean version(Object value) {
        return integer(value) && (number(value).equals(BigInteger.valueOf(LEGACY_PROTO))
                || number(value).equals(BigInteger.valueOf(PROTO)));
    }

    private static void keys(Map<String, Object> obj, String... expected) {
        if (!obj.keySet().equals(new HashSet<>(Arrays.asList(expected)))) throw new ProtoError("request");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> value) {
        return (Map<String, Object>) value;
    }

    private static boolean gpu(Object value) {
        if (!(value instanceof Map<?, ?> map)) return false;
        Map<String, Object> item = castMap(map);
        keys(item, "name", "memory_mb", "driver");
        for (String field : Arrays.asList("name", "driver")) {
            Object text = item.get(field);
            int limit = field.equals("name") ? 64 : 32;
            if (!(text instanceof String str) || str.length() > limit || !printable(str)) return false;
        }
        return whole(item.get("memory_mb"));
    }

    private static void boundedText(String value, int limit) {
        for (int i = 0; i < value.length(); i++) {
            char current = value.charAt(i);
            if (current < 32 && current != '\n' && current != '\t') throw new ProtoError("text");
        }
        if (utf8(value).length > limit) throw new ProtoError("too_long");
    }

    private static void validateJson(Object root) {
        ArrayDeque<Object[]> pending = new ArrayDeque<>();
        pending.push(new Object[] {root, 0});
        while (!pending.isEmpty()) {
            Object[] next = pending.pop();
            Object value = next[0];
            int depth = (int) next[1];
            if (value instanceof String text) {
                boundedText(text, Integer.MAX_VALUE);
            } else if (value instanceof Map<?, ?> map) {
                if (depth >= 4) throw new ProtoError("request");
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    pending.push(new Object[] {entry.getKey(), depth + 1});
                    pending.push(new Object[] {entry.getValue(), depth + 1});
                }
            } else if (value instanceof List<?> list) {
                if (depth >= 4) throw new ProtoError("request");
                for (Object item : list) pending.push(new Object[] {item, depth + 1});
            } else if (integer(value)) {
                if (!whole(value)) throw new ProtoError("request");
            } else if (value instanceof Double || value instanceof Float) {
                if (!decimal(value)) throw new ProtoError("request");
            } else if (value != null && !(value instanceof Boolean)) {
                throw new ProtoError("request");
            }
        }
    }

    private static boolean decimal(Object value) {
        return DECIMAL.matcher(value.toString()).matches()
                && Double.isFinite(((Number) value).doubleValue())
                && ((Number) value).doubleValue() <= 100000;
    }

    private static String jsonKey(Object value) {
        if (value instanceof String text) return text;
        if (value == null) return "null";
        if (value instanceof Boolean flag) return flag ? "true" : "false";
        if (integer(value) || value instanceof Double || value instanceof Float) return value.toString();
        throw new ProtoError("request");
    }

    private static void writeJson(Object value, int depth, StringBuilder out) {
        if (value == null) {
            out.append("null");
        } else if (value instanceof Boolean flag) {
            out.append(flag ? "true" : "false");
        } else if (value instanceof String text) {
            boundedText(text, Integer.MAX_VALUE);
            out.append('"');
            for (int i = 0; i < text.length(); i++) {
                char current = text.charAt(i);
                if (current == '"' || current == '\\') out.append('\\').append(current);
                else if (current == '\n') out.append("\\n");
                else if (current == '\t') out.append("\\t");
                else out.append(current);
            }
            out.append('"');
        } else if (integer(value)) {
            if (!whole(value)) throw new ProtoError("request");
            out.append(number(value));
        } else if (value instanceof Double || value instanceof Float) {
            String text = value.toString();
            if (!decimal(value)) throw new ProtoError("request");
            out.append(text);
        } else if (value instanceof Map<?, ?> map) {
            if (depth >= 4) throw new ProtoError("request");
            out.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) out.append(',');
                first = false;
                writeJson(jsonKey(entry.getKey()), depth + 1, out);
                out.append(':');
                writeJson(entry.getValue(), depth + 1, out);
            }
            out.append('}');
        } else if (value instanceof List<?> list) {
            if (depth >= 4) throw new ProtoError("request");
            out.append('[');
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) out.append(',');
                writeJson(list.get(i), depth + 1, out);
            }
            out.append(']');
        } else {
            throw new ProtoError("request");
        }
    }

    private static final class JsonReader {
        private final String source;
        private int offset;

        JsonReader(String source) {
            this.source = source;
        }

        Object read() {
            Object result = value(0);
            space();
            if (offset != source.length()) throw new ProtoError("request");
            return result;
        }

        private void space() {
            while (offset < source.length()) {
                char current = source.charAt(offset);
                if (current != ' ' && current != '\t' && current != '\r' && current != '\n') break;
                offset++;
            }
        }

        private boolean take(char expected) {
            space();
            if (offset < source.length() && source.charAt(offset) == expected) {
                offset++;
                return true;
            }
            return false;
        }

        private void require(char expected) {
            if (!take(expected)) throw new ProtoError("request");
        }

        private Object value(int depth) {
            space();
            if (offset >= source.length()) throw new ProtoError("request");
            char current = source.charAt(offset);
            if (current == '{') {
                if (depth >= 4) throw new ProtoError("request");
                offset++;
                Map<String, Object> obj = new LinkedHashMap<>();
                if (!take('}')) {
                    do {
                        space();
                        if (offset >= source.length() || source.charAt(offset) != '"') throw new ProtoError("request");
                        String name = string();
                        require(':');
                        if (obj.containsKey(name)) throw new ProtoError("request");
                        obj.put(name, value(depth + 1));
                    } while (take(','));
                    require('}');
                }
                return obj;
            }
            if (current == '[') {
                if (depth >= 4) throw new ProtoError("request");
                offset++;
                List<Object> items = new ArrayList<>();
                if (!take(']')) {
                    do {
                        items.add(value(depth + 1));
                    } while (take(','));
                    require(']');
                }
                return items;
            }
            if (current == '"') return string();
            if (source.startsWith("true", offset)) {
                offset += 4;
                return true;
            }
            if (source.startsWith("false", offset)) {
                offset += 5;
                return false;
            }
            if (source.startsWith("null", offset)) {
                offset += 4;
                return null;
            }
            return numeric();
        }

        private String string() {
            offset++;
            StringBuilder out = new StringBuilder();
            while (offset < source.length()) {
                char current = source.charAt(offset++);
                if (current == '"') return out.toString();
                if (current == '\\') {
                    if (offset >= source.length()) throw new ProtoError("request");
                    current = source.charAt(offset++);
                    switch (current) {
                        case '"', '\\', '/' -> out.append(current);
                        case 'b' -> out.append('\b');
                        case 'f' -> out.append('\f');
                        case 'n' -> out.append('\n');
                        case 'r' -> out.append('\r');
                        case 't' -> out.append('\t');
                        case 'u' -> {
                            if (offset + 4 > source.length()) throw new ProtoError("request");
                            int point = 0;
                            for (int i = 0; i < 4; i++) {
                                int digit = jsonHex(source.charAt(offset++));
                                if (digit < 0) throw new ProtoError("request");
                                point = (point << 4) | digit;
                            }
                            out.append((char) point);
                        }
                        default -> throw new ProtoError("request");
                    }
                } else {
                    if (current < 32) throw new ProtoError("request");
                    out.append(current);
                }
            }
            throw new ProtoError("request");
        }

        private Object numeric() {
            int start = offset;
            if (source.charAt(offset) == '-') offset++;
            if (offset >= source.length()) throw new ProtoError("request");
            char first = source.charAt(offset);
            if (first == '0') offset++;
            else if (first >= '1' && first <= '9') {
                do { offset++; } while (offset < source.length() && digit(source.charAt(offset)));
            } else throw new ProtoError("request");
            boolean decimal = false;
            if (offset < source.length() && source.charAt(offset) == '.') {
                decimal = true;
                offset++;
                if (offset >= source.length() || !digit(source.charAt(offset))) throw new ProtoError("request");
                do { offset++; } while (offset < source.length() && digit(source.charAt(offset)));
            }
            if (offset < source.length() && (source.charAt(offset) == 'e' || source.charAt(offset) == 'E')) {
                decimal = true;
                offset++;
                if (offset < source.length() && (source.charAt(offset) == '+' || source.charAt(offset) == '-')) offset++;
                if (offset >= source.length() || !digit(source.charAt(offset))) throw new ProtoError("request");
                do { offset++; } while (offset < source.length() && digit(source.charAt(offset)));
            }
            String token = source.substring(start, offset);
            if (decimal) {
                if (!DECIMAL.matcher(token).matches()) throw new ProtoError("request");
                double value = Double.parseDouble(token);
                if (!Double.isFinite(value) || value > 100000) throw new ProtoError("request");
                return value;
            }
            if (!INTEGER.matcher(token).matches() || token.length() == 16
                    && token.compareTo("9007199254740991") > 0) throw new ProtoError("request");
            return Long.parseLong(token);
        }

        private boolean digit(char value) {
            return value >= '0' && value <= '9';
        }

        private int jsonHex(char value) {
            if (value >= '0' && value <= '9') return value - '0';
            if (value >= 'a' && value <= 'f') return value - 'a' + 10;
            if (value >= 'A' && value <= 'F') return value - 'A' + 10;
            return -1;
        }
    }
}
