package com.obs.livevr;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

// Cria a transmissão no canal da pessoa pela YouTube Data API v3 e devolve
// o endereço RTMP + chave gerados automaticamente, para ligar no mesmo
// envio de live que já existe. Também encerra a transmissão e guarda os
// IDs da live atual (para o chat e para encerrar depois).
public class YouTubeLive {
    public interface CreateCallback {
        // rtmpUrl já vem com a chave no final, pronto para o LiveService.
        // thumbnailWarning: aviso se a capa foi recusada (a live segue
        // normal); vazio quando deu tudo certo ou não havia imagem.
        void onCreated(String rtmpUrl, String broadcastId, String liveChatId,
                       String thumbnailWarning);

        void onError(String message);
    }

    private static final String API_BASE =
            "https://youtube.googleapis.com/youtube/v3/";

    public interface StatusCallback {
        void onStatus(String message, boolean live);
    }

    private volatile int watchGeneration;
    private final Context context;
    private final SharedPreferences prefs;
    private final YouTubeAuth auth;

    public YouTubeLive(Context context, YouTubeAuth auth) {
        this.context = context.getApplicationContext();
        prefs = context.getSharedPreferences("obs_live_vr", Context.MODE_PRIVATE);
        this.auth = auth;
    }

    public String currentBroadcastId() {
        return prefs.getString("yt_broadcast_id", "");
    }

    // Link público da live atual (ou da última, para compartilhar depois).
    public String liveUrl() {
        String id = currentBroadcastId();
        if (id.isEmpty()) id = prefs.getString("yt_last_broadcast_id", "");
        return id.isEmpty() ? "" : "https://www.youtube.com/watch?v=" + id;
    }

    // Só devolve o chat se ele for da live atual: nunca reutiliza o
    // chat de uma live anterior.
    public String currentLiveChatId() {
        String broadcastId = currentBroadcastId();
        if (broadcastId.isEmpty()
                || !broadcastId.equals(prefs.getString(
                "yt_live_chat_broadcast_id", ""))) {
            return "";
        }
        return prefs.getString("yt_live_chat_id", "");
    }

