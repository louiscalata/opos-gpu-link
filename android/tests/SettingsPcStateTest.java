package os.opos.launcher;

import android.content.Context;
import android.view.View;

/** Host checks for Settings rows as a PC is forgotten and replaced. */
public final class SettingsPcStateTest {
    public static void main(String[] args) {
        SettingsPcState paired = SettingsPcState.from(true, true, false, false,
                " Stage PC ", "0123456789abcdef",
                SettingsPcState.Connection.CONNECTED, true);
        equal("Stage PC", paired.label);
        equal("0123456789abcdef", paired.fingerprint);
        equal(SettingsPcState.Connection.CONNECTED, paired.connection);
        equal(SettingsPcState.Pairing.SAVED, paired.pairing);
        check(paired.canForget);

        View forget = new View(new Context());
        InfoPageBuilder.updateForgetAction(forget, paired, false);
        equal(View.VISIBLE, forget.getVisibility());
        check(forget.isEnabled());
        InfoPageBuilder.updateForgetAction(forget, paired, true);
        equal(View.VISIBLE, forget.getVisibility());
        check(!forget.isEnabled());
        for (String fingerprint : new String[]{null, "", "invalid"}) {
            SettingsPcState noFingerprint = SettingsPcState.from(true, true, false, false,
                    "MacBook", fingerprint, SettingsPcState.Connection.CONNECTED, true);
            equal("", noFingerprint.fingerprint);
            check(!noFingerprint.canForget);
            InfoPageBuilder.updateForgetAction(forget, noFingerprint, false);
            equal(View.GONE, forget.getVisibility());
            check(!forget.isEnabled());
        }

        SettingsPcState forgotten = SettingsPcState.from(true, false, false, false,
                "Stage PC", "0123456789abcdef",
                SettingsPcState.Connection.CONNECTED, true);
        equal("", forgotten.label);
        equal("", forgotten.fingerprint);
        equal(SettingsPcState.Connection.DISCONNECTED, forgotten.connection);
        equal(SettingsPcState.Pairing.NONE, forgotten.pairing);
        check(!forgotten.canForget);

        SettingsPcState pending = SettingsPcState.from(true, false, true, false,
                "Travelling PC", "", SettingsPcState.Connection.PAIRING, true);
        equal("", pending.label);
        equal(SettingsPcState.Connection.PAIRING, pending.connection);
        equal(SettingsPcState.Pairing.REQUESTED, pending.pairing);
        check(!pending.canForget);

        SettingsPcState replacement = SettingsPcState.from(true, true, false, false,
                "Travelling PC", "fedcba9876543210",
                SettingsPcState.Connection.CONNECTED, true);
        equal("Travelling PC", replacement.label);
        equal("fedcba9876543210", replacement.fingerprint);
        equal(SettingsPcState.Pairing.SAVED, replacement.pairing);
        check(replacement.canForget);

        SettingsPcState offline = SettingsPcState.from(true, true, false, false,
                "Stage PC", "0123456789abcdef",
                SettingsPcState.Connection.UNKNOWN, false);
        check(!offline.canForget);
        equal(SettingsPcState.Pairing.SAVED, offline.pairing);
        InfoPageBuilder.updateForgetAction(forget, offline, false);
        equal(View.GONE, forget.getVisibility());
        check(!forget.isEnabled());

        equal(SettingsPcState.Connection.USB_DISCONNECTED, SettingsPcState.infoConnection(
                SettingsPcState.Connection.UNKNOWN, false, true));
        equal(SettingsPcState.Connection.USB_DISCONNECTED, SettingsPcState.infoConnection(
                SettingsPcState.Connection.CONNECTED, false, true));
        equal(SettingsPcState.Connection.UNAVAILABLE, SettingsPcState.infoConnection(
                SettingsPcState.Connection.CONNECTED, true, true));
        equal(SettingsPcState.Connection.UNAVAILABLE, SettingsPcState.infoConnection(
                SettingsPcState.Connection.CONNECTED, null, true));
        equal(SettingsPcState.Connection.CONNECTED, SettingsPcState.infoConnection(
                SettingsPcState.Connection.CONNECTED, true, false));
        equal(SettingsPcState.Connection.UNKNOWN, SettingsPcState.infoConnection(
                SettingsPcState.Connection.UNKNOWN, null, false));
        for (SettingsPcState.Connection connection : SettingsPcState.Connection.values()) {
            UiPalette.Tone expected = connection == SettingsPcState.Connection.CONNECTED
                    ? UiPalette.Tone.OK : UiPalette.Tone.NEUTRAL;
            equal(expected, SettingsPcState.tone(connection));
            for (UiPalette.Theme theme : UiPalette.Theme.values()) {
                UiPalette palette = new UiPalette(theme);
                equal(connection == SettingsPcState.Connection.CONNECTED
                                ? palette.ok() : palette.ink(),
                        palette.colorForTone(SettingsPcState.tone(connection)));
            }
        }
        equal(UiPalette.Tone.NEUTRAL, SettingsPcState.tone(null));
        System.out.println("SettingsPcStateTest: OK");
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
