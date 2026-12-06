package os.opos.launcher;

/** Host-testable panel identification from app-window geometry and folding state. */
final class DeviceProfile {
    enum Kind { FLIP6_COVER, FLIP6_INNER, FOLD8_OUTER, FOLD8_INNER, DUO_PANEL, GENERIC }
    enum Posture { CLOSED, OPENED, OTHER, UNKNOWN }

    final Kind kind;
    final int widthDp;
    final int heightDp;
    final float density;

    private DeviceProfile(Kind kind, int widthDp, int heightDp, float density) {
        this.kind = kind;
        this.widthDp = widthDp;
        this.heightDp = heightDp;
        this.density = density;
    }

    static DeviceProfile identify(int widthDp, int heightDp, float density,
                                  Posture posture, String model) {
        return identify(widthDp, heightDp, density, posture, model, false);
    }

    static DeviceProfile identify(int widthDp, int heightDp, float density,
                                  Posture posture, String model, boolean duoPreview) {
        if (widthDp <= 0 || heightDp <= 0 || density <= 0) {
            return new DeviceProfile(Kind.GENERIC, widthDp, heightDp, density);
        }
        int shortSide = Math.min(widthDp, heightDp);
        int longSide = Math.max(widthDp, heightDp);
        String modelHint = model == null ? "" : model.trim().toLowerCase(java.util.Locale.ROOT);
        boolean flipHint = modelHint.contains("flip6")
                || (modelHint.startsWith("sm-f741") && longSide >= 760 && posture != Posture.CLOSED);
        boolean foldHint = model != null && model.toLowerCase(java.util.Locale.ROOT)
                .contains("fold8");
        boolean duoPanel = DesignTokens.active != null
                && (duoPreview || modelHint.equals("surface duo") || modelHint.equals("surface duo 2"))
                && ((widthDp >= 500 && widthDp <= 700 && heightDp >= 650 && heightDp <= 1000)
                    || (heightDp >= 500 && heightDp <= 700 && widthDp >= 650 && widthDp <= 1000));

        Kind kind = Kind.GENERIC;
        if (duoPanel) {
            kind = Kind.DUO_PANEL;
        } else if (shortSide >= 760 && longSide >= 900) {
            kind = posture == Posture.CLOSED ? Kind.GENERIC : Kind.FOLD8_INNER;
        } else if (shortSide >= 500 && shortSide <= 620 && longSide >= 760 && longSide <= 980) {
            kind = posture == Posture.OPENED ? Kind.GENERIC : Kind.FOLD8_OUTER;
        } else if (shortSide >= 340 && shortSide <= 440 && longSide >= 330 && longSide <= 430) {
            kind = Kind.FLIP6_COVER;
        } else if (shortSide >= 380 && shortSide <= 450 && longSide >= 900 && longSide <= 1100) {
            kind = Kind.FLIP6_INNER;
        }

        // Model is only a tiebreak when dimensions already fit a known panel family.
        if (kind == Kind.GENERIC && foldHint && shortSide >= 760 && longSide >= 900
                && posture != Posture.CLOSED) kind = Kind.FOLD8_INNER;
        if (kind == Kind.GENERIC && foldHint && shortSide >= 500 && shortSide <= 620
                && longSide >= 760 && longSide <= 980 && posture != Posture.OPENED) {
            kind = Kind.FOLD8_OUTER;
        }
        if (kind == Kind.GENERIC && flipHint && shortSide >= 340 && shortSide <= 440
                && longSide >= 330 && longSide <= 1100) {
            kind = longSide < 500 ? Kind.FLIP6_COVER : Kind.FLIP6_INNER;
        }
        return new DeviceProfile(kind, widthDp, heightDp, density);
    }
}
