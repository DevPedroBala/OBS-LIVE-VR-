package com.obs.livevr;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.HttpURLConnection;
import java.net.Socket;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

// Leitura de chat da live, só leitura:
// - Twitch: IRC anônimo, sem login, com reconexão automática.
// - YouTube: liveChat/messages/stream (liveChatMessages.streamList,
//   conexão de baixa latência que empurra as mensagens assim que
//   chegam, sem esperar o polling de 5 segundos) com o token da conta
//   logada, durante toda a live, sem descartar mensagens novas (nem as
//   do próprio canal) e com aviso em português quando algo falha. Se o
//   stream não funcionar, volta sozinho para o polling antigo.
// As mensagens vão para os mesmos ouvintes (tela principal e painel
// flutuante) e ficam guardadas num histórico curto para o painel
// "Ver chat" mostrar as últimas mesmo se abrir depois.
public class ChatReader {
    public interface Listener {
        // platform: "youtube" ou "twitch" (chat dos dois juntos).
        void onMessage(String user, String text, String platform);
        void onChatStatus(String text);
    }

    private static final int HISTORY_MAX = 100;
    private static final int FIRST_PAGE_SHOW = 20;

    private static ChatReader instance;
    private final CopyOnWriteArrayList<Listener> listeners =
            new CopyOnWriteArrayList<>();
    private final ArrayDeque<String> history = new ArrayDeque<>();
    private volatile String lastStatus = "";
    private volatile boolean twitchRunning = false;
    private volatile boolean youtubeRunning = false;
    private volatile int twitchGeneration = 0;
    private volatile int youtubeGeneration = 0;
    private Thread twitchThread;
    private Thread youtubeThread;
    private Socket socket;
    private volatile HttpURLConnection youtubeConn;
    // Total de mensagens recebidas nesta live (estatisticas).
    private volatile int messageCount = 0;

    public int messageCount() {
        return messageCount;
    }

