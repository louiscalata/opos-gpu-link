package os.opos.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public final class WirelessPairActivity extends Activity {
    private WirelessClient client;
    private volatile WirelessSession attempt;
    private volatile boolean stopped;
    private CompletableFuture<Boolean> choice;
    private AlertDialog dialog;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        // onStop cancelled the old attempt, and the companion may refuse a second try with the same invitation.
        if (state != null) {
            finish();
            return;
        }
        client = WirelessClient.get(this);
        if (!client.enabled()) {
            showError(R.string.wireless_pair_disabled);
            return;
        }
        WirelessPairing.Invitation invite;
        try {
            invite = WirelessPairing.fromIntent(getIntent(), now());
        } catch (RuntimeException invalid) {
            showError(R.string.wireless_pair_invalid);
            return;
        }
        if (invite == null) {
            finish();
            return;
        }
        if (!client.unlocked()) {
            finish();
            return;
        }
        attempt = client.pair(invite, code -> approve(invite, code), allowed -> {
            if (stopped || isFinishing() || isDestroyed()) return;
            if (allowed) finish();
            else showError(R.string.wireless_pair_failed);
        });
    }

    private boolean approve(WirelessPairing.Invitation invite, String code) throws IOException {
        CompletableFuture<Boolean> pending = new CompletableFuture<>();
        runOnUiThread(() -> {
            if (stopped || isFinishing() || isDestroyed() || !client.unlocked() || !invite.current(now())) {
                pending.complete(false);
                return;
            }
            choice = pending;
            dialog = new AlertDialog.Builder(this, R.style.LinkDialogTheme)
                    .setTitle(R.string.wireless_pair_title)
                    .setMessage(getString(R.string.wireless_pair_compare, code))
                    .setPositiveButton(R.string.wireless_pair_allow, (view, which) ->
                            pending.complete(invite.current(now()) && client.unlocked()))
                    .setNegativeButton(R.string.wireless_pair_deny, (view, which) -> pending.complete(false))
                    .setOnDismissListener(view -> pending.complete(false))
                    .show();
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setFilterTouchesWhenObscured(true);
        });
        try {
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(
                    Math.min(120, Math.max(0, invite.expiry() - now())));
            while (System.nanoTime() < end && attempt != null && attempt.live()) {
                try {
                    return pending.get(1, TimeUnit.SECONDS);
                } catch (TimeoutException waiting) {
                    // A network change can retire the attempt while the dialog remains visible.
                }
            }
            pending.complete(false);
            return false;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException(interrupted);
        } catch (ExecutionException failed) {
            throw new IOException(failed);
        } finally {
            runOnUiThread(() -> {
                if (choice != pending) return;
                choice = null;
                if (dialog != null) dialog.dismiss();
            });
        }
    }

    private void showError(int message) {
        if (stopped) return;
        dialog = new AlertDialog.Builder(this, R.style.LinkDialogTheme)
                .setMessage(message)
                .setPositiveButton(R.string.close, (view, which) -> finish())
                .setOnCancelListener(view -> finish())
                .show();
    }

    @Override protected void onStop() {
        stopped = true;
        if (choice != null) choice.complete(false);
        if (client != null) client.cancelPairing(attempt);
        if (dialog != null) dialog.dismiss();
        if (!isChangingConfigurations()) finish();
        super.onStop();
    }

    private static long now() {
        return System.currentTimeMillis() / 1000;
    }
}
