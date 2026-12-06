// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.nio.charset.StandardCharsets;

/** Play pairing checks bound to the phone's own certificate fingerprint. */
final class PlayPairChecks implements PairingState.Checks {
    private final byte[] certFp;

    PlayPairChecks(byte[] certFp) {
        if (certFp == null || certFp.length != PlayPair.SECRET_BYTES) {
            throw new IllegalArgumentException("certFp");
        }
        this.certFp = certFp.clone();
    }

    /**
     * The six-digit code the owner reads out, if {@code key} and {@code nc} open the attempt's
     * commitment; null otherwise, so a wrong Reveal shows nothing.
     */
    @Override
    public String code(PairingState.Attempt attempt, byte[] key, byte[] nc) {
        if (attempt == null || key == null || nc == null) return null;
        byte[] label = label(attempt);
        if (!PlayPair.verifyCommitment(attempt.commitment(), certFp, key, nc, label)) return null;
        return PlayPair.displayCode(PlayPair.codeHash(certFp, key, nc, attempt.np(), label));
    }

    /** Whether {@code tag} is the computer's tag for {@code step} over the revealed attempt. */
    @Override
    public boolean tag(PairingState.Attempt attempt, String step, byte[] tag) {
        if (attempt == null || step == null || tag == null) return false;
        byte[] key = attempt.key();
        byte[] nc = attempt.nc();
        if (key == null || nc == null) return false;
        return PlayPair.verifyConfirmTag(tag, step, key, certFp, attempt.requestId(), attempt.commitment(),
                nc, attempt.np(), label(attempt));
    }

    /** The phone's 32-byte tag for {@code step} over the revealed attempt. */
    @Override
    public byte[] phoneTag(PairingState.Attempt attempt, String step) {
        if (attempt == null || step == null) return null;
        byte[] key = attempt.key();
        byte[] nc = attempt.nc();
        if (key == null || nc == null) return null;
        return PlayPair.confirmTag(step, key, certFp, attempt.requestId(), attempt.commitment(), nc,
                attempt.np(), label(attempt));
    }

    private static byte[] label(PairingState.Attempt attempt) {
        return attempt.label.getBytes(StandardCharsets.UTF_8);
    }
}
