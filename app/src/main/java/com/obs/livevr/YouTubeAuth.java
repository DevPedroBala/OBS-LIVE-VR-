package com.obs.livevr;

import android.content.Context;
import android.net.Uri;
import android.util.Base64;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Map;

// Login com a conta do YouTube pelo fluxo OAuth 2.0 de dispositivos de
// entrada limitada (o mesmo das TVs): o app pede um código ao Google,
// mostra o código e o endereço google.com/device na tela, a pessoa
// autoriza no celular e o app fica perguntando ao Google até receber o
// token. O refresh token fica salvo só neste aparelho.
public class YouTubeAuth {
    public interface LoginCallback {
        // Código para mostrar na tela enquanto espera a autorização.
        void onCode(String userCode, String verificationUrl);

        void onLoggedIn(String channelName);

        void onError(String message);
    }

    public interface TokenCallback {
        void onToken(String accessToken);

        void onError(String message);
    }

    private static final String DEVICE_CODE_URL =
            "https://oauth2.googleapis.com/device/code";
    private static final String TOKEN_URL =
            "https://oauth2.googleapis.com/token";
    private static final String API_BASE =
            "https://youtube.googleapis.com/youtube/v3/";

    private final SharedPreferences prefs;
    private volatile boolean loginCancelled;

    public YouTubeAuth(Context context) {
        prefs = context.getSharedPreferences("obs_live_vr", Context.MODE_PRIVATE);
    }

    // ---------- credencial do Google (ID + segredo) ----------
    // Vem do que foi colado no app (salvo só no aparelho) ou, numa versão
    // privada, das constantes em GoogleConfig.
    public String clientId() {
        String saved = prefs.getString("google_client_id", "").trim();
        return saved.isEmpty() ? GoogleConfig.CLIENT_ID.trim() : saved;
    }

    public String clientSecret() {
        String saved = prefs.getString("google_client_secret", "").trim();
        return saved.isEmpty() ? GoogleConfig.CLIENT_SECRET.trim() : saved;
    }

    public boolean hasCredential() {
        return !clientId().isEmpty() && !clientSecret().isEmpty();
    }

    // ---------- credencial Android (login direto pelo navegador) ----------
    // Cliente OAuth do tipo Android: nao tem segredo, usa PKCE. O ID fica
    // salvo so no aparelho, colado na tela de login.
    public static final String BROWSER_REDIRECT =
            "com.obs.livevr:/oauth2redirect";

    public String androidClientId() {
        return prefs.getString("google_android_client_id", "").trim();
    }

    public boolean hasAndroidCredential() {
        return !androidClientId().isEmpty();
    }

    public void saveAndroidClientId(String clientId) {
        prefs.edit().putString("google_android_client_id",
                clientId.trim()).apply();
    }

