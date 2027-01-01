package com.obs.livevr;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Person;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayDeque;

// Aviso de texto do chat pensado para aparecer NA TELA DO JOGO.
//
// Caminho principal no aparelho do Pedro: a janelinha overlay, que
// foi o aviso que realmente chegou para ele no teste da v1.17. Ela
// tem SOMENTE a borda azul e as letras (nome amarelo + mensagem
// branca grande, com sombra forte): fundo transparente dentro e
// fora do cartao, janela do tamanho exato do cartao, sem escurecer
// o resto da tela. Fica no meio, bem acima do centro, para nao
// ficar na frente da arma/mira em jogo de tiro.
//
// A notificacao de sistema continua como complemento (canal de
// importancia alta, categoria mensagem, nome + texto completo),
// mas sozinha ela nao apareceu para o Pedro dentro do jogo. Sem a
// permissao da janelinha, nada trava: notificacao + banner dentro
// do app (fallback) + painel Ver chat continuam.
//
// Este gerenciador escuta o ChatReader sozinho (inicializado pela
// tela principal e pelo servico da live), entao o aviso sai mesmo
// com o app em segundo plano e o Pedro dentro do jogo. No modo voz
// ele nao faz nada: texto OU voz, nunca os dois.
public class ChatNoticeManager implements ChatReader.Listener {
    public interface BannerFallback {
        void showBanner(String user, String text);
    }

    // Canal novo (o antigo "chat_live" pode ter sido rebaixado nas
    // configuracoes do aparelho; importancia de canal ja criado nao
    // muda pelo codigo). Importancia alta = heads-up por cima do jogo.
    public static final String CHANNEL_ID = "chat_live_jogo_v2";

    private static ChatNoticeManager instance;

    private final Context appContext;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ArrayDeque<String[]> overlayQueue = new ArrayDeque<>();
    private boolean overlayShowing;
    private boolean overlayBroken;
    private View overlayView;
    private int notificationId = 3000;
    private volatile BannerFallback bannerFallback;

    private final Runnable hideOverlay = () -> {
        removeOverlayView();
        overlayShowing = false;
        showNextOverlay();
    };

    private ChatNoticeManager(Context context) {
        appContext = context.getApplicationContext();
    }

    public static synchronized ChatNoticeManager get(Context context) {
        if (instance == null) instance = new ChatNoticeManager(context);
        return instance;
    }

