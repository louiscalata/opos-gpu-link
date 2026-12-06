package os.opos.launcher;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.function.BooleanSupplier;

final class WirelessWorkPolicy implements WirelessRelay.Policy {
    private final WirelessSession session;
    private final BooleanSupplier usbPreferred;
    private final AiClient client = new AiClient();
    private JSONObject before;

    WirelessWorkPolicy(WirelessSession session, BooleanSupplier usbPreferred) {
        this.session = session;
        this.usbPreferred = usbPreferred;
    }

    @Override public void before(WirelessRelay.Request request) throws IOException {
        switch (request.route()) {
            case WORK -> {
                if (usbPreferred.getAsBoolean()) throw new WirelessRelay.Refused();
                before = answer(snapshot(), request.pane());
                if (before != null && (active(before) || "paused".equals(before.optString("state")))
                        && !"waiting".equals(before.optString("state"))) throw new WirelessRelay.Refused();
                if (before != null && WirelessLinkHealth.INSTANCE.snapshot().interrupted(
                        request.pane(), before.optString("id"))) throw new WirelessRelay.Refused();
            }
            case STATUS -> {
                JSONObject status = json(request.body());
                if (!status.has("lease")) throw new WirelessRelay.Refused();
                if (!status.isNull("lease") && !session.permits(status.optString("lease"), request.pane())) {
                    throw new WirelessRelay.Refused();
                }
            }
            case ADVERTISE -> {
                if (usbPreferred.getAsBoolean()) throw new WirelessRelay.Refused();
            }
            case TEXT -> {
                if (!session.permits(request.lease(), null)) throw new WirelessRelay.Refused();
            }
            default -> { }
        }
    }

    @Override public void dispatch(WirelessRelay.Request request, Socket local) throws IOException {
        if (request.route() == WirelessRelay.Route.WORK && usbPreferred.getAsBoolean()) {
            throw new WirelessRelay.Refused();
        }
        session.dispatch(request, local);
    }

    @Override public void replied(WirelessRelay.Request request, int status, boolean signed,
            byte[] body) throws IOException {
        if (!session.live()) throw new IOException();
        if (request.route() == WirelessRelay.Route.WORK && status == 200) {
            JSONObject work = json(body);
            JSONObject current = answer(snapshot(), request.pane());
            String id = current == null ? "" : current.optString("id");
            if (!signed || current == null || !"loading".equals(current.optString("state"))
                    || before != null && active(before) && !id.equals(before.optString("id"))
                    || !current.optString("question").equals(work.optString("question"))
                    || !(work.opt("partial") instanceof String) || !work.optString("partial").isEmpty()
                    || WirelessLinkHealth.INSTANCE.snapshot().interrupted(request.pane(), id)
                    || !session.claim(request.pane(), id, work.optString("lease"))) throw new IOException();
        }
        if (request.route() == WirelessRelay.Route.TEXT && signed
                && (status == 404 || status == 200 && json(request.body()).optBoolean("done"))) {
            session.release(request.lease());
        }
    }

    private JSONObject snapshot() throws IOException {
        try {
            return client.getSnapshot();
        } catch (JSONException invalid) {
            throw new IOException(invalid);
        }
    }

    static JSONObject answer(JSONObject snapshot, String pane) {
        if (snapshot == null) return null;
        if ("gpu".equals(pane)) {
            JSONObject gpu = snapshot.optJSONObject(pane);
            return gpu == null ? null : gpu.optJSONObject("answer");
        }
        JSONArray models = snapshot.optJSONArray("models");
        for (int i = 0; models != null && i < models.length(); i++) {
            JSONObject model = models.optJSONObject(i);
            if (model != null && pane.equals(model.optString("pane")) && "pc".equals(model.optString("kind"))) {
                return model.optJSONObject("answer");
            }
        }
        return null;
    }

    static boolean active(JSONObject answer) {
        if (answer == null) return false;
        return switch (answer.optString("state")) {
            case "queued", "waiting", "loading", "answering" -> true;
            default -> false;
        };
    }

    static boolean noLease(byte[] body) {
        try {
            JSONObject value = json(body);
            return value.has("lease") && value.isNull("lease");
        } catch (IOException invalid) {
            return false;
        }
    }

    private static JSONObject json(byte[] body) throws IOException {
        try {
            return new JSONObject(new String(body, StandardCharsets.UTF_8));
        } catch (JSONException invalid) {
            throw new WirelessRelay.Refused();
        }
    }
}
