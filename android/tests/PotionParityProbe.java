package os.opos.launcher;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

public final class PotionParityProbe {
    public static void main(String[] args) throws Exception {
        Path assets = Path.of(args[0]);
        StaticEmbedder embedder = StaticEmbedder.load(name -> Files.newInputStream(assets.resolve(name)));
        if (embedder == null) throw new IllegalArgumentException("Invalid Potion assets");

        List<String> sentences = new ArrayList<>();
        try (BufferedReader input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            for (String line; (line = input.readLine()) != null;) {
                String sentence = new String(Base64.getDecoder().decode(line), StandardCharsets.UTF_8);
                sentences.add(sentence);
                System.out.println(Arrays.toString(embedder.embed(sentence)));
            }
        }
        if (sentences.isEmpty()) throw new IllegalArgumentException("No reference sentences");

        for (int i = 0; i < 1_000; i++) embedder.embed(sentences.get(i % sentences.size()));
        double checksum = 0;
        int turns = 5_000;
        long start = System.nanoTime();
        for (int i = 0; i < turns; i++) checksum += embedder.embed(sentences.get(i % sentences.size()))[0];
        double micros = (System.nanoTime() - start) / 1_000.0;
        System.err.printf(Locale.ROOT, "Embed %d turns: %.3f ms total, %.3f us/turn (checksum %.3f)%n",
                turns, micros / 1_000, micros / turns, checksum);
    }
}
