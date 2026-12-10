package os.opos.launcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

public final class ModelDisplayTest {
    public static void main(String[] args) throws IOException {
        equal("Nemotron 3.5 Bolt", ModelDisplay.label("NVIDIA Nemotron 3.5 Bolt E4B 4GB"));
        equal("Nemotron 3.5 Bolt", ModelDisplay.label("Nemotron-3.5-Bolt-E4B"));
        equal("Nemotron 3.5 Bolt", ModelDisplay.label("NVIDIA_Nemotron-3.5-Bolt-E4B"));
        equal("Nemotron 3.5 Bolt E2B", ModelDisplay.label("NVIDIA Nemotron 3.5 Bolt E2B 2GB"));
        equal("Nemotron 3.5 Bolt E2B", ModelDisplay.label("Nemotron-3.5-Bolt-E2B-Q4_K_M.gguf"));
        equal("Nemotron 3 Nano 4B", ModelDisplay.label("NVIDIA-Nemotron3-Nano-4B-Q4_K_M.gguf"));
        equal("Nemotron 3 Nano 4B", ModelDisplay.label("nemotron-3-nano-4b-q4km.gguf"));
        equal("Nemotron 3 Nano 4B", ModelDisplay.label("NVIDIA Nemotron 3 Nano 4B"));
        equal("OpenReasoning Nemotron 1.5B", ModelDisplay.label("OpenReasoning-Nemotron-1.5B-Q4_K_M.gguf"));
        equal("OpenReasoning Nemotron 1.5B", ModelDisplay.label("NVIDIA OpenReasoning Nemotron 1.5B"));
        equal("NVIDIA Llama 3.1 Nemotron Nano 4B v1.1 Q4_0", ModelDisplay.label("NVIDIA Llama 3.1 Nemotron Nano 4B v1.1 Q4_0"));
        equal("NVIDIA Nemotron 3 Nano 30B A3B", ModelDisplay.label("NVIDIA Nemotron 3 Nano 30B A3B"));
        equal("Llama 3.1 Nemotron Nano 4B", ModelDisplay.label("Llama 3.1 Nemotron Nano 4B"));
        equal("LFM2 1.2B (baseline)", ModelDisplay.label("Liquid AI LFM2-1.2B"));
        equal("LFM2 1.2B (baseline)", ModelDisplay.label("LFM2 1.2B (baseline)"));
        equal("LFM2 (baseline)", ModelDisplay.label("LFM2"));
        equal("LFM2 2.6B (baseline)", ModelDisplay.label("LiquidAI_LFM2-2.6B"));
        equal("LFM2 1.2B (baseline)", ModelDisplay.label("LiquidAI_LFM2-1.2B"));
        equal("Qwen3.5-2B", ModelDisplay.label(" Qwen3.5-2B "));
        equal("Qwen3.5-2B", ModelDisplay.label("Alibaba Qwen3.5-2B"));
        equal("Granite 4.1 3B", ModelDisplay.label("Granite 4.1 3B"));
        equal("Granite 4.1 3B", ModelDisplay.label("IBM Granite 4.1 3B"));
        equal("Granite 4.1 3B", ModelDisplay.firstNonBlank("   ", "Granite 4.1 3B"));
        equal("Qwen3.5-2B", ModelDisplay.firstNonBlank(null, " Qwen3.5-2B "));
        int rows = 0;
        for (String row : Files.readAllLines(Paths.get("../docs/fallback-labels.tsv"), StandardCharsets.UTF_8)) {
            if (row.isEmpty() || row.startsWith("#")) continue;
            String[] cell = row.split("\t", -1);
            if (cell.length != 3) throw new AssertionError("fallback label row must have three cells");
            equal(cell[1], ModelDisplay.label(cell[0]));
            equal(cell[2], ModelDisplay.serving(cell[0]));
            rows++;
        }
        if (rows == 0) throw new AssertionError("no fallback label rows were read");
        // The shipped companion still lists these as fallbacks; never silently rename them.
        equal("Nemotron Mini 4B", ModelDisplay.label("Nemotron Mini 4B"));
        equal("Qwen2.5 1.5B", ModelDisplay.label("Qwen2.5 1.5B"));
        equal("Granite 4.0 Micro 3B", ModelDisplay.label("Granite 4.0 Micro 3B"));
        System.out.println("ModelDisplayTest OK");
    }

    private static void equal(String expected, String actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }
}
