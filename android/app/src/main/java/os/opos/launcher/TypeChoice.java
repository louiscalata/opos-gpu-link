package os.opos.launcher;

/** Fixed newspaper roles, independent of any saved typography preference. */
final class TypeChoice {
    private TypeChoice() {}

    static TypeChoice defaults() {
        return new TypeChoice();
    }

    TypeConfig.Role header() { return TypeConfig.header(); }
    TypeConfig.Role subheader() { return TypeConfig.subheader(); }
    TypeConfig.Role body() { return TypeConfig.body(); }
}
