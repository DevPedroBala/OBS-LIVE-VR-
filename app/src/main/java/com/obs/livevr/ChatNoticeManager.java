package com.obs.livevr;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

// Aviso de texto do chat pensado para aparecer ONDE O PEDRO ESTIVER
// (jogo, YouTube, outro app) SEM escurecer a tela.
//
// Unico caminho: a NOTIFICACAO DE SISTEMA do Quest, em canal de
// importancia alta. E a camada que o Horizon OS desenha por cima de
// jogo imersivo, pequenininha la em cima, sem tampar o jogo.
//
// A antiga "janelinha por cima" (overlay SYSTEM_ALERT_WINDOW) foi
// REMOVIDA de vez: no Horizon OS ela vira um painel 2D opaco e o
// sistema pinta preto atras dela, escurecendo a tela inteira do
// jogo (testado na v1.17, v1.19 e v1.22 no Quest do Pedro). Na
// v1.22 ela era opcional e desligada por padrao, mas a preferencia
// antiga dele tinha ficado LIGADA de quando ele ativou o cartao, e
// a atualizacao nao desligou: na live real chegavam as duas coisas
// juntas, a tela preta E a notificacao normal. Por isso nao existe
// mais opcao, preferencia nem permissao da janelinha -- ninguem
// liga sem querer e nada abre cartao por cima do jogo.
//
// Este gerenciador escuta o ChatReader sozinho (inicializado pela
// tela principal e pelo servico da live), entao o aviso sai mesmo
// com o app em segundo plano. No modo voz ele nao faz nada: texto
// OU voz, nunca os dois.
public class ChatNoticeManager implements ChatReader.Listener {
    public interface BannerFallback {
        void showBanner(String user, String text);
    }

    // Canal novo (o antigo "chat_live" pode ter sido rebaixado nas
    // configuracoes do aparelho; importancia de canal ja criado nao
    // muda pelo codigo). Importancia alta = heads-up por cima do jogo.
    public static final String CHANNEL_ID = "chat_live_jogo_v3";

    private static ChatNoticeManager instance;

    private final Context appContext;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int notificationId = 3000;
    private volatile BannerFallback bannerFallback;

    private ChatNoticeManager(Context context) {
        appContext = context.getApplicationContext();
    }

    public static synchronized ChatNoticeManager get(Context context) {
        if (instance == null) instance = new ChatNoticeManager(context);
        return instance;
    }

    // Registra no ChatReader (uma vez; addListener ignora repetido),
    // garante o canal de notificacao criado e apaga a preferencia
    // antiga da janelinha removida, mesmo se ela estava ligada.
    public void init() {
        appContext.getSharedPreferences("obs_live_vr",
                Context.MODE_PRIVATE).edit()
                .remove("overlay_card_enabled").apply();
        createChannel();
        ChatReader.get().addListener(this);
    }

    public void setBannerFallback(BannerFallback fallback) {
        bannerFallback = fallback;
    }

    public void clearBannerFallback(BannerFallback fallback) {
        if (bannerFallback == fallback) bannerFallback = null;
    }

