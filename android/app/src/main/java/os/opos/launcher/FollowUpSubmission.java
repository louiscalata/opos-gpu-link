package os.opos.launcher;

record FollowUpSubmission(String wire, String typed, String parentId, String submittedWire,
                          LoopGuard.Stage stage) {
    FollowUpSubmission(String wire, String typed, String parentId) {
        this(wire, typed, parentId, wire, null);
    }

    FollowUpSubmission withAcceptedWire(String acceptedWire) {
        return new FollowUpSubmission(acceptedWire, typed, parentId, submittedWire, stage);
    }

    boolean matches(String question) {
        return wire.equals(question);
    }

    String display(String question) {
        return matches(question) ? typed : question;
    }
}
