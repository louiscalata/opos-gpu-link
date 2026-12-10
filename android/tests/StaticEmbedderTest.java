package os.opos.launcher;

import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public final class StaticEmbedderTest {
    private static final byte[] VOCAB = "[UNK]\ngpu\nlink\n##s\n".getBytes(StandardCharsets.UTF_8);

    public static void main(String[] args) {
        byte[] model = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(4).putInt(2).putFloat(1).putFloat(0.5f).putFloat(2).putFloat(1)
                .put(new byte[] {127, 127, 6, 0, 0, 2, -3, 0}).array();
        StaticEmbedder embedder = load(model, VOCAB);
        if (embedder == null) throw new AssertionError("Fixture did not load");
        close(new float[] {0.6f, 0.8f}, embedder.embed("GPU link unknown"));
        close(new float[] {0, 1}, embedder.embed("GPU links"));
        close(new float[] {-0.6f, 0.8f}, embedder.embed("links"));
        close(new float[] {-0.6f, 0.8f}, embedder.embed("línks"));
        close(new float[] {0, 0}, embedder.embed("unknown"));
        close(new float[] {0, 0}, embedder.embed(""));

        thatUnavailable(load(null, VOCAB));
        thatUnavailable(load(model, null));
        thatUnavailable(load(Arrays.copyOf(model, 7), VOCAB));
        thatUnavailable(load(Arrays.copyOf(model, 31), VOCAB));
        thatUnavailable(load(Arrays.copyOf(model, 33), VOCAB));
        thatUnavailable(load(model, "[UNK]\ngpu\ngpu\n##s\n".getBytes(StandardCharsets.UTF_8)));
        thatUnavailable(load(model, Arrays.copyOf(VOCAB, 11)));
        thatUnavailable(load(model, new byte[] {(byte) 0xff}));
        byte[] badScale = model.clone();
        ByteBuffer.wrap(badScale).order(ByteOrder.LITTLE_ENDIAN).putFloat(8, Float.NaN);
        thatUnavailable(load(badScale, VOCAB));
        byte[] badShape = model.clone();
        ByteBuffer.wrap(badShape).order(ByteOrder.LITTLE_ENDIAN).putInt(0, Integer.MAX_VALUE);
        thatUnavailable(load(badShape, VOCAB));
    }

    private static StaticEmbedder load(byte[] model, byte[] vocab) {
        return StaticEmbedder.load(name -> {
            byte[] data = name.endsWith("vocab.txt") ? vocab : model;
            if (data == null) throw new FileNotFoundException(name);
            return new ByteArrayInputStream(data);
        }, 4, 2);
    }

    private static void thatUnavailable(StaticEmbedder embedder) {
        if (embedder != null) throw new AssertionError("Invalid bundle loaded");
    }

    private static void close(float[] expected, float[] actual) {
        if (actual.length == expected.length) {
            for (int i = 0; i < actual.length; i++) {
                if (!(Math.abs(actual[i] - expected[i]) < 1e-6)) break;
                if (i == actual.length - 1) return;
            }
        }
        throw new AssertionError("Expected " + Arrays.toString(expected) + ", got " + Arrays.toString(actual));
    }
}
