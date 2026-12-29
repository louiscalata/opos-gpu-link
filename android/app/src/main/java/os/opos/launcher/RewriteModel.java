package os.opos.launcher;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Pure request, chunking, stitching, and reply rules for the phone-local rewrite endpoint. */
final class RewriteModel {
    static final String MODEL = "AceInstruct 1.5B";
    static final String ENDPOINT = "http://127.0.0.1:8080/v1/chat/completions";

    interface Caller { String complete(String requestJson) throws IOException; }

    private static final Pattern BULLET = Pattern.compile("(?m)^ *[-*+] +[^ \\n]");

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

    static final class IncompleteReply extends IOException {
        IncompleteReply() { super("Rewrite reached the output limit"); }
    }

    static final class MissingBullets extends IOException {
        MissingBullets() { super("Rewrite returned no bullet list"); }
    }

    static String parseReply(String json) throws IOException {
        if (json == null) throw new IOException("Empty model reply");
        int choices = fieldValue(json, nextNonSpace(json, 0), "choices");
        if (choices >= 0 && json.charAt(choices) == '[') {
            int choice = nextNonSpace(json, choices + 1);
            int finish = fieldValue(json, choice, "finish_reason");
            if (finish >= 0 && "length".equals(readJsonString(json, finish))) {
                throw new IncompleteReply();
            }
            int message = fieldValue(json, choice, "message");
            int content = fieldValue(json, message, "content");
            String value = content < 0 ? null : readJsonString(json, content);
            if (value != null) return value;
        }
        int error = fieldValue(json, nextNonSpace(json, 0), "error");
        int message = fieldValue(json, error, "message");
        String detail = message < 0 ? null : readJsonString(json, message);
        throw new IOException(detail == null || detail.isEmpty() ? "Invalid model reply" : detail);
    }

    private static int nextNonSpace(String json, int offset) {
        while (offset < json.length() && Character.isWhitespace(json.charAt(offset))) offset++;
        return offset;
    }

    private static int fieldValue(String json, int object, String field) {
        if (object < 0 || object >= json.length() || json.charAt(object) != '{') return -1;
        int depth = 0;
        for (int i = object + 1; i < json.length(); i++) {
            char token = json.charAt(i);
            if (token == '{' || token == '[') depth++;
            else if (token == '}' || token == ']') {
                if (depth == 0) break;
                depth--;
            } else if (token == '"') {
                int start = i++;
                while (i < json.length() && json.charAt(i) != '"') {
                    i += json.charAt(i) == '\\' ? 2 : 1;
                }
                if (depth != 0 || i >= json.length()) continue;
                int colon = nextNonSpace(json, i + 1);
                if (colon < json.length() && json.charAt(colon) == ':'
                        && field.equals(readJsonString(json, start))) {
                    int value = nextNonSpace(json, colon + 1);
                    return value < json.length() ? value : -1;
                }
            }
        }
        return -1;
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
            if (passShape == RewriteRequest.Shape.STRUCTURED) {
                String heading = lastHeading(cleaned);
                if (!heading.isEmpty()) previousHeading = heading;
            }
            callCount++;
        }
        if (mode == RewriteRequest.Mode.TIDY || chunks.size() == 1) {
            return finish(mode, shape, first);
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
            if (mergeChunks.size() == 1) return finish(mode, shape, level);
        }
        throw new IOException("Rewrite could not finish within the request limit");
    }

    private static String finish(RewriteRequest.Mode mode, RewriteRequest.Shape shape,
                                 List<String> outputs) throws MissingBullets {
        String result = RewriteStitcher.join(mode, shape, outputs);
        if (mode == RewriteRequest.Mode.SHORTEN && shape == RewriteRequest.Shape.STRUCTURED
                && !BULLET.matcher(result).find()) {
            throw new MissingBullets();
        }
        return result;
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
        int maxHeadingChars = 200;
        if (found.length() > maxHeadingChars) {
            int end = maxHeadingChars;
            if (Character.isHighSurrogate(found.charAt(end - 1))
                    && Character.isLowSurrogate(found.charAt(end))) end--;
            found = found.substring(0, end).trim();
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