    // Estado real das notificacoes: permissao (Android 13+), chave
    // geral do app e importancia do canal. Antes so olhava a
    // permissao nova, que em Android mais antigo nem existe e fazia
    // o status mentir.
    public boolean notificationsAllowed() {
        if (Build.VERSION.SDK_INT >= 33
                && appContext.checkSelfPermission(
                        Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        NotificationManager nm = appContext.getSystemService(
                NotificationManager.class);
        if (nm == null || !nm.areNotificationsEnabled()) return false;
        createChannel();
        NotificationChannel channel =
                nm.getNotificationChannel(CHANNEL_ID);
        // Heads-up por cima do jogo exige importancia ALTA; canal
        // rebaixado nas configuracoes nao alerta, entao nao conta
        // como permitido.
        return channel != null && channel.getImportance()
                >= NotificationManager.IMPORTANCE_HIGH;
    }

    public boolean notificationChannelSilenced() {
        NotificationManager nm = appContext.getSystemService(
                NotificationManager.class);
        if (nm == null) return false;
        createChannel();
        NotificationChannel channel =
                nm.getNotificationChannel(CHANNEL_ID);
        return channel != null && channel.getImportance()
                < NotificationManager.IMPORTANCE_HIGH;
    }

    @Override
    public void onMessage(String user, String text,
                          String platform) {
        SharedPreferences prefs = appContext.getSharedPreferences(
                "obs_live_vr", Context.MODE_PRIVATE);
        boolean voice = "voz".equals(prefs.getString("chat_mode", "texto"));
        if (voice) return; // Modo voz: sem aviso de texto.
        String label = "twitch".equals(platform) ? " (Twitch)"
                : "youtube".equals(platform) ? " (YouTube)" : "";
        showNotice(user + label, text);
    }

    @Override
    public void onChatStatus(String text) {
        // Status fica no painel Ver chat; nao vira notificacao.
    }

    // Aviso completo, um caminho so (live real e teste usam este
    // mesmo): notificacao de sistema do Quest (pequenininha, nao
    // escurece nada) + banner dentro do app como fallback quando
    // ele esta no app. Nenhuma janela por cima do jogo.
    public void showNotice(String user, String text) {
        postSystemNotification(user, text);
        handler.post(() -> {
            BannerFallback fallback = bannerFallback;
            if (fallback != null) fallback.showBanner(user, text);
        });
    }

    // Teste guiado: agenda o MESMO aviso da live real (showNotice),
    // para o teste provar exatamente o caminho que a live usa.
    public void scheduleTestNotice(int delaySeconds) {
        handler.postDelayed(() -> showNotice("OBS Live VR",
                "Teste: se voce esta lendo isto dentro do jogo, "
                        + "a notificacao do chat esta funcionando."),
                delaySeconds * 1000L);
    }

    private void createChannel() {
        NotificationManager nm = appContext.getSystemService(
                NotificationManager.class);
        if (nm == null) return;
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "Mensagens do chat da live",
                NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription("Aviso por cima do jogo com nome e "
                + "mensagem quando alguem escreve no chat da live "
                + "(modo texto).");
        Uri sound = RingtoneManager.getDefaultUri(
                RingtoneManager.TYPE_NOTIFICATION);
        if (sound != null) {
            channel.setSound(sound, new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(
                            AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
        }
        channel.enableVibration(true);
        channel.setVibrationPattern(new long[]{0, 120, 80, 120});
        channel.enableLights(true);
        channel.setLightColor(Color.rgb(60, 150, 255));
        channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        channel.setShowBadge(false);
        try {
            nm.createNotificationChannel(channel);
        } catch (Exception ignored) {
        }
    }

    private void postSystemNotification(String user, String text) {
        try {
            createChannel();
            NotificationManager nm = appContext.getSystemService(
                    NotificationManager.class);
            if (nm == null) return;
            Intent open = new Intent(appContext, ChatActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_MULTIPLE_TASK
                    | Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT);
            PendingIntent pending = PendingIntent.getActivity(
                    appContext, notificationId, open,
                    PendingIntent.FLAG_UPDATE_CURRENT
                            | PendingIntent.FLAG_IMMUTABLE);
            long now = System.currentTimeMillis();
            // Notificacao simples e direta (titulo = nome, texto
            // completo expandido). Nada de MessagingStyle: com o
            // remetente como "usuario" da conversa, o Android pode
            // tratar como mensagem propria e nao alertar (sem
            // heads-up) -- suspeito de a notificacao nao ter
            // chegado sozinha no teste da v1.17.
            Notification notification = new Notification.Builder(
                    appContext, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.sym_action_chat)
                    .setContentTitle("💬 " + user)
                    .setContentText(text)
                    .setSubText("Chat da live")
                    .setStyle(new Notification.BigTextStyle()
                            .setBigContentTitle("💬 " + user)
                            .bigText(text))
                    .setTicker(user + ": " + text)
                    .setColor(Color.rgb(60, 150, 255))
                    .setCategory(Notification.CATEGORY_MESSAGE)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setPriority(Notification.PRIORITY_MAX)
                    .setVibrate(new long[]{0, 120, 80, 120})
                    .setLights(Color.rgb(60, 150, 255), 500, 500)
                    .setShowWhen(true)
                    .setWhen(now)
                    .setOnlyAlertOnce(false)
                    .setAutoCancel(true)
                    .setTimeoutAfter(20000)
                    .setContentIntent(pending)
                    .build();
            nm.notify(notificationId++, notification);
        } catch (Exception ignored) {
            // Sem permissao de notificacao: banner/painel continuam;
            // a tela principal guia a permissao.
        }
    }
}
