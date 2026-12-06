// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

/**
 * The saved-answers notice in a Play snapshot ({@code answers_notice.kind}). It names the start-up
 * notice and offers the recovery step, Check saved answers again, which scans the answer files again.
 * A sideload snapshot never has the field, so the panel stays hidden there.
 */
final class AnswersNotice {
    private AnswersNotice() {}

    /** The notice's text, or 0 when the snapshot shows no notice. */
    static int text(String kind) {
        if ("unreadable".equals(kind)) return AnswerStore.Notice.UNREADABLE.resource;
        if ("damaged".equals(kind)) return AnswerStore.Notice.DAMAGED.resource;
        return 0;
    }
}
