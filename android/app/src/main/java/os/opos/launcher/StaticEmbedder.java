package os.opos.launcher;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

final class StaticEmbedder {
    static final String MODEL_ASSET = "embed/potion-base-8M-int8.bin";
    static final String VOCAB_ASSET = "embed/vocab.txt";
    private static final int POTION_ROWS = 29_528;
    private static final int POTION_DIMENSIONS = 256;

    @FunctionalInterface
    interface AssetSource {
        InputStream open(String assetPath) throws IOException;
    }

    private final WordPieceTokenizer tokenizer;
    private final int dimensions;
    private final float[] scales;
    private final byte[] weights;

    private StaticEmbedder(WordPieceTokenizer tokenizer, int dimensions, float[] scales, byte[] weights) {
        this.tokenizer = tokenizer;
        this.dimensions = dimensions;
        this.scales = scales;
        this.weights = weights;
    }

    // Call on the background worker at first use. A null result leaves keyword search available.
    static StaticEmbedder load(AssetSource assets) {
        return load(assets, POTION_ROWS, POTION_DIMENSIONS);
    }

    static StaticEmbedder load(AssetSource assets, int rows, int dimensions) {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(assets.open(MODEL_ASSET)))) {
            if (Integer.reverseBytes(in.readInt()) != rows
                    || Integer.reverseBytes(in.readInt()) != dimensions) return null;
            Map<String, Integer> vocabulary = readVocabulary(assets, rows);
            if (vocabulary == null) return null;

            float[] scales = new float[rows];
            for (int i = 0; i < rows; i++) {
                float scale = Float.intBitsToFloat(Integer.reverseBytes(in.readInt()));
                if (!Float.isFinite(scale) || scale <= 0) return null;
                scales[i] = scale;
            }
            byte[] weights = new byte[rows * dimensions];
            in.readFully(weights);
            if (in.read() != -1) return null;
            return new StaticEmbedder(new WordPieceTokenizer(vocabulary), dimensions, scales, weights);
        } catch (IOException e) {
            return null;
        }
    }

    private static Map<String, Integer> readVocabulary(AssetSource assets, int rows) throws IOException {
        Map<String, Integer> vocabulary = new HashMap<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                assets.open(VOCAB_ASSET), StandardCharsets.UTF_8.newDecoder()))) {
            for (int id = 0; id < rows; id++) {
                String token = reader.readLine();
                if (token == null || token.isEmpty() || vocabulary.putIfAbsent(token, id) != null) return null;
            }
            return reader.readLine() == null && vocabulary.containsKey("[UNK]") ? vocabulary : null;
        }
    }

    float[] embed(String text) {
        double[] sum = new double[dimensions];
        tokenizer.forEachToken(text, id -> {
            int offset = id * dimensions;
            double scale = scales[id];
            for (int i = 0; i < dimensions; i++) sum[i] += weights[offset + i] * scale;
        });
        double squares = 0;
        for (double value : sum) squares += value * value;
        float[] vector = new float[dimensions];
        if (squares > 0) {
            // Dividing the sum by the token count cancels out during L2 normalization.
            double norm = Math.sqrt(squares);
            for (int i = 0; i < dimensions; i++) vector[i] = (float) (sum[i] / norm);
        }
        return vector;
    }
}
