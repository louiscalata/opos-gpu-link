package os.opos.launcher;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

final class WirelessRelay {
    private static final int LINE_BYTES = 2000;
    private static final int HEADER_BYTES = 8000;
    private static final int HEADER_LINES = 40;
    private static final int REPLY_BYTES = 65536;
    private static final String WORK = "/v1/work?wait=0&waiting=1";
    private static final String RELAY_HEADER = "x-link-relay";
    private static final Pattern STATUS = Pattern.compile("/v1/(?:lanes/g[1-3]/)?status");
    private static final Pattern TEXT = Pattern.compile("/v1/runs/[0-9a-f]{32}/text");
    private static final Pattern LOOPBACK_HOST = Pattern.compile("(?:127\\.0\\.0\\.1|localhost)(?::[0-9]{1,5})?");
    private static final Pattern FIELD = Pattern.compile("[!#$%&'*+.^_`|~0-9A-Za-z-]+");

    enum Route { HELLO, WORK, STATUS, TEXT, ADVERTISE }

    record Request(String line, String target, Route route, Map<String, String> headers, byte[] body) {
        String pane() {
            return target.startsWith("/v1/lanes/") ? target.substring(10, 12) : "gpu";
        }

        String lease() {
            return target.substring("/v1/runs/".length(), target.length() - "/text".length());
        }
    }

    interface Target {
        Socket open() throws IOException;
    }

    interface Policy {
        void before(Request request) throws IOException;
        default void dispatch(Request request, Socket local) throws IOException {
            writeRequest(request, local.getOutputStream());
        }
        void replied(Request request, int status, boolean signed, byte[] body) throws IOException;
    }

    static final class Refused extends IOException {}

    static String line(InputStream in, int max, long deadline) throws IOException {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        while (raw.size() < max) {
            if (System.nanoTime() - deadline >= 0) throw new SocketTimeoutException();
            int next = in.read();
            if (next < 0) {
                if (raw.size() == 0) return null;
                throw new EOFException();
            }
            if (next > 126 || next < 32 && next != '\r' && next != '\n') throw new Refused();
            raw.write(next);
            if (next == '\n') return new String(raw.toByteArray(), java.nio.charset.StandardCharsets.US_ASCII);
        }
        throw new Refused();
    }

    static long deadline(int seconds) {
        return System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
    }

    private static String stripCrlf(String line) throws IOException {
        if (line == null) throw new EOFException();
        if (!line.endsWith("\r\n") || line.indexOf('\r') != line.length() - 2) throw new Refused();
        return line.substring(0, line.length() - 2);
    }

    private static Map<String, String> headers(InputStream in, long deadline) throws IOException {
        Map<String, String> headers = new LinkedHashMap<>();
        int remaining = HEADER_BYTES;
        while (remaining >= 2) {
            String raw = line(in, remaining, deadline);
            String field = stripCrlf(raw);
            if (field.isEmpty()) return headers;
            remaining -= raw.length();
            int colon = field.indexOf(':');
            if (headers.size() == HEADER_LINES || colon < 1
                    || !FIELD.matcher(field.substring(0, colon)).matches()) throw new Refused();
            if (headers.putIfAbsent(field.substring(0, colon).toLowerCase(Locale.ROOT), raw) != null) {
                throw new Refused();
            }
        }
        throw new Refused();
    }

    private static String value(Map<String, String> headers, String name) {
        String raw = headers.get(name);
        return raw == null ? "" : raw.substring(raw.indexOf(':') + 1, raw.length() - 2).trim();
    }

    private static int length(Map<String, String> headers, boolean required, int max) throws IOException {
        if (headers.containsKey("transfer-encoding")) throw new Refused();
        if (!required && !headers.containsKey("content-length")) return 0;
        String value = value(headers, "content-length");
        if (!value.matches("0|[1-9][0-9]{0,8}")) throw new Refused();
        int count = Integer.parseInt(value);
        if (count > max) throw new Refused();
        return count;
    }

    private static Route route(String method, String target) throws Refused {
        if ("GET".equals(method)) {
            if ("/v1/hello".equals(target)) return Route.HELLO;
            if (WORK.equals(target)) return Route.WORK;
        } else if ("POST".equals(method)) {
            if (STATUS.matcher(target).matches()) return Route.STATUS;
            if (TEXT.matcher(target).matches()) return Route.TEXT;
            if ("/v1/advertise".equals(target)) return Route.ADVERTISE;
        }
        throw new Refused();
    }

