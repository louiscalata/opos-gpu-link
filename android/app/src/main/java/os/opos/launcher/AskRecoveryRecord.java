package os.opos.launcher;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Bounded, versioned comparison data for an admitted ask; contains no answer bodies. */
final class AskRecoveryRecord {
    private static final int VERSION = 3;
    private static final int MAX_ENCODED = 100_000;
    private static final int MAX_FIELD = 16_384;

    final AskRecoveryPolicy.Attempt attempt;
    final long startedAtMs, submittedAtWallMs;
    final int bootCount;
    final boolean retrying;
    final long packageUpdatedAtMs;

    AskRecoveryRecord(AskRecoveryPolicy.Attempt attempt, long startedAtMs,
                      long submittedAtWallMs, int bootCount, boolean retrying) {
        this(attempt, startedAtMs, submittedAtWallMs, bootCount, retrying, 0);
    }

    AskRecoveryRecord(AskRecoveryPolicy.Attempt attempt, long startedAtMs,
                      long submittedAtWallMs, int bootCount, boolean retrying,
                      long packageUpdatedAtMs) {
        if (attempt == null) throw new IllegalArgumentException("Missing attempt");
        this.attempt = attempt;
        this.startedAtMs = startedAtMs;
        this.submittedAtWallMs = submittedAtWallMs;
        this.bootCount = bootCount;
        this.retrying = retrying;
        this.packageUpdatedAtMs = packageUpdatedAtMs;
    }

    boolean matchesInstallation(long currentUpdatedAtMs) {
        return currentUpdatedAtMs > 0 && packageUpdatedAtMs == currentUpdatedAtMs;
    }

    String encode() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(VERSION);
            field(out, attempt.question);
            field(out, attempt.requestId);
            out.writeInt(attempt.before.size());
            for (Map.Entry<String, AskRecoveryPolicy.Answer> entry : attempt.before.entrySet()) {
                if (!PaneKeys.valid(entry.getKey())) throw new IOException("Invalid pane");
                AskRecoveryPolicy.Answer answer = entry.getValue();
                if (!Double.isFinite(answer.asked)) throw new IOException("Invalid time");
                field(out, entry.getKey());
                field(out, answer.id);
                out.writeDouble(answer.asked);
            }
            out.writeLong(startedAtMs);
            out.writeLong(submittedAtWallMs);
            out.writeInt(bootCount);
            out.writeBoolean(retrying);
            out.writeLong(packageUpdatedAtMs);
        }
        String encoded = Base64.getEncoder().encodeToString(bytes.toByteArray());
        if (encoded.length() > MAX_ENCODED) throw new IOException("Recovery record too large");
        return encoded;
    }

    static AskRecoveryRecord decode(String encoded) throws IOException {
        if (encoded == null || encoded.length() > MAX_ENCODED) throw new IOException("Invalid record");
        final byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid record", invalid);
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int version = in.readInt();
            if (version < 1 || version > VERSION) throw new IOException("Unsupported record");
            String question = field(in);
            String requestId = version >= 2 ? field(in) : "";
            int count = in.readInt();
            if (count < 1 || count > PaneKeys.knownPanes().size()) throw new IOException("Invalid panes");
            List<String> panes = new ArrayList<>();
            Map<String, AskRecoveryPolicy.Answer> answers = new HashMap<>();
            for (int i = 0; i < count; i++) {
                String pane = field(in), id = field(in);
                double asked = in.readDouble();
                if (!PaneKeys.valid(pane) || answers.containsKey(pane) || !Double.isFinite(asked)) {
                    throw new IOException("Invalid pane baseline");
                }
                panes.add(pane);
                answers.put(pane, new AskRecoveryPolicy.Answer(id, "", asked, ""));
            }
            long started = in.readLong(), submitted = in.readLong();
            int boot = in.readInt();
            boolean retry = in.readBoolean();
            long packageUpdated = version >= 3 ? in.readLong() : 0;
            if (in.available() != 0 || question.isEmpty()) throw new IOException("Invalid record");
            return new AskRecoveryRecord(new AskRecoveryPolicy.Attempt(question, panes, answers, requestId),
                    started, submitted, boot, retry, packageUpdated);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid record", invalid);
        }
    }

    private static void field(DataOutputStream out, String value) throws IOException {
        if (value == null || value.length() > MAX_FIELD) throw new IOException("Invalid field");
        out.writeUTF(value);
    }

    private static String field(DataInputStream in) throws IOException {
        String value = in.readUTF();
        if (value.length() > MAX_FIELD) throw new IOException("Invalid field");
        return value;
    }
}
