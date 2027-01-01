package com.obs.livevr;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Base64;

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

// Login com a conta do YouTube, de dois jeitos que produzem o mesmo
// estado logado (refresh token salvo só neste aparelho):
//
// 1. Direto (principal): o botão abre o navegador do Quest na tela de
//    contas do Google (authorization code com PKCE, cliente OAuth tipo
//    Android, sem segredo). A pessoa escolhe a conta ali mesmo e o
//    Google volta para o app pelo esquema de URL personalizado
//    (GoogleConfig.DIRECT_REDIRECT_URI).
// 2. Por código (alternativa): fluxo de dispositivos de entrada
//    limitada (o mesmo das TVs): o app mostra um código, a pessoa
//    autoriza em google.com/device no celular e o app fica perguntando
//    até receber o token.
//
// Quem baixa o app não configura nada: no login por código o pedido
// passa pelo servidor do OBS Live VR (GoogleConfig.AUTH_BASE_URL), que
// guarda o segredo do cliente OAuth de TV e conversa com o Google. Se
// o servidor ainda não estiver configurado e houver uma credencial
// manual salva neste aparelho (reserva escondida, segurando o botão de
// login), o app fala direto com o Google com ela, para não quebrar a
// conta de quem já usava assim.
//
// O tipo de login que gerou o refresh token salvo fica guardado
// ("yt_auth_kind"): token do login direto renova com o cliente
// Android; token antigo (sem essa marca) continua renovando pelo
// servidor, para a conta já conectada não cair na atualização.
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

    private static final String AUTH_URL =
            "https://accounts.google.com/o/oauth2/v2/auth";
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

    public void saveCredential(String clientId, String clientSecret) {
        prefs.edit()
                .putString("google_client_id", clientId.trim())
                .putString("google_client_secret", clientSecret.trim())
                .putBoolean("auth_manual", true)
                .apply();
    }

    // Reserva manual ligada de propósito (segurando o botão de login).
    public boolean useManualCredential() {
        return prefs.getBoolean("auth_manual", false) && hasCredential();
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
                .remove("yt_auth_kind")
                .remove("yt_direct_verifier")
                .remove("yt_direct_state")
                .apply();
    }

    // ---------- login direto (tela de contas no navegador) ----------
    // Monta o endereço da tela de contas do Google e guarda o
    // verificador do PKCE e o estado neste aparelho (sobrevive se o
    // sistema fechar o app enquanto o navegador está na frente).
    public String directLoginUrl() {
        String verifier = randomUrlSafe(64);
        String state = randomUrlSafe(24);
        prefs.edit()
                .putString("yt_direct_verifier", verifier)
                .putString("yt_direct_state", state)
                .apply();
        return AUTH_URL
                + "?client_id=" + encode(GoogleConfig.ANDROID_CLIENT_ID)
                + "&redirect_uri=" + encode(GoogleConfig.DIRECT_REDIRECT_URI)
                + "&response_type=code"
                + "&scope=" + encode(GoogleConfig.SCOPE)
                + "&code_challenge=" + encode(codeChallenge(verifier))
                + "&code_challenge_method=S256"
                + "&state=" + encode(state)
                + "&access_type=offline"
                // Escolher a conta sempre (trocar de conta funciona) e
                // consentir de novo, para o Google devolver também o
                // refresh token que mantém a conta conectada.
                + "&prompt=" + encode("select_account consent");
    }

    // Volta do navegador pelo esquema personalizado: confere o estado,
    // troca o código pelos tokens (cliente Android, sem segredo, com o
    // verificador do PKCE) e deixa a conta conectada igual ao login
    // por código.
    public void handleDirectRedirect(Uri data, LoginCallback callback) {
        String error = data.getQueryParameter("error");
        String code = data.getQueryParameter("code");
        String state = data.getQueryParameter("state");
        String expectedState = prefs.getString("yt_direct_state", "");
        String verifier = prefs.getString("yt_direct_verifier", "");
        prefs.edit()
                .remove("yt_direct_verifier")
                .remove("yt_direct_state")
                .apply();
        if (error != null && !error.isEmpty()) {
            callback.onError("access_denied".equals(error)
                    ? "A autorização foi recusada na tela do Google. "
                    + "Toque em entrar de novo e aceite para continuar, "
                    + "ou use o botão \"Entrar com código no celular\"."
                    : "O Google não concluiu o login direto (" + error
                    + "). Tente de novo ou use o botão \"Entrar com "
                    + "código no celular\".");
            return;
        }
        if (code == null || code.isEmpty() || verifier.isEmpty()
                || expectedState.isEmpty()
                || !expectedState.equals(state)) {
            callback.onError("A resposta do Google não bateu com o "
                    + "pedido de login. Toque em entrar de novo, ou use "
                    + "o botão \"Entrar com código no celular\".");
            return;
        }
        Thread thread = new Thread(() -> {
            try {
                Map<String, String> form = new LinkedHashMap<>();
                form.put("client_id", GoogleConfig.ANDROID_CLIENT_ID);
                form.put("code", code);
                form.put("code_verifier", verifier);
                form.put("grant_type", "authorization_code");
                form.put("redirect_uri", GoogleConfig.DIRECT_REDIRECT_URI);
                JSONObject token = postForm(TOKEN_URL, form);
                if (!token.has("access_token")) {
                    callback.onError(friendlyError(token)
                            + " Se continuar assim, use o botão \"Entrar "
                            + "com código no celular\".");
                    return;
                }
                if (token.optString("refresh_token", "").isEmpty()) {
                    callback.onError("O Google entrou, mas não devolveu "
                            + "o token que mantém a conta conectada. "
                            + "Toque em entrar de novo e aceite tudo, ou "
                            + "use o botão \"Entrar com código no "
                            + "celular\".");
                    return;
                }
                saveTokens(token, "direct");
                String name = fetchChannelName(
                        token.optString("access_token"));
                prefs.edit().putString("yt_channel_name", name).apply();
                callback.onLoggedIn(name);
            } catch (Exception e) {
                callback.onError("Não consegui concluir o login direto: "
                        + safeMessage(e) + ". Confira a internet do "
                        + "Quest, tente de novo ou use o botão \"Entrar "
                        + "com código no celular\".");
            }
        }, "youtube-direct-login");
        thread.setDaemon(true);
        thread.start();
    }

    private static String randomUrlSafe(int bytes) {
        byte[] raw = new byte[bytes];
        new SecureRandom().nextBytes(raw);
        return Base64.encodeToString(raw,
                Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
    }

    private static String codeChallenge(String verifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.encodeToString(digest,
                    Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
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
            // Primeiro o servidor do aplicativo (sem configuração para a
            // pessoa). Reserva manual só se ela foi ligada de propósito ou
            // se o servidor ainda não estiver configurado.
            boolean viaServer = !useManualCredential();
            JSONObject code = null;
            if (viaServer) {
                try {
                    code = postToAuthServer("/auth/device-code",
                            new JSONObject());
                    if (code.has("error") && hasCredential()) {
                        viaServer = false;
                        code = null;
                    }
                } catch (Exception serverError) {
                    if (!hasCredential()) throw serverError;
                    viaServer = false;
                }
            }
            if (!viaServer) {
                Map<String, String> form = new LinkedHashMap<>();
                form.put("client_id", clientId());
                form.put("scope", GoogleConfig.SCOPE);
                code = postForm(DEVICE_CODE_URL, form);
            }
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
                JSONObject token;
                if (viaServer) {
                    token = postToAuthServer("/auth/token",
                            new JSONObject().put("device_code", deviceCode));
                } else {
                    Map<String, String> poll = new LinkedHashMap<>();
                    poll.put("client_id", clientId());
                    poll.put("client_secret", clientSecret());
                    poll.put("device_code", deviceCode);
                    poll.put("grant_type",
                            "urn:ietf:params:oauth:grant-type:device_code");
                    token = postForm(TOKEN_URL, poll);
                }
                if (token.has("access_token")) {
                    saveTokens(token, "device");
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
                    callback.onError("A autorização foi recusada no celular, "
                            + "ou esta conta ainda não foi liberada pelo "
                            + "Google para este aplicativo. Toque em entrar "
                            + "de novo e aceite para continuar.");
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
            callback.onError("Não consegui falar com o servidor de login: "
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
        JSONObject token = null;
        if ("direct".equals(prefs.getString("yt_auth_kind", ""))) {
            // Token do login direto: renova com o cliente Android,
            // sem segredo e sem passar pelo servidor.
            Map<String, String> form = new LinkedHashMap<>();
            form.put("client_id", GoogleConfig.ANDROID_CLIENT_ID);
            form.put("refresh_token", refresh);
            form.put("grant_type", "refresh_token");
            token = postForm(TOKEN_URL, form);
        } else if (!useManualCredential()) {
            try {
                token = postToAuthServer("/auth/refresh",
                        new JSONObject().put("refresh_token", refresh));
            } catch (Exception serverError) {
                if (!hasCredential()) throw serverError;
                token = null;
            }
            // Servidor ainda não configurado (ou token de outra
            // credencial): tenta a reserva manual antes de desistir,
            // para não derrubar a conta de quem já estava conectado.
            if (token != null && !token.has("access_token")
                    && hasCredential()) {
                token = null;
            }
        }
        if (token == null) {
            Map<String, String> form = new LinkedHashMap<>();
            form.put("client_id", clientId());
            form.put("client_secret", clientSecret());
            form.put("refresh_token", refresh);
            form.put("grant_type", "refresh_token");
            token = postForm(TOKEN_URL, form);
        }
        if (!token.has("access_token")) {
            if ("invalid_grant".equals(token.optString("error"))) {
                logout();
                throw new Exception("O login do YouTube venceu ou foi "
                        + "revogado. Entre com a conta de novo.");
            }
            throw new Exception(friendlyError(token));
        }
        saveTokens(token, null);
        return token.optString("access_token");
    }

    // kind: "direct" ou "device" quando o login acabou de acontecer;
    // null na renovação, para manter o tipo que já estava salvo.
    private void saveTokens(JSONObject token, String kind) {
        SharedPreferences.Editor editor = prefs.edit()
                .putString("yt_access_token", token.optString("access_token"))
                .putLong("yt_access_expires", System.currentTimeMillis()
                        + token.optLong("expires_in", 3600) * 1000L);
        String refresh = token.optString("refresh_token", "");
        if (!refresh.isEmpty()) {
            editor.putString("yt_refresh_token", refresh);
        }
        if (kind != null) {
            editor.putString("yt_auth_kind", kind);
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
    // Servidor de login do aplicativo: recebe só o código/token da pessoa
    // e devolve a resposta do Google, sem nunca expor o segredo.
    static JSONObject postToAuthServer(String path, JSONObject json)
            throws Exception {
        HttpURLConnection conn = open(GoogleConfig.AUTH_BASE_URL + path,
                "POST");
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("x-obs-live-vr", "1");
        writeBody(conn, json.toString());
        return readJson(conn);
    }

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
        try {
            return new JSONObject(text);
        } catch (Exception parseError) {
            // Resposta nao-JSON (ex.: pagina HTML de erro 404 de endereco
            // errado): avisa em portugues com o codigo HTTP, sem despejar
            // excecao tecnica na tela. Quem chamou tenta de novo sozinho.
            throw new Exception("o YouTube respondeu com uma pagina "
                    + "inesperada (codigo " + status + ") em vez dos dados "
                    + "do chat");
        }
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
        if ("configuracao_pendente".equals(error)) {
            return "O login do YouTube ainda está sendo preparado pelo dono "
                    + "do aplicativo. Por enquanto, use a chave manual aqui "
                    + "embaixo para fazer live.";
        }
        if ("muitas_tentativas".equals(error)) {
            return "Muitas tentativas de login seguidas. Espere um minuto "
                    + "e tente de novo.";
        }
        if ("invalid_client".equals(error) || "unauthorized_client".equals(error)) {
            return "A credencial do Google não foi aceita pelo servidor de "
                    + "login. Avise o dono do aplicativo; enquanto isso, a "
                    + "chave manual continua funcionando.";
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
