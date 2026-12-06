package os.opos.launcher;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Parses a single companion request body without transport or pairing state. */
final class PlayEnrolFrame {
    // gpu_link_play_pair.py: VERSION, SECRET_BYTES, and MAX_LABEL_BYTES.
    private static final byte[] VERSION = "play-pair-v1".getBytes(StandardCharsets.US_ASCII);
    private static final int SECRET_BYTES = 32;
    private static final int MAX_LABEL_BYTES = 64;
    // phone-service/src/opos/gpu_link.py: body_limit() for enrol.
    static final int MAX_BODY = 1_024;

    // gpu_link_network_mode.py: _send(); gpu_link_play_pair.py: commitment(), _check(), confirm_tag().
    enum Step {
        COMMIT("commit", MAX_LABEL_BYTES, SECRET_BYTES),
        REVEAL("reveal", SECRET_BYTES, SECRET_BYTES),
        COMPANION_CONFIRM("companion-confirm", SECRET_BYTES),
        COMPANION_SAVED("companion-saved", SECRET_BYTES);

        private final byte[] name;
        private final int[] sizes;

        Step(String name, int... sizes) {
            this.name = name.getBytes(StandardCharsets.US_ASCII);
            this.sizes = sizes;
        }
    }

    static final class Parsed {
        private final Step step;
        private final byte[][] fields;

        private Parsed(Step step, byte[][] fields) {
            this.step = step;
            this.fields = fields;
        }

        Step step() { return step; }
        byte[] field(int index) { return fields[index].clone(); }
        int fieldCount() { return fields.length; }
    }

    private PlayEnrolFrame() {}

    /** Returns null for a refused body. */
    static Parsed parse(byte[] body) {
        if (body == null || body.length > MAX_BODY) return null;
        ByteBuffer input = ByteBuffer.wrap(body);
        if (!Arrays.equals(VERSION, readField(input, VERSION.length, VERSION.length))) return null;
        byte[] name = readField(input, 1, Step.COMPANION_CONFIRM.name.length);
        for (Step step : Step.values()) {
            if (!Arrays.equals(step.name, name)) continue;
            byte[][] fields = new byte[step.sizes.length][];
            for (int i = 0; i < fields.length; i++) {
                int maximum = step.sizes[i];
                // gpu_link_play_pair.py: check_label() requires at least one byte.
                int minimum = step == Step.COMMIT && i == 0 ? 1 : maximum;
                fields[i] = readField(input, minimum, maximum);
                if (fields[i] == null) return null;
            }
            return input.hasRemaining() ? null : new Parsed(step, fields);
        }
        return null;
    }

    private static byte[] readField(ByteBuffer input, int minimum, int maximum) {
        // gpu_link_play_pair.py: frame() uses a big-endian unsigned 32-bit length.
        if (input.remaining() < Integer.BYTES) return null;
        long length = Integer.toUnsignedLong(input.getInt());
        if (length < minimum || length > maximum || length > input.remaining()) return null;
        byte[] field = new byte[(int) length];
        input.get(field);
        return field;
    }
}
