// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

final class PlayLinkConfigTest {
    public static void main(String[] args) {
        check(PlayLinkConfig.PAIR_WINDOW_DURATION_MS == 120_000L);
        int windowSeconds = (int) (PlayLinkConfig.PAIR_WINDOW_DURATION_MS / 1000);
        check(PairingPrompt.secondsFromField(true, false, windowSeconds, windowSeconds) == windowSeconds);
        check(PairingPrompt.secondsFromField(true, false, windowSeconds) == PairingPrompt.TIMEOUT_SECONDS);
        System.out.println("PlayLinkConfigTest: OK");
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("Owner-approved pairing duration changed");
    }
}
