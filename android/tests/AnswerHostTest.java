package os.opos.launcher;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The recovery step for the two start-up notices, the lanes it stops, and a failed open that is retried. */
final class AnswerHostTest {
    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("answer-host");
        try {
            openIsRetried(dir.resolve("open"));
            checkAgainClearsANotice(dir.resolve("check"));
            failedCheckKeepsTheNotice(dir.resolve("fail"));
            unreadableClearsWhenAccessReturns(dir.resolve("unreadable"));
            lanesStopBeforeTheScan(dir.resolve("lanes"));
            lanesResumeAfterAFailure(dir.resolve("resume"));
            clearStoreLeavesTheLanesAlone(dir.resolve("clear"));
            stopWaitsForTheScan(dir.resolve("gate"));
        } finally {
            try (var walk = Files.walk(dir)) {
                for (Path p : walk.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
            }
        }
        System.out.println("AnswerHostTest: OK");
    }

    private static void openIsRetried(Path dir) throws Exception {
        List<Integer> opens = new ArrayList<>();
        AnswerHost host = new AnswerHost(() -> {
            opens.add(1);
            if (opens.size() == 1) throw new IOException("keystore busy");
            return files(dir).load(System::currentTimeMillis, () -> "0000000000a1");
        });
        try {
            host.store();
            throw new AssertionError("first open should fail");
        } catch (IOException expected) {
        }
        if (host.store() == null || opens.size() != 2) throw new AssertionError("open was not retried");
    }

    private static void checkAgainClearsANotice(Path dir) throws Exception {
        javax.crypto.SecretKey key = aes();
        AnswerFiles files = new AnswerFiles(dir, new GcmAead(key), System::currentTimeMillis, AnswerFiles.CHANNEL_SYNC);
        AnswerStore first = files.load(System::currentTimeMillis, () -> "0000000000b1");
        String id = first.ask("gpu", "One", "Model", null).id;
        Files.write(dir.resolve(AnswerFiles.fileName(id)), new byte[] {'X'});
        AnswerHost host = new AnswerHost(() ->
                new AnswerFiles(dir, new GcmAead(key), System::currentTimeMillis, AnswerFiles.CHANNEL_SYNC)
                        .load(System::currentTimeMillis, () -> "0000000000b2"));
        if (host.store().startupNotice() != AnswerStore.Notice.DAMAGED) {
            throw new AssertionError("expected a damaged notice");
        }
        if (!host.checkAgain() || host.store().startupNotice() != AnswerStore.Notice.NONE) {
            throw new AssertionError("check again did not clear the notice");
        }
    }

    private static void failedCheckKeepsTheNotice(Path dir) throws Exception {
        javax.crypto.SecretKey key = aes();
        String id = new AnswerFiles(dir, new GcmAead(key), System::currentTimeMillis, AnswerFiles.CHANNEL_SYNC)
                .load(System::currentTimeMillis, () -> "0000000000c1").ask("gpu", "One", "Model", null).id;
        Files.write(dir.resolve(AnswerFiles.fileName(id)), new byte[] {'X'});
        boolean[] fail = {false};
        AnswerHost host = new AnswerHost(() -> {
            if (fail[0]) throw new IOException("keystore busy");
            return new AnswerFiles(dir, new GcmAead(key), System::currentTimeMillis, AnswerFiles.CHANNEL_SYNC)
                    .load(System::currentTimeMillis, () -> "0000000000c2");
        });
        AnswerStore blocked = host.store();
        if (blocked.startupNotice() != AnswerStore.Notice.DAMAGED) throw new AssertionError("expected a damaged notice");
        fail[0] = true;
        if (host.checkAgain() || host.store() != blocked) {
            throw new AssertionError("a failed check must keep the store and its notice");
        }
        fail[0] = false;
        if (!host.checkAgain() || host.store().startupNotice() != AnswerStore.Notice.NONE) {
            throw new AssertionError("a later check should clear the notice");
        }
    }

