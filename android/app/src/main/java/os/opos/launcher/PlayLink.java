// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The Play app's AI mode actions, called in process. It ports phone-service {@code LinkApi} for the
 * state the Play app is in today: it has no computer link and no phone model, so every source is
 * unavailable and Ask and Retry are refused with the phone service's words. Snapshots, Stop and the
 * request-ID rules match the phone service, pinned by {@code tools/gen_play_link_vectors.py}.
 *
 * <p>One addition: while the store shows a start-up notice, snapshots carry {@code answers_notice}
 * ({@code {"kind": "unreadable"|"damaged"}}), and the {@code check_answers} action scans again.
 * Bodies are plain maps and lists; the Android adapter turns them into JSON.
 */
final class PlayLink {
    static final int MAX_REQUEST_PROOFS = 4096;
    static final List<String> LINK_ACTIONS = Arrays.asList("allow", "deny", "reopen", "forget", "control_check");
    static final String CHECK_ANSWERS = "check_answers";
    static final String STILL_BLOCKED = "answers_still_blocked";
    private static final List<String> QUESTIONS = Arrays.asList(
            "Explain why the sky looks blue in words a ten-year-old would understand.",
            "Suggest five things neighbours can do together to make a small public garden welcoming.",
            "Write a detailed guide to starting a public library of useful things, such as tools, games and kitchen "
                    + "equipment. Use twenty numbered sections, with about eighty words in each section. Cover choosing a "
                    + "space, asking neighbours what they need, collecting donations, checking safety, keeping a catalogue, "
                    + "borrowing rules, repairs, volunteers, accessibility, welcoming newcomers, costs, opening hours, "
                    + "teaching skills, sharing fairly, handling lost items, measuring usefulness and planning the next "
                    + "year. Give practical examples throughout, and finish with a sample plan for the first month.");
    private static final List<String> PRESET_LABELS = Arrays.asList(
            "Why the sky is blue", "A welcoming garden", "A long guide (20 sections)");

    /** An HTTP-shaped result, so the UI's handling of the phone service applies unchanged. */
    static final class Reply {
        final int status;
        final Map<String, Object> body;

        Reply(int status, Map<String, Object> body) {
            this.status = status;
            this.body = body;
        }

        /** The refusal's {@code code}, or "" when it has none; the app picks its own words by code. */
        String code() {
            Object code = body.get("code");
            return code instanceof String ? (String) code : "";
        }
    }

    /** A refusal raised by an action, with the phone service's words. */
    private static final class Refusal extends Exception {
        Refusal(String message) {
            super(message, null, false, false);
        }
    }

    private final AnswerHost host;
    private final String boot;
    private final String epoch;
    private final Set<String> seenRequestIds = new HashSet<>();
    private long rev;
    private Map<String, Object> previous;

    PlayLink(AnswerHost host, String boot, String epoch) {
        this.host = host;
        this.boot = boot;
        this.epoch = epoch;
    }

    // ---- snapshot ----

