package os.opos.launcher;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Calls only the phone-local OPOS AI page and its JSON API. */
final class AiClient {
    private static final String BASE = "http://127.0.0.1:8765";
    private static final Pattern TOKEN = Pattern.compile("<meta\\s+name=\"opos-token\"\\s+content=\"([A-Za-z0-9_-]+)\"");
    // The phone-local snapshot may include the lead panes plus optional model lanes.
    private static final int MAX_RESPONSE = 8 * 1024 * 1024;
    private String token;

    static final class NotDispatchedException extends IOException {
        final JSONObject refreshed;

        NotDispatchedException(Exception cause) {
            super(cause);
            refreshed = null;
        }

        NotDispatchedException(JSONObject refreshed) {
            this.refreshed = refreshed;
        }
    }

    static final class ApiException extends IOException {
        final int status;
        final boolean requestNotStarted;
        final int requestIdVersion;
        final String requestId, requestEpoch;
        final String code;

        ApiException(int status, String message, boolean requestNotStarted,
                     int requestIdVersion, String requestId, String requestEpoch, String code) {
            super(message);
            this.status = status;
            this.requestNotStarted = requestNotStarted;
            this.requestIdVersion = requestIdVersion;
            this.requestId = requestId;
            this.requestEpoch = requestEpoch;
            this.code = code;
        }
    }

    JSONObject getSnapshot() throws IOException, JSONException {
        return api("GET", null);
    }

    JSONObject post(JSONObject body) throws IOException, JSONException {
        if (body != null && "ask".equals(body.optString("action"))) {
            JSONObject refreshed = null;
            String epoch = body.optString("request_id_epoch", "");
            try {
                refreshToken();
                if (!epoch.isEmpty()) refreshed = getSnapshot();
            } catch (IOException | JSONException unavailable) {
                throw new NotDispatchedException(unavailable);
            }
            if (refreshed != null && (refreshed.optInt("request_id_version", 0) != 2
                    || !epoch.equals(refreshed.opt("request_id_epoch")))) {
                throw new NotDispatchedException(refreshed);
            }
        }
        return api("POST", body);
    }

    static RewritePolicy.Service rewriteService(LongSupplier clock) {
        AiClient client = new AiClient();
        ExecutorService network = Executors.newSingleThreadExecutor();
        return new RewritePolicy.Service() {
            @Override
            public RewritePolicy.Reply post(Map<String, Object> body, long deadline)
                    throws IOException, InterruptedException, TimeoutException {
                long remaining = deadline - clock.getAsLong();
                if (remaining <= 0) throw new TimeoutException();
                Future<JSONObject> call = network.submit(() -> client.rewriteAction(body, deadline, clock));
                try {
                    JSONObject response = call.get(remaining, TimeUnit.MILLISECONDS);
                    JSONObject result = response.optJSONObject("result");
                    return new RewritePolicy.Reply(string(response, "request_id"), string(response, "state"),
                            string(result, "question"), string(result, "summary"));
                } catch (ExecutionException failure) {
                    if (failure.getCause() instanceof TimeoutException timeout) throw timeout;
                    throw new IOException(failure.getCause());
                } finally {
                    call.cancel(true);
                }
            }

            @Override
            public void cancel(String id) {
                long deadline = clock.getAsLong() + 1_000;
                network.submit(() -> client.rewriteAction(
                        RewritePolicy.action("rewrite_cancel", id), deadline, clock));
            }
        };
    }

    private JSONObject rewriteAction(Map<String, Object> body, long deadline, LongSupplier clock)
            throws IOException, JSONException, TimeoutException {
        if (token == null) refreshToken(rewriteTimeout(deadline, clock));
        int timeout = rewriteTimeout(deadline, clock);
        try {
            return new JSONObject(request("POST", "/api/ai", token, new JSONObject(body), timeout));
        } catch (ApiException stale) {
            if (stale.status == 403) token = null;
            throw stale;
        }
    }

    private static int rewriteTimeout(long deadline, LongSupplier clock) throws TimeoutException {
        long remaining = deadline - clock.getAsLong();
        if (remaining <= 0) throw new TimeoutException();
        return (int) remaining;
    }

    private static String string(JSONObject body, String key) {
        return body != null && body.opt(key) instanceof String value ? value : null;
    }

    private JSONObject api(String method, JSONObject body) throws IOException, JSONException {
        if (token == null) refreshToken();
        try {
            return new JSONObject(request(method, "/api/ai", token, body));
        } catch (ApiException stale) {
            if (stale.status != 403) throw stale;
            // A Send can have reached the service, so never replay it automatically.
            // Other controls keep the existing token refresh behavior.
            if ("POST".equals(method) && body != null && "ask".equals(body.optString("action"))) {
                token = null;
                throw stale;
            }
            refreshToken();
            return new JSONObject(request(method, "/api/ai", token, body));
        }
    }

    private void refreshToken() throws IOException {
        refreshToken(8000);
    }

    private void refreshToken(int timeout) throws IOException {
        token = null;
        Matcher match = TOKEN.matcher(request("GET", "/ai", null, null, timeout));
        if (!match.find()) throw new IOException("AI page token unavailable");
        token = match.group(1);
    }

    private static String request(String method, String path, String sessionToken, JSONObject body)
            throws IOException {
        return request(method, path, sessionToken, body, 8000);
    }

    private static String request(String method, String path, String sessionToken, JSONObject body,
                                  int timeout) throws IOException {
        // Paths are fixed here; redirects are never followed to another address.
        HttpURLConnection connection = (HttpURLConnection) new URL(BASE + path).openConnection(Proxy.NO_PROXY);
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(Math.min(2000, timeout));
            connection.setReadTimeout(timeout);
            connection.setRequestMethod(method);
            connection.setRequestProperty("Accept", path.equals("/ai") ? "text/html" : "application/json");
            if (sessionToken != null) connection.setRequestProperty("X-OPOS-Token", sessionToken);
            if (body != null) {
                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                connection.setRequestProperty("Origin", BASE);
                connection.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream output = connection.getOutputStream()) {
                    output.write(bytes);
                }
            }
            int status = connection.getResponseCode();
            InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            String response = read(stream);
            if (status != 200) {
                String message = "The phone could not complete that action.";
                boolean notStarted = false;
                int requestVersion = 0;
                String requestId = "";
                String requestEpoch = "";
                String code = "";
                try {
                    JSONObject error = new JSONObject(response);
                    message = error.optString("error", message);
                    code = error.optString("code", "");
                    notStarted = Boolean.TRUE.equals(error.opt("request_not_started"));
                    Object version = error.opt("request_id_version");
                    requestVersion = version instanceof Integer ? (Integer) version : 0;
                    Object identifier = error.opt("request_id");
                    requestId = identifier instanceof String ? (String) identifier : "";
                    Object epoch = error.opt("request_id_epoch");
                    requestEpoch = epoch instanceof String ? (String) epoch : "";
                } catch (JSONException ignored) {
                    // Status, not an arbitrary HTML error page, decides the result.
                }
                throw new ApiException(status, message, notStarted, requestVersion, requestId,
                        requestEpoch, code);
            }
            return response;
        } finally {
            connection.disconnect();
        }
    }

    private static String read(InputStream input) throws IOException {
        if (input == null) return "";
        try (InputStream stream = input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] chunk = new byte[8192];
            int size;
            while ((size = stream.read(chunk)) != -1) {
                if (output.size() + size > MAX_RESPONSE) throw new IOException("Phone response too large");
                output.write(chunk, 0, size);
            }
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