    /** A key fault keeps the files; once the key works again, Check again reads them back. */
    private static void unreadableClearsWhenAccessReturns(Path dir) throws Exception {
        javax.crypto.SecretKey key = aes();
        String id = new AnswerFiles(dir, new GcmAead(key), System::currentTimeMillis, AnswerFiles.CHANNEL_SYNC)
                .load(System::currentTimeMillis, () -> "0000000000d1").ask("gpu", "Kept", "Model", null).id;
        boolean[] broken = {true};
        GcmAead real = new GcmAead(key);
        AnswerFiles.Aead keystore = new AnswerFiles.Aead() {
            public byte[] seal(byte[] aad, byte[] plaintext) throws IOException {
                if (broken[0]) throw new IOException("keystore unavailable");
                return real.seal(aad, plaintext);
            }

            public byte[] open(byte[] aad, byte[] sealed) throws IOException {
                if (broken[0]) throw new IOException("keystore unavailable");
                return real.open(aad, sealed);
            }
        };
        AnswerHost host = new AnswerHost(() -> new AnswerFiles(dir, keystore, System::currentTimeMillis,
                AnswerFiles.CHANNEL_SYNC).load(System::currentTimeMillis, () -> "0000000000d2"));
        if (host.store().startupNotice() != AnswerStore.Notice.UNREADABLE) throw new AssertionError("expected unreadable");
        if (host.checkAgain()) throw new AssertionError("still unreadable while the key is down");
        broken[0] = false;
        if (!host.checkAgain() || host.store().get(id) == null) {
            throw new AssertionError("the kept answer should come back once the key works");
        }
    }

