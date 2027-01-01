package com.obs.livevr;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

// Leitura de chat da live, só leitura:
// - Twitch: IRC anônimo, sem login, com reconexão automática.
// - YouTube: liveChat/messages (liveChatMessages.list) com o token da
//   conta logada, polling
//   contínuo durante toda a live, sem descartar mensagens novas (nem as
//   do próprio canal) e com aviso em português quando algo falha.
// As mensagens vão para os mesmos ouvintes (tela principal e painel
// flutuante) e ficam guardadas num histórico curto para o painel
// "Ver chat" mostrar as últimas mesmo se abrir depois.
public class ChatReader {
    public interface Listener {
        void onMessage(String user, String text);
        void onChatStatus(String text);
    }

    private static final int HISTORY_MAX = 100;
    private static final int FIRST_PAGE_SHOW = 20;

    private static ChatReader instance;
    private final CopyOnWriteArrayList<Listener> listeners =
            new CopyOnWriteArrayList<>();
    private final ArrayDeque<String> history = new ArrayDeque<>();
    private volatile String lastStatus = "";
    private volatile boolean running = false;
    private volatile int generation = 0;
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

    // Últimas mensagens ("nome: mensagem"), da mais antiga para a mais
    // nova, para o painel de chat abrir já mostrando o que passou.
    public List<String> historySnapshot() {
        synchronized (history) {
            return new ArrayList<>(history);
        }
    }

    public String lastStatus() {
        return lastStatus;
    }

    public void clearHistory() {
        synchronized (history) {
            history.clear();
        }
    }

    // ---------- Twitch ----------
    public synchronized void startTwitch(String channelRaw) {
        stopLocked();
        clearHistory();
        final String channel = channelRaw.trim().toLowerCase()
                .replace("https://www.twitch.tv/", "")
                .replace("https://twitch.tv/", "")
                .replace("@", "").replace("/", "");
        if (channel.isEmpty()) {
            emitStatus("Chat da Twitch: escreva o nome do canal para "
                    + "conectar.");
            return;
        }
        running = true;
        final int gen = ++generation;
        thread = new Thread(() -> runTwitch(channel, gen), "twitch-chat");
        thread.setDaemon(true);
        thread.start();
    }