    // Monta o endereco de login do Google para abrir no navegador do
    // Quest: a pessoa toca na conta dela e volta para o app.
    public String browserLoginUrl() throws Exception {
        String verifier = randomToken(64);
        String state = randomToken(24);
        prefs.edit().putString("yt_pkce_verifier", verifier)
                .putString("yt_oauth_state", state).apply();
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(verifier.getBytes(StandardCharsets.UTF_8));
        String challenge = Base64.encodeToString(digest,
                Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        return "https://accounts.google.com/o/oauth2/v2/auth"
                + "?client_id=" + URLEncoder.encode(androidClientId(), "UTF-8")
                + "&redirect_uri="
                + URLEncoder.encode(BROWSER_REDIRECT, "UTF-8")
                + "&response_type=code"
                + "&scope=" + URLEncoder.encode(GoogleConfig.SCOPE, "UTF-8")
                + "&code_challenge=" + challenge
                + "&code_challenge_method=S256"
                + "&state=" + state
                + "&access_type=offline"
                + "&prompt=select_account%20consent";
    }

    private String randomToken(int bytes) {
        byte[] data = new byte[bytes];
        new SecureRandom().nextBytes(data);
        return Base64.encodeToString(data,
                Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
    }

    // Volta do navegador com o codigo: troca por tokens (PKCE, sem
    // segredo) e guarda o refresh token so neste aparelho.
    public void handleBrowserRedirect(Uri uri, LoginCallback callback) {
        Thread thread = new Thread(() -> {
            try {
                String error = uri.getQueryParameter("error");
                if (error != null && !error.isEmpty()) {
                    callback.onError("O login no navegador foi recusado ("
                            + error + "). Tente de novo ou use a entrada "
                            + "com código, logo abaixo do botão de login.");
                    return;
                }
                String state = uri.getQueryParameter("state");
                if (state == null || !state.equals(
                        prefs.getString("yt_oauth_state", ""))) {
                    callback.onError("O retorno do login não confere. "
                            + "Toque em entrar de novo.");
                    return;
                }
                String code = uri.getQueryParameter("code");
                if (code == null || code.isEmpty()) {
                    callback.onError("O Google não devolveu o código de "
                            + "login. Tente de novo ou use a entrada com "
                            + "código.");
                    return;
                }
                Map<String, String> form = new LinkedHashMap<>();
                form.put("client_id", androidClientId());
                form.put("code", code);
                form.put("code_verifier",
                        prefs.getString("yt_pkce_verifier", ""));
                form.put("redirect_uri", BROWSER_REDIRECT);
                form.put("grant_type", "authorization_code");
                JSONObject token = postForm(TOKEN_URL, form);
                if (!token.has("access_token")) {
                    callback.onError(friendlyError(token)
                            + " Confira se a credencial colada é do tipo "
                            + "Android e se o esquema personalizado está "
                            + "ativado nela (Configurações avançadas).");
                    return;
                }
                prefs.edit().putString("yt_token_client", "android").apply();
                saveTokens(token);
                String name = fetchChannelName(
                        token.optString("access_token"));
                prefs.edit().putString("yt_channel_name", name).apply();
                callback.onLoggedIn(name);
            } catch (Exception e) {
                callback.onError("Não consegui concluir o login pelo "
                        + "navegador: " + safeMessage(e) + ". Tente de "
                        + "novo ou use a entrada com código.");
            }
        }, "youtube-browser-login");
        thread.setDaemon(true);
        thread.start();
    }

    public void saveCredential(String clientId, String clientSecret) {
        prefs.edit()
                .putString("google_client_id", clientId.trim())
                .putString("google_client_secret", clientSecret.trim())
                .apply();
    }

    // ---------- estado do login ----------
    public boolean isLoggedIn() {
        return !prefs.getString("yt_refresh_token", "").isEmpty();
    }

    public String channelName() {
        return prefs.getString("yt_channel_name", "");
    }

    public void logout() {
        prefs.edit()
                .remove("yt_refresh_token")
                .remove("yt_access_token")
                .remove("yt_access_expires")
                .remove("yt_channel_name")
                .apply();
    }

    public void cancelLogin() {
        loginCancelled = true;
    }

    // ---------- fluxo de login por código ----------
    public void startLogin(LoginCallback callback) {
        loginCancelled = false;
        Thread thread = new Thread(() -> runLogin(callback), "youtube-login");
        thread.setDaemon(true);
        thread.start();
    }

    private void runLogin(LoginCallback callback) {
        try {
            Map<String, String> form = new LinkedHashMap<>();
            form.put("client_id", clientId());
            form.put("scope", GoogleConfig.SCOPE);
            JSONObject code = postForm(DEVICE_CODE_URL, form);
            if (code.has("error")) {
                callback.onError(friendlyError(code));
                return;
            }
            String deviceCode = code.optString("device_code");
            String userCode = code.optString("user_code");
            String url = code.optString("verification_url",
                    code.optString("verification_uri", "https://google.com/device"));
            int interval = Math.max(5, code.optInt("interval", 5));
            long deadline = System.currentTimeMillis()
                    + code.optLong("expires_in", 1800) * 1000L;
            callback.onCode(userCode, url);

            while (!loginCancelled && System.currentTimeMillis() < deadline) {
                Thread.sleep(interval * 1000L);
                Map<String, String> poll = new LinkedHashMap<>();
                poll.put("client_id", clientId());
                poll.put("client_secret", clientSecret());
                poll.put("device_code", deviceCode);
                poll.put("grant_type",
                        "urn:ietf:params:oauth:grant-type:device_code");
                JSONObject token = postForm(TOKEN_URL, poll);
                if (token.has("access_token")) {
                    prefs.edit().putString("yt_token_client", "tv").apply();
                    saveTokens(token);
                    String name = fetchChannelName(token.optString("access_token"));
                    prefs.edit().putString("yt_channel_name", name).apply();
                    callback.onLoggedIn(name);
                    return;
                }
                String error = token.optString("error");
                if ("authorization_pending".equals(error)) {
                    continue;
                }
                if ("slow_down".equals(error)) {
                    interval += 5;
                    continue;
                }
                if ("access_denied".equals(error)) {
                    callback.onError("A autorização foi recusada no celular. "
                            + "Toque em entrar de novo e aceite para continuar.");
                    return;
                }
                if ("expired_token".equals(error)) {
                    callback.onError("O código venceu antes da autorização. "
                            + "Toque em entrar de novo para gerar outro código.");
                    return;
                }
                callback.onError(friendlyError(token));
                return;
            }
            if (!loginCancelled) {
                callback.onError("O código venceu antes da autorização. "
                        + "Toque em entrar de novo para gerar outro código.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            callback.onError("Não consegui falar com o Google: "
                    + safeMessage(e) + ". Confira a internet do Quest.");
        }
    }

    // ---------- token de acesso (renova sozinho) ----------
    public void accessToken(TokenCallback callback) {
        Thread thread = new Thread(() -> {
            try {
                callback.onToken(accessTokenBlocking());
            } catch (Exception e) {
                callback.onError(safeMessage(e));
            }
        }, "youtube-token");
        thread.setDaemon(true);
        thread.start();
    }

    // Só chamar fora da tela (thread de fundo).
    public String accessTokenBlocking() throws Exception {
        String access = prefs.getString("yt_access_token", "");
        long expires = prefs.getLong("yt_access_expires", 0);
        if (!access.isEmpty() && System.currentTimeMillis() < expires - 60000) {
            return access;
        }
        String refresh = prefs.getString("yt_refresh_token", "");
        if (refresh.isEmpty()) {
            throw new Exception("Você ainda não entrou com a conta do YouTube.");
        }
        Map<String, String> form = new LinkedHashMap<>();
        if ("android".equals(prefs.getString("yt_token_client", "tv"))) {
            // Token do login pelo navegador: renova com o cliente Android,
            // sem segredo.
            form.put("client_id", androidClientId());
        } else {
            // Token do login por codigo (conta ja conectada): continua
            // renovando com a credencial de TV, sem quebrar nada.
            form.put("client_id", clientId());
            form.put("client_secret", clientSecret());
        }
        form.put("refresh_token", refresh);
        form.put("grant_type", "refresh_token");
        JSONObject token = postForm(TOKEN_URL, form);
        if (!token.has("access_token")) {
            if ("invalid_grant".equals(token.optString("error"))) {
                logout();
                throw new Exception("O login do YouTube venceu ou foi "
                        + "revogado. Entre com a conta de novo.");
            }
            throw new Exception(friendlyError(token));
        }
        saveTokens(token);
        return token.optString("access_token");
    }

    private void saveTokens(JSONObject token) {
        SharedPreferences.Editor editor = prefs.edit()
                .putString("yt_access_token", token.optString("access_token"))
                .putLong("yt_access_expires", System.currentTimeMillis()
                        + token.optLong("expires_in", 3600) * 1000L);
        String refresh = token.optString("refresh_token", "");
        if (!refresh.isEmpty()) {
            editor.putString("yt_refresh_token", refresh);
        }
        editor.apply();
    }

    private String fetchChannelName(String accessToken) {
        try {
            JSONObject json = getJson(API_BASE
                    + "channels?part=snippet&mine=true", accessToken);
            return json.getJSONArray("items").getJSONObject(0)
                    .getJSONObject("snippet").optString("title", "");
        } catch (Exception e) {
            return "";
        }
    }

    // ---------- HTTP simples (sem biblioteca extra) ----------
    static JSONObject postForm(String url, Map<String, String> form)
            throws Exception {
        StringBuilder body = new StringBuilder();
        for (Map.Entry<String, String> entry : form.entrySet()) {
            if (body.length() > 0) body.append('&');
            body.append(URLEncoder.encode(entry.getKey(), "UTF-8"))
                    .append('=')
                    .append(URLEncoder.encode(entry.getValue(), "UTF-8"));
        }
        HttpURLConnection conn = open(url, "POST");
        conn.setRequestProperty("Content-Type",
                "application/x-www-form-urlencoded");
        writeBody(conn, body.toString());
        return readJson(conn);
    }

    static JSONObject getJson(String url, String accessToken) throws Exception {
        HttpURLConnection conn = open(url, "GET");
        conn.setRequestProperty("Authorization", "Bearer " + accessToken);
        return readJson(conn);
    }

    static JSONObject postJson(String url, String accessToken, JSONObject json)
            throws Exception {
        HttpURLConnection conn = open(url, "POST");
        conn.setRequestProperty("Authorization", "Bearer " + accessToken);
        conn.setRequestProperty("Content-Type", "application/json");
        writeBody(conn, json.toString());
        return readJson(conn);
    }

    private static HttpURLConnection open(String url, String method)
            throws Exception {
        HttpURLConnection conn =
                (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        return conn;
    }

    private static void writeBody(HttpURLConnection conn, String body)
            throws Exception {
        conn.setDoOutput(true);
        try (OutputStream out = conn.getOutputStream()) {
            out.write(body.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static JSONObject readJson(HttpURLConnection conn) throws Exception {
        int status = conn.getResponseCode();
        InputStream stream = status >= 400
                ? conn.getErrorStream() : conn.getInputStream();
        String text = "";
        if (stream != null) {
            StringBuilder sb = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) sb.append(line);
            }
            text = sb.toString();
        }
        if (text.trim().isEmpty()) return new JSONObject();
        return new JSONObject(text);
    }

    // Traduz os erros mais comuns do Google/YouTube para português simples.
    static String friendlyError(JSONObject json) {
        String error = json.optString("error");
        JSONObject apiError = json.optJSONObject("error");
        if (apiError != null) {
            String reason = "";
            try {
                reason = apiError.getJSONArray("errors").getJSONObject(0)
                        .optString("reason", "");
            } catch (Exception ignored) {
            }
            String message = apiError.optString("message", "");
            if ("liveStreamingNotEnabled".equals(reason)) {
                return "Este canal ainda não está liberado para fazer live "
                        + "no YouTube. Ative as transmissões ao vivo no canal "
                        + "(pode levar até 24 horas na primeira vez).";
            }
            if ("quotaExceeded".equals(reason)
                    || "dailyLimitExceeded".equals(reason)) {
                return "O limite diário da API do YouTube deste projeto do "
                        + "Google Cloud acabou. Tente de novo amanhã ou use a "
                        + "chave manual.";
            }
            if ("forbidden".equals(reason) || apiError.optInt("code") == 403) {
                return "O YouTube recusou o pedido (403). Confira se a "
                        + "YouTube Data API v3 está ativada no Google Cloud e "
                        + "se o canal pode fazer live. Detalhe: " + message;
            }
            return "O YouTube respondeu com erro: " + message;
        }
        if ("invalid_client".equals(error) || "unauthorized_client".equals(error)) {
            return "A credencial do Google não foi aceita. Confira se o ID e "
                    + "o segredo colados são da credencial do tipo \"TVs e "
                    + "dispositivos de entrada limitada\".";
        }
        if ("invalid_scope".equals(error)) {
            return "O Google recusou a permissão pedida. Confira a tela de "
                    + "consentimento e os escopos no Google Cloud.";
        }
        String description = json.optString("error_description", "");
        return "Erro do Google: " + error
                + (description.isEmpty() ? "" : " - " + description);
    }

    static String safeMessage(Exception e) {
        String message = e.getMessage();
        return message == null || message.isEmpty()
                ? e.getClass().getSimpleName() : message;
    }
}
