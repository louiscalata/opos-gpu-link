// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import javax.xml.parsers.DocumentBuilderFactory;

final class PlayLinkStartupTest {
    public static void main(String[] args) throws Exception {
        var strings = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(Path.of("app/src/main/res/values/strings.xml").toFile())
                .getElementsByTagName("string");
        var resources = new java.util.HashMap<String, String>();
        for (int i = 0; i < strings.getLength(); i++) {
            var item = strings.item(i);
            resources.put(item.getAttributes().getNamedItem("name").getNodeValue(), item.getTextContent());
        }
        String notice = resources.get("play_pair_new_link_key");
        check(!resources.get("play_link_notification_title").contains(notice)
                && !resources.get("play_link_notification_body").contains(notice),
                "new-key copy stays off the foreground notification");
        start(resources.get("play_pair_new_link_key"), false, false);
        start(resources.get("play_pair_new_link_key"), true, false);
        start(resources.get("play_pair_new_link_key"), false, true);

        Locale previous = Locale.getDefault(Locale.Category.FORMAT);
        try {
            Locale arabic = Locale.forLanguageTag("ar-EG");
            Locale.setDefault(Locale.Category.FORMAT, arabic);
            check(String.format(arabic, resources.get("play_link_tether_address"), "192.168.42.1",
                    PlayLinkConfig.tetherPort()).endsWith(":8767"), "tether port uses ASCII digits");
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, previous);
        }
        System.out.println("PlayLinkStartupTest: OK");
    }

    private static void start(String notice, boolean failed, boolean stopped) throws Exception {
        var gate = new PlayForeground();
        var owner = new LinkedBlockingQueue<Runnable>();
        var worker = Executors.newSingleThreadExecutor();
        var calls = new ArrayList<String>();
        var store = new Store();
        Thread callingThread = Thread.currentThread();
        try {
            gate.start(new PlayForeground.Port() {
                public boolean notificationsAllowed() { return true; }
                public void promote() {
                    check(Thread.currentThread() == callingThread, "owner promotes");
                    calls.add("promote");
                }
            }, worker, owner::add, () -> {
                check(Thread.currentThread() != callingThread, "identity/TLS initialization runs off the owner");
                if (failed) throw new IOException("fake TLS initialization failure");
                return new PlayPairingReset(true, false, store, store::load, () -> store.applied = true,
                        () -> store.acknowledged = true);
            }, reset -> {
                check(Thread.currentThread() == callingThread, "owner opens listener");
                check(store.applied && reset.saved.isEmpty(), "old pairing removed before opening listeners");
                check(reset.noticePending() && "This phone has a new link key. Computers paired before must "
                        .concat("forget this phone and pair again.").equals(notice), "exact pending notice");
                var standing = new android.widget.TextView();
                var alert = new android.view.View();
                PlayPairingNotice.render(standing, reset.noticePending(), () -> notice);
                check(standing.getVisibility() == android.view.View.VISIBLE
                        && notice.contentEquals(standing.getText()), "standing pairing notice before listening");
                calls.add("listen");
                alert.setVisibility(android.view.View.GONE);
                check(standing.getVisibility() == android.view.View.VISIBLE
                        && notice.contentEquals(standing.getText()), "closing the alert leaves the notice visible");
                var reopened = new android.widget.TextView();
                PlayPairingNotice.render(reopened, reset.noticePending(), () -> notice);
                check(reopened.getVisibility() == android.view.View.VISIBLE
                        && notice.contentEquals(reopened.getText()), "returning to pairing shows the same notice");
                reset.paired();
                PlayPairingNotice.render(standing, reset.noticePending(), () -> notice);
                check(store.acknowledged && standing.getVisibility() == android.view.View.GONE
                        && standing.getText().length() == 0, "successful pairing removes the standing notice");
            }, result -> calls.add(result.name()));

            Runnable completion = owner.poll(5, TimeUnit.SECONDS);
            check(completion != null && calls.equals(List.of("promote"))
                    && !gate.runIfActive(() -> calls.add("send")), "initialization gates listening and sends");
            if (stopped) gate.stop();
            completion.run();
            check(gate.runIfActive(() -> calls.add("send")) == (!failed && !stopped), "send readiness");
            check(calls.equals(stopped ? List.of("promote") : failed ? List.of("promote", "FAILED")
                    : List.of("promote", "listen", "STARTED", "send")), "startup order");
        } finally {
            worker.shutdownNow();
        }
    }

    private static final class Store implements PairingState.Saver {
        boolean oldPairing = true;
        boolean applied;
        boolean acknowledged;

        PairingFiles.Result load() {
            check(!oldPairing, "pairing store is cleared before reading");
            return new PairingFiles.Result(PairingFiles.Status.NONE, List.of());
        }

        public void clear() { oldPairing = false; }
        public void save(PairingState.Computer computer) { throw new AssertionError("unused"); }
        public void forget(String id) { throw new AssertionError("unused"); }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
