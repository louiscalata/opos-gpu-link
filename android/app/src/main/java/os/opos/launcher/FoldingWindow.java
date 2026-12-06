package os.opos.launcher;

import android.app.Activity;
import android.content.Context;
import android.graphics.Rect;
import android.os.Build;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.function.Consumer;

/** Optional OEM WindowManager extension, loaded at runtime by the direct SDK build. */
final class FoldingWindow implements AutoCloseable {
    record State(DeviceProfile.Posture posture, WindowSizeClass.Feature feature) {}

    static final State UNKNOWN = new State(DeviceProfile.Posture.UNKNOWN, null);
    private static final String EXTENSIONS = "androidx.window.extensions.";
    private Object component;
    private Method remove;
    private Object listener;

    void observe(Activity activity, Consumer<State> onChange) {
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
            Method type = fold.getMethod("getType");
            Method bounds = fold.getMethod("getBounds");
            int flat = fold.getField("STATE_FLAT").getInt(null);
            int halfOpened = fold.getField("STATE_HALF_OPENED").getInt(null);
            int hinge = fold.getField("TYPE_HINGE").getInt(null);
            Consumer<Object> onInfo = value -> activity.runOnUiThread(() -> {
                if (listener == null) return;
                State current = UNKNOWN;
                try {
                    Rect window = windowBounds(activity);
                    for (Object item : (List<?>) features.invoke(value)) {
                        if (!fold.isInstance(item)) continue;
                        Rect rect = (Rect) bounds.invoke(item);
                        int foldState = (int) state.invoke(item);
                        if (foldState != flat && foldState != halfOpened) continue;
                        boolean separating = (int) type.invoke(item) == hinge || foldState == halfOpened;
                        WindowSizeClass.Orientation orientation = rect.width() > rect.height()
                                ? WindowSizeClass.Orientation.HORIZONTAL : WindowSizeClass.Orientation.VERTICAL;
                        SpanGeometry geometry = SpanGeometry.of(window.width(), window.height(),
                                rect.left, rect.top, rect.right, rect.bottom);
                        State candidate = new State(foldState == flat ? DeviceProfile.Posture.OPENED
                                : DeviceProfile.Posture.OTHER,
                                new WindowSizeClass.Feature(orientation, separating, geometry));
                        if (current == UNKNOWN) current = candidate;
                        if (orientation == WindowSizeClass.Orientation.VERTICAL && separating
                                && SpanPolicy.verticalHinge(geometry)) {
                            current = candidate;
                            break;
                        }
                    }
                } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                    // Some OEM implementations expose only part of the extension.
                }
                onChange.accept(current);
            });
            register(activity, layout, onInfo);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            close();
        }
    }

    private void register(Activity activity, Class<?> layout, Consumer<Object> onInfo)
            throws ReflectiveOperationException {
        try {
            Class<?> consumer = Class.forName(EXTENSIONS + "core.util.function.Consumer");
            Method add = layout.getMethod("addWindowLayoutInfoListener", Context.class, consumer);
            remove = layout.getMethod("removeWindowLayoutInfoListener", consumer);
            listener = Proxy.newProxyInstance(consumer.getClassLoader(), new Class<?>[]{consumer},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "accept" -> {
                            onInfo.accept(args[0]);
                            yield null;
                        }
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        case "toString" -> FoldingWindow.class.getSimpleName();
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
            add.invoke(component, activity, listener);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            close();
            remove = layout.getMethod("removeWindowLayoutInfoListener", Consumer.class);
            listener = onInfo;
            layout.getMethod("addWindowLayoutInfoListener", Activity.class, Consumer.class)
                    .invoke(component, activity, listener);
        }
    }

    static Rect windowBounds(Activity activity) {
        if (Build.VERSION.SDK_INT >= 30) {
            return activity.getWindowManager().getCurrentWindowMetrics().getBounds();
        }
        Rect bounds = new Rect();
        activity.getWindowManager().getDefaultDisplay().getRectSize(bounds);
        return bounds;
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
}
