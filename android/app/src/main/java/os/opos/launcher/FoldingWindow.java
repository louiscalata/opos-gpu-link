package os.opos.launcher;

import android.app.Activity;
import android.content.Context;
import android.graphics.Rect;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.function.Consumer;

/** Optional OEM WindowManager extension, loaded at runtime by the direct SDK build. */
final class FoldingWindow implements AutoCloseable {
    private static final String EXTENSIONS = "androidx.window.extensions.";
    private Object component;
    private Method remove;
    private Object listener;

    void observe(Activity activity, boolean useContextListener, Consumer<Feature> onChange) {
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
            Method bounds = fold.getMethod("getBounds");
            Method state = fold.getMethod("getState");
            int flat = fold.getField("STATE_FLAT").getInt(null);
            Consumer<Object> receive = value -> {
                Feature feature = new Feature(DeviceProfile.Posture.UNKNOWN, null);
                try {
                    for (Object item : (List<?>) features.invoke(value)) {
                        if (!fold.isInstance(item)) continue;
                        feature = new Feature((int) state.invoke(item) == flat
                                ? DeviceProfile.Posture.OPENED : DeviceProfile.Posture.OTHER,
                                (Rect) bounds.invoke(item));
                        break;
                    }
                } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                    // Some OEM implementations expose only part of the extension.
                }
                Feature current = feature;
                activity.runOnUiThread(() -> {
                    if (listener != null) onChange.accept(current);
                });
            };
            if (useContextListener) {
                try {
                    Class<?> consumer = Class.forName(EXTENSIONS + "core.util.function.Consumer");
                    Method add = layout.getMethod("addWindowLayoutInfoListener", Context.class, consumer);
                    remove = layout.getMethod("removeWindowLayoutInfoListener", consumer);
                    listener = Proxy.newProxyInstance(consumer.getClassLoader(),
                            new Class<?>[]{consumer}, (proxy, method, args) -> {
                                switch (method.getName()) {
                                    case "accept": receive.accept(args[0]); return null;
                                    case "hashCode": return System.identityHashCode(proxy);
                                    case "equals": return proxy == args[0];
                                    default: return proxy.getClass().getName();
                                }
                            });
                    add.invoke(component, activity, listener);
                    return;
                } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                    close();
                }
            }
            remove = layout.getMethod("removeWindowLayoutInfoListener", Consumer.class);
            listener = receive;
            layout.getMethod("addWindowLayoutInfoListener", Activity.class, Consumer.class)
                    .invoke(component, activity, listener);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            close();
        }
    }

    @Override public void close() {
        Object registered = listener;
        listener = null;
        if (remove == null || registered == null) return;
        try {
            remove.invoke(component, registered);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // An unavailable extension leaves geometry as the fallback.
        }
    }

    record Feature(DeviceProfile.Posture posture, Rect bounds) {}
}
