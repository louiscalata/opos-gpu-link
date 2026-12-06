// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

final class PlayLinkResponder {
    private PlayLinkResponder() {}

    static byte[] encode(PlayLinkServiceCore.Reply reply) {
        // gpu_link_server.py _write_reply uses HTTPStatus(status).phrase and appends reply.headers.
        String phrase = switch (reply.status) {
            case 200 -> "OK";
            case 204 -> "No Content";
            case 400 -> "Bad Request";
            case 401 -> "Unauthorized";
            case 404 -> "Not Found";
            case 409 -> "Conflict";
            case 413 -> "Request Entity Too Large";
            case 429 -> "Too Many Requests";
            case 500 -> "Internal Server Error";
            default -> throw new IllegalArgumentException("Unsupported status " + reply.status);
        };
        String head = "HTTP/1.1 " + reply.status + " " + phrase + "\r\n"
                + "Content-Length: " + reply.body.length + "\r\n"
                + "Connection: close\r\n"
                + "Content-Type: application/json\r\n"
                + "Cache-Control: no-store\r\n";
        // gpu_link.py appends X-Link-Mac to signed replies.
        if (reply.mac != null) head += "X-Link-Mac: " + reply.mac + "\r\n";
        byte[] prefix = (head + "\r\n").getBytes(StandardCharsets.US_ASCII);
        byte[] response = Arrays.copyOf(prefix, prefix.length + reply.body.length);
        System.arraycopy(reply.body, 0, response, prefix.length, reply.body.length);
        return response;
    }
}
