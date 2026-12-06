package os.opos.launcher;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

public final class PlayEnrolFrameTest {
    // gpu_link_play_pair.py: VERSION, SECRET_BYTES, MAX_LABEL_BYTES and frame().
    static final byte[] SECRET = new byte[32];
    private static final String VERSION = "play-pair-v1";
    private static final int MAX_LABEL = 64;

    static byte[] message(String step, byte[]... fields) {
        return messageWithVersion(VERSION, step, fields);
    }

    private static byte[] messageWithVersion(String version, String step, byte[]... fields) {
        var body = new ByteArrayOutputStream();
        append(body, version.getBytes(StandardCharsets.US_ASCII));
        append(body, step.getBytes(StandardCharsets.US_ASCII));
        for (byte[] field : fields) append(body, field);
        return body.toByteArray();
    }

    private static void append(ByteArrayOutputStream body, byte[] field) {
        body.writeBytes(ByteBuffer.allocate(Integer.BYTES).putInt(field.length).array());
        body.writeBytes(field);
    }

    static Map<String, byte[]> malformedBodies() {
        byte[] commit = message("commit", new byte[] {'x'}, SECRET);
        var malformed = new LinkedHashMap<String, byte[]>();
        malformed.put("wrong version", messageWithVersion("play-pair-v2", "commit", new byte[] {'x'}, SECRET));
        malformed.put("unknown step", message("phone-approved", SECRET));
        malformed.put("missing field", message("commit", new byte[] {'x'}));
        malformed.put("extra field", message("commit", new byte[] {'x'}, SECRET, SECRET));
        malformed.put("empty label", message("commit", new byte[0], SECRET));
        malformed.put("oversize label", message("commit", new byte[MAX_LABEL + 1], SECRET));
        malformed.put("short commitment", message("commit", new byte[] {'x'}, new byte[SECRET.length - 1]));
        malformed.put("short reveal key", message("reveal", new byte[SECRET.length - 1], SECRET));
        malformed.put("short reveal nonce", message("reveal", SECRET, new byte[SECRET.length - 1]));
        malformed.put("long confirm tag", message("companion-confirm", new byte[SECRET.length + 1]));
        malformed.put("short saved tag", message("companion-saved", new byte[SECRET.length - 1]));
        malformed.put("truncated prefix", Arrays.copyOf(commit, Integer.BYTES - 1));
        malformed.put("prefix beyond remaining bytes", Arrays.copyOf(commit, commit.length - 1));
        byte[] unsignedLength = commit.clone();
        ByteBuffer.wrap(unsignedLength).putInt(0, -1);
        malformed.put("unsigned oversize prefix", unsignedLength);
        malformed.put("trailing byte", Arrays.copyOf(commit, commit.length + 1));
        malformed.put("oversize body", new byte[PlayEnrolFrame.MAX_BODY + 1]);
        return malformed;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void checkFrame(PlayEnrolFrame.Step step, String name, byte[]... fields) {
        PlayEnrolFrame.Parsed parsed = PlayEnrolFrame.parse(message(name, fields));
        check(parsed != null && parsed.step() == step && parsed.fieldCount() == fields.length, name);
        for (int i = 0; i < fields.length; i++)
            check(Arrays.equals(fields[i], parsed.field(i)), name + " field " + i);
    }

    public static void main(String[] args) {
        byte[] value = SECRET.clone();
        value[0] = (byte) 0xff;
        checkFrame(PlayEnrolFrame.Step.COMMIT, "commit", new byte[] {'x'}, value);
        checkFrame(PlayEnrolFrame.Step.COMMIT, "commit", new byte[MAX_LABEL], value);
        checkFrame(PlayEnrolFrame.Step.REVEAL, "reveal", SECRET, value);
        checkFrame(PlayEnrolFrame.Step.COMPANION_CONFIRM, "companion-confirm", value);
        checkFrame(PlayEnrolFrame.Step.COMPANION_SAVED, "companion-saved", value);
        malformedBodies().forEach((description, body) -> check(PlayEnrolFrame.parse(body) == null, description));
        System.out.println("PlayEnrolFrameTest: OK");
    }
}
