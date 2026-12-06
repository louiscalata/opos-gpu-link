// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import android.view.View;
import android.widget.TextView;
import java.util.function.Supplier;

final class PlayPairingNotice {
    static void render(TextView view, boolean pending, Supplier<String> copy) {
        String message = pending ? copy.get() : "";
        if (!message.contentEquals(view.getText())) view.setText(message);
        view.setVisibility(pending ? View.VISIBLE : View.GONE);
    }
}
