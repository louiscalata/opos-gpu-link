package os.opos.launcher;

import android.view.View;

/** Switches the ledger surface without remounting the surrounding page. */
final class DisplayLayoutSlot {
    private final LayoutPreference preference;
    private final View frontPage;
    private final View bus;

    DisplayLayoutSlot(LayoutPreference preference, View frontPage, View bus) {
        this.preference = preference;
        this.frontPage = frontPage;
        this.bus = bus;
        show(preference.get());
    }

    void select(LayoutChoice choice) {
        preference.set(choice);
        show(preference.get());
    }

    boolean showsBus() {
        return bus.getVisibility() == View.VISIBLE;
    }

    private void show(LayoutChoice choice) {
        frontPage.setVisibility(choice != LayoutChoice.FRONT_PAGE ? View.GONE : View.VISIBLE);
        bus.setVisibility(choice != LayoutChoice.FRONT_PAGE ? View.VISIBLE : View.GONE);
    }
}