    public void resetMessageCount() {
        messageCount = 0;
    }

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
        return twitchRunning || youtubeRunning;
    }

    public boolean isYouTubeRunning() {
        return youtubeRunning;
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
        stopTwitchLocked();
        final String channel = channelRaw.trim().toLowerCase()
                .replace("https://www.twitch.tv/", "")
                .replace("https://twitch.tv/", "")
                .replace("@", "").replace("/", "");
        if (channel.isEmpty()) {
            emitStatus("Chat da Twitch: escreva o nome do canal para "
                    + "conectar.");
            return;
        }
        twitchRunning = true;
        final int gen = ++twitchGeneration;
        twitchThread = new Thread(() -> runTwitch(channel, gen),
                "twitch-chat");
        twitchThread.setDaemon(true);
        twitchThread.start();
    }

    private void runTwitch(String channel, int gen) {
        long backoff = 5000;
        while (twitchRunning && gen == twitchGeneration) {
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
                while (twitchRunning && gen == twitchGeneration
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
                            emitMessage(user, line.substring(colon + 2), "twitch");
                        }
                    }
                }
            } catch (Exception e) {
                if (!twitchRunning || gen != twitchGeneration) break;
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
            if (!twitchRunning || gen != twitchGeneration) break;
            if (!sleepQuiet(backoff)) break;
            backoff = Math.min(backoff * 2, 60000);
        }
        if (gen == twitchGeneration) twitchRunning = false;
    }

    // ---------- YouTube ----------
    // Chat do YouTube da live criada pelo login da conta. Pergunta de
    // tempos em tempos (respeitando o intervalo que o YouTube pede)
    // durante toda a live e entrega cada mensagem nova uma única vez,
    // inclusive as escritas pelo próprio canal.
    public synchronized void startYouTube(YouTubeAuth auth,
                                          String liveChatId) {
        stopYouTubeLocked();
        if (liveChatId == null || liveChatId.isEmpty()) {
            emitStatus("Chat do YouTube desativado: os comentários/chat "
                    + "desta live estão desativados no YouTube. Para "
                    + "ativar, abra o YouTube Studio, entre na live e "
                    + "ative os comentários/chat (e confira se a live não "
                    + "está marcada como conteúdo para crianças).");
            return;
        }
        youtubeRunning = true;
        final int gen = ++youtubeGeneration;
        youtubeThread = new Thread(() -> runYouTube(auth, liveChatId, gen),
                "youtube-chat");
        youtubeThread.setDaemon(true);
        youtubeThread.start();
    }

    // Estado compartilhado entre o stream e o polling de reserva.
    private static class YouTubeState {
        String pageToken = "";
        boolean firstPage = true;
        boolean announced = false;
        final LinkedHashSet<String> seen = new LinkedHashSet<>();
    }

    private void runYouTube(YouTubeAuth auth, String liveChatId, int gen) {
        YouTubeState state = new YouTubeState();
        long backoff = 2000;
        boolean useStream = true;
        while (youtubeRunning && gen == youtubeGeneration) {
            try {
                // Token renovado a cada volta: live longa não perde o
                // chat quando o token de acesso vence.
                String token = auth.accessTokenBlocking();
                if (useStream) {
                    boolean ok = runYouTubeStreamOnce(auth, liveChatId,
                            token, state, gen);
                    if (!youtubeRunning || gen != youtubeGeneration) break;
                    if (state.pageToken == null) break; // chat encerrado
                    if (!ok) {
                        // Stream não respondeu como esperado: polling
                        // antigo como reserva, sem perder o chat.
                        useStream = false;
                        continue;
                    }
                    backoff = 2000;
                    // O servidor fecha o stream a cada ~10 segundos;
                    // reabre na hora com o token da próxima página.
                    if (!sleepQuiet(150)) break;
                } else {
                    long wait = runYouTubePollOnce(auth, liveChatId,
                            token, state, gen);
                    if (wait < 0) break; // chat encerrado/desativado
                    backoff = 2000;
                    if (!sleepQuiet(wait)) break;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                if (!youtubeRunning || gen != youtubeGeneration) break;
                // Internet/token falhou uma vez não mata o chat: avisa em
                // português e tenta de novo com espera crescente.
                emitStatus("Chat do YouTube desconectou ("
                        + YouTubeAuth.safeMessage(e)
                        + "). Tentando de novo sozinho...");
                if (!sleepQuiet(backoff)) break;
                backoff = Math.min(backoff * 2, 30000);
            }
        }
        if (gen == youtubeGeneration) youtubeRunning = false;
    }

    private String youtubeUrl(String path, String liveChatId,
                              String pageToken) throws Exception {
        return "https://youtube.googleapis.com/youtube/v3/" + path
                + "?part=snippet,authorDetails"
                + "&liveChatId=" + URLEncoder.encode(liveChatId, "UTF-8")
                + "&maxResults=200"
                + (pageToken == null || pageToken.isEmpty() ? ""
                : "&pageToken=" + URLEncoder.encode(pageToken, "UTF-8"));
    }

    // Uma conexão streamList: o YouTube empurra cada página de
    // mensagens assim que ela existe (baixa latência). Devolve false se
    // a resposta não vier no formato de stream, para cair no polling.
    private boolean runYouTubeStreamOnce(YouTubeAuth auth,
                                         String liveChatId, String token,
                                         YouTubeState state, int gen)
            throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(
                youtubeUrl("liveChat/messages/stream", liveChatId,
                        state.pageToken)).openConnection();
        youtubeConn = conn;
        conn.setRequestMethod("GET");
        conn.setRequestProperty("Authorization", "Bearer " + token);
        conn.setRequestProperty("Accept", "application/json");
        conn.setConnectTimeout(10000);
        // O stream vive ~10s (prazo de 30s no servidor); folga para
        // chat parado sem derrubar a conexão à toa.
        conn.setReadTimeout(40000);
        long startedAt = System.currentTimeMillis();
        try {
            int status = conn.getResponseCode();
            InputStream stream = status >= 400
                    ? conn.getErrorStream() : conn.getInputStream();
            if (stream == null) return false;
            boolean[] gotPage = {false};
            boolean[] fatal = {false};
            readStreamedJsonObjects(stream, gen, json -> {
                gotPage[0] = true;
                long action = processYouTubePage(json, state);
                if (action < 0) fatal[0] = true;
                return action;
            });
            // Se o servidor fechar rápido demais, espera um pouco para
            // não gastar o limite diário reconectando sem parar.
            long elapsed = System.currentTimeMillis() - startedAt;
            if (elapsed < 1500 && youtubeRunning && gen == youtubeGeneration) {
                sleepQuiet(1500 - elapsed);
            }
            if (fatal[0]) {
                // Erro definitivo (chat desativado/encerrado) ou espera
                // longa pedida pelo YouTube já foi tratada na página.
                return true;
            }
            return gotPage[0];
        } finally {
            youtubeConn = null;
            conn.disconnect();
        }
    }

    // Polling antigo (reserva): respeita o intervalo que o YouTube pede.
    // Devolve quanto esperar até a próxima pergunta, ou -1 para parar.
    private long runYouTubePollOnce(YouTubeAuth auth, String liveChatId,
                                    String token, YouTubeState state,
                                    int gen) throws Exception {
        JSONObject json = YouTubeAuth.getJson(
                youtubeUrl("liveChat/messages", liveChatId,
                        state.pageToken), token);
        long action = processYouTubePage(json, state);
        if (action == Long.MIN_VALUE) return -1;
        if (action > 0) return action;
        return Math.max(1000,
                json.optLong("pollingIntervalMillis", 5000));
    }

    // Trata uma página (do stream ou do polling). Devolve:
    // Long.MIN_VALUE = parar de vez; >0 = esperar esse tanto (ms) antes
    // de continuar; 0 = seguir normalmente.
    private long processYouTubePage(JSONObject json, YouTubeState state) {
        if (json.has("error")) {
            String detail = json.toString();
            if (detail.contains("liveChatDisabled")) {
                emitStatus("Chat do YouTube desativado: os "
                        + "comentários/chat desta live estão "
                        + "desativados no YouTube. Para ativar, abra o "
                        + "YouTube Studio, entre na live e ative os "
                        + "comentários/chat (e confira se a live não "
                        + "está marcada como conteúdo para crianças).");
                state.pageToken = null;
                return Long.MIN_VALUE;
            }
            if (detail.contains("liveChatEnded")
                    || detail.contains("liveChatNotFound")) {
                emitStatus("Chat do YouTube encerrado: esta live "
                        + "terminou ou o chat dela não existe mais.");
                state.pageToken = null;
                return Long.MIN_VALUE;
            }
            if (detail.contains("quotaExceeded")
                    || detail.contains("dailyLimitExceeded")) {
                emitStatus("Chat do YouTube pausado: o limite diário "
                        + "da API do YouTube deste projeto do Google "
                        + "Cloud acabou. O chat volta amanhã; a live "
                        + "continua normal.");
                return 5 * 60 * 1000L;
            }
            if (detail.contains("rateLimitExceeded")
                    || detail.contains("userRateLimitExceeded")
                    || detail.contains("RESOURCE_EXHAUSTED")) {
                emitStatus("Chat do YouTube: o YouTube pediu para "
                        + "esperar um pouco. Continuo tentando sozinho...");
                return 15000;
            }
            if (detail.contains("authError")
                    || detail.contains("\"code\":401")) {
                emitStatus("Chat do YouTube: o login venceu ou foi "
                        + "recusado. Saia e entre com a conta do YouTube "
                        + "de novo; continuo tentando...");
                return 15000;
            }
            if (detail.contains("forbidden")
                    || detail.contains("\"code\":403")) {
                emitStatus("Chat do YouTube sem permissão (403): "
                        + "confira se a YouTube Data API v3 está ativada "
                        + "no Google Cloud e se os comentários da live "
                        + "estão ativados. Continuo tentando sozinho...");
                return 30000;
            }
            emitStatus("Chat do YouTube com erro: "
                    + YouTubeAuth.friendlyError(json)
                    + " Continuo tentando sozinho...");
            return 10000;
        }
        if (!state.announced) {
            state.announced = true;
            emitStatus("Chat do YouTube conectado. As mensagens "
                    + "aparecem no painel Ver chat.");
        }
        JSONArray items = json.optJSONArray("items");
        if (items != null && items.length() > 0) {
            // Na primeira página pode vir um monte de mensagem antiga:
            // mostra só as últimas, mas marca todas como vistas.
            // Mensagem nova (inclusive do próprio canal) nunca é
            // descartada.
            int start = state.firstPage
                    ? Math.max(0, items.length() - FIRST_PAGE_SHOW) : 0;
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) continue;
                String id = item.optString("id", "");
                boolean isNew = id.isEmpty() || state.seen.add(id);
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
                JSONObject author = item.optJSONObject("authorDetails");
                String user = author == null ? "alguém"
                        : author.optString("displayName", "alguém");
                if (!text.isEmpty()) emitMessage(user, text, "youtube");
            }
            while (state.seen.size() > 1000) {
                state.seen.remove(state.seen.iterator().next());
            }
        }
        state.firstPage = false;
        String next = json.optString("nextPageToken", "");
        if (!next.isEmpty()) state.pageToken = next;
        if (json.has("offlineAt")) {
            emitStatus("Chat do YouTube encerrado: esta live terminou.");
            state.pageToken = null;
            return Long.MIN_VALUE;
        }
        return 0;
    }

    private interface PageHandler {
        // Devolve a ação de processYouTubePage.
        long onPage(JSONObject json) throws Exception;
    }

    // Lê objetos JSON um a um de um corpo em streaming, aceitando os
    // formatos do Google: array JSON transmitido aos poucos
    // ([{...},{...}]), objetos separados por linha ou um objeto só.
    // Cada objeto completo é entregue na hora, sem esperar o fim.
    private void readStreamedJsonObjects(InputStream stream, int gen,
                                         PageHandler handler)
            throws Exception {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            StringBuilder current = null;
            int depth = 0;
            boolean inString = false;
            boolean escaped = false;
            int ch;
            while (youtubeRunning && gen == youtubeGeneration
                    && (ch = reader.read()) != -1) {
                char c = (char) ch;
                if (current == null) {
                    if (c == '{') {
                        current = new StringBuilder();
                        current.append(c);
                        depth = 1;
                        inString = false;
                        escaped = false;
                    }
                    continue;
                }
                current.append(c);
                if (inString) {
                    if (escaped) {
                        escaped = false;
                    } else if (c == '\\') {
                        escaped = true;
                    } else if (c == '"') {
                        inString = false;
                    }
                    continue;
                }
                if (c == '"') {
                    inString = true;
                } else if (c == '{') {
                    depth++;
                } else if (c == '}') {
                    depth--;
                    if (depth == 0) {
                        JSONObject json = new JSONObject(current.toString());
                        current = null;
                        long action = handler.onPage(json);
                        if (action != 0) {
                            // Espera pedida (limite/erro) ou fim: fecha
                            // esta conexão e deixa o laço decidir.
                            if (action > 0) sleepQuiet(action);
                            return;
                        }
                    }
                }
            }
        }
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
        stopTwitchLocked();
        stopYouTubeLocked();
    }

    private void stopTwitchLocked() {
        twitchRunning = false;
        twitchGeneration++;
        try {
            if (socket != null) socket.close();
        } catch (Exception ignored) {
        }
        socket = null;
        if (twitchThread != null) twitchThread.interrupt();
        twitchThread = null;
    }

    private void stopYouTubeLocked() {
        youtubeRunning = false;
        youtubeGeneration++;
        try {
            if (youtubeConn != null) youtubeConn.disconnect();
        } catch (Exception ignored) {
        }
        youtubeConn = null;
        if (youtubeThread != null) youtubeThread.interrupt();
        youtubeThread = null;
    }

    private void emitMessage(String user, String text, String platform) {
        messageCount++;
        String label = "twitch".equals(platform) ? "[Twitch] "
                : "[YouTube] ";
        synchronized (history) {
            history.addLast(label + user + ": " + text);
            while (history.size() > HISTORY_MAX) history.removeFirst();
        }
        for (Listener listener : listeners) {
            listener.onMessage(user, text, platform);
        }
    }

    // Alerta (novo inscrito/seguidor) pelo mesmo caminho do chat:
    // painel + texto OU voz, conforme o modo escolhido.
    public void emitAlert(String title, String text, String platform) {
        String label = "twitch".equals(platform) ? "[Twitch] "
                : "[YouTube] ";
        synchronized (history) {
            history.addLast(label + title + ": " + text);
            while (history.size() > HISTORY_MAX) history.removeFirst();
        }
        for (Listener listener : listeners) {
            listener.onMessage(title, text, platform);
        }
    }

    private void emitStatus(String text) {
        lastStatus = text;
        for (Listener listener : listeners) listener.onChatStatus(text);
    }
}
