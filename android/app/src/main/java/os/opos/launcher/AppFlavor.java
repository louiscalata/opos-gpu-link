// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

/**
 * Which app this build is. The sideload debug build keeps {@code PLAY} false, so it talks to the phone
 * service exactly as before. The Play bundle build sets it to true when it compiles the app.
 */
final class AppFlavor {
    static final boolean PLAY = false;

    private AppFlavor() {}
}