    synchronized Map<String, Object> snapshot() throws IOException {
        AnswerStore answers = host.store();
        Map<String, Object> body = new LinkedHashMap<>();
        long revision;
        Map<String, AnswerStore.Answer> lanes = new LinkedHashMap<>();
        AnswerStore.Notice notice;
        synchronized (answers) {
            revision = answers.rev();
            for (String pane : AnswerStore.PC_PANES) lanes.put(pane, lane(answers, pane));
            lanes.put("phone", lane(answers, "phone"));
            notice = answers.startupNotice();
        }
        AnswerStore.Answer phone = lanes.get("phone");
        AnswerStore.Answer gpu = lanes.get("gpu");
        Map<String, Object> phoneView = new LinkedHashMap<>();
        phoneView.put("model", LinkWords.modelName(phone != null ? phone.model : ""));
        phoneView.put("where", phone != null && !phone.where.isEmpty() ? phone.where : "on this phone");
        phoneView.put("ready", false);
        phoneView.put("answer", shown(phone));
        phoneView.put("live_speed", null);
        body.put("phone", phoneView);
        Map<String, Object> gpuView = new LinkedHashMap<>();
        gpuView.put("model", LinkWords.modelName(gpu != null ? gpu.model : ""));
        gpuView.put("where", gpu != null && !gpu.where.isEmpty() ? gpu.where : LinkWords.PLACEHOLDER_WHERE);
        gpuView.put("ready", false);
        gpuView.put("answer", shown(gpu));
        gpuView.put("link", null);
        body.put("gpu", gpuView);
        List<Object> models = new ArrayList<>();
        for (String pane : AnswerStore.PC_PANES.subList(1, AnswerStore.PC_PANES.size())) {
            AnswerStore.Answer extra = lanes.get(pane);
            if (extra == null) continue;
            String name = LinkWords.modelName(extra.model);
            String label = name.isEmpty()
                    ? LinkWords.computerTitle(LinkWords.answerNoun(extra.where, null)) + " " + pane : name;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("pane", pane);
            item.put("kind", "pc");
            item.put("label", label);
            item.put("maker", LinkWords.modelMaker(extra.model, ""));
            item.put("model", LinkWords.modelName(!extra.model.isEmpty() ? extra.model : label));
            item.put("where", LinkWords.PLACEHOLDER_WHERE);
            item.put("ready", false);
            item.put("answer", shown(extra));
            item.put("live_speed", null);
            models.add(item);
        }
        body.put("models", models);
        List<Object> presets = new ArrayList<>();
        for (int i = 0; i < QUESTIONS.size(); i++) {
            Map<String, Object> preset = new LinkedHashMap<>();
            preset.put("label", PRESET_LABELS.get(i));
            preset.put("question", QUESTIONS.get(i));
            presets.add(preset);
        }
        body.put("presets", presets);
        body.put("request_id_version", 2);
        body.put("request_id_epoch", epoch);
        if (notice != AnswerStore.Notice.NONE) {
            Map<String, Object> shownNotice = new LinkedHashMap<>();
            shownNotice.put("kind", notice == AnswerStore.Notice.UNREADABLE ? "unreadable" : "damaged");
            body.put("answers_notice", shownNotice);
        }
        Map<String, Object> comparison = new LinkedHashMap<>();
        comparison.put("store_rev", revision);
        comparison.putAll(body);
        if (!comparison.equals(previous)) {
            rev++;
            previous = comparison;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("boot", boot);
        out.put("rev", rev);
        out.putAll(body);
        return out;
    }

    private static AnswerStore.Answer lane(AnswerStore answers, String pane) {
        AnswerStore.Answer open = answers.current(pane);
        return open != null ? open : answers.latest(pane);
    }

    /** {@code _shown_answer}: the saved answer with its model shown by its screen name. */
    private static Map<String, Object> shown(AnswerStore.Answer answer) {
        if (answer == null) return null;
        Map<String, Object> fields = AnswerStore.fields(answer);
        String name = LinkWords.modelName(answer.model);
        if (!name.equals(answer.model)) fields.put("model", name);
        return fields;
    }

    // ---- actions ----

    /** {@code _chosen} with no computer link and no phone model: every valid choice is unavailable. */
    private static void chosen(Object panes) throws Refusal {
        if (!(panes instanceof List) || ((List<?>) panes).isEmpty()) {
            throw new Refusal("Choose an available phone, GPU, or model pane.");
        }
        List<?> list = (List<?>) panes;
        for (Object pane : list) {
            if (!AnswerStore.PANES.contains(pane)) throw new Refusal("Choose an available phone, GPU, or model pane.");
        }
        if (new HashSet<Object>(list).size() != list.size()) throw new Refusal("Choose each pane once.");
        throw new Refusal(list.size() == 1 && "gpu".equals(list.get(0))
                ? "GPU Link is off." : "No selected model is available.");
    }

    private static void ask(Map<?, ?> data) throws Refusal {
        Object question = data.get("question");
        if (!(question instanceof String)
                || LinkWords.pyStrip(AnswerText.clean((String) question)).isEmpty()) {
            throw new Refusal("Enter a question.");
        }
        String clean = AnswerText.clean((String) question);
        if (clean.getBytes(StandardCharsets.UTF_8).length > AnswerText.MAX_QUESTION_BYTES) {
            throw new Refusal("Keep the question to 4,096 bytes or fewer.");
        }
        Object requestId = data.get("request_id");
        if (requestId != null && !(requestId instanceof String && AnswerText.validRequestId((String) requestId))) {
            throw new Refusal("Invalid request identifier.");
        }
        // No source can take the question yet; storing it comes with the link service.
        chosen(data.get("panes"));
    }

    private void cancelMany(List<?> idents, boolean missingIsError) throws Refusal, IOException {
        AnswerStore answers = host.store();
        List<String> items = new ArrayList<>();
        Map<String, AnswerStore.Answer> found = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        for (Object ident : idents) {
            if (!(ident instanceof String) || ((String) ident).isEmpty()) {
                if (missingIsError) throw new Refusal("That answer was not found.");
                continue;
            }
            String id = (String) ident;
            if (!seen.add(id)) continue;
            AnswerStore.Answer answer = answers.get(id);
            if (answer == null) {
                if (missingIsError) throw new Refusal("That answer was not found.");
                continue;
            }
            items.add(id);
            found.put(id, answer);
        }
        if (items.isEmpty() && missingIsError) throw new Refusal("That answer was not found.");
        Exception first = null;
        for (String id : items) {
            try {
                AnswerStore.Answer current = answers.get(id);
                if (current == null) current = found.get(id);
                if (AnswerStore.FINAL.contains(current.state)) {
                    if (missingIsError) answers.cancel(id);
                } else {
                    answers.cancel(id);
                }
            } catch (AnswerStore.AnswerException error) {
                if (error.kind.equals("StateError")) {
                    if (missingIsError) throw error;
                } else if (first == null) {
                    first = error;
                }
            } catch (IOException error) {
                if (first == null) first = error;
            }
        }
        if (first instanceof IOException) throw (IOException) first;
        if (first != null) throw (AnswerStore.AnswerException) first;
    }

    private void retry(Map<?, ?> data) throws Refusal, IOException {
        Object pane = data.get("pane");
        if (!(pane instanceof String) || !AnswerStore.PANES.contains(pane)) throw new Refusal("Choose a model to retry.");
        AnswerStore.Answer latest = lane(host.store(), (String) pane);
        if (latest == null) throw new Refusal("There is no answer to retry.");
        Object expect = data.get("id");
        if (expect != null && !expect.equals(latest.id)) throw new Refusal("That answer has already been replaced.");
        if (expect == null && !AnswerStore.FINAL.contains(latest.state)) throw new Refusal("Name the answer to retry.");
        if (LinkWords.pyStrip(latest.question).isEmpty()) throw new Refusal("There is no question to retry.");
        chosen(Arrays.asList(pane));
    }

    private Reply refusal(String message, String proofId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", message);
        if (proofId != null) {
            try {
                AnswerStore answers = host.store();
                if (!answers.hasRequestId(proofId) && answers.startupNotice() == AnswerStore.Notice.NONE) {
                    body.put("request_id_version", 2);
                    body.put("request_not_started", true);
                    body.put("request_id", proofId);
                    body.put("request_id_epoch", epoch);
                }
            } catch (IOException | RuntimeException unknown) {
                // Without a store to check, the request is not claimed as not started.
            }
        }
        return new Reply(400, body);
    }

    private static Reply error(int status, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", message);
        return new Reply(status, body);
    }

    /** Apply one action and return a fresh snapshot or a refusal, as {@code LinkApi.post} does. */
    Reply post(Object data) {
        // Check again stops the lanes, which may read this link while they stop, so it runs outside the
        // link's lock. Actions hold the host's use gate, so none writes to the old store during the scan.
        if (data instanceof Map && CHECK_ANSWERS.equals(((Map<?, ?>) data).get("action")) && !host.checkAgain()) {
            // The panel would look unchanged, so say the result; the app shows its own string.
            Reply still = error(409, "Saved answers are still blocked.");
            still.body.put("code", STILL_BLOCKED);
            return still;
        }
        host.beginUse();
        try {
            return apply(data);
        } finally {
            host.endUse();
        }
    }

    private synchronized Reply apply(Object data) {
        if (!(data instanceof Map)) return error(400, "Choose an AI mode action.");
        Map<?, ?> map = (Map<?, ?>) data;
        String proofId = null;
        try {
            Object action = map.get("action");
            if ("ask".equals(action)) {
                Object requestId = map.get("request_id");
                if (requestId instanceof String && AnswerText.validRequestId((String) requestId)) {
                    String id = (String) requestId;
                    Object asked = map.get("request_id_epoch");
                    if (seenRequestIds.contains(id)) return error(409, "This request cannot be sent again.");
                    try {
                        if (host.store().hasRequestId(id)) return error(409, "This request cannot be sent again.");
                    } catch (IOException | RuntimeException unknown) {
                        return error(500, "The phone could not check the request.");
                    }
                    if (asked != null && !asked.equals(epoch)) {
                        return error(409, "The phone service restarted. Refresh before sending.");
                    }
                    if (seenRequestIds.size() < MAX_REQUEST_PROOFS) {
                        seenRequestIds.add(id);
                        if (epoch.equals(asked)) proofId = id;
                    }
                }
                ask(map);
            } else if ("cancel".equals(action)) {
                Object ids = map.get("ids");
                if (ids == null) {
                    cancelMany(Arrays.asList(map.get("id")), true);
                } else if (ids instanceof List && !((List<?>) ids).isEmpty() && allNamed((List<?>) ids)) {
                    cancelMany((List<?>) ids, false);
                } else {
                    throw new Refusal("Choose which answers to stop.");
                }
            } else if ("retry".equals(action)) {
                retry(map);
            } else if (LINK_ACTIONS.contains(action)) {
                throw new Refusal("GPU Link is off.");
            } else if (CHECK_ANSWERS.equals(action)) {
                // post ran the check; reply with the fresh snapshot.
            } else {
                throw new Refusal("Choose an AI mode action.");
            }
            return new Reply(200, snapshot());
        } catch (Refusal refused) {
            return refusal(refused.getMessage(), proofId);
        } catch (AnswerStore.AnswerException error) {
            if (error.kind.equals("FullError")) return refusal("Stop an unfinished answer before asking again.", proofId);
            if (error.kind.equals("StateError")) return refusal("That answer has already ended.", proofId);
            if (error.kind.equals("ValueError")) return refusal(error.detail, proofId);
            return error(500, "The phone could not save the answer.");
        } catch (IOException error) {
            return error(500, "The phone could not save the answer.");
        }
    }

    private static boolean allNamed(List<?> ids) {
        for (Object id : ids) {
            if (!(id instanceof String) || ((String) id).isEmpty()) return false;
        }
        return true;
    }
}
