package os.opos.launcher;

import android.view.View;

/** Switches the ledger surface without remounting the surrounding page. */
final class DisplayLayoutSlot {
    private final LayoutPreference preference;
    private final View frontPage;
    private final View bus;
    private boolean visible = true;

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
        return visible && preference.get() != LayoutChoice.FRONT_PAGE;
    }

    void setVisible(boolean value) {
        visible = value;
        show(preference.get());
    }

    private void show(LayoutChoice choice) {
        frontPage.setVisibility(visible && choice == LayoutChoice.FRONT_PAGE ? View.VISIBLE : View.GONE);
        bus.setVisibility(visible && choice != LayoutChoice.FRONT_PAGE ? View.VISIBLE : View.GONE);
    }
}