    static Request readRequest(InputStream in, String first, long deadline) throws IOException {
        String[] parts = stripCrlf(first).split(" ", -1);
        if (parts.length != 3 || !"HTTP/1.1".equals(parts[2])) throw new Refused();
        Route route = route(parts[0], parts[1]);
        Map<String, String> headers = headers(in, deadline);
        if (value(headers, "host").isEmpty() || headers.containsKey("range")
                || headers.containsKey("expect") || headers.containsKey("upgrade")
                || headers.containsKey("trailer") || headers.containsKey("proxy-connection")
                || headers.containsKey("te") || headers.containsKey(RELAY_HEADER)) throw new Refused();
        String connection = value(headers, "connection");
        if (!connection.isEmpty() && !connection.equalsIgnoreCase("keep-alive")
                && !connection.equalsIgnoreCase("close")) throw new Refused();
        int max = switch (route) {
            case STATUS, ADVERTISE -> 2048;
            case TEXT -> 8192;
            default -> 0;
        };
        byte[] body = new byte[length(headers, "POST".equals(parts[0]), max)];
        readFully(in, body, body.length, deadline);
        return new Request(first, parts[1], route, headers, body);
    }

    static void writeRequest(Request request, OutputStream out) throws IOException {
        out.write(WirelessPairing.ascii(request.line()));
        for (Map.Entry<String, String> field : request.headers().entrySet()) {
            String wire = field.getValue();
            if ("host".equals(field.getKey())
                    && !LOOPBACK_HOST.matcher(value(request.headers(), "host")).matches()) {
                wire = "Host: localhost\r\n";
            }
            out.write(WirelessPairing.ascii(wire));
        }
        if (request.route() == Route.STATUS) {
            out.write(WirelessPairing.ascii("X-Link-Relay: wireless\r\n"));
        }
        out.write(WirelessPairing.ascii("\r\n"));
        out.write(request.body());
        out.flush();
    }

    static String next(InputStream from, OutputStream to) throws IOException {
        try {
            return line(from, LINE_BYTES, deadline(30));
        } catch (Refused invalid) {
            refuse(to);
            throw invalid;
        }
    }

    static int exchange(InputStream from, OutputStream to, String first, Target target,
            Policy policy) throws IOException {
        Request request;
        try {
            request = readRequest(from, first, deadline(10));
            policy.before(request);
        } catch (Refused invalid) {
            refuse(to);
            throw invalid;
        }
        try (Socket local = target.open()) {
            try {
                policy.dispatch(request, local);
            } catch (Refused invalid) {
                refuse(to);
                throw invalid;
            }
            return response(local.getInputStream(), to, request, policy);
        }
    }

    private static int response(InputStream in, OutputStream out, Request request, Policy policy)
            throws IOException {
        long deadline = deadline(30);
        String first = line(in, LINE_BYTES, deadline);
        String statusLine = stripCrlf(first);
        if (!statusLine.matches("HTTP/1\\.1 [2-5][0-9]{2} [ -~]*")) throw new IOException("Invalid local reply");
        int status = Integer.parseInt(statusLine.substring(9, 12));
        Map<String, String> headers = headers(in, deadline);
        int size = length(headers, status != 204, status == 204 ? 0 : REPLY_BYTES);
        boolean capture = status == 200 && request.route() == Route.WORK;
        boolean signed = value(headers, "x-link-mac").matches("[0-9a-f]{64}");
        byte[] work = capture ? new byte[size] : null;
        if (capture) readFully(in, work, size, deadline);
        policy.replied(request, status, signed, work);
        out.write(WirelessPairing.ascii(first));
        for (Map.Entry<String, String> field : headers.entrySet()) {
            if (!"connection".equals(field.getKey())) out.write(WirelessPairing.ascii(field.getValue()));
        }
        out.write(WirelessPairing.ascii("Connection: keep-alive\r\n\r\n"));
        if (capture) out.write(work);
        else {
            byte[] buffer = new byte[Math.min(size, 8192)];
            while (size > 0) {
                int count = Math.min(size, buffer.length);
                readFully(in, buffer, count, deadline);
                out.write(buffer, 0, count);
                size -= count;
            }
        }
        out.flush();
        return status;
    }

    private static void readFully(InputStream in, byte[] bytes, int count, long deadline) throws IOException {
        int offset = 0;
        while (offset < count) {
            if (System.nanoTime() - deadline >= 0) throw new SocketTimeoutException();
            int read = in.read(bytes, offset, count - offset);
            if (read < 0) throw new EOFException();
            offset += read;
        }
    }

    static void refuse(OutputStream out) throws IOException {
        WirelessPairing.send(out, "HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
    }

    private WirelessRelay() {}
}
