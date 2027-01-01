package com.obs.livevr;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CopyOnWriteArrayList;

// Leitura do chat da Twitch sem login (IRC anônimo, só leitura).
// O chat do YouTube entra depois, junto com o login da conta (OAuth),
// porque a API de chat do YouTube exige credencial do canal.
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

    public synchronized void stop() {
        running = false;
        try {
            if (socket != null) socket.close();
        } catch (Exception ignored) {
        }
        socket = null;
    }

    private void emitMessage(String user, String text) {
        for (Listener listener : listeners) listener.onMessage(user, text);
    }

    private void emitStatus(String text) {
        for (Listener listener : listeners) listener.onChatStatus(text);
    }
}
