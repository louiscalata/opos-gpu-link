package os.opos.launcher;

record FollowUpSubmission(String wire, String typed, String parentId, String submittedWire) {
    FollowUpSubmission(String wire, String typed, String parentId) {
        this(wire, typed, parentId, wire);
    }

    FollowUpSubmission withAcceptedWire(String acceptedWire) {
        return new FollowUpSubmission(acceptedWire, typed, parentId, submittedWire);
    }

    boolean matches(String question) {
        return wire.equals(question);
    }

    String display(String question) {
        return matches(question) ? typed : question;
    }
}
