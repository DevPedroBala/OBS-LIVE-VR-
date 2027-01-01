package com.obs.livevr;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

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
        void onCreated(String rtmpUrl, String broadcastId, String liveChatId);

        void onError(String message);
    }

    private static final String API_BASE =
            "https://youtube.googleapis.com/youtube/v3/";

    private final SharedPreferences prefs;
    private final YouTubeAuth auth;

    public YouTubeLive(Context context, YouTubeAuth auth) {
        prefs = context.getSharedPreferences("obs_live_vr", Context.MODE_PRIVATE);
        this.auth = auth;
    }

    public String currentBroadcastId() {
        return prefs.getString("yt_broadcast_id", "");
    }

    public String currentLiveChatId() {
        return prefs.getString("yt_live_chat_id", "");
    }

    // privacy: "public", "unlisted" ou "private".
    public void createBroadcast(String title, String privacy,
                                CreateCallback callback) {
        Thread thread = new Thread(() -> {
            try {
                String token = auth.accessTokenBlocking();

                // 1) A transmissão (o evento que o público vê).
                JSONObject snippet = new JSONObject()
                        .put("title", title)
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
                        + "liveBroadcasts/bind?id=" + broadcastId
                        + "&streamId=" + streamId
                        + "&part=id,contentDetails", token, new JSONObject());
                if (bound.has("error")) {
                    callback.onError(YouTubeAuth.friendlyError(bound));
                    return;
                }

                prefs.edit()
                        .putString("yt_broadcast_id", broadcastId)
                        .putString("yt_live_chat_id", liveChatId)
                        .apply();
                String url = address.endsWith("/")
                        ? address + streamName
                        : address + "/" + streamName;
                callback.onCreated(url, broadcastId, liveChatId);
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
    public void completeBroadcast() {
        final String broadcastId = currentBroadcastId();
        prefs.edit().remove("yt_broadcast_id").remove("yt_live_chat_id")
                .apply();
        if (broadcastId.isEmpty() || !auth.isLoggedIn()) return;
        Thread thread = new Thread(() -> {
            try {
                String token = auth.accessTokenBlocking();
                YouTubeAuth.postJson(API_BASE
                        + "liveBroadcasts/transition?broadcastStatus=complete"
                        + "&id=" + broadcastId + "&part=id,status",
                        token, new JSONObject());
            } catch (Exception ignored) {
            }
        }, "youtube-complete-live");
        thread.setDaemon(true);
        thread.start();
    }

    private String nowIso() {
        SimpleDateFormat format = new SimpleDateFormat(
                "yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(new Date());
    }
}
