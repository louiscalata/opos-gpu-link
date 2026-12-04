package os.opos.launcher;

import android.app.Activity;

import java.lang.reflect.Method;
import java.util.List;
import java.util.function.Consumer;

/** Optional OEM WindowManager extension, loaded at runtime by the direct SDK build. */
final class FoldingWindow implements AutoCloseable {
    private static final String EXTENSIONS = "androidx.window.extensions.";
    private Object component;
    private Method remove;
    private Consumer<Object> listener;

    void observe(Activity activity, Consumer<DeviceProfile.Posture> onChange) {
        try {
            Class<?> provider = Class.forName(EXTENSIONS + "WindowExtensionsProvider");
            Class<?> extensions = Class.forName(EXTENSIONS + "WindowExtensions");
            Class<?> layout = Class.forName(EXTENSIONS + "layout.WindowLayoutComponent");
            Class<?> info = Class.forName(EXTENSIONS + "layout.WindowLayoutInfo");
            Class<?> fold = Class.forName(EXTENSIONS + "layout.FoldingFeature");
            Object extension = provider.getMethod("getWindowExtensions").invoke(null);
            component = extensions.getMethod("getWindowLayoutComponent").invoke(extension);
            if (component == null) return;
            Method features = info.getMethod("getDisplayFeatures");
            Method state = fold.getMethod("getState");
            int flat = fold.getField("STATE_FLAT").getInt(null);
            listener = value -> {
                DeviceProfile.Posture posture = DeviceProfile.Posture.UNKNOWN;
                try {
                    for (Object item : (List<?>) features.invoke(value)) {
                        if (!fold.isInstance(item)) continue;
                        posture = (int) state.invoke(item) == flat
                                ? DeviceProfile.Posture.OPENED : DeviceProfile.Posture.OTHER;
                        break;
                    }
                } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                    // Some OEM implementations expose only part of the extension.
                }
                DeviceProfile.Posture current = posture;
                activity.runOnUiThread(() -> {
                    if (listener != null) onChange.accept(current);
                });
            };
            remove = layout.getMethod("removeWindowLayoutInfoListener", Consumer.class);
            layout.getMethod("addWindowLayoutInfoListener", Activity.class, Consumer.class)
                    .invoke(component, activity, listener);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            close();
        }
    }

    @Override public void close() {
        Consumer<Object> registered = listener;
        listener = null;
        if (remove == null || registered == null) return;
        try {
            remove.invoke(component, registered);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // An unavailable extension leaves geometry as the fallback.
        }
    }
}
