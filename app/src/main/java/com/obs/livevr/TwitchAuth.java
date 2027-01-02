package com.obs.livevr;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

// Login direto da Twitch sem colar chave.
//
// Fluxo de codigo de aparelho da Twitch (o mesmo tipo usado em TVs):
// o app pede um codigo curto, a pessoa abre twitch.tv/activate no
// navegador do Quest (ou no celular), entra na conta dela e digita o
// codigo. O app fica perguntando ate a Twitch liberar o token, que
// fica salvo SO neste aparelho. Com o token, o app pega a chave de
// transmissao sozinho pela API (Helix) na hora da live — ninguem
// precisa copiar nem colar chave.
//
// Permissoes pedidas: ler a chave de transmissao, ver seguidores
// (alerta de novo seguidor) e trocar o titulo da live.
public class TwitchAuth {
    private static final String PREFS = "obs_live_vr";
    private static final String SCOPES = "channel:read:stream_key "
            + "moderator:read:followers channel:manage:broadcast";
    private static final String DEVICE_URL =
            "https://id.twitch.tv/oauth2/device";
    private static final String TOKEN_URL =
            "https://id.twitch.tv/oauth2/token";
    private static final String HELIX = "https://api.twitch.tv/helix";

    public interface Callback {
        void onResult(boolean ok, String message);
    }

    public interface CodeCallback {
        void onCode(String userCode, String verificationUrl);
    }

    private final Context context;
    private volatile boolean loginCancelled;

    public TwitchAuth(Context context) {
        this.context = context.getApplicationContext();
    }

