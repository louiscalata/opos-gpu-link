package os.opos.launcher;

/**
 * Durations and on/off rules for every transition in the app. Short (150-250 ms), decelerating,
 * never bouncing; instant when the system or the reader turned motion off.
 */
final class MotionPolicy {
    enum Kind {
        /** The ask card lifting into the focused editor. */
        EXPAND(220),
        /** The focused editor settling back into the ask card (sent or closed). */
        COLLAPSE(200),
        /**
         * A lane state line, Done line or paused chip taking its new words; also a row (Retry,
         * chip) appearing or disappearing in a card, and the card reveal.
         */
        STATE(180),
        /** A card's height change while text streams (LayoutTransition CHANGING only). */
        GROW(160);

        final long ms;

        Kind(long ms) {
            this.ms = ms;
        }
    }

    static final long MIN_MS = 150;
    static final long MAX_MS = 250;
    /** Black scrim behind the focused editor. */
    static final float SCRIM_ALPHA = 0.6f;
    /** The page behind the focused editor sinks slightly. */
    static final float PAGE_SCALE = 0.97f;

    private MotionPolicy() {}

    /**
     * Motion is off when animators are disabled, either system scale is 0, or the accessibility
     * "Remove animations" switch is on. Every transition then lands on its end state at once.
     */
    static boolean motionOff(float animatorScale, float transitionScale,
                             boolean removeAnimations, boolean animatorsEnabled) {
        return !animatorsEnabled || removeAnimations
                || !(animatorScale > 0f) || !(transitionScale > 0f);
    }

    /**
     * Whether a container animates its children's size changes (LayoutTransition CHANGING).
     * Never for one whose children are rebuilt on each refresh: while CHANGING runs the container
     * skips its own layout, so rows rebuilt meanwhile are drawn over stale, animating bounds.
     */
    static boolean animateChanging(boolean rebuiltEachRefresh, boolean motionOff) {
        return !motionOff && !rebuiltEachRefresh;
    }

    /** Animator duration before the system scale; the animator framework applies the scale. */
    static long durationMs(Kind kind, boolean motionOff) {
        return motionOff ? 0 : kind.ms;
    }

    /**
     * Handler delays are not scaled by the system, so a delay that waits for an animation
     * must be scaled by hand. A missing or odd scale counts as 1.
     */
    static long wallClockMs(long durationMs, float animatorScale) {
        if (durationMs <= 0) return 0;
        if (Float.isNaN(animatorScale) || Float.isInfinite(animatorScale)) animatorScale = 1f;
        if (animatorScale <= 0f) return 0;
        return Math.round(durationMs * Math.min(animatorScale, 10f));
    }

    /** What a lane state line looks like: its tone and whether the live working line shows. */
    static String stateKind(UiPalette.Tone tone, boolean working) {
        return (tone == null ? UiPalette.Tone.NEUTRAL : tone).name() + (working ? "+working" : "");
    }

    /**
     * Fade only when the line changes kind (waiting to answering, answering to Done, Stopped or
     * Paused), never on each new word or elapsed second, and never for the first state drawn.
     */
    static boolean fadeOnStateChange(String previousKind, String nextKind, boolean motionOff) {
        if (motionOff || previousKind == null || previousKind.isEmpty()) return false;
        return nextKind != null && !previousKind.equals(nextKind);
    }

    /** Linear interpolation used by the focus editor's single 0..1 progress value. */
    static float lerp(float from, float to, float fraction) {
        return from + (to - from) * fraction;
    }

    /** The editor card is fully opaque by half way, so text never ghosts over the page. */
    static float cardAlpha(float fraction) {
        return Math.max(0f, Math.min(1f, fraction * 2f));
    }

    static float scrimAlpha(float fraction) {
        return SCRIM_ALPHA * Math.max(0f, Math.min(1f, fraction));
    }

    static float pageScale(float fraction) {
        return lerp(1f, PAGE_SCALE, Math.max(0f, Math.min(1f, fraction)));
    }
}
