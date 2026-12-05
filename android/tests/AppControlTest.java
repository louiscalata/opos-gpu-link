package os.opos.launcher;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** The launcher proof matches the host's shared vectors and a bad key file means "not set up". */
public final class AppControlTest {
    private static final String KEY_HEX =
            "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f";

    public static void main(String[] args) throws Exception {
        byte[] key = AppControl.parseKey(KEY_HEX);
        check(key != null && key.length == 32, "64 hex parse to 32 bytes");
        for (int index = 0; index < 32; index++) check(key[index] == index, "key byte " + index);

        // Shared vectors (C = bytes(range(32))), identical in the host and companion tests.
        equal("81a9adb2434d8003ec2c0bb01b11e9c6cd0877e780b74a602368fda96677c3c8",
                AppControl.proof(key, "allow", "123456", "00112233445566778899aabbccddeeff"));
        equal("802c6324baeb5af849a83e6f12a8b3c8083369850acb7f2f6109e25ba7e03cb5",
                AppControl.proof(key, "forget", "3bdde51499026e60",
                        "ffeeddccbbaa99887766554433221100"));
        equal("d047994232b8c87c2a211476cd40f7316988b11c145263d811f4f33a21b08e70",
                AppControl.proof(key, "control_check", "", "0123456789abcdef0123456789abcdef"));
        check(!AppControl.proof(key, "deny", "123456", "00112233445566778899aabbccddeeff")
                        .equals(AppControl.proof(key, "allow", "123456",
                                "00112233445566778899aabbccddeeff")),
                "the action is bound");

        // Key text: 64 lowercase hex and one optional newline; anything else is not set up.
        check(AppControl.parseKey(KEY_HEX + "\n") != null, "trailing newline allowed");
        check(AppControl.parseKey(null) == null, "null");
        check(AppControl.parseKey("") == null, "empty");
        check(AppControl.parseKey(KEY_HEX.toUpperCase()) == null, "uppercase");
        check(AppControl.parseKey(KEY_HEX.substring(2)) == null, "short");
        check(AppControl.parseKey(KEY_HEX + "00") == null, "long");
        check(AppControl.parseKey(KEY_HEX + "\n\n") == null, "two newlines");
        check(AppControl.parseKey(KEY_HEX + "\r\n") == null, "CRLF");
        check(AppControl.parseKey(" " + KEY_HEX) == null, "space");
        check(AppControl.parseKey(KEY_HEX.substring(1) + "g") == null, "non-hex");

        // File read, as on the phone: getFilesDir()/opos-control.key.
        // Inside the host-test build directory, so the test never writes outside the checkout.
        Path dir = Files.createDirectories(Path.of(".build-tmp/app-control-test"));
        File files = dir.toFile();
        try {
            check(AppControl.readKey(files) == null, "missing file");
            check(AppControl.readKey(null) == null, "no files dir");
            Path file = dir.resolve(AppControl.FILE_NAME);
            Files.write(file, (KEY_HEX + "\n").getBytes(StandardCharsets.US_ASCII));
            byte[] read = AppControl.readKey(files);
            check(read != null && read[31] == 31, "file key read");
            Files.write(file, (KEY_HEX + "\nextra").getBytes(StandardCharsets.US_ASCII));
            check(AppControl.readKey(files) == null, "trailing data");
            Files.write(file, new byte[4096]);
            check(AppControl.readKey(files) == null, "oversized file");
            Files.write(file, new byte[0]);
            check(AppControl.readKey(files) == null, "empty file");
            Files.delete(file);
            Files.createDirectory(file);
            check(AppControl.readKey(files) == null, "directory, not a file");
            Files.delete(file);
        } finally {
            Files.deleteIfExists(dir.resolve(AppControl.FILE_NAME));
            Files.deleteIfExists(dir);
        }

        try {
            AppControl.proof(new byte[16], "allow", "123456", "00112233445566778899aabbccddeeff");
            throw new AssertionError("short key accepted");
        } catch (IllegalArgumentException expected) {
            // A proof is never computed from a wrong-length key.
        }

        check(AppControl.validChallenge("00112233445566778899aabbccddeeff"), "challenge");
        check(!AppControl.validChallenge("00112233445566778899AABBCCDDEEFF"), "uppercase challenge");
        check(!AppControl.validChallenge("0011"), "short challenge");
        check(!AppControl.validChallenge(null), "null challenge");

        equal("123456", AppControl.argument("allow", "123456", "3bdde51499026e60"));
        equal("123456", AppControl.argument("deny", "123456", ""));
        equal("3bdde51499026e60", AppControl.argument("forget", "123456", "3bdde51499026e60"));
        equal("", AppControl.argument("reopen", "123456", "3bdde51499026e60"));
        equal("", AppControl.argument("control_check", null, null));
        for (String action : new String[] {"allow", "deny", "reopen", "forget", "control_check"}) {
            check(AppControl.controlled(action), action + " carries a proof");
        }
        for (String action : new String[] {"ask", "cancel", "retry", ""}) {
            check(!AppControl.controlled(action), action + " is unchanged");
        }
        check(AppControl.stale("Try again."), "stale challenge");
        check(!AppControl.stale(AppControl.REFUSAL), "the refusal is not stale");
        check(!AppControl.stale(null), "null is not stale");

        // Info row "Pairing controls": hidden unless the reachable host advertises control.required.
        AppControl.InfoRow hidden = AppControl.InfoRow.HIDDEN;
        AppControl.InfoRow checking = AppControl.InfoRow.CHECKING;
        equal(hidden, AppControl.infoRowBefore(false, true, true));   // phone service unreachable
        equal(hidden, AppControl.infoRowBefore(true, false, false));  // old host: no control object
        equal(hidden, AppControl.infoRowBefore(true, true, false));   // kill switch: required false
        equal(hidden, AppControl.infoRowBefore(false, false, false));
        equal(checking, AppControl.infoRowBefore(true, true, true));
        for (boolean hasKey : new boolean[] {false, true}) {
            for (boolean accepted : new boolean[] {false, true}) {
                for (boolean refused : new boolean[] {false, true}) {
                    equal(hidden, AppControl.infoRowAfter(hidden, hasKey, accepted, refused));
                }
            }
        }
        AppControl.InfoRow notSetUp = AppControl.InfoRow.NOT_SET_UP;
        equal(notSetUp, AppControl.infoRowAfter(checking, false, false, false));
        equal(notSetUp, AppControl.infoRowAfter(checking, false, true, false));
        // Other failures (unreachable, bad reply) hide the row rather than guess.
        equal(hidden, AppControl.infoRowAfter(checking, true, false, false));
        // A stale key the host refused stays visible as "Not set up", never hidden.
        equal(notSetUp, AppControl.infoRowAfter(checking, true, false, true));
        equal(AppControl.InfoRow.READY, AppControl.infoRowAfter(checking, true, true, false));
        check(AppControl.keyRefused(AppControl.REFUSAL), "the generic refusal means no valid key");
        check(!AppControl.keyRefused(AppControl.STALE), "a rotated challenge is not a key refusal");
        check(!AppControl.keyRefused(null), "null is not a key refusal");
        check(!AppControl.keyRefused("Phone service unavailable."), "other errors are not");

        // MainActivity is Android-only, so the wiring is checked in its source.
        String activity = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        for (String view : new String[] {"reopen", "forgetPc"}) {
            check(activity.contains(view + ".setFilterTouchesWhenObscured(true);"),
                    view + " ignores obscured taps");
        }
        // Allow and Not now are built by PairingSheetBuilder; the activity must hand it the real
        // handlers, and the builder must keep ignoring obscured taps on both.
        check(activity.contains("PairingSheetBuilder.installActions(actions, model, paper, ink,"),
                "pairing buttons come from PairingSheetBuilder.installActions");
        check(activity.contains("() -> pairingAction(\"allow\"), () -> pairingAction(\"deny\")"),
                "Allow and Not now call pairingAction with their proofs");
        check(activity.contains("pcWords(R.string.pairing_disclosure),"),
                "the pairing notice is passed to the sheet with the computer noun applied");
        String sheetBuilder = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/PairingSheetBuilder.java"));
        check(sheetBuilder.contains("button.setFilterTouchesWhenObscured(true);"),
                "pairing buttons ignore obscured taps");
        check(activity.contains("sheet.setFilterTouchesWhenObscured(true);"),
                "pairing sheet ignores obscured taps");
        check(activity.contains("positive.setFilterTouchesWhenObscured(true);"),
                "dialog positive button ignores obscured taps");
        check(activity.contains("AppControl.readKey(getFilesDir())"), "key read from files dir");
        check(activity.contains("postControl(\"forget\""), "forget carries a proof");
        check(activity.contains("postControl(\"control_check\""), "Info uses control_check");
        int info = activity.indexOf("private void checkPairingControls(Dialog dialog) {");
        int infoEnd = activity.indexOf("private static String controlChallenge(", info);
        check(info >= 0 && infoEnd > info, "Info row check found");
        String infoFlow = activity.substring(info, infoEnd);
        check(infoFlow.contains("AppControl.infoRowBefore(reachable, control != null,")
                        && infoFlow.contains("Boolean.TRUE.equals(control.opt(\"required\"))"),
                "the row starts from reachability and control.required");
        check(infoFlow.contains("if (before == AppControl.InfoRow.HIDDEN) return;"),
                "no key read or control_check when the row is hidden");
        check(infoFlow.contains("AppControl.infoRowAfter(before, keyPresent, accepted,\n"
                        + "                    keyRefused)"),
                "the result goes through infoRowAfter");
        int staleCatch = infoFlow.indexOf("catch (ControlKeyMissing stale) {");
        check(staleCatch > 0 && infoFlow.indexOf("keyRefused = true;", staleCatch) > staleCatch
                        && staleCatch < infoFlow.indexOf("catch (IOException | JSONException"),
                "a refused stale key marks the row Not set up");
        check(infoFlow.contains("label.setVisibility(visibility)")
                        && infoFlow.contains("row.setVisibility(visibility)"),
                "hiding covers the label and the value");
        check(!infoFlow.contains("ready = false;\n            boolean finalReady"),
                "the old not-set-up default is gone");
        check(activity.contains("AppControl.stale(refused.getMessage())"),
                "one resend on a rotated challenge");
        check(activity.contains("if (AppControl.keyRefused(refused.getMessage())) {\n"
                        + "                    throw new ControlKeyMissing(pcPairedIn(current));"),
                "a refusal without a key or with a stale key shows the missing-key message");
        check(!activity.contains("key == null && AppControl.REFUSAL"),
                "a stale key no longer falls through to the host's generic refusal");
        String control = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/AppControl.java"));
        check(!control.contains("Log.") && !control.contains("System.out")
                && !control.contains("printStackTrace"), "the key is never logged");
        String strings = Files.readString(Path.of("app/src/main/res/values/strings.xml"));
        check(strings.contains("<string name=\"pairing_key_missing\">Pairing key not set up yet. "
                + "Keep the phone plugged into the computer with the companion running.</string>"),
                "missing-key message");
        check(strings.contains("<string name=\"info_pairing_controls_label\">Pairing controls</string>"),
                "Info row label");
        check(strings.contains("<string name=\"pairing_key_missing_paired\">Plug the phone into the "
                + "paired computer with the companion running, then try again.</string>"),
                "paired missing-key message");
        for (String name : new String[]{"pairing_key_missing", "pairing_key_missing_paired"}) {
            int start = strings.indexOf("name=\"" + name + "\"");
            String text = strings.substring(start, strings.indexOf("</string>", start));
            check(!text.contains("PC") && !text.contains("Mac"), name + " names no computer type");
        }
        equal(R.string.pairing_key_missing_paired, AppControl.keyMissingMessage(true));
        equal(R.string.pairing_key_missing, AppControl.keyMissingMessage(false));
        check(activity.contains("throw new ControlKeyMissing(pcPairedIn(current));"),
                "the message follows the refusing snapshot's paired computer");
        check(!activity.contains("? getString(R.string.pairing_key_missing)"),
                "every missing-key message goes through keyMissingMessage");
        check(!PairingPrompt.oldRequest(getStringFrom(strings, "pairing_key_missing_paired")),
                "the paired message is not an old pairing request");
        check(UiPalette.tone("Ready") == UiPalette.Tone.OK, "ready is success green");
        check(UiPalette.tone("Not set up") == UiPalette.Tone.NEUTRAL, "not set up stays ink");
        String layout = Files.readString(Path.of("app/src/main/res/layout/gpu_link_info.xml"));
        check(layout.contains("android:labelFor=\"@id/info_pairing_controls\""),
                "TalkBack reads the visible label with the value");
        System.out.println("AppControlTest: OK");
    }

    private static String getStringFrom(String strings, String name) {
        int start = strings.indexOf(">", strings.indexOf("name=\"" + name + "\"")) + 1;
        return strings.substring(start, strings.indexOf("</string>", start));
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
