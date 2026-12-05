// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * The plaintext of one saved answer: a versioned binary record, so a decoded record always has the field
 * types {@link AnswerStore.Record} needs. Encoding refuses strings that are not valid Unicode; decoding
 * refuses any other version, a bad flag or tag, a string that is not strict UTF-8, a length past the input,
 * and trailing bytes. Value checks stay in the store's start-up scan.
 */
final class AnswerRecordCodec {
    private static final int LEGACY_VERSION = 1;
    static final int VERSION = 2;
    /** Far above the largest valid record (a 4 KiB question and a 12 KiB answer). */
    static final int MAX_BYTES = 64 * 1024;

    private AnswerRecordCodec() {}

    static byte[] encode(AnswerStore.Record record) throws IOException {
        AnswerStore.Answer a = record.answer;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeByte(a.computerId == null ? LEGACY_VERSION : VERSION);
        out.writeLong(record.seq);
        optionalLong(out, record.finalOffset);
        optionalString(out, record.extraModelId);
        string(out, a.id);
        string(out, a.pane);
        string(out, a.question);
        string(out, a.state);
        string(out, a.text);
        out.writeLong(a.bytes);
        string(out, a.model);
        string(out, a.where);
        optionalLong(out, a.tokens);
        if (a.tps == null) {
            out.writeByte(0);
        } else if (a.tps instanceof Long) {
            out.writeByte(1);
            out.writeLong((Long) a.tps);
        } else if (a.tps instanceof Double) {
            out.writeByte(2);
            out.writeLong(Double.doubleToRawLongBits((Double) a.tps));
        } else {
            throw new IOException("tps type");
        }
        optionalString(out, a.finish);
        optionalString(out, a.error);
        out.writeLong(a.asked);
        out.writeLong(a.rev);
        optionalString(out, a.requestId);
        optionalLong(out, a.endedMs);
        if (a.computerId != null) string(out, a.computerId);
        out.flush();
        if (bytes.size() > MAX_BYTES) throw new IOException("record too large");
        return bytes.toByteArray();
    }

    /** The record, or null when the bytes are not exactly one supported record. */
    static AnswerStore.Record decode(byte[] data) {
        if (data == null || data.length > MAX_BYTES) return null;
        Reader in = new Reader(data);
        try {
            int version = in.u8();
            if (version != LEGACY_VERSION && version != VERSION) return null;
            AnswerStore.Record record = new AnswerStore.Record();
            AnswerStore.Answer a = new AnswerStore.Answer();
            record.answer = a;
            record.seq = in.i64();
            record.finalOffset = in.optionalLong();
            record.extraModelId = in.optionalString();
            a.id = in.string();
            a.pane = in.string();
            a.question = in.string();
            a.state = in.string();
            a.text = in.string();
            a.bytes = in.i64();
            a.model = in.string();
            a.where = in.string();
            a.tokens = in.optionalLong();
            int tag = in.u8();
            if (tag == 1) {
                a.tps = in.i64();
            } else if (tag == 2) {
                a.tps = Double.longBitsToDouble(in.i64());
            } else if (tag != 0) {
                return null;
            }
            a.finish = in.optionalString();
            a.error = in.optionalString();
            a.asked = in.i64();
            a.rev = in.i64();
            a.requestId = in.optionalString();
            a.endedMs = in.optionalLong();
            if (version == VERSION) a.computerId = in.string();
            return in.done() ? record : null;
        } catch (IOException refused) {
            return null;
        }
    }

    private static void optionalLong(DataOutputStream out, Long value) throws IOException {
        out.writeByte(value == null ? 0 : 1);
        if (value != null) out.writeLong(value);
    }

    private static void optionalString(DataOutputStream out, String value) throws IOException {
        out.writeByte(value == null ? 0 : 1);
        if (value != null) string(out, value);
    }

    private static void string(DataOutputStream out, String value) throws IOException {
        if (value == null) throw new IOException("missing string");
        ByteBuffer raw;
        try {
            raw = StandardCharsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(value));
        } catch (CharacterCodingException e) {
            throw new IOException("string is not valid Unicode", e);
        }
        out.writeInt(raw.remaining());
        out.write(raw.array(), raw.arrayOffset() + raw.position(), raw.remaining());
    }

    private static final class Reader {
        private final byte[] data;
        private int at;

        Reader(byte[] data) {
            this.data = data;
        }

        int u8() throws IOException {
            need(1);
            return data[at++] & 0xff;
        }

        long i64() throws IOException {
            need(8);
            long value = 0;
            for (int i = 0; i < 8; i++) value = (value << 8) | (data[at++] & 0xff);
            return value;
        }

        int length() throws IOException {
            need(4);
            int value = 0;
            for (int i = 0; i < 4; i++) value = (value << 8) | (data[at++] & 0xff);
            if (value < 0) throw new IOException("length");
            return value;
        }

        String string() throws IOException {
            int length = length();
            need(length);
            try {
                String value = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(data, at, length)).toString();
                at += length;
                return value;
            } catch (CharacterCodingException e) {
                throw new IOException("utf-8", e);
            }
        }

        Long optionalLong() throws IOException {
            int flag = u8();
            if (flag > 1) throw new IOException("flag");
            return flag == 1 ? i64() : null;
        }

        String optionalString() throws IOException {
            int flag = u8();
            if (flag > 1) throw new IOException("flag");
            return flag == 1 ? string() : null;
        }

        boolean done() {
            return at == data.length;
        }

        private void need(int count) throws IOException {
            if (count > data.length - at) throw new IOException("truncated");
        }
    }
}
