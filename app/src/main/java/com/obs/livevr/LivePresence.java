package com.obs.livevr;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

// Lista "Ao vivo agora": anuncia a live pública da pessoa no
// servidor do OBS Live VR (mesmo Worker do login) para quem abrir o
// aplicativo ver e poder assistir. Só dados públicos vão para o
// servidor: nome do canal, título, plataforma, link público e
// horário de início. Nada de token, chave ou e-mail.
//
// Live privada ou não listada nunca é anunciada (quem chama só
// anuncia live pública) e a pessoa pode esconder a própria live na
// tela Fazer live. Ao encerrar, o anúncio é removido; se o
// aplicativo fechar sem avisar, o servidor apaga sozinho em poucos
// minutos (heartbeat a cada 30 segundos mantém o anúncio vivo).
public final class LivePresence {
    public static final class LiveNow {
        public final String channel;
        public final String title;
        public final String platform;
        public final String url;
        public final long startedAt;

        LiveNow(String channel, String title, String platform,
                String url, long startedAt) {
            this.channel = channel;
            this.title = title;
            this.platform = platform;
            this.url = url;
            this.startedAt = startedAt;
        }
    }

    public interface ListCallback {
        void onList(List<LiveNow> lives);
    }

    private static final long HEARTBEAT_MS = 30000;

    private static final Handler handler = new Handler(Looper.getMainLooper());
    private static String id;
    private static String channel;
    private static String title;
    private static String platform;
    private static String url;
    private static long startedAt;
    private static boolean visible;
    private static boolean sawStreaming;

    private static final Runnable heartbeat = new Runnable() {
        @Override
        public void run() {
            if (id == null) return;
            if (LiveService.streaming) sawStreaming = true;
            // A live caiu/encerrou por fora do botão Encerrar:
            // tira da lista em vez de anunciar live morta.
            if (sawStreaming && !LiveService.streaming) {
                end();
                return;
            }
            if (visible) post("/live/heartbeat", payload());
            handler.postDelayed(this, HEARTBEAT_MS);
        }
    };

    private LivePresence() {
    }

    // Começa o anúncio de uma live pública que está iniciando.
    public static synchronized void begin(String channelName, String liveTitle,
                                          String livePlatform, String liveUrl,
                                          boolean showInList) {
        end();
        id = UUID.randomUUID().toString();
        channel = channelName == null ? "" : channelName.trim();
        title = liveTitle == null ? "" : liveTitle.trim();
        platform = livePlatform;
        url = liveUrl;
        startedAt = System.currentTimeMillis();
        visible = showInList;
        sawStreaming = false;
        if (visible) post("/live/register", payload());
        handler.removeCallbacks(heartbeat);
        handler.postDelayed(heartbeat, HEARTBEAT_MS);
    }

    // Opção "mostrar na lista" ligada/desligada durante a live.
    public static synchronized void setVisible(boolean showInList) {
        visible = showInList;
        if (id == null) return;
        if (visible) {
            post("/live/register", payload());
        } else {
            post("/live/remove", removePayload());
        }
    }

    // Encerra o anúncio (botão Encerrar live ou live que caiu).
    public static synchronized void end() {
        handler.removeCallbacks(heartbeat);
        if (id != null && visible) post("/live/remove", removePayload());
        id = null;
        visible = false;
        sawStreaming = false;
    }

    // Busca quem está ao vivo agora. Falha de rede/servidor devolve
    // lista vazia: a tela inicial nunca trava por causa da lista.
    public static void fetchList(ListCallback callback) {
        new Thread(() -> {
            List<LiveNow> lives = new ArrayList<>();
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(
                        GoogleConfig.AUTH_BASE_URL + "/live/list")
                        .openConnection();
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(6000);
                conn.setRequestProperty("x-obs-live-vr", "1");
                if (conn.getResponseCode() == 200) {
                    StringBuilder sb = new StringBuilder();
                    try (BufferedReader reader = new BufferedReader(
                            new InputStreamReader(conn.getInputStream(),
                                    StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = reader.readLine()) != null) {
                            sb.append(line);
                        }
                    }
                    JSONArray array = new JSONObject(sb.toString())
                            .optJSONArray("lives");
                    if (array != null) {
                        for (int i = 0; i < array.length(); i++) {
                            JSONObject item = array.optJSONObject(i);
                            if (item == null) continue;
                            String itemUrl = item.optString("url");
                            if (!itemUrl.startsWith("https://")) continue;
                            lives.add(new LiveNow(
                                    item.optString("channel"),
                                    item.optString("title"),
                                    item.optString("platform"),
                                    itemUrl,
                                    item.optLong("startedAt")));
                        }
                    }
                }
                conn.disconnect();
            } catch (Exception ignored) {
                lives.clear();
            }
            handler.post(() -> callback.onList(lives));
        }).start();
    }

    private static JSONObject payload() {
        JSONObject body = new JSONObject();
        try {
            body.put("id", id);
            body.put("channel", channel);
            body.put("title", title);
            body.put("platform", platform);
            body.put("url", url);
            body.put("startedAt", startedAt);
        } catch (Exception ignored) {
        }
        return body;
    }

    private static JSONObject removePayload() {
        JSONObject body = new JSONObject();
        try {
            body.put("id", id);
        } catch (Exception ignored) {
        }
        return body;
    }

    private static void post(String path, JSONObject body) {
        final String text = body.toString();
        new Thread(() -> {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(
                        GoogleConfig.AUTH_BASE_URL + path).openConnection();
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(6000);
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("x-obs-live-vr", "1");
                conn.setRequestProperty("content-type",
                        "application/json; charset=utf-8");
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(text.getBytes(StandardCharsets.UTF_8));
                }
                conn.getResponseCode();
                conn.disconnect();
            } catch (Exception ignored) {
                // Sem internet o anúncio simplesmente expira no
                // servidor; nunca atrapalha a live.
            }
        }).start();
    }
}