    private void runTwitch(String channel, int gen) {
        long backoff = 5000;
        while (running && gen == generation) {
            try {
                socket = new Socket("irc.chat.twitch.tv", 6667);
                OutputStreamWriter out = new OutputStreamWriter(
                        socket.getOutputStream(), StandardCharsets.UTF_8);
                BufferedReader in = new BufferedReader(new InputStreamReader(
                        socket.getInputStream(), StandardCharsets.UTF_8));
                String nick = "justinfan"
                        + (10000 + (int) (Math.random() * 89999));
                out.write("NICK " + nick + "\r\n");
                out.write("JOIN #" + channel + "\r\n");
                out.flush();
                emitStatus("Chat da Twitch conectado: #" + channel
                        + ". As mensagens aparecem no painel Ver chat.");
                backoff = 5000;
                String line;
                while (running && gen == generation
                        && (line = in.readLine()) != null) {
                    if (line.startsWith("PING")) {
                        out.write("PONG :tmi.twitch.tv\r\n");
                        out.flush();
                        continue;
                    }
                    // :usuario!usuario@usuario.tmi.twitch.tv PRIVMSG
                    // #canal :mensagem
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
                if (!running || gen != generation) break;
                emitStatus("Chat da Twitch desconectou ("
                        + YouTubeAuth.safeMessage(e)
                        + "). Tentando conectar de novo...");
            } finally {
                try {
                    if (socket != null) socket.close();
                } catch (Exception ignored) {
                }
                socket = null;
            }
            if (!running || gen != generation) break;
            if (!sleepQuiet(backoff)) break;
            backoff = Math.min(backoff * 2, 60000);
        }
        if (gen == generation) running = false;
    }

    // ---------- YouTube ----------
    // Chat do YouTube da live criada pelo login da conta. Pergunta de
    // tempos em tempos (respeitando o intervalo que o YouTube pede)
    // durante toda a live e entrega cada mensagem nova uma única vez,
    // inclusive as escritas pelo próprio canal.
    public synchronized void startYouTube(YouTubeAuth auth,
                                          String liveChatId) {
        stopLocked();
        clearHistory();
        if (liveChatId == null || liveChatId.isEmpty()) {
            emitStatus("Chat do YouTube desativado: os comentários/chat "
                    + "desta live estão desativados no YouTube. Para "
                    + "ativar, abra o YouTube Studio, entre na live e "
                    + "ative os comentários/chat (e confira se a live não "
                    + "está marcada como conteúdo para crianças).");
            return;
        }
        running = true;
        final int gen = ++generation;
        thread = new Thread(() -> runYouTube(auth, liveChatId, gen),
                "youtube-chat");
        thread.setDaemon(true);
        thread.start();
    }

    private void runYouTube(YouTubeAuth auth, String liveChatId, int gen) {
        String pageToken = "";
        boolean firstPage = true;
        boolean announced = false;
        long backoff = 5000;
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        while (running && gen == generation) {
            try {
                // Token renovado a cada volta: live longa não perde o
                // chat quando o token de acesso vence.
                String token = auth.accessTokenBlocking();
                String url = "https://youtube.googleapis.com/youtube/v3/"
                        + "liveChat/messages?part=snippet,authorDetails"
                        + "&liveChatId="
                        + URLEncoder.encode(liveChatId, "UTF-8")
                        + "&maxResults=200"
                        + (pageToken.isEmpty() ? ""
                        : "&pageToken="
                        + URLEncoder.encode(pageToken, "UTF-8"));
                JSONObject json = YouTubeAuth.getJson(url, token);
                if (json.has("error")) {
                    String detail = json.toString();
                    if (detail.contains("liveChatDisabled")) {
                        emitStatus("Chat do YouTube desativado: os "
                                + "comentários/chat desta live estão "
                                + "desativados no YouTube. Para ativar, "
                                + "abra o YouTube Studio, entre na live e "
                                + "ative os comentários/chat (e confira se "
                                + "a live não está marcada como conteúdo "
                                + "para crianças).");
                        break;
                    }
                    if (detail.contains("liveChatEnded")
                            || detail.contains("liveChatNotFound")) {
                        emitStatus("Chat do YouTube encerrado: esta live "
                                + "terminou ou o chat dela não existe mais.");
                        break;
                    }
                    if (detail.contains("quotaExceeded")
                            || detail.contains("dailyLimitExceeded")) {
                        emitStatus("Chat do YouTube pausado: o limite "
                                + "diário da API do YouTube deste projeto "
                                + "do Google Cloud acabou. O chat volta "
                                + "amanhã; a live continua normal.");
                        if (!sleepQuiet(5 * 60 * 1000L)) break;
                        continue;
                    }
                    if (detail.contains("rateLimitExceeded")
                            || detail.contains("userRateLimitExceeded")) {
                        emitStatus("Chat do YouTube: o YouTube pediu para "
                                + "esperar um pouco. Continuo tentando "
                                + "sozinho...");
                        if (!sleepQuiet(30000)) break;
                        continue;
                    }
                    if (detail.contains("authError")
                            || detail.contains("\"code\":401")) {
                        emitStatus("Chat do YouTube: o login venceu ou foi "
                                + "recusado. Saia e entre com a conta do "
                                + "YouTube de novo; continuo tentando...");
                        if (!sleepQuiet(30000)) break;
                        continue;
                    }
                    if (detail.contains("forbidden")
                            || detail.contains("\"code\":403")) {
                        emitStatus("Chat do YouTube sem permissão (403): "
                                + "confira se a YouTube Data API v3 está "
                                + "ativada no Google Cloud e se os "
                                + "comentários da live estão ativados. "
                                + "Continuo tentando sozinho...");
                        if (!sleepQuiet(60000)) break;
                        continue;
                    }
                    emitStatus("Chat do YouTube com erro: "
                            + YouTubeAuth.friendlyError(json)
                            + " Continuo tentando sozinho...");
                    if (!sleepQuiet(backoff)) break;
                    backoff = Math.min(backoff * 2, 60000);
                    continue;
                }
                backoff = 5000;
                if (!announced) {
                    announced = true;
                    emitStatus("Chat do YouTube conectado. As mensagens "
                            + "aparecem no painel Ver chat.");
                }
                JSONArray items = json.optJSONArray("items");
                if (items != null && items.length() > 0) {
                    // Na primeira página pode vir um monte de mensagem
                    // antiga: mostra só as últimas, mas marca todas como
                    // vistas. Mensagem nova (inclusive do próprio canal)
                    // nunca é descartada.
                    int start = firstPage
                            ? Math.max(0, items.length() - FIRST_PAGE_SHOW)
                            : 0;
                    for (int i = 0; i < items.length(); i++) {
                        JSONObject item = items.getJSONObject(i);
                        String id = item.optString("id", "");
                        boolean isNew = id.isEmpty() || seen.add(id);
                        if (!isNew || i < start) continue;
                        JSONObject snippet = item.optJSONObject("snippet");
                        if (snippet == null
                                || !"textMessageEvent".equals(
                                snippet.optString("type"))) {
                            continue;
                        }
                        JSONObject details = snippet
                                .optJSONObject("textMessageDetails");
                        String text = details == null
                                ? snippet.optString("displayMessage", "")
                                : details.optString("messageText", "");
                        JSONObject author = item
                                .optJSONObject("authorDetails");
                        String user = author == null ? "alguém"
                                : author.optString("displayName", "alguém");
                        if (!text.isEmpty()) emitMessage(user, text);
                    }
                    while (seen.size() > 1000) {
                        seen.remove(seen.iterator().next());
                    }
                }
                firstPage = false;
                pageToken = json.optString("nextPageToken", pageToken);
                long wait = Math.max(5000,
                        json.optLong("pollingIntervalMillis", 5000));
                if (!sleepQuiet(wait)) break;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                if (!running || gen != generation) break;
                // Internet/token falhou uma vez não mata o chat: avisa em
                // português e tenta de novo com espera crescente.
                emitStatus("Chat do YouTube desconectou ("
                        + YouTubeAuth.safeMessage(e)
                        + "). Tentando de novo sozinho...");
                if (!sleepQuiet(backoff)) break;
                backoff = Math.min(backoff * 2, 60000);
            }
        }
        if (gen == generation) running = false;
    }

    private boolean sleepQuiet(long millis) {
        try {
            Thread.sleep(millis);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    public synchronized void stop() {
        stopLocked();
    }

    private void stopLocked() {
        running = false;
        generation++;
        try {
            if (socket != null) socket.close();
        } catch (Exception ignored) {
        }
        socket = null;
        if (thread != null) thread.interrupt();
        thread = null;
    }

    private void emitMessage(String user, String text) {
        synchronized (history) {
            history.addLast(user + ": " + text);
            while (history.size() > HISTORY_MAX) history.removeFirst();
        }
        for (Listener listener : listeners) listener.onMessage(user, text);
    }

    private void emitStatus(String text) {
        lastStatus = text;
        for (Listener listener : listeners) listener.onChatStatus(text);
    }
}
