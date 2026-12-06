// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

final class PlayLinkResponderTest {
    public static void main(String[] args) {
        // Captured from gpu_link_server.py _write_reply with an in-memory sendall.
        expect(200, "\"\u00e9\"", "fixture",
                "HTTP/1.1 200 OK\r\n"
                        + "Content-Length: 4\r\n"
                        + "Connection: close\r\n"
                        + "Content-Type: application/json\r\n"
                        + "Cache-Control: no-store\r\n"
                        + "X-Link-Mac: fixture\r\n"
                        + "\r\n"
                        + "\"\u00e9\"");
        expect(204, "", "fixture",
                "HTTP/1.1 204 No Content\r\n"
                        + "Content-Length: 0\r\n"
                        + "Connection: close\r\n"
                        + "Content-Type: application/json\r\n"
                        + "Cache-Control: no-store\r\n"
                        + "X-Link-Mac: fixture\r\n"
                        + "\r\n");
        expect(400, "{}", null,
                "HTTP/1.1 400 Bad Request\r\n"
                        + "Content-Length: 2\r\n"
                        + "Connection: close\r\n"
                        + "Content-Type: application/json\r\n"
                        + "Cache-Control: no-store\r\n"
                        + "\r\n"
                        + "{}");
        expect(401, "", null,
                "HTTP/1.1 401 Unauthorized\r\n"
                        + "Content-Length: 0\r\n"
                        + "Connection: close\r\n"
                        + "Content-Type: application/json\r\n"
                        + "Cache-Control: no-store\r\n"
                        + "\r\n");
        expect(404, "{}", null,
                "HTTP/1.1 404 Not Found\r\n"
                        + "Content-Length: 2\r\n"
                        + "Connection: close\r\n"
                        + "Content-Type: application/json\r\n"
                        + "Cache-Control: no-store\r\n"
                        + "\r\n"
                        + "{}");
        expect(409, "{}", null,
                "HTTP/1.1 409 Conflict\r\n"
                        + "Content-Length: 2\r\n"
                        + "Connection: close\r\n"
                        + "Content-Type: application/json\r\n"
                        + "Cache-Control: no-store\r\n"
                        + "\r\n"
                        + "{}");
        expect(413, "{}", null,
                "HTTP/1.1 413 Request Entity Too Large\r\n"
                        + "Content-Length: 2\r\n"
                        + "Connection: close\r\n"
                        + "Content-Type: application/json\r\n"
                        + "Cache-Control: no-store\r\n"
                        + "\r\n"
                        + "{}");
        expect(429, "{}", null,
                "HTTP/1.1 429 Too Many Requests\r\n"
                        + "Content-Length: 2\r\n"
                        + "Connection: close\r\n"
                        + "Content-Type: application/json\r\n"
                        + "Cache-Control: no-store\r\n"
                        + "\r\n"
                        + "{}");
        expect(500, "{}", null,
                "HTTP/1.1 500 Internal Server Error\r\n"
                        + "Content-Length: 2\r\n"
                        + "Connection: close\r\n"
                        + "Content-Type: application/json\r\n"
                        + "Cache-Control: no-store\r\n"
                        + "\r\n"
                        + "{}");
        try {
            PlayLinkResponder.encode(new PlayLinkServiceCore.Reply(418, new byte[0], null));
            throw new AssertionError("Unsupported status accepted");
        } catch (IllegalArgumentException expected) {
            // Python HTTPStatus has this phrase, but the Play core never returns this status.
        }
    }

    private static void expect(int status, String body, String mac, String expected) {
        byte[] response = PlayLinkResponder.encode(
                new PlayLinkServiceCore.Reply(status, body.getBytes(StandardCharsets.UTF_8), mac));
        check(Arrays.equals(expected.getBytes(StandardCharsets.UTF_8), response), status);
    }

    private static void check(boolean condition, int status) {
        if (!condition) throw new AssertionError("Response mismatch for " + status);
    }
}
