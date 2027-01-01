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

    // Uma live pode anunciar em mais de um lugar ao mesmo tempo
    // (YouTube + Twitch): um anuncio por plataforma.
    private static final class Entry {
        String id;
        String channel;
        String title;
        String platform;
        String url;
        long startedAt;
    }

    private static final java.util.List<Entry> entries =
            new java.util.ArrayList<>();
    private static boolean visible;
    private static boolean sawStreaming;

    private static final Runnable heartbeat = new Runnable() {
        @Override
        public void run() {
            if (entries.isEmpty()) return;
            if (LiveService.streaming) sawStreaming = true;
            if (sawStreaming && !LiveService.streaming) {
                end();
                return;
            }
            if (visible) {
                for (Entry entry : entries) {
                    post("/live/heartbeat", payload(entry));
                }
            }
            handler.postDelayed(this, HEARTBEAT_MS);
        }
    };

    private LivePresence() {
    }

    public static synchronized void begin(String channelName, String liveTitle,
                                          String livePlatform, String liveUrl,
                                          boolean showInList) {
        java.util.List<String[]> one = new java.util.ArrayList<>();
        one.add(new String[]{channelName, liveTitle, livePlatform, liveUrl});
        beginMultiple(one, showInList);
    }

    // Anuncia varias plataformas da mesma live de uma vez.
    // Cada item: {canal, titulo, plataforma, link publico}.
    public static synchronized void beginMultiple(
            java.util.List<String[]> lives, boolean showInList) {
        end();
        visible = showInList;
        sawStreaming = false;
        for (String[] live : lives) {
            if (live == null || live.length < 4) continue;
            Entry entry = new Entry();
            entry.id = UUID.randomUUID().toString();
            entry.channel = live[0] == null ? "" : live[0].trim();
            entry.title = live[1] == null ? "" : live[1].trim();
            entry.platform = live[2];
            entry.url = live[3];
            entry.startedAt = System.currentTimeMillis();
            entries.add(entry);
            if (visible) post("/live/register", payload(entry));
        }
        handler.removeCallbacks(heartbeat);
        if (!entries.isEmpty()) {
            handler.postDelayed(heartbeat, HEARTBEAT_MS);
        }
    }

    public static synchronized void setVisible(boolean showInList) {
        visible = showInList;
        for (Entry entry : entries) {
            if (visible) {
                post("/live/register", payload(entry));
            } else {
                post("/live/remove", removePayload(entry));
            }
        }
    }

    public static synchronized void end() {
        handler.removeCallbacks(heartbeat);
        if (visible) {
            for (Entry entry : entries) {
                post("/live/remove", removePayload(entry));
            }
        }
        entries.clear();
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

    private static JSONObject payload(Entry entry) {
        JSONObject body = new JSONObject();
        try {
            body.put("id", entry.id);
            body.put("channel", entry.channel);
            body.put("title", entry.title);
            body.put("platform", entry.platform);
            body.put("url", entry.url);
            body.put("startedAt", entry.startedAt);
        } catch (Exception ignored) {
        }
        return body;
    }

    private static JSONObject removePayload(Entry entry) {
        JSONObject body = new JSONObject();
        try {
            body.put("id", entry.id);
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