    // privacy: "public", "unlisted" ou "private".
    public void createBroadcast(String title, String description,
                                String privacy, String thumbnailUri,
                                CreateCallback callback) {
        Thread thread = new Thread(() -> {
            try {
                String token = auth.accessTokenBlocking();

                // 1) A transmissão (o evento que o público vê).
                JSONObject snippet = new JSONObject()
                        .put("title", title)
                        .put("description", description == null ? "" : description)
                        .put("scheduledStartTime", nowIso());
                JSONObject status = new JSONObject()
                        .put("privacyStatus", privacy)
                        .put("selfDeclaredMadeForKids", false);
                // Começa sozinha quando o vídeo chegar e termina sozinha
                // quando o envio parar: sem precisar apertar nada no
                // YouTube Studio.
                JSONObject contentDetails = new JSONObject()
                        .put("enableAutoStart", true)
                        .put("enableAutoStop", true)
                        // Sem tela de monitoramento: a live pode ir direto
                        // para o ar, sem parar em "teste"/programada.
                        .put("enableMonitorStream", false)
                        // Chat da live ja nasce ativado.
                        .put("enableLiveChat", true)
                        .put("enableDvr", true)
                        .put("latencyPreference", "low");
                JSONObject broadcastBody = new JSONObject()
                        .put("snippet", snippet)
                        .put("status", status)
                        .put("contentDetails", contentDetails);
                JSONObject broadcast = YouTubeAuth.postJson(API_BASE
                        + "liveBroadcasts?part=snippet,status,contentDetails",
                        token, broadcastBody);
                if (broadcast.has("error")) {
                    callback.onError(YouTubeAuth.friendlyError(broadcast));
                    return;
                }
                String broadcastId = broadcast.optString("id");
                String liveChatId = broadcast.optJSONObject("snippet") == null
                        ? "" : broadcast.getJSONObject("snippet")
                        .optString("liveChatId", "");

                // 2) O ponto de entrada do vídeo (endereço + chave RTMP).
                JSONObject streamBody = new JSONObject()
                        .put("snippet", new JSONObject()
                                .put("title", "OBS Live VR"))
                        .put("cdn", new JSONObject()
                                .put("ingestionType", "rtmp")
                                .put("resolution", "variable")
                                .put("frameRate", "variable"));
                JSONObject stream = YouTubeAuth.postJson(API_BASE
                        + "liveStreams?part=snippet,cdn", token, streamBody);
                if (stream.has("error")) {
                    callback.onError(YouTubeAuth.friendlyError(stream));
                    return;
                }
                String streamId = stream.optString("id");
                JSONObject ingestion = stream.getJSONObject("cdn")
                        .getJSONObject("ingestionInfo");
                String address = ingestion.optString("ingestionAddress");
                String streamName = ingestion.optString("streamName");
                if (address.isEmpty() || streamName.isEmpty()) {
                    callback.onError("O YouTube não devolveu o endereço da "
                            + "live. Tente de novo ou use a chave manual.");
                    return;
                }

                // 3) Liga a transmissão ao ponto de entrada.
                JSONObject bound = YouTubeAuth.postJson(API_BASE
                        + "liveBroadcasts/bind?id=" + enc(broadcastId)
                        + "&streamId=" + enc(streamId)
                        + "&part=id,contentDetails", token, new JSONObject());
                if (bound.has("error")) {
                    callback.onError(YouTubeAuth.friendlyError(bound));
                    return;
                }

                prefs.edit()
                        .putString("yt_broadcast_id", broadcastId)
                        .putString("yt_last_broadcast_id", broadcastId)
                        .putString("yt_stream_id", streamId)
                        .putString("yt_live_chat_id", liveChatId)
                        .putString("yt_live_chat_broadcast_id", broadcastId)
                        .apply();
                String url = address.endsWith("/")
                        ? address + streamName
                        : address + "/" + streamName;
                String thumbnailWarning = "";
                if (thumbnailUri != null && !thumbnailUri.isEmpty()) {
                    thumbnailWarning = uploadThumbnail(token, broadcastId,
                            thumbnailUri);
                }
                callback.onCreated(url, broadcastId, liveChatId,
                        thumbnailWarning);
            } catch (Exception e) {
                callback.onError("Não consegui criar a live no YouTube: "
                        + YouTubeAuth.safeMessage(e));
            }
        }, "youtube-create-live");
        thread.setDaemon(true);
        thread.start();
    }

    // Encerra a transmissão atual no YouTube (melhor esforço: se falhar, o
    // enableAutoStop encerra sozinho quando o envio parar).
    public void cancelWatch() {
        watchGeneration++;
    }

