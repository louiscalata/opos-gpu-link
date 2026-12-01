package os.opos.launcher;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Pure request, chunking, stitching, and reply rules for the phone-local rewrite endpoint. */
final class RewriteModel {
    static final String MODEL = "AceInstruct 1.5B";
    static final String ENDPOINT = "http://127.0.0.1:8080/v1/chat/completions";

    interface Caller { String complete(String requestJson) throws IOException; }

    private RewriteModel() {}

    static String requestJson(RewriteRequest request) {
        int estimatedChars = request.instruction().length() + request.chunk.length()
                + request.maxTokens() * RewriteRequest.CHARS_PER_TOKEN;
        if (estimatedChars > request.contextCharacterBudget()) {
            throw new IllegalArgumentException("Rewrite request exceeds the context budget");
        }
        return "{\"model\":" + quote(MODEL) + ",\"messages\":[{\"role\":\"system\",\"content\":"
                + quote(request.instruction()) + "},{\"role\":\"user\",\"content\":"
                + quote(request.chunk) + "}],\"max_tokens\":" + request.maxTokens()
                + ",\"temperature\":0.2,\"stream\":false}";
    }

    static String parseReply(String json) throws IOException {
        if (json == null) throw new IOException("Empty model reply");
        int choices = json.indexOf("\"choices\"");
        int message = choices < 0 ? -1 : json.indexOf("\"message\"", choices);
        int content = message < 0 ? -1 : json.indexOf("\"content\"", message);
        if (content < 0) {
            int error = json.indexOf("\"message\"");
            int colon = error < 0 ? -1 : json.indexOf(':', error + 9);
            String detail = colon < 0 ? "Invalid model reply" : readJsonString(json, colon + 1);
            throw new IOException(detail == null || detail.isEmpty()
                    ? "Invalid model reply" : detail);
        }
        int colon = json.indexOf(':', content + 9);
        String value = colon < 0 ? null : readJsonString(json, colon + 1);
        if (value == null) throw new IOException("Invalid model reply");
        return value;
    }

    static String rewrite(String source, RewriteRequest.Mode mode, RewriteRequest.Shape shape,
                          Caller caller) throws IOException {
        if (source == null || source.trim().isEmpty()) throw new IOException("Note is empty");
        if (source.length() > RewriteRequest.MAX_NOTE_CHARS) throw new IOException("Note is too long");
        if (estimatedCalls(source.length(), mode) > RewriteRequest.MAX_CALLS) {
            throw new IOException("Rewrite needs too many requests");
        }
        int callCount = 0;
        List<String> chunks = RewriteChunker.split(source, limit(mode));
        if (chunks.size() > RewriteRequest.MAX_CALLS) throw new IOException("Rewrite needs too many requests");
        List<String> first = new ArrayList<>();
        String previousHeading = "";
        for (String chunk : chunks) {
            RewriteRequest.Shape passShape = mode == RewriteRequest.Mode.SHORTEN && chunks.size() > 1
                    ? RewriteRequest.Shape.PROSE : shape;
            RewriteRequest request = new RewriteRequest(mode, passShape, chunk,
                    mode == RewriteRequest.Mode.TIDY && passShape == RewriteRequest.Shape.STRUCTURED
                            ? previousHeading : "");
            String cleaned = cleanedReply(caller.complete(requestJson(request)), chunk);
            first.add(cleaned);
            if (passShape == RewriteRequest.Shape.STRUCTURED) previousHeading = lastHeading(cleaned);
            callCount++;
        }
        if (mode == RewriteRequest.Mode.TIDY || chunks.size() == 1) {
            return RewriteStitcher.join(mode, shape, first);
        }

        List<String> level = first;
        for (int depth = 1; depth < RewriteRequest.MAX_LEVELS; depth++) {
            String joined = RewriteStitcher.join(RewriteRequest.Mode.TIDY, RewriteRequest.Shape.PROSE, level);
            List<String> mergeChunks = RewriteChunker.split(joined, RewriteRequest.SHORTEN_SOURCE_CHARS);
            if (callCount + mergeChunks.size() > RewriteRequest.MAX_CALLS) {
                throw new IOException("Rewrite needs too many requests");
            }
            List<String> merged = new ArrayList<>();
            for (String chunk : mergeChunks) {
                RewriteRequest.Shape mergeShape = mergeChunks.size() == 1
                        ? shape : RewriteRequest.Shape.PROSE;
                String cleaned = cleanedReply(caller.complete(requestJson(new RewriteRequest(
                        RewriteRequest.Mode.SHORTEN, mergeShape, chunk, ""))), chunk);
                merged.add(cleaned);
                callCount++;
            }
            level = merged;
            if (mergeChunks.size() == 1) return RewriteStitcher.join(mode, shape, level);
        }
        throw new IOException("Rewrite could not finish within the request limit");
    }

