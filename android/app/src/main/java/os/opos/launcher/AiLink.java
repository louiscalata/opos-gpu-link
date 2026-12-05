// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;

/**
 * The link-state interface the UI calls for AI mode: a snapshot, and one action at a time. The
 * sideload app reaches the phone service over HTTP ({@link AiClient}); the Play app calls its own
 * store in process ({@link PlayAiLink}). Refusals use {@link AiClient.ApiException} either way.
 */
interface AiLink {
    JSONObject getSnapshot() throws IOException, JSONException;

    JSONObject post(JSONObject body) throws IOException, JSONException;
}
