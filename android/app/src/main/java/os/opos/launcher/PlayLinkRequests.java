// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.IOException;
import java.util.Map;

final class PlayLinkRequests implements PlayLinkListener.Requests {
    private static final String PLAY_ENROL = "/v1/play/enrol";

    /** Enrolment is a separate piece; the default refuses. */
    interface EnrolHandler {
        boolean enrol(PlayLinkListener.SocketPort socket, Map<String, String> headers, byte[] body,
                      PlayLinkListener.ResponseWriter writer) throws IOException;
    }

    private static final EnrolHandler REFUSE = (socket, headers, body, writer) -> false;

    private final PlayLinkServiceCore core;
    private final EnrolHandler enrol;
    private final Runnable leaseChanged;

    PlayLinkRequests(PlayLinkServiceCore core) {
        this(core, REFUSE);
    }

    PlayLinkRequests(PlayLinkServiceCore core, EnrolHandler enrol) {
        this(core, enrol, () -> { });
    }

    PlayLinkRequests(PlayLinkServiceCore core, EnrolHandler enrol, Runnable leaseChanged) {
        if (core == null) throw new IllegalArgumentException("core");
        this.core = core;
        this.enrol = enrol == null ? REFUSE : enrol;
        this.leaseChanged = leaseChanged;
    }

    @Override
    public boolean received(PlayLinkListener.SocketPort socket, String method, String target,
                            Map<String, String> headers, byte[] body,
                            PlayLinkListener.ResponseWriter writer) {
        if (writer == null) throw new IllegalArgumentException("writer");
        if ("POST".equals(method) && PLAY_ENROL.equals(target)) {
            try {
                return enrol.enrol(socket, headers, body, writer);
            } catch (IOException failure) {
                return false;
            }
        }
        PlayLinkServiceCore.Reply reply;
        try {
            reply = core.handle(method, target, headers, body);
        } finally {
            leaseChanged.run();
        }
        try {
            writeReply(reply, writer);
        } finally {
            if (reply.sent != null || reply.failed != null) leaseChanged.run();
        }
        return false;
    }

    static void writeReply(PlayLinkServiceCore.Reply reply, PlayLinkListener.ResponseWriter writer) {
        if (reply.canDeliver != null && !reply.canDeliver.getAsBoolean()) {
            reply.failed.run();
            return;
        }
        byte[] response = PlayLinkResponder.encode(reply);
        try {
            writer.write(response);
        } catch (IOException | RuntimeException failure) {
            if (reply.failed != null) reply.failed.run();
            return;
        }
        // PlayTlsTransport.write completes inline and throws if delivery fails.
        if (reply.sent != null) reply.sent.run();
    }
}
