package os.opos.launcher;

import android.app.Activity;
import android.os.Bundle;
import android.test.InstrumentationTestRunner;

public final class TimingTestRunner extends InstrumentationTestRunner {
    @Override
    public void callActivityOnCreate(Activity activity, Bundle state) {
        if (activity instanceof MainActivity) ((MainActivity) activity).polling = true;
        super.callActivityOnCreate(activity, state);
    }
}
