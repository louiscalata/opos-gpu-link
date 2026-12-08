// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.util.Locale;

final class PlayLinkConfig {
    // docs/PLAY-FLAVOR.md and the owner's 7:33 PM PST decision on December 5, 2026.
    static final long PAIR_WINDOW_DURATION_MS = 120_000L;

    static String tetherPort() { return String.format(Locale.ROOT, "%d", PlayLinkServer.PORT); }

    private PlayLinkConfig() { }
}
