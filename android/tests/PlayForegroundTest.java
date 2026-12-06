// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;

final class PlayForegroundTest {
    public static void main(String[] args) throws Exception {
        var gate = new PlayForeground();
        var calls = new ArrayList<String>();
        var port = new Port(calls);
        Runnable listener = () -> calls.add("listen");
        Runnable turn = () -> calls.add("send");

        port.eligible = false;
        check(start(gate, port, listener) == PlayForeground.Result.FAILED, "promotion failed");
        check(!gate.runIfActive(turn) && calls.equals(List.of("promote")), "listener and turn held");

        port.eligible = true;
        check(start(gate, port, listener) == PlayForeground.Result.STARTED, "retry promotes from visible activity");
        check(gate.runIfActive(turn) && calls.equals(List.of("promote", "promote", "listen", "send")),
                "retry promotes before listener and send");
        gate.stop();
        check(!gate.runIfActive(turn), "stopped service refuses sends");

        gate = new PlayForeground();
        calls.clear();
        port.allowed = false;
        check(start(gate, port, listener) == PlayForeground.Result.STARTED_WITH_NOTIFICATIONS_DENIED,
                "notification denial is independent of foreground eligibility");
        check(gate.runIfActive(turn) && calls.equals(List.of("promote", "listen", "send")),
                "denial still permits the required foreground promotion");

        var strings = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(
                Path.of("app/src/main/res/values/strings.xml").toFile()).getElementsByTagName("string");
        var copy = new java.util.HashMap<String, String>();
        for (int i = 0; i < strings.getLength(); i++) {
            var item = strings.item(i);
            copy.put(item.getAttributes().getNamedItem("name").getNodeValue(), item.getTextContent());
        }
        String title = copy.get("play_link_notification_title");
        String body = copy.get("play_link_notification_body");
        check("Computer link".equals(title) && "The computer link is active.".equals(body),
                "exact notification copy");
        check(!(title + body).matches(".*[0-9].*") && !(title + body).contains("%"),
                "notification copy has no pairing code or format slot");
        check("The computer link could not start. Keep this app open and try again."
                .equals(copy.get("play_link_start_failed")) && "Try again".equals(copy.get("try_again")),
                "exact failure copy and retry action");
        System.out.println("PlayForegroundTest: OK");
    }

    private static PlayForeground.Result start(PlayForeground gate, Port port, Runnable listener) {
        var results = new ArrayList<PlayForeground.Result>();
        gate.start(port, Runnable::run, Runnable::run, () -> listener, Runnable::run, results::add);
        return results.get(0);
    }

    private static final class Port implements PlayForeground.Port {
        private final List<String> calls;
        boolean eligible = true;
        boolean allowed = true;

        Port(List<String> calls) { this.calls = calls; }
        public boolean notificationsAllowed() { return allowed; }
        public void promote() {
            calls.add("promote");
            if (!eligible) throw new IllegalStateException("not start-eligible");
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
