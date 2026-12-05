// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import android.content.Context;

/** Picks the AI mode link for this build; see {@link AppFlavor}. */
final class AiLinks {
    private AiLinks() {}

    /** A sideload client per caller, as before; the Play app has one in-process link. */
    static AiLink create() {
        return AppFlavor.PLAY ? PlayAiLink.shared() : new AiClient();
    }

    /** Give the Play link the application context it opens its answer files with. */
    static void attach(Context context) {
        if (AppFlavor.PLAY) PlayAiLink.attach(context.getApplicationContext());
    }
}