    // Depois que o envio RTMP começa, acompanha o YouTube até a live entrar
    // de verdade no ar: espera a imagem chegar (stream ativo), faz a
    // transição explícita para "live" (passando por "testing" se o YouTube
    // exigir) e só avisa AO VIVO quando lifeCycleStatus=live.
    public void watchUntilLive(StatusCallback callback) {
        final String broadcastId = currentBroadcastId();
        final String streamId = prefs.getString("yt_stream_id", "");
        if (broadcastId.isEmpty()) return;
        final int generation = ++watchGeneration;
        Thread thread = new Thread(() -> {
            long deadline = System.currentTimeMillis() + 4 * 60 * 1000L;
            boolean transitionTried = false;
            callback.onStatus("Live programada no YouTube, aguardando a "
                    + "imagem chegar...", false);
            while (generation == watchGeneration
                    && System.currentTimeMillis() < deadline) {
                try {
                    String token = auth.accessTokenBlocking();
                    String lifeCycle = broadcastLifeCycle(token, broadcastId);
                    if ("live".equals(lifeCycle)) {
                        callback.onStatus("AO VIVO no YouTube de verdade! "
                                + liveUrl(), true);
                        return;
                    }
                    if ("complete".equals(lifeCycle)
                            || "revoked".equals(lifeCycle)) {
                        callback.onStatus("A live foi encerrada no YouTube.",
                                false);
                        return;
                    }
                    boolean streamActive = streamId.isEmpty()
                            || "active".equals(streamStatus(token, streamId));
                    if (streamActive && !transitionTried) {
                        transitionTried = true;
                        callback.onStatus("Imagem chegou ao YouTube, "
                                + "colocando a live no ar...", false);
                        transitionToLive(token, broadcastId);
                    } else if (streamActive) {
                        // Já tentou: se ainda não entrou, tenta de novo
                        // (pode ter faltado o passo de teste).
                        transitionToLive(token, broadcastId);
                    }
                    Thread.sleep(5000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (Exception e) {
                    try { Thread.sleep(5000); }
                    catch (InterruptedException ie) { return; }
                }
            }
            if (generation == watchGeneration) {
                callback.onStatus("A live ainda está programada no YouTube "
                        + "e não entrou no ar. Confira a internet do Quest "
                        + "e tente encerrar e iniciar de novo.", false);
            }
        }, "youtube-watch-live");
        thread.setDaemon(true);
        thread.start();
    }


    private static String enc(String value) {
        try {
            return URLEncoder.encode(value == null ? "" : value, "UTF-8");
        } catch (Exception e) {
            return value == null ? "" : value;
        }
    }

    private String broadcastLifeCycle(String token, String broadcastId)
            throws Exception {
        JSONObject json = YouTubeAuth.getJson(API_BASE
                + "liveBroadcasts?part=status&id=" + enc(broadcastId), token);
        if (!json.has("items") || json.getJSONArray("items").length() == 0) {
            return "";
        }
        JSONObject status = json.getJSONArray("items").getJSONObject(0)
                .optJSONObject("status");
        return status == null ? "" : status.optString("lifeCycleStatus", "");
    }

    private String streamStatus(String token, String streamId)
            throws Exception {
        JSONObject json = YouTubeAuth.getJson(API_BASE
                + "liveStreams?part=status&id=" + enc(streamId), token);
        if (!json.has("items") || json.getJSONArray("items").length() == 0) {
            return "";
        }
        JSONObject status = json.getJSONArray("items").getJSONObject(0)
                .optJSONObject("status");
        return status == null ? "" : status.optString("streamStatus", "");
    }

    private void transitionToLive(String token, String broadcastId) {
        try {
            JSONObject result = transition(token, broadcastId, "live");
            if (result.has("error")) {
                // Alguns canais exigem passar pelo teste antes do ar.
                transition(token, broadcastId, "testing");
                Thread.sleep(3000);
                transition(token, broadcastId, "live");
            }
        } catch (Exception ignored) {
        }
    }

    private JSONObject transition(String token, String broadcastId,
                                  String status) throws Exception {
        return YouTubeAuth.postJson(API_BASE
                + "liveBroadcasts/transition?broadcastStatus=" + status
                + "&id=" + enc(broadcastId) + "&part=id,status",
                token, new JSONObject());
    }

    public void completeBroadcast() {
        final String broadcastId = currentBroadcastId();
        if (!broadcastId.isEmpty()) {
            prefs.edit().putString("yt_last_broadcast_id", broadcastId).apply();
        }
        cancelWatch();
        prefs.edit().remove("yt_broadcast_id").remove("yt_live_chat_id")
                .remove("yt_live_chat_broadcast_id")
                .remove("yt_stream_id")
                .apply();
        if (broadcastId.isEmpty() || !auth.isLoggedIn()) return;
        Thread thread = new Thread(() -> {
            try {
                String token = auth.accessTokenBlocking();
                YouTubeAuth.postJson(API_BASE
                        + "liveBroadcasts/transition?broadcastStatus=complete"
                        + "&id=" + enc(broadcastId) + "&part=id,status",
                        token, new JSONObject());
            } catch (Exception ignored) {
            }
        }, "youtube-complete-live");
        thread.setDaemon(true);
        thread.start();
    }


    public interface ThumbnailCallback {
        void onResult(String warning);
    }

    // Capa automatica: print da tela do jogo tirado depois que a live
    // comeca, enviado como capa da transmissao atual.
    public void uploadAutoThumbnail(Bitmap frame, ThumbnailCallback callback) {
        final String broadcastId = currentBroadcastId();
        Thread thread = new Thread(() -> {
            try {
                if (broadcastId.isEmpty() || frame == null) {
                    callback.onResult("Não consegui tirar o print do jogo "
                            + "para a capa automática. A live continua "
                            + "normal, sem a imagem.");
                    return;
                }
                byte[] jpeg = bitmapJpeg(frame);
                if (jpeg == null) {
                    callback.onResult("Não consegui preparar o print do "
                            + "jogo para a capa automática. A live "
                            + "continua normal, sem a imagem.");
                    return;
                }
                String token = auth.accessTokenBlocking();
                callback.onResult(sendThumbnail(token, broadcastId, jpeg));
            } catch (Exception e) {
                callback.onResult("Não consegui enviar a capa automática ("
                        + YouTubeAuth.safeMessage(e) + "). A live continua "
                        + "normal, sem a imagem.");
            }
        }, "youtube-auto-thumbnail");
        thread.setDaemon(true);
        thread.start();
    }

    // O liveChatId muitas vezes so aparece depois que a live entra no ar.
    // Procura por ate ~2 minutos (e quem chamou tenta de novo quando a
    // live entra no ar); se nao vier, o chat/comentarios estao
    // desativados no canal/live e quem chamou avisa a pessoa.
    public interface ChatIdCallback {
        void onChatId(String liveChatId);
    }

    public void ensureLiveChatId(ChatIdCallback callback) {
        final String broadcastId = currentBroadcastId();
        String saved = currentLiveChatId();
        if (!saved.isEmpty()) {
            callback.onChatId(saved);
            return;
        }
        if (broadcastId.isEmpty()) {
            callback.onChatId("");
            return;
        }
        Thread thread = new Thread(() -> {
            long deadline = System.currentTimeMillis() + 120 * 1000L;
            while (System.currentTimeMillis() < deadline) {
                try {
                    String token = auth.accessTokenBlocking();
                    JSONObject json = YouTubeAuth.getJson(API_BASE
                            + "liveBroadcasts?part=snippet&id=" + enc(broadcastId),
                            token);
                    if (json.has("items")
                            && json.getJSONArray("items").length() > 0) {
                        JSONObject snippet = json.getJSONArray("items")
                                .getJSONObject(0).optJSONObject("snippet");
                        String chatId = snippet == null ? ""
                                : snippet.optString("liveChatId", "");
                        if (!chatId.isEmpty()) {
                            prefs.edit().putString("yt_live_chat_id", chatId)
                                    .putString("yt_live_chat_broadcast_id",
                                            broadcastId)
                                    .apply();
                            callback.onChatId(chatId);
                            return;
                        }
                    }
                } catch (Exception ignored) {
                }
                try { Thread.sleep(5000); }
                catch (InterruptedException e) { return; }
            }
            callback.onChatId("");
        }, "youtube-find-chat");
        thread.setDaemon(true);
        thread.start();
    }

    // Envia a imagem de capa (thumbnails.set). Nunca derruba a live: se o
    // YouTube recusar, devolve um aviso em português e a live segue sem capa.
    private String uploadThumbnail(String token, String broadcastId,
                                   String thumbnailUri) {
        try {
            byte[] jpeg = thumbnailJpeg(Uri.parse(thumbnailUri));
            if (jpeg == null) {
                return "A live foi criada, mas não consegui ler a imagem "
                        + "de capa escolhida. A live continua normal, sem "
                        + "a imagem.";
            }
            return sendThumbnail(token, broadcastId, jpeg);
        } catch (Exception e) {
            return "A live foi criada, mas não consegui enviar a imagem de "
                    + "capa (" + YouTubeAuth.safeMessage(e) + "). A live "
                    + "continua normal, sem a imagem.";
        }
    }

    private String sendThumbnail(String token, String broadcastId,
                                 byte[] jpeg) {
        try {
            String boundary = "obs-live-vr-" + System.currentTimeMillis();
            HttpURLConnection conn = (HttpURLConnection) new URL(
                    "https://youtube.googleapis.com/upload/youtube/v3/"
                            + "thumbnails/set?uploadType=multipart&videoId="
                            + enc(broadcastId)).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(60000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Authorization", "Bearer " + token);
            conn.setRequestProperty("Content-Type",
                    "multipart/related; boundary=" + boundary);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(("--" + boundary + "\r\n"
                        + "Content-Type: application/json; charset=UTF-8\r\n\r\n"
                        + "{}\r\n").getBytes(StandardCharsets.UTF_8));
                out.write(("--" + boundary + "\r\n"
                        + "Content-Type: image/jpeg\r\n\r\n")
                        .getBytes(StandardCharsets.UTF_8));
                out.write(jpeg);
                out.write(("\r\n--" + boundary + "--\r\n")
                        .getBytes(StandardCharsets.UTF_8));
            }
            int code = conn.getResponseCode();
            String body = readBody(conn, code);
            if (code >= 200 && code < 300) return "";
            String detail = "";
            try {
                JSONObject error = new JSONObject(body).optJSONObject("error");
                if (error != null) detail = error.optString("message", "");
            } catch (Exception ignored) {
            }
            return "A live foi criada, mas o YouTube não aceitou a imagem "
                    + "de capa. Isso acontece quando o canal ainda não tem "
                    + "verificação para capa personalizada. A live continua "
                    + "normal, sem a imagem."
                    + (detail.isEmpty() ? "" : " (" + detail + ")");
        } catch (Exception e) {
            return "A live foi criada, mas não consegui enviar a imagem de "
                    + "capa (" + YouTubeAuth.safeMessage(e) + "). A live "
                    + "continua normal, sem a imagem.";
        }
    }

    // Reduz a imagem para no máximo 1280x720 e menos de 2 MB (limite do
    // YouTube para capa), em JPEG.
    private byte[] thumbnailJpeg(Uri uri) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = context.getContentResolver()
                    .openInputStream(uri)) {
                BitmapFactory.decodeStream(in, null, bounds);
            }
            int sample = 1;
            while (bounds.outWidth / sample > 2560
                    || bounds.outHeight / sample > 1440) {
                sample *= 2;
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            Bitmap bitmap;
            try (InputStream in = context.getContentResolver()
                    .openInputStream(uri)) {
                bitmap = BitmapFactory.decodeStream(in, null, options);
            }
            return bitmapJpeg(bitmap);
        } catch (Exception e) {
            return null;
        }
    }

    // Reduz para no maximo 1280x720 e menos de 2 MB, em JPEG.
    private byte[] bitmapJpeg(Bitmap bitmap) {
        try {
            if (bitmap == null) return null;
            float scale = Math.min(1f, Math.min(1280f / bitmap.getWidth(),
                    720f / bitmap.getHeight()));
            if (scale < 1f) {
                bitmap = Bitmap.createScaledBitmap(bitmap,
                        Math.max(1, Math.round(bitmap.getWidth() * scale)),
                        Math.max(1, Math.round(bitmap.getHeight() * scale)),
                        true);
            }
            for (int quality = 90; quality >= 50; quality -= 10) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out);
                if (out.size() < 2 * 1024 * 1024) return out.toByteArray();
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.JPEG, 50, out);
            return out.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    private String readBody(HttpURLConnection conn, int code) {
        try {
            InputStream in = code >= 400 ? conn.getErrorStream()
                    : conn.getInputStream();
            if (in == null) return "";
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
            in.close();
            return out.toString("UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    private String nowIso() {
        SimpleDateFormat format = new SimpleDateFormat(
                "yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(new Date());
    }
}
