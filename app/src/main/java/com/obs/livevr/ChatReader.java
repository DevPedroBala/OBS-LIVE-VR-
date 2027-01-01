package com.obs.livevr;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CopyOnWriteArrayList;

// Leitura de chat da live, só leitura:
// - Twitch: IRC anônimo, sem login.
// - YouTube: liveChatMessages.list com o token da conta logada.
// As mensagens vão para os mesmos ouvintes, então o modo texto OU voz
// escolhido nas configurações vale para as duas plataformas.
public class ChatReader {
    public interface Listener {
        void onMessage(String user, String text);
        void onChatStatus(String text);
    }

    private static ChatReader instance;
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private volatile boolean running = false;
    private Thread thread;
    private Socket socket;

    public static synchronized ChatReader get() {
        if (instance == null) instance = new ChatReader();
        return instance;
    }

    public void addListener(Listener listener) {
        if (!listeners.contains(listener)) listeners.add(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    public boolean isRunning() {
        return running;
    }

    public synchronized void startTwitch(String channelRaw) {
        stop();
        final String channel = channelRaw.trim().toLowerCase()
                .replace("https://www.twitch.tv/", "")
                .replace("https://twitch.tv/", "")
                .replace("@", "").replace("/", "");
        if (channel.isEmpty()) return;
        running = true;
        thread = new Thread(() -> runTwitch(channel), "twitch-chat");
        thread.setDaemon(true);
        thread.start();
    }

    private void runTwitch(String channel) {
        try {
            socket = new Socket("irc.chat.twitch.tv", 6667);
            OutputStreamWriter out = new OutputStreamWriter(
                    socket.getOutputStream(), StandardCharsets.UTF_8);
            BufferedReader in = new BufferedReader(new InputStreamReader(
                    socket.getInputStream(), StandardCharsets.UTF_8));
            String nick = "justinfan" + (10000 + (int) (Math.random() * 89999));
            out.write("NICK " + nick + "\r\n");
            out.write("JOIN #" + channel + "\r\n");
            out.flush();
            emitStatus("Chat da Twitch conectado: #" + channel);
            String line;
            while (running && (line = in.readLine()) != null) {
                if (line.startsWith("PING")) {
                    out.write("PONG :tmi.twitch.tv\r\n");
                    out.flush();
                    continue;
                }
                // :usuario!usuario@usuario.tmi.twitch.tv PRIVMSG #canal :mensagem
                int priv = line.indexOf(" PRIVMSG ");
                if (priv > 0) {
                    String user = line.substring(1, line.indexOf('!'));
                    int colon = line.indexOf(" :", priv);
                    if (colon > 0) {
                        emitMessage(user, line.substring(colon + 2));
                    }
                }
            }
        } catch (Exception e) {
            if (running) emitStatus("Chat da Twitch desconectou: " + e.getMessage());
        } finally {
            running = false;
        }
    }

    // Chat do YouTube da live criada pelo login da conta. Pergunta de
    // tempos em tempos (respeitando o intervalo que o YouTube pede) e
    // entrega só as mensagens novas.
    public synchronized void startYouTube(YouTubeAuth auth, String liveChatId) {
        stop();
        if (liveChatId == null || liveChatId.isEmpty()) {
            emitStatus("Chat do YouTube desativado: os comentários/chat "
                    + "desta live estão desativados no YouTube. Para "
                    + "ativar, abra o YouTube Studio, entre na live e "
                    + "ative os comentários/chat (e confira se a live não "
                    + "está marcada como conteúdo para crianças).");
            return;
        }
        running = true;
        thread = new Thread(() -> runYouTube(auth, liveChatId),
                "youtube-chat");
        thread.setDaemon(true);
        thread.start();
    }

    private void runYouTube(YouTubeAuth auth, String liveChatId) {
        String pageToken = "";
        boolean firstPage = true;
        try {
            emitStatus("Chat do YouTube conectado.");
            while (running) {
                String token = auth.accessTokenBlocking();
                String url = "https://youtube.googleapis.com/youtube/v3/"
                        + "liveChatMessages?part=snippet,authorDetails"
                        + "&liveChatId="
                        + URLEncoder.encode(liveChatId, "UTF-8")
                        + "&maxResults=200"
                        + (pageToken.isEmpty() ? ""
                        : "&pageToken=" + URLEncoder.encode(pageToken, "UTF-8"));
                JSONObject json = YouTubeAuth.getJson(url, token);
                if (json.has("error")) {
                    String detail = json.toString();
                    if (detail.contains("liveChatDisabled")
                            || detail.contains("liveChatEnded")
                            || detail.contains("liveChatNotFound")) {
                        emitStatus("Chat do YouTube desativado: os "
                                + "comentários/chat desta live estão "
                                + "desativados no YouTube. Para ativar, "
                                + "abra o YouTube Studio, entre na live e "
                                + "ative os comentários/chat.");
                    } else {
                        emitStatus("Chat do YouTube parou: "
                                + YouTubeAuth.friendlyError(json));
                    }
                    return;
                }
                // A primeira página traz mensagens antigas: só marca o
                // ponto de partida, sem mostrar/ler o que já passou.
                if (!firstPage) {
                    JSONArray items = json.optJSONArray("items");
                    if (items != null) {
                        for (int i = 0; i < items.length(); i++) {
                            JSONObject item = items.getJSONObject(i);
                            JSONObject snippet = item.optJSONObject("snippet");
                            if (snippet == null
                                    || !"textMessageEvent".equals(
                                    snippet.optString("type"))) {
                                continue;
                            }
                            String text = snippet
                                    .optJSONObject("textMessageDetails") == null
                                    ? snippet.optString("displayMessage", "")
                                    : snippet.getJSONObject(
                                            "textMessageDetails")
                                            .optString("messageText", "");
                            String user = item.optJSONObject("authorDetails")
                                    == null ? "alguém"
                                    : item.getJSONObject("authorDetails")
                                            .optString("displayName", "alguém");
                            if (!text.isEmpty()) emitMessage(user, text);
                        }
                    }
                }
                firstPage = false;
                pageToken = json.optString("nextPageToken", pageToken);
                long wait = Math.max(5000,
                        json.optLong("pollingIntervalMillis", 5000));
                Thread.sleep(wait);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            if (running) {
                emitStatus("Chat do YouTube desconectou: "
                        + YouTubeAuth.safeMessage(e));
            }
        } finally {
            running = false;
        }
    }

    public synchronized void stop() {
        running = false;
        try {
            if (socket != null) socket.close();
        } catch (Exception ignored) {
        }
        socket = null;
        if (thread != null) thread.interrupt();
        thread = null;
    }

    private void emitMessage(String user, String text) {
        for (Listener listener : listeners) listener.onMessage(user, text);
    }

    private void emitStatus(String text) {
        for (Listener listener : listeners) listener.onChatStatus(text);
    }
}
