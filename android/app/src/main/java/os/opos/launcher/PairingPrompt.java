package os.opos.launcher;

/**
 * Host-testable pairing-prompt decisions. The live prompt is a full-screen
 * modal so a pending request cannot be missed; typography stays on the
 * H5 + S5 + B5 system, with a larger tabular size for the six-digit code.
 */
final class PairingPrompt {
    static final int TIMEOUT_SECONDS = 60;
    private static final long EXPIRY_GRACE_MS = 1000;
    /** The six-digit code is a display number so it can be read at a glance. */
    static final int CODE_SP_INNER = 56;
    /** The code is smaller on the cover so all six digits remain visible. */
    static final int CODE_SP_COVER = 36;
    static final int ALLOW_DP_INNER = 72;
    static final int ALLOW_DP_COVER = 52;
    static final int DENY_DP_INNER = 48;
    /** At least 48 dp: Not now is a real touch target on the cover too. */
    static final int DENY_DP_COVER = 52;
    /** Space above the code label and the disclosure; tighter on the 360 dp-tall cover. */
    static final int GAP_DP_INNER = 20;
    static final int GAP_DP_COVER = Space.S;
    static final int PAD_DP_INNER = 24;
    static final int PAD_DP_COVER = 12;

    private PairingPrompt() {}

    /** Group a six-digit code as "XXX XXX". Other text is trimmed and left as-is. */
    static String formatCode(String code) {
        if (code == null) return "";
        String digits = code.replace(" ", "").trim();
        if (!digits.matches("[0-9]{6}")) return code.trim();
        return digits.substring(0, 3) + " " + digits.substring(3);
    }

    static boolean validCode(String code) {
        if (code == null) return false;
        return code.replace(" ", "").trim().matches("[0-9]{6}");
    }

    /** The service uses this one refusal for a changed, mismatched or timed-out request. */
    static boolean oldRequest(String message) {
        return "That request is no longer waiting.".equals(message);
    }

    static int actionRefusalResource(String action, String code) {
        if ("reopen".equals(action) && "pairing_reopen_no_change".equals(code)) return R.string.pairing_reopen_no_change;
        if (PlayLink.CHECK_ANSWERS.equals(action) && PlayLink.STILL_BLOCKED.equals(code)) {
            return R.string.answer_store_still_blocked;
        }
        return 0;
    }

    /** Treat a request after an empty snapshot as new even if its code repeats. */
    static boolean newRequest(boolean wasPending, String previousCode, String code,
                              int previousSeconds, int seconds) {
        return !wasPending || !code.equals(previousCode)
                || seconds >= 0 && previousSeconds >= 0 && seconds > previousSeconds;
    }

    /** Read six code digits separately to TalkBack, with a pause between groups. */
    static String spokenCode(String code) {
        if (!validCode(code)) return "";
        String digits = code.replace(" ", "").trim();
        return digits.charAt(0) + " " + digits.charAt(1) + " " + digits.charAt(2)
                + ", " + digits.charAt(3) + " " + digits.charAt(4) + " " + digits.charAt(5);
    }

    /**
     * Snapshot {@code pending.seconds} is already ceil'd by the phone service.
     * Missing values stay -1 so the UI does not invent a countdown.
     */
    static int reportedSeconds(boolean present, int value) {
        return present ? clampSeconds(value, TIMEOUT_SECONDS) : -1;
    }

    private static int clampSeconds(int seconds, int maxSeconds) {
        return Math.max(0, Math.min(maxSeconds, seconds));
    }

    /**
     * Parse snapshot {@code pending.seconds}. A missing or null field stays -1
     * so the UI does not invent a countdown. Non-numeric values are ignored.
     */
    static int secondsFromField(boolean hasKey, boolean isNull, Object raw) {
        return secondsFromField(hasKey, isNull, raw, TIMEOUT_SECONDS);
    }

    static int secondsFromField(boolean hasKey, boolean isNull, Object raw, int maxSeconds) {
        if (!hasKey || isNull || raw == null) return -1;
        if (raw instanceof Number) {
            return clampSeconds(((Number) raw).intValue(), maxSeconds);
        }
        if (raw instanceof String) {
            String text = ((String) raw).trim();
            if (text.matches("0|[1-9][0-9]*")) {
                try {
                    return clampSeconds(Integer.parseInt(text), maxSeconds);
                } catch (NumberFormatException ignored) {
                    return -1;
                }
            }
        }
        return -1;
    }

    static boolean hasCountdown(int seconds) {
        return seconds >= 0;
    }

    static boolean expired(int seconds) {
        return hasCountdown(seconds) && seconds <= 0;
    }

    /** The service rounds seconds up; expiry may occur during the final displayed second. */
    static boolean lapsed(int lastSeconds, long sinceSeenMs) {
        return hasCountdown(lastSeconds)
                && lastSeconds * 1000L - sinceSeenMs <= EXPIRY_GRACE_MS;
    }

    /** {@code expiredWord} is used at 0 s; otherwise {@code "%d s left"}. */
    static String countdownText(int seconds, String remainingTemplate, String expiredWord) {
        if (!hasCountdown(seconds)) return "";
        if (expired(seconds)) return expiredWord == null ? "" : expiredWord;
        return String.format(java.util.Locale.US, remainingTemplate, seconds);
    }

    /** First peek line for a heads-up notification: "738 414 · 45 s left". */
    static String headsUpLine(String formattedCode, int seconds,
                              String remainingTemplate, String expiredWord) {
        String code = formattedCode == null ? "" : formattedCode;
        String suffix = countdownText(seconds, remainingTemplate, expiredWord);
        if (suffix.isEmpty()) return code;
        return code.isEmpty() ? suffix : code + " · " + suffix;
    }

    static int codeSizeSp(boolean cover) {
        return cover ? CODE_SP_COVER : CODE_SP_INNER;
    }

    static int allowMinHeightDp(boolean cover) {
        return cover ? ALLOW_DP_COVER : ALLOW_DP_INNER;
    }

    static int denyMinHeightDp(boolean cover) {
        return cover ? DENY_DP_COVER : DENY_DP_INNER;
    }

    /**
     * On the cover the two buttons sit side by side in one row, so the whole prompt (title,
     * request, code, countdown, disclosure) fits the 374x360 dp screen without the disclosure
     * running under the buttons.
     */
    static boolean actionsSideBySide(boolean cover) {
        return cover;
    }

    static int gapDp(boolean cover) {
        return cover ? GAP_DP_COVER : GAP_DP_INNER;
    }

    static int paddingDp(boolean cover) {
        return cover ? PAD_DP_COVER : PAD_DP_INNER;
    }

    /** A pending request uses the full-screen modal; a closed gate stays a banner. */
    static boolean showModal(boolean pending) {
        return pending;
    }

    static boolean showClosedBanner(boolean pending, boolean closed) {
        return !pending && closed;
    }
}
