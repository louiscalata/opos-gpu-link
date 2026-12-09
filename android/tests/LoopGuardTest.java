package os.opos.launcher;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

public final class LoopGuardTest {
    public static void main(String[] args) {
        check(LoopGuard.sameQuestion("  HELLO\u00a0 world?", "hello world?"));
        check(!LoopGuard.sameQuestion("Show me in Java?", "Show me in Python?"));
        check(!LoopGuard.sameQuestion("", " "));

        StringBuilder answer = new StringBuilder();
        for (int i = 0; i < 100; i++) answer.append("term").append(i).append(' ');
        String original = answer.toString();
        check(LoopGuard.sameAnswer("new", "old", original, original.toUpperCase(java.util.Locale.ROOT)));
        check(LoopGuard.sameAnswer("new", "old", original, original.replace("term40 ", "changed ")));
        String different = original.substring(0, original.indexOf("term76 "));
        check(!LoopGuard.sameAnswer("new", "old", original, different));
        check(!LoopGuard.sameAnswer("new", "old", "Yes.", "Yes."));
        check(!LoopGuard.sameAnswer(" OLD ", "old", original, original));

        String good = "Which setting controls the conversation title?";
        String prior = "How does the title control work in this app?";
        List<String> earlier = List.of(prior);
        check(!LoopGuard.acceptRewrite("typed", " ", "", earlier));
        check(!LoopGuard.acceptRewrite("typed", "Try it again!", "", earlier));
        check(!LoopGuard.acceptRewrite("typed", "é".repeat(513), "", earlier));
        check(!LoopGuard.acceptRewrite("typed", good, "é".repeat(2048), earlier));
        check(!LoopGuard.acceptRewrite("typed", "x".repeat(96), "", earlier));
        check(!LoopGuard.acceptRewrite("typed", good, "x".repeat(96), earlier));
        check(!LoopGuard.acceptRewrite("typed", prior, "", earlier));
        check(!LoopGuard.acceptRewrite("typed", prior + " now", "", earlier));
        check(LoopGuard.acceptRewrite(prior, prior, "", earlier));
        check(LoopGuard.acceptRewrite("typed", good, "We discussed conversation settings.", earlier));

        AtomicLong clock = new AtomicLong(100);
        LoopGuard.RewriteBreaker breaker = new LoopGuard.RewriteBreaker(clock::get);
        LoopGuard.RewriteAttempt first = breaker.start("first");
        check(first.requestId.equals("first") && first.canRewrite());
        clock.addAndGet(8_001);
        check(!first.complete("typed", good, "", earlier));
        check(first.stage() == LoopGuard.Stage.PACKED);
        check(!first.complete("typed", good, "", earlier));
        first.usePlain();
        check(first.stage() == LoopGuard.Stage.PLAIN);
        first.fallback();
        check(first.stage() == LoopGuard.Stage.PLAIN);
        LoopGuard.RewriteAttempt second = breaker.start("second");
        check(second.canRewrite());
        check(!second.complete("typed", prior, "", earlier));
        check(second.stage() == LoopGuard.Stage.PACKED);
        check(breaker.start("third").stage() == LoopGuard.Stage.PACKED);
        clock.addAndGet(59_999);
        check(!breaker.start("fourth").canRewrite());
        clock.incrementAndGet();
        LoopGuard.RewriteAttempt afterCooldown = breaker.start("fifth");
        check(afterCooldown.complete("typed", good, "", earlier));
        check(!afterCooldown.complete("typed", good, "", earlier));
        afterCooldown.fallback();
        check(afterCooldown.stage() == LoopGuard.Stage.REWRITE);
        System.out.println("LoopGuardTest: OK");
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }
}
