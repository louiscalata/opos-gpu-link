package os.opos.launcher;

record FollowUpSubmission(String wire, String typed, String parentId) {
    boolean matches(String question) {
        return wire.equals(question);
    }

    String display(String question) {
        return matches(question) ? typed : question;
    }
}