    private SharedPreferences prefs() {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ID do aplicativo: o oficial (quando existir) ou o colado pela
    // pessoa na pagina Conta (configuracao unica).
    public String clientId() {
        String saved = prefs().getString("twitch_client_id", "");
        if (saved != null && !saved.trim().isEmpty()) return saved.trim();
        return TwitchConfig.CLIENT_ID;
    }

    public boolean hasClientId() {
        return !clientId().isEmpty();
    }

    public boolean isLoggedIn() {
        return !prefs().getString("twitch_access_token", "").isEmpty();
    }

    public String loginName() {
        return prefs().getString("twitch_login", "");
    }

    public String displayName() {
        String name = prefs().getString("twitch_display_name", "");
        return name.isEmpty() ? loginName() : name;
    }

    public String userId() {
        return prefs().getString("twitch_user_id", "");
    }

    public void signOut() {
        loginCancelled = true;
        prefs().edit()
                .remove("twitch_access_token")
                .remove("twitch_refresh_token")
                .remove("twitch_user_id")
                .remove("twitch_login")
                .remove("twitch_display_name")
                .apply();
    }

    // Comeca o login: devolve o codigo para mostrar na tela e fica
    // esperando a pessoa autorizar em twitch.tv/activate.
    public void startLogin(CodeCallback codeCallback, Callback callback) {
        loginCancelled = false;
        new Thread(() -> {
            try {
                String clientId = clientId();
                if (clientId.isEmpty()) {
                    callback.onResult(false, "Falta o ID do aplicativo "
                            + "da Twitch (configuracao unica na pagina "
                            + "Conta).");
                    return;
                }
                JSONObject device = postForm(DEVICE_URL,
                        "client_id=" + enc(clientId)
                                + "&scopes=" + enc(SCOPES));
                String deviceCode = device.optString("device_code");
                String userCode = device.optString("user_code");
                String verification = device.optString(
                        "verification_uri", "https://www.twitch.tv/activate");
                int interval = Math.max(5, device.optInt("interval", 5));
                int expiresIn = device.optInt("expires_in", 1800);
                if (deviceCode.isEmpty() || userCode.isEmpty()) {
                    callback.onResult(false, "A Twitch nao devolveu o "
                            + "codigo de login. Tente de novo.");
                    return;
                }
                codeCallback.onCode(userCode, verification);
                long deadline = System.currentTimeMillis()
                        + expiresIn * 1000L;
                while (!loginCancelled
                        && System.currentTimeMillis() < deadline) {
                    Thread.sleep(interval * 1000L);
                    JSONObject token = postFormAllowError(TOKEN_URL,
                            "client_id=" + enc(clientId)
                                    + "&scopes=" + enc(SCOPES)
                                    + "&device_code=" + enc(deviceCode)
                                    + "&grant_type="
                                    + enc("urn:ietf:params:oauth:"
                                    + "grant-type:device_code"));
                    String access = token.optString("access_token");
                    if (!access.isEmpty()) {
                        saveTokens(token);
                        fetchMeBlocking();
                        callback.onResult(true, "Conta da Twitch "
                                + "conectada: " + displayName());
                        return;
                    }
                    String error = token.optString("message",
                            token.optString("error", ""));
                    if (!error.contains("authorization_pending")
                            && !error.contains("slow_down")
                            && !error.isEmpty()) {
                        callback.onResult(false, "Login da Twitch nao "
                                + "completou: " + error);
                        return;
                    }
                    if (error.contains("slow_down")) interval += 5;
                }
                callback.onResult(false, loginCancelled
                        ? "Login da Twitch cancelado."
                        : "O codigo expirou. Toque em Entrar com a "
                        + "Twitch para gerar outro.");
            } catch (Exception e) {
                callback.onResult(false, "Erro no login da Twitch: "
                        + e.getMessage());
            }
        }, "twitch-login").start();
    }

    // Login direto: abre a tela oficial da Twitch no navegador do
    // Quest (login e senha digitados la, nunca neste app). A Twitch
    // so aceita endereco de retorno https, entao a volta passa pela
    // pagina do nosso servidor (que so repassa o fragmento, sem
    // guardar token) e ela abre o app em obslivevr://twitch-auth.
    // Fluxo implicito da Twitch: sem segredo nenhum no aplicativo.
    public static final String DIRECT_REDIRECT_URI =
            "https://obs-live-vr-auth.domsshub.workers.dev/twitch-auth";
    public String directLoginUrl() throws Exception {
        String state = Long.toHexString(System.nanoTime())
                + Long.toHexString(Double.doubleToLongBits(Math.random()));
        prefs().edit().putString("twitch_oauth_state", state).apply();
        return "https://id.twitch.tv/oauth2/authorize?response_type=token"
                + "&client_id=" + enc(clientId())
                + "&redirect_uri=" + enc(DIRECT_REDIRECT_URI)
                + "&scope=" + enc(SCOPES)
                + "&state=" + enc(state);
    }

    public void handleDirectRedirect(Uri data, Callback callback) {
        new Thread(() -> {
            try {
                String fragment = data.getFragment() == null ? "" : data.getFragment();
                java.util.Map<String, String> params = new java.util.HashMap<>();
                for (String pair : fragment.split("&")) {
                    int eq = pair.indexOf('=');
                    if (eq > 0) {
                        params.put(pair.substring(0, eq),
                                java.net.URLDecoder.decode(
                                        pair.substring(eq + 1), "UTF-8"));
                    }
                }
                String expected = prefs().getString("twitch_oauth_state", "");
                if (!expected.isEmpty()
                        && !expected.equals(params.get("state"))) {
                    callback.onResult(false, "A volta do login da Twitch "
                            + "não conferiu. Toque em Entrar de novo.");
                    return;
                }
                String token = params.get("access_token");
                if (token == null || token.isEmpty()) {
                    callback.onResult(false, "A Twitch não liberou a "
                            + "entrada. Confira se o endereço "
                            + DIRECT_REDIRECT_URI + " está nas OAuth "
                            + "Redirect URLs do aplicativo em "
                            + "dev.twitch.tv, ou use entrar com código.");
                    return;
                }
                prefs().edit()
                        .putString("twitch_access_token", token)
                        .remove("twitch_refresh_token")
                        .remove("twitch_oauth_state")
                        .apply();
                fetchMeBlocking();
                callback.onResult(true, "Conta da Twitch conectada: "
                        + displayName());
            } catch (Exception e) {
                callback.onResult(false, "Erro ao concluir o login da "
                        + "Twitch: " + e.getMessage());
            }
        }, "twitch-direct").start();
    }

    public void cancelLogin() {
        loginCancelled = true;
    }

    private void saveTokens(JSONObject token) {
        SharedPreferences.Editor editor = prefs().edit()
                .putString("twitch_access_token",
                        token.optString("access_token"));
        String refresh = token.optString("refresh_token");
        if (!refresh.isEmpty()) {
            editor.putString("twitch_refresh_token", refresh);
        }
        editor.apply();
    }

    // Token valido, renovando com o refresh token quando expira.
    // Chamar fora da thread principal.
    public synchronized String accessTokenBlocking() {
        String token = prefs().getString("twitch_access_token", "");
        if (token.isEmpty()) return "";
        try {
            JSONObject me = helixGet("/users", token);
            if (me != null && me.optJSONArray("data") != null
                    && me.optJSONArray("data").length() > 0) {
                return token;
            }
        } catch (Exception ignored) {
        }
        String refresh = prefs().getString("twitch_refresh_token", "");
        if (refresh.isEmpty() || clientId().isEmpty()) return token;
        try {
            JSONObject renewed = postFormAllowError(TOKEN_URL,
                    "client_id=" + enc(clientId())
                            + "&grant_type=refresh_token"
                            + "&refresh_token=" + enc(refresh));
            if (!renewed.optString("access_token").isEmpty()) {
                saveTokens(renewed);
                return renewed.optString("access_token");
            }
        } catch (Exception ignored) {
        }
        return token;
    }

    private void fetchMeBlocking() throws Exception {
        String token = prefs().getString("twitch_access_token", "");
        JSONObject me = helixGet("/users", token);
        JSONArray data = me == null ? null : me.optJSONArray("data");
        if (data != null && data.length() > 0) {
            JSONObject user = data.optJSONObject(0);
            prefs().edit()
                    .putString("twitch_user_id", user.optString("id"))
                    .putString("twitch_login", user.optString("login"))
                    .putString("twitch_display_name",
                            user.optString("display_name"))
                    .apply();
        }
    }

    // Chave de transmissao automatica (ninguem cola nada).
    // Chamar fora da thread principal. Devolve "" se nao der.
    public String streamKeyBlocking() {
        try {
            String token = accessTokenBlocking();
            if (token.isEmpty()) return "";
            if (userId().isEmpty()) fetchMeBlocking();
            JSONObject result = helixGet(
                    "/streams/key?broadcaster_id=" + enc(userId()), token);
            JSONArray data = result == null ? null
                    : result.optJSONArray("data");
            if (data != null && data.length() > 0) {
                return data.optJSONObject(0).optString("stream_key");
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    // Titulo da live na Twitch (melhor esforco; se falhar, a live
    // comeca com o titulo que ja estava la).
    public void updateTitleBlocking(String title) {
        try {
            if (title == null || title.trim().isEmpty()) return;
            String token = accessTokenBlocking();
            if (token.isEmpty() || userId().isEmpty()) return;
            HttpURLConnection conn = (HttpURLConnection) new URL(
                    HELIX + "/channels?broadcaster_id=" + enc(userId()))
                    .openConnection();
            conn.setRequestMethod("PATCH");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Authorization", "Bearer " + token);
            conn.setRequestProperty("Client-Id", clientId());
            conn.setRequestProperty("Content-Type", "application/json");
            JSONObject body = new JSONObject();
            body.put("title", title.trim());
            try (OutputStream out = conn.getOutputStream()) {
                out.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            conn.getResponseCode();
            conn.disconnect();
        } catch (Exception ignored) {
        }
    }

    // GET na API Helix com o token da pessoa. Fora da thread principal.
    public JSONObject helixGet(String path, String token) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(HELIX + path)
                .openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        conn.setRequestProperty("Authorization", "Bearer " + token);
        conn.setRequestProperty("Client-Id", clientId());
        int code = conn.getResponseCode();
        String text = readAll(code >= 400 ? conn.getErrorStream()
                : conn.getInputStream());
        conn.disconnect();
        if (text == null || text.trim().isEmpty()) return null;
        return new JSONObject(text);
    }

    private JSONObject postForm(String url, String form) throws Exception {
        JSONObject result = postFormAllowError(url, form);
        if (result.has("error") && !result.has("device_code")
                && !result.has("access_token")) {
            throw new Exception(result.optString("message",
                    result.optString("error")));
        }
        return result;
    }

    private JSONObject postFormAllowError(String url, String form)
            throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url)
                .openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type",
                "application/x-www-form-urlencoded");
        try (OutputStream out = conn.getOutputStream()) {
            out.write(form.getBytes(StandardCharsets.UTF_8));
        }
        int code = conn.getResponseCode();
        String text = readAll(code >= 400 ? conn.getErrorStream()
                : conn.getInputStream());
        conn.disconnect();
        if (text == null || text.trim().isEmpty()) return new JSONObject();
        return new JSONObject(text);
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }

    private static String enc(String value) throws Exception {
        return URLEncoder.encode(value == null ? "" : value, "UTF-8");
    }
}