    // Registra no ChatReader (uma vez; addListener ignora repetido) e
    // garante o canal de notificacao criado.
    public void init() {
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
        return channel != null && channel.getImportance()
                != NotificationManager.IMPORTANCE_NONE;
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

    public boolean overlayAllowed() {
        try {
            return Settings.canDrawOverlays(appContext);
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public void onMessage(String user, String text) {
        SharedPreferences prefs = appContext.getSharedPreferences(
                "obs_live_vr", Context.MODE_PRIVATE);
        boolean voice = "voz".equals(prefs.getString("chat_mode", "texto"));
        if (voice) return; // Modo voz: sem aviso de texto.
        showNotice(user, text);
    }

    @Override
    public void onChatStatus(String text) {
        // Status fica no painel Ver chat; nao vira notificacao.
    }

    // Aviso completo: janelinha overlay (principal, se permitida)
    // + notificacao de sistema (complemento); sem overlay, banner
    // dentro do app como fallback.
    public void showNotice(String user, String text) {
        postSystemNotification(user, text);
        handler.post(() -> {
            if (overlayAllowed() && !overlayBroken) {
                while (overlayQueue.size() >= 12) {
                    overlayQueue.pollFirst();
                }
                overlayQueue.addLast(new String[]{user, text});
                showNextOverlay();
            } else {
                BannerFallback fallback = bannerFallback;
                if (fallback != null) fallback.showBanner(user, text);
            }
        });
    }

    // Teste guiado: agenda um aviso para daqui a alguns segundos, para
    // o Pedro entrar no jogo e ver se a notificacao chega la dentro.
    public void scheduleTestNotice(int delaySeconds) {
        handler.postDelayed(() -> showNotice("OBS Live VR",
                "Teste: se voce esta lendo isto dentro do jogo, "
                        + "o aviso do chat esta funcionando."),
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
            // MessagingStyle: o sistema mostra como conversa, com o
            // nome da pessoa e a mensagem completa e legivel no
            // aviso expandido (heads-up) por cima do jogo.
            Person sender = new Person.Builder().setName(user).build();
            Notification.MessagingStyle style =
                    new Notification.MessagingStyle(sender)
                            .setConversationTitle("Chat da live")
                            .addMessage(text, now, sender);
            Notification notification = new Notification.Builder(
                    appContext, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.sym_action_chat)
                    .setContentTitle(user)
                    .setContentText(text)
                    .setSubText("Chat da live")
                    .setStyle(style)
                    .setCategory(Notification.CATEGORY_MESSAGE)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setPriority(Notification.PRIORITY_MAX)
                    .setDefaults(Notification.DEFAULT_SOUND
                            | Notification.DEFAULT_VIBRATE)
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
            // Sem permissao de notificacao: overlay/banner/painel
            // continuam; a tela principal guia a permissao.
        }
    }

    // ---------- janelinha overlay (principal) ----------

    private void showNextOverlay() {
        if (overlayShowing) return;
        String[] next = overlayQueue.pollFirst();
        if (next == null) return;
        try {
            WindowManager wm = (WindowManager) appContext
                    .getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) throw new IllegalStateException("sem WM");
            DisplayMetrics metrics = appContext.getResources()
                    .getDisplayMetrics();
            int maxWidth = Math.min((int) (metrics.widthPixels * 0.82f),
                    (int) (1100 * metrics.density));
            overlayView = buildOverlayCard(next[0], next[1]);
            // Janela do tamanho EXATO do cartao: mede antes e usa
            // largura/altura medidas, nada de camada ocupando a
            // tela. Fora do cartao nao existe janela, entao nao ha
            // fundo preto nem escurecimento do jogo.
            overlayView.measure(
                    View.MeasureSpec.makeMeasureSpec(maxWidth,
                            View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(0,
                            View.MeasureSpec.UNSPECIFIED));
            WindowManager.LayoutParams params =
                    new WindowManager.LayoutParams(
                            overlayView.getMeasuredWidth(),
                            overlayView.getMeasuredHeight(),
                            WindowManager.LayoutParams
                                    .TYPE_APPLICATION_OVERLAY,
                            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                    | WindowManager.LayoutParams
                                            .FLAG_NOT_TOUCHABLE
                                    | WindowManager.LayoutParams
                                            .FLAG_NOT_TOUCH_MODAL
                                    | WindowManager.LayoutParams
                                            .FLAG_LAYOUT_NO_LIMITS,
                            PixelFormat.TRANSPARENT);
            params.dimAmount = 0f;
            params.alpha = 1f;
            // Bem no alto, centralizado (faixa superior da tela):
            // longe da arma/mira em jogo de tiro.
            params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            params.y = (int) (metrics.heightPixels * 0.04f);
            wm.addView(overlayView, params);
            overlayShowing = true;
            long millis = 4500L
                    + Math.min(6500L, next[1].length() * 55L);
            handler.removeCallbacks(hideOverlay);
            handler.postDelayed(hideOverlay, millis);
        } catch (Exception e) {
            // Overlay recusado pelo sistema (comum no Horizon OS):
            // nao insiste; cai para o banner dentro do app.
            overlayBroken = true;
            overlayShowing = false;
            removeOverlayView();
            BannerFallback fallback = bannerFallback;
            if (fallback != null) fallback.showBanner(next[0], next[1]);
            String[] queued;
            while ((queued = overlayQueue.pollFirst()) != null) {
                if (fallback != null) {
                    fallback.showBanner(queued[0], queued[1]);
                }
            }
        }
    }

    private void removeOverlayView() {
        if (overlayView == null) return;
        try {
            WindowManager wm = (WindowManager) appContext
                    .getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) wm.removeView(overlayView);
        } catch (Exception ignored) {
        }
        overlayView = null;
    }

    private View buildOverlayCard(String user, String text) {
        LinearLayout card = new LinearLayout(appContext);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(48, 36, 48, 40);
        GradientDrawable bg = new GradientDrawable();
        // Sem fundo preto, nem dentro do cartao: so a borda azul e
        // as letras flutuando, para nao atrapalhar o jogo.
        bg.setColor(Color.TRANSPARENT);
        bg.setCornerRadius(36);
        bg.setStroke(4, Color.rgb(60, 150, 255));
        card.setBackground(bg);
        card.setClickable(false);
        card.setFocusable(false);
        card.setElevation(0f);

        TextView header = overlayLabel("💬  CHAT DA LIVE", 17,
                Color.rgb(120, 200, 255));
        header.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(header);
        TextView tvUser = overlayLabel(user, 27,
                Color.rgb(255, 214, 90));
        tvUser.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(tvUser);
        TextView tvText = overlayLabel(text, 36, Color.WHITE);
        tvText.setTypeface(Typeface.DEFAULT_BOLD);
        tvText.setLineSpacing(6, 1.15f);
        card.addView(tvText);
        return card;
    }

    private TextView overlayLabel(String text, float size, int color) {
        TextView view = new TextView(appContext);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setPadding(0, 4, 0, 4);
        // Sombra/contorno forte: sem fundo no cartao, a letra
        // precisa continuar legivel sobre qualquer cena do jogo.
        view.setShadowLayer(10f, 0f, 0f, Color.BLACK);
        return view;
    }
}