    static int estimatedCalls(int sourceChars, RewriteRequest.Mode mode) {
        if (sourceChars <= 0) return 0;
        int limit = limit(mode);
        int firstPass = (sourceChars + limit - 1) / limit;
        if (mode == RewriteRequest.Mode.TIDY || firstPass == 1) return firstPass;
        int calls = firstPass;
        int projected = (sourceChars * 2 + 4) / 5;
        while (projected > RewriteRequest.SHORTEN_SOURCE_CHARS) {
            int chunks = (projected + RewriteRequest.SHORTEN_SOURCE_CHARS - 1)
                    / RewriteRequest.SHORTEN_SOURCE_CHARS;
            calls += chunks;
            projected = (projected * 2 + 4) / 5;
        }
        return calls + 1;
    }

    private static int limit(RewriteRequest.Mode mode) {
        return mode == RewriteRequest.Mode.TIDY
                ? RewriteRequest.TIDY_SOURCE_CHARS : RewriteRequest.SHORTEN_SOURCE_CHARS;
    }

    private static String cleanedReply(String raw, String source) throws IOException {
        String cleaned = RewritePostProcess.clean(raw, source);
        if (cleaned.trim().isEmpty()) throw new IOException("The model returned an empty rewrite");
        return cleaned;
    }

    private static String lastHeading(String text) {
        String found = "";
        for (String line : text.split("\\n")) {
            if (line.startsWith("## ")) found = line.substring(3).trim();
        }
        return found;
    }

    private static String quote(String value) {
        StringBuilder out = new StringBuilder("\"");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"': out.append("\\\""); break;
                case '\\': out.append("\\\\"); break;
                case '\n': out.append("\\n"); break;
                case '\r': out.append("\\r"); break;
                case '\t': out.append("\\t"); break;
                default:
                    if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
            }
        }
        return out.append('"').toString();
    }

    private static String readJsonString(String json, int offset) {
        int i = offset;
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) i++;
        if (i >= json.length() || json.charAt(i++) != '"') return null;
        StringBuilder out = new StringBuilder();
        while (i < json.length()) {
            char c = json.charAt(i++);
            if (c == '"') return out.toString();
            if (c != '\\') { out.append(c); continue; }
            if (i >= json.length()) return null;
            char escaped = json.charAt(i++);
            switch (escaped) {
                case '"': case '\\': case '/': out.append(escaped); break;
                case 'b': out.append('\b'); break;
                case 'f': out.append('\f'); break;
                case 'n': out.append('\n'); break;
                case 'r': out.append('\r'); break;
                case 't': out.append('\t'); break;
                case 'u':
                    if (i + 4 > json.length()) return null;
                    try { out.append((char) Integer.parseInt(json.substring(i, i + 4), 16)); }
                    catch (NumberFormatException invalid) { return null; }
                    i += 4;
                    break;
                default: return null;
            }
        }
        return null;
    }
}
