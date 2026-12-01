package os.opos.launcher;

enum LayoutChoice {
    FRONT_PAGE("front_page", "Front Page"),
    BUS("bus", "Bus");

    final String id;
    final String label;

    LayoutChoice(String id, String label) {
        this.id = id;
        this.label = label;
    }

    static LayoutChoice parse(String value) {
        for (LayoutChoice choice : values()) if (choice.id.equals(value)) return choice;
        return FRONT_PAGE;
    }
}
