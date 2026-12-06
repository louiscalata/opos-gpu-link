package os.opos.launcher;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.util.function.Predicate;

final class WirelessExchange {
    interface Approval {
        boolean approve(String code) throws IOException;
    }

    static boolean pair(Socket tls, WirelessPairing.Invitation invite, byte[] phonePin,
            WirelessRelay.Target target, Predicate<byte[]> noLease, Approval approval)
            throws IOException, GeneralSecurityException {
        InputStream in = new BufferedInputStream(tls.getInputStream());
        OutputStream out = tls.getOutputStream();
        WirelessPairing.send(out, WirelessPairing.enrol(invite));
        proof(in, out, target, WirelessRelay.Route.HELLO, noLease);
        proof(in, out, target, WirelessRelay.Route.STATUS, noLease);
        if (!WirelessPairing.CODE.equals(WirelessRelay.next(in, out))) throw new IOException();
        boolean allowed = invite.current(System.currentTimeMillis() / 1000)
                && approval.approve(WirelessPairing.code(invite, phonePin));
        boolean confirmed = allowed && invite.current(System.currentTimeMillis() / 1000);
        WirelessPairing.send(out, WirelessPairing.confirm(confirmed));
        return confirmed && WirelessPairing.SAVED.equals(WirelessRelay.next(in, out));
    }

    private static void proof(InputStream in, OutputStream out, WirelessRelay.Target target,
            WirelessRelay.Route expected, Predicate<byte[]> noLease) throws IOException {
        String first = WirelessRelay.next(in, out);
        WirelessRelay.exchange(in, out, first, target, new WirelessRelay.Policy() {
            @Override public void before(WirelessRelay.Request request) throws IOException {
                if (request.route() != expected || expected == WirelessRelay.Route.STATUS
                        && (!"/v1/status".equals(request.target()) || !noLease.test(request.body()))) throw new WirelessRelay.Refused();
            }

            @Override public void replied(WirelessRelay.Request request, int status, boolean signed,
                    byte[] body) throws IOException {
                if (status != 200 || expected == WirelessRelay.Route.STATUS && !signed) throw new IOException();
            }
        });
    }

    static void serve(Socket tls, WirelessSession session, WirelessRelay.Target target,
            WirelessRelay.Policy policy) throws IOException {
        InputStream in = new BufferedInputStream(tls.getInputStream());
        OutputStream out = tls.getOutputStream();
        WirelessPairing.send(out, WirelessPairing.SESSION);
        String first = WirelessRelay.next(in, out);
        if (first == null) return;
        if (!"GET /v1/hello HTTP/1.1\r\n".equals(first)) {
            WirelessRelay.refuse(out);
            throw new WirelessRelay.Refused();
        }
        if (WirelessRelay.exchange(in, out, first, target, policy) != 200) throw new IOException();
        session.authenticated();
        while (session.live() && (first = WirelessRelay.next(in, out)) != null) {
            WirelessRelay.exchange(in, out, first, target, policy);
        }
    }

    private WirelessExchange() {}
}
