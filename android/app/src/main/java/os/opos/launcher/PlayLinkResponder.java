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
        String headers = "Connection: close\r\nContent-Type: application/json\r\nCache-Control: no-store\r\n";
        // gpu_link.py appends X-Link-Mac to signed replies.
        if (reply.mac != null) headers += "X-Link-Mac: " + reply.mac + "\r\n";
        return encode(reply.status + " " + phrase, headers, reply.body);
    }

    static byte[] enrolment(byte[] body, boolean decline) {
        // gpu_link_network_mode.py: _receive accepts a closing response only for phone-declined.
        String headers = "Content-Type: application/octet-stream\r\nCache-Control: no-store\r\n";
        if (decline) headers += "Connection: close\r\n";
        return encode("200 OK", headers, body);
    }

    private static byte[] encode(String status, String headers, byte[] body) {
        String head = "HTTP/1.1 " + status + "\r\nContent-Length: " + body.length
                + "\r\n" + headers + "\r\n";
        byte[] prefix = head.getBytes(StandardCharsets.US_ASCII);
        byte[] response = Arrays.copyOf(prefix, prefix.length + body.length);
        System.arraycopy(body, 0, response, prefix.length, body.length);
        return response;
    }
}
