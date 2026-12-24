package io.freemytv;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Sign-in with a Microsoft account by code (OAuth device flow), then Xbox Live's tokens. No password touches the TV and
 * there is no client secret; the client ID below only names the app registration (it isn't secret). Microsoft means the
 * XboxLive.signin scope for partners, so any step here may be refused: the message says which.
 */
final class XboxLogin {
    private static final String CLIENT_ID = "7f394f9b-be17-4b75-86d8-34348b774b7f";
    private static final String OAUTH = "https://login.microsoftonline.com/consumers/oauth2/v2.0/";
    private static final String SCOPE = "XboxLive.signin offline_access";

    interface Listener {
        void code(String code, String address);

        /** `problem` is null once signed in. */
        void done(String problem);
    }

    private final Context context;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean cancelled;

    XboxLogin(Context c, Listener l) {
        context = c.getApplicationContext();
        listener = l;
    }

    void cancel() {
        cancelled = true;
    }

    void start() {
        new Thread(() -> {
            try {
                run();
            } catch (Exception e) {
                String problem = e.getMessage() == null ? "erro de rede" : e.getMessage();
                AppLog.w("xbox sign-in: " + problem);
                main.post(() -> {
                    if (!cancelled) listener.done(problem);
                });
            }
        }, "xbox-login").start();
    }

    private void run() throws Exception {
        Answer start = form(OAUTH + "devicecode", "client_id", CLIENT_ID, "scope", SCOPE);
        if (start.status != 200) throw new IOException("código: " + start.why());
        String device = start.body.getString("device_code");
        String code = start.body.getString("user_code");
        String address = start.body.getString("verification_uri");
        main.post(() -> {
            if (!cancelled) listener.code(code, address);
        });
        long every = start.body.optInt("interval", 5) * 1000L;
        long until = SystemClock.elapsedRealtime() + start.body.optInt("expires_in", 900) * 1000L;
        while (!cancelled && SystemClock.elapsedRealtime() < until) {
            SystemClock.sleep(every);
            if (cancelled) return;
            Answer poll = form(OAUTH + "token", "client_id", CLIENT_ID, "device_code", device,
                    "grant_type", "urn:ietf:params:oauth:grant-type:device_code");
            if (poll.status == 200) {
                String refresh = poll.body.optString("refresh_token");
                if (refresh.isEmpty()) throw new IOException("a Microsoft não deu acesso contínuo");
                if (cancelled) return;
                XboxGame.connect(context, "", refresh);
                main.post(() -> listener.done(null));
                return;
            }
            String error = poll.body.optString("error");
            if ("slow_down".equals(error)) every += 5000;
            else if (!"authorization_pending".equals(error)) throw new IOException("entrada: " + poll.why());
        }
        if (!cancelled) throw new IOException("o código expirou, tente de novo");
    }

    /** A signed-in Xbox Live session, good for a few requests. */
    static final class Session {
        final String xuid;
        private final String authorization;

        private Session(String xuid, String authorization) {
            this.xuid = xuid;
            this.authorization = authorization;
        }

        JSONObject get(String url, int contract) throws IOException {
            HttpURLConnection http = open(url);
            http.setRequestProperty("Authorization", authorization);
            http.setRequestProperty("x-xbl-contract-version", String.valueOf(contract));
            http.setRequestProperty("Accept-Language", "pt-BR");
            Answer answer = answer(http);
            if (answer.status != 200) throw new IOException("Xbox Live respondeu " + answer.status);
            return answer.body;
        }
    }

    /** Off the main thread. */
    static Session session(Context c, String refresh) throws Exception {
        Answer token = form(OAUTH + "token", "client_id", CLIENT_ID, "scope", SCOPE,
                "grant_type", "refresh_token", "refresh_token", refresh);
        if (token.status != 200) throw new IOException("entre de novo (" + token.why() + ")");
        String next = token.body.optString("refresh_token");
        // Unless the person disconnected or changed accounts meanwhile.
        if (!next.isEmpty() && refresh.equals(XboxGame.refreshToken(c))) XboxGame.keepRefreshToken(c, next);

        Answer user = json("https://user.auth.xboxlive.com/user/authenticate", new JSONObject()
                .put("RelyingParty", "http://auth.xboxlive.com")
                .put("TokenType", "JWT")
                .put("Properties", new JSONObject()
                        .put("AuthMethod", "RPS")
                        .put("SiteName", "user.auth.xboxlive.com")
                        .put("RpsTicket", "d=" + token.body.getString("access_token"))));
        if (user.status != 200) throw new IOException("Xbox Live (usuário) recusou: " + user.status);

        Answer xsts = json("https://xsts.auth.xboxlive.com/xsts/authorize", new JSONObject()
                .put("RelyingParty", "http://xboxlive.com")
                .put("TokenType", "JWT")
                .put("Properties", new JSONObject()
                        .put("SandboxId", "RETAIL")
                        .put("UserTokens", new JSONArray().put(user.body.getString("Token")))));
        if (xsts.status != 200) {
            throw new IOException("Xbox Live (autorização) recusou: " + xsts.status + " " + xsts.body.optString("XErr"));
        }
        JSONObject who = xsts.body.getJSONObject("DisplayClaims").getJSONArray("xui").getJSONObject(0);
        return new Session(who.getString("xid"),
                "XBL3.0 x=" + who.getString("uhs") + ";" + xsts.body.getString("Token"));
    }

    private static final class Answer {
        final int status;
        final JSONObject body;   // empty when there was none

        Answer(int status, JSONObject body) {
            this.status = status;
            this.body = body;
        }

        /** Microsoft's own words, first line only. */
        String why() {
            String text = body.optString("error_description", body.optString("error"));
            int end = text.indexOf('\r') >= 0 ? text.indexOf('\r') : text.indexOf('\n');
            if (end > 0) text = text.substring(0, end);
            return status + (text.isEmpty() ? "" : " " + text);
        }
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection http = (HttpURLConnection) new URL(url).openConnection();
        http.setConnectTimeout(10_000);
        http.setReadTimeout(20_000);
        http.setInstanceFollowRedirects(false);   // tokens go to the named host only
        http.setRequestProperty("Accept", "application/json");
        return http;
    }

    private static Answer form(String url, String... pairs) throws Exception {
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < pairs.length; i += 2) {
            if (body.length() > 0) body.append('&');
            body.append(pairs[i]).append('=').append(URLEncoder.encode(pairs[i + 1], "UTF-8"));
        }
        return post(url, "application/x-www-form-urlencoded", body.toString());
    }

    private static Answer json(String url, JSONObject body) throws Exception {
        return post(url, "application/json", body.toString());
    }

    private static Answer post(String url, String type, String body) throws Exception {
        HttpURLConnection http = open(url);
        http.setRequestMethod("POST");
        http.setDoOutput(true);
        http.setRequestProperty("Content-Type", type);
        if (url.contains("xboxlive.com")) http.setRequestProperty("x-xbl-contract-version", "1");
        try (OutputStream out = http.getOutputStream()) {
            out.write(body.getBytes(StandardCharsets.UTF_8));
        }
        return answer(http);
    }

    private static Answer answer(HttpURLConnection http) throws IOException {
        try {
            int status = http.getResponseCode();
            InputStream stream = status < 400 ? http.getInputStream() : http.getErrorStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (stream != null) {
                try (InputStream in = stream) {
                    byte[] buffer = new byte[8192];
                    for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
                }
            }
            JSONObject body;
            try {
                body = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
            } catch (org.json.JSONException e) {
                body = new JSONObject();
            }
            return new Answer(status, body);
        } finally {
            http.disconnect();
        }
    }
}
