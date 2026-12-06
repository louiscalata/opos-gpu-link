// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import android.content.Context;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The Play app's {@link AiLink}: JSON in and out of {@link PlayLink}, which owns the encrypted answer
 * store. Answer IDs are 12 random hex digits, as the phone service makes them. Callers are already
 * off the main thread, because the sideload link is a network call; the first call opens the store.
 */
final class PlayAiLink implements AiLink {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static volatile Context app;
    private static PlayAiLink shared;
    private final PlayLink link;
    private final AnswerHost host;
    private final LinkLanes lanes;

    private PlayAiLink() {
        lanes = new LinkLanes(() -> hex(LinkProto.LEASE_BYTES));
        host = new AnswerHost(() -> {
            Context context = app;
            if (context == null) throw new IOException("app not attached");
            return AnswerKeystore.files(context).load(System::currentTimeMillis, PlayAiLink::newId);
        }, lanes);
        link = new PlayLink(host, hex(4), hex(16));
    }

    static void attach(Context context) {
        app = context;
    }

    static synchronized PlayAiLink shared() {
        if (shared == null) shared = new PlayAiLink();
        return shared;
    }

    synchronized PlayLinkServer createServer(PlayLinkServer.SocketSource sockets,
            PlayLinkSocketRunner.Interfaces interfaces, NsdRegistrationState.Port nsd,
            PlayTlsIdentity.Result identity, java.util.function.BooleanSupplier unlocked,
            java.util.function.Supplier<PlayLinkServer.Executors> executors) throws IOException {
        PairingFiles files = PairingKeystore.files(app);
        PlayPairingReset reset = PlayTlsIdentity.preparePairings(app, identity, files);
        PlayLinkServer server = new PlayLinkServer(reset.saved, files, host, lanes,
                () -> SystemClock.elapsedRealtime() / 1000.0, PlayAiLink::randomBytes, "OPOS phone",
                sockets, identity.context::createSSLEngine, interfaces, nsd, identity.certificateFingerprint,
                SystemClock::elapsedRealtime,
                unlocked, executors, PlayLinkConfig.PAIR_WINDOW_DURATION_MS, null);
        server.setPairingReset(reset);
        return server;
    }

    void attach(PlayLinkServer server) {
        link.attach(server.runtime);
    }

    @Override
    public JSONObject getSnapshot() throws IOException, JSONException {
        try {
            return toJson(link.snapshot());
        } catch (IOException | RuntimeException unreadable) {
            throw new AiClient.ApiException(500, "The phone could not read the answers.", false, 0, "", "", "");
        }
    }

    @Override
    public JSONObject post(JSONObject body) throws IOException, JSONException {
        String action = body == null ? "" : body.optString("action");
        if (("ask".equals(action) || "retry".equals(action)) && !AndroidPlayLink.ready()) {
            throw new AiClient.ApiException(409, app.getString(R.string.play_link_start_failed),
                    true, 0, "", "", "");
        }
        PlayLink.Reply reply;
        try {
            reply = link.post(body == null ? null : fromJson(body));
        } catch (RuntimeException fault) {
            // Over HTTP a server fault arrives as a 500; callers handle only IOException and JSONException.
            throw new AiClient.ApiException(500, "The phone could not save the answer.", false, 0, "", "", "");
        }
        if (reply.status == 200) return toJson(reply.body);
        Map<String, Object> error = reply.body;
        Object version = error.get("request_id_version");
        Object id = error.get("request_id");
        Object epoch = error.get("request_id_epoch");
        throw new AiClient.ApiException(reply.status, String.valueOf(error.get("error")),
                Boolean.TRUE.equals(error.get("request_not_started")),
                version instanceof Integer ? (Integer) version : 0,
                id instanceof String ? (String) id : "", epoch instanceof String ? (String) epoch : "",
                reply.code());
    }

    private static String newId() {
        return hex(6);
    }

    private static byte[] randomBytes(int bytes) {
        byte[] raw = new byte[bytes];
        RANDOM.nextBytes(raw);
        return raw;
    }

    private static String hex(int bytes) {
        byte[] raw = randomBytes(bytes);
        StringBuilder out = new StringBuilder(bytes * 2);
        for (byte b : raw) out.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return out.toString();
    }

    private static Map<String, Object> fromJson(JSONObject object) throws JSONException {
        Map<String, Object> out = new LinkedHashMap<>();
        Iterator<String> keys = object.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            out.put(key, plain(object.get(key)));
        }
        return out;
    }

    private static Object plain(Object value) throws JSONException {
        if (value == JSONObject.NULL) return null;
        if (value instanceof JSONObject) return fromJson((JSONObject) value);
        if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            List<Object> out = new ArrayList<>(array.length());
            for (int i = 0; i < array.length(); i++) out.add(plain(array.get(i)));
            return out;
        }
        return value;
    }

    private static JSONObject toJson(Map<?, ?> map) throws JSONException {
        JSONObject out = new JSONObject();
        for (Map.Entry<?, ?> entry : map.entrySet()) out.put((String) entry.getKey(), json(entry.getValue()));
        return out;
    }

    private static Object json(Object value) throws JSONException {
        if (value == null) return JSONObject.NULL;
        if (value instanceof Map) return toJson((Map<?, ?>) value);
        if (value instanceof List) {
            JSONArray array = new JSONArray();
            for (Object item : (List<?>) value) array.put(json(item));
            return array;
        }
        return value;
    }
}