    /**
     * Check again stops the lanes before it scans, and a lane can still read the store while it stops.
     * Answers the opened store was running come back as a restart leaves them, and a lane that writes
     * after resuming writes to the fresh store.
     */
    private static void lanesStopBeforeTheScan(Path dir) throws Exception {
        javax.crypto.SecretKey key = aes();
        int[] next = {0};
        java.util.function.Supplier<String> ids =
                () -> String.format(java.util.Locale.ROOT, "0000000000e%d", ++next[0]);
        AnswerStore first = files(dir, key).load(System::currentTimeMillis, ids);
        String damaged = first.ask("gpu", "One", "Model", null).id;
        // A notice blocks new computer questions, so this one is asked before the damage and run later.
        String gpu = first.ask("gpu", "Two", "Model", null).id;
        Files.write(dir.resolve(AnswerFiles.fileName(damaged)), new byte[] {'X'});
        List<String> events = Collections.synchronizedList(new ArrayList<>());
        AnswerHost[] host = new AnswerHost[1];
        String[] after = new String[1];
        AnswerHost.Lanes lanes = new AnswerHost.Lanes() {
            @Override
            public void stop() throws IOException {
                events.add("stop");
                Thread lane = new Thread(() -> {
                    try {
                        host[0].store();
                        events.add("lane read");
                    } catch (IOException e) {
                        events.add("lane failed");
                    }
                });
                lane.start();
                try {
                    lane.join(5000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException(e);
                }
                if (lane.isAlive()) throw new IOException("the lane could not read the store");
            }

            @Override
            public void resume(boolean replaced) {
                events.add(replaced ? "resume replaced" : "resume");
                try {
                    after[0] = host[0].store().ask("phone", "After", "Model", null).id;
                } catch (IOException e) {
                    events.add("write failed");
                }
            }
        };
        host[0] = new AnswerHost(() -> {
            events.add("open");
            return files(dir, key).load(System::currentTimeMillis, ids);
        }, lanes);
        AnswerStore opened = host[0].store();
        if (opened.startupNotice() != AnswerStore.Notice.DAMAGED) throw new AssertionError("expected a damaged notice");
        String phone = opened.ask("phone", "Local?", "Model", null).id;
        opened.begin(phone, null);
        opened.begin(gpu, null);
        boolean[] clear = new boolean[1];
        Thread check = new Thread(() -> clear[0] = host[0].checkAgain());
        check.start();
        check.join(10000);
        if (check.isAlive()) throw new AssertionError("check again blocked a lane that read the store");
        if (!clear[0] || !events.equals(Arrays.asList("open", "stop", "lane read", "open", "resume replaced"))) {
            throw new AssertionError("lanes must stop before the scan and resume after it: " + events);
        }
        AnswerStore fresh = host[0].store();
        AnswerStore.Answer phoneAnswer = fresh.get(phone);
        AnswerStore.Answer gpuAnswer = fresh.get(gpu);
        if (!"failed".equals(phoneAnswer.state) || !"restart".equals(phoneAnswer.error)) {
            throw new AssertionError("the running phone answer should fail with restart: " + phoneAnswer.state);
        }
        if (!"paused".equals(gpuAnswer.state)) {
            throw new AssertionError("the running computer answer should be paused: " + gpuAnswer.state);
        }
        if (fresh == opened || fresh.get(after[0]) == null || opened.get(after[0]) != null) {
            throw new AssertionError("a lane that resumes must write to the fresh store");
        }
    }

    /** A failed stop leaves the store alone; a failed scan keeps it too. Every failure resumes the lanes. */
    private static void lanesResumeAfterAFailure(Path dir) throws Exception {
        javax.crypto.SecretKey key = aes();
        String id = files(dir, key).load(System::currentTimeMillis, () -> "0000000000f1")
                .ask("gpu", "One", "Model", null).id;
        Files.write(dir.resolve(AnswerFiles.fileName(id)), new byte[] {'X'});
        List<String> events = new ArrayList<>();
        String[] stopFails = {"io"};
        String[] openFails = {""};
        AnswerHost host = new AnswerHost(() -> {
            events.add("open");
            if (openFails[0].equals("io")) throw new IOException("keystore busy");
            if (openFails[0].equals("unchecked")) throw new IllegalStateException("keystore fault");
            return files(dir, key).load(System::currentTimeMillis, () -> "0000000000f2");
        }, new AnswerHost.Lanes() {
            @Override
            public void stop() throws IOException {
                events.add("stop");
                if (stopFails[0].equals("io")) throw new IOException("a lane did not stop");
                if (stopFails[0].equals("unchecked")) throw new IllegalStateException("a lane fault");
            }

            @Override
            public void resume(boolean replaced) {
                events.add(replaced ? "resume replaced" : "resume");
            }
        });
        AnswerStore blocked = host.store();
        events.clear();
        if (host.checkAgain() || host.store() != blocked || !events.equals(Arrays.asList("stop", "resume"))) {
            throw new AssertionError("a failed stop must not scan or replace the store: " + events);
        }
        stopFails[0] = "unchecked";
        events.clear();
        try {
            host.checkAgain();
            throw new AssertionError("an unchecked stop fault should reach the caller");
        } catch (IllegalStateException expected) {
        }
        if (host.store() != blocked || !events.equals(Arrays.asList("stop", "resume"))) {
            throw new AssertionError("an unchecked stop fault must keep the store and resume the lanes: " + events);
        }
        stopFails[0] = "";
        for (String fault : Arrays.asList("io", "unchecked")) {
            openFails[0] = fault;
            events.clear();
            try {
                if (host.checkAgain()) throw new AssertionError("a failed scan cannot clear the notice");
            } catch (IllegalStateException expected) {
            }
            if (host.store() != blocked || !events.equals(Arrays.asList("stop", "open", "resume"))) {
                throw new AssertionError("a failed scan must keep the store and resume the lanes: " + fault + events);
            }
        }
    }

    /** A clear store needs no scan and leaves the lanes running. */
    private static void clearStoreLeavesTheLanesAlone(Path dir) throws Exception {
        List<String> events = new ArrayList<>();
        AnswerHost host = new AnswerHost(() -> {
            events.add("open");
            return files(dir).load(System::currentTimeMillis, () -> "0000000000a2");
        }, new AnswerHost.Lanes() {
            @Override
            public void stop() {
                events.add("stop");
            }

            @Override
            public void resume(boolean replaced) {
                events.add(replaced ? "resume replaced" : "resume");
            }
        });
        if (!host.checkAgain() || !events.equals(Arrays.asList("open"))) {
            throw new AssertionError("an unopened store is opened once, without stopping the lanes: " + events);
        }
        if (!host.checkAgain() || !events.equals(Arrays.asList("open"))) {
            throw new AssertionError("a clear store needs no scan and no lane stop: " + events);
        }
    }

    /** A Stop posted while Check again scans waits for the fresh store, so the scan cannot lose it. */
    private static void stopWaitsForTheScan(Path dir) throws Exception {
        javax.crypto.SecretKey key = aes();
        int[] next = {0};
        AnswerStore first = files(dir, key).load(System::currentTimeMillis, () -> "00000000001" + ++next[0]);
        String damaged = first.ask("gpu", "One", "Model", null).id;
        String queued = first.ask("gpu", "Two", "Model", null).id;
        Files.write(dir.resolve(AnswerFiles.fileName(damaged)), new byte[] {'X'});
        java.util.concurrent.CountDownLatch scanning = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        int[] opens = {0};
        AnswerHost host = new AnswerHost(() -> {
            AnswerStore store = files(dir, key).load(System::currentTimeMillis, () -> "0000000000a9");
            if (++opens[0] == 2) {
                scanning.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException(e);
                }
            }
            return store;
        });
        PlayLink link = new PlayLink(host, "b", "e");
        if (host.store().startupNotice() != AnswerStore.Notice.DAMAGED) {
            throw new AssertionError("expected a damaged notice");
        }
        Map<String, Object> check = new LinkedHashMap<>();
        check.put("action", PlayLink.CHECK_ANSWERS);
        Map<String, Object> stop = new LinkedHashMap<>();
        stop.put("action", "cancel");
        stop.put("id", queued);
        PlayLink.Reply[] replies = new PlayLink.Reply[2];
        Thread checker = new Thread(() -> replies[0] = link.post(check));
        checker.start();
        if (!scanning.await(5, java.util.concurrent.TimeUnit.SECONDS)) {
            throw new AssertionError("the scan did not start");
        }
        Thread stopper = new Thread(() -> replies[1] = link.post(stop));
        stopper.start();
        stopper.join(300);
        boolean waited = stopper.isAlive();
        release.countDown();
        checker.join(10000);
        stopper.join(10000);
        if (checker.isAlive() || stopper.isAlive()) throw new AssertionError("check or stop did not finish");
        if (!waited) throw new AssertionError("the stop should wait for the scan");
        AnswerStore.Answer answer = host.store().get(queued);
        if (replies[0].status != 200 || replies[1].status != 200 || !"cancelled".equals(answer.state)) {
            throw new AssertionError("the stop must land in the fresh store: " + answer.state);
        }
    }

    private static AnswerFiles files(Path dir, javax.crypto.SecretKey key) {
        return new AnswerFiles(dir, new GcmAead(key), System::currentTimeMillis, AnswerFiles.CHANNEL_SYNC);
    }

    private static AnswerFiles files(Path dir) throws IOException {
        return new AnswerFiles(dir, new GcmAead(aes()), System::currentTimeMillis, AnswerFiles.CHANNEL_SYNC);
    }

    private static javax.crypto.SecretKey aes() throws IOException {
        try {
            javax.crypto.KeyGenerator generator = javax.crypto.KeyGenerator.getInstance("AES");
            generator.init(256);
            return generator.generateKey();
        } catch (java.security.GeneralSecurityException e) {
            throw new IOException(e);
        }
    }
}
