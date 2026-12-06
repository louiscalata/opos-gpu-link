// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

final class PlayEnrolBridge implements PlayLinkRequests.EnrolHandler, PlayLinkListener.PendingEnrolment {
    private final PairingState state;
    private PlayLinkListener.SocketPort holder;
    // PairingState retains ended tokens. Keep socket and transport references out of those tokens.
    private Object token;
    private PlayLinkListener.ResponseWriter revealWriter;
    private boolean stopped;

    PlayEnrolBridge(PairingState state) {
        this.state = state;
    }

    @Override public synchronized boolean claim(PlayLinkListener.SocketPort socket) {
        if (stopped || holder != null || !state.view().windowOpen) return false;
        holder = socket;
        token = new Object();
        return true;
    }

    @Override public synchronized void release(PlayLinkListener.SocketPort socket) {
        if (holder != socket) return;
        state.end(token);
        state.tick(); // The listener has already removed the only connection this bridge tracks.
        clear();
    }

    @Override public boolean windowOpen() {
        return state.view().windowOpen;
    }

    @Override public synchronized void evict() {
        state.cancel();
        clear();
    }

    @Override public synchronized void stop() {
        stopped = true;
        state.stop();
        clear();
    }

    private void clear() {
        holder = null;
        token = null;
        revealWriter = null;
    }

    @Override public boolean enrol(PlayLinkListener.SocketPort socket, Map<String, String> headers,
                                   byte[] body, PlayLinkListener.ResponseWriter writer) throws IOException {
        PlayEnrolFrame.Parsed frame = PlayEnrolFrame.parse(body);
        if (frame == null || !"application/octet-stream".equals(headers.get("content-type"))) return false;
        PairingState.CommitResult challenge = null;
        byte[] response = null;
        synchronized (this) {
            if (holder != socket) return false;
            switch (frame.step()) {
                case COMMIT -> {
                    String label;
                    try {
                        label = PlayPair.checkLabel(frame.field(0));
                    } catch (PlayPair.PairException invalid) {
                        return false;
                    }
                    challenge = state.commit(token, label, frame.field(1));
                    if (challenge.outcome != PairingState.Commit.ACCEPTED) return false;
                }
                case REVEAL -> {
                    if (state.reveal(token, frame.field(0), frame.field(1)) != PairingState.Step.OK) return false;
                    revealWriter = writer;
                    return true;
                }
                case COMPANION_CONFIRM -> response = encodeTag("phone-confirm",
                        state.companionConfirm(token, frame.field(0)));
                case COMPANION_SAVED -> response = encodeTag("phone-ready",
                        state.companionSaved(token, frame.field(0)));
                default -> throw new AssertionError(frame.step());
            }
        }
        // The listener can call release under its lock, so notify it outside the bridge lock.
        if (challenge != null) {
            writer.npIssued(challenge.revealDeadline);
            response = encode("challenge", challenge.requestId(), challenge.np());
        }
        if (response == null) return false;
        writer.writeEnrolment(response, false);
        return true;
    }

    /** UI actions use the request ID from the displayed view, on a thread that can write the reply. */
    boolean approve(byte[] requestId) {
        return decide(requestId, false);
    }

    boolean decline(byte[] requestId) {
        return decide(requestId, true);
    }

    private boolean decide(byte[] requestId, boolean decline) {
        PlayLinkListener.ResponseWriter writer;
        byte[] response;
        synchronized (this) {
            if (revealWriter == null) return false;
            var reply = decline ? state.decline(requestId) : state.approve(requestId);
            if (reply == null || reply.connection != token) return false;
            response = encodeTag(decline ? "phone-declined" : "phone-approved", reply);
            writer = revealWriter;
            revealWriter = null;
        }
        // The listener may call release while holding its lock. Never call the writer under ours.
        try {
            if (response != null) {
                writer.writeEnrolment(response, decline);
                return true;
            }
        } catch (IOException | RuntimeException failure) {
            writer.abort();
            return false;
        }
        writer.abort();
        return false;
    }

    private static byte[] encodeTag(String step, PairingState.Reply reply) {
        return reply.step == PairingState.Step.OK && reply.tag != null ? encode(step, reply.tag) : null;
    }

    private static byte[] encode(String step, byte[]... fields) {
        // gpu_link_network_mode.py: _receive expects F(version), F(step), then each F(field).
        var body = new ByteArrayOutputStream();
        append(body, PlayPair.VERSION);
        append(body, step.getBytes(StandardCharsets.US_ASCII));
        for (byte[] field : fields) append(body, field);
        return PlayLinkResponder.enrolment(body.toByteArray(), step.equals("phone-declined"));
    }

    private static void append(ByteArrayOutputStream body, byte[] value) {
        byte[] field = PlayPair.frame(value);
        body.write(field, 0, field.length);
    }
}
