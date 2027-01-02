package com.obs.livevr;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.VideoView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.Locale;

// Tela inicial do OBS Live VR (painel 2D no Quest):
// plataforma, chave (salva só no aparelho), áudio, chat com voz de IA,
// replay buffer e atualização automática.
public class MainActivity extends Activity implements ChatReader.Listener {
    private static final int REQ_CAPTURE_LIVE = 1001;
    private static final int REQ_CAPTURE_BUFFER = 1002;
    private static final int REQ_MIC = 1003;
    private static final int REQ_PICK_IMAGE = 1004;
    private static final int REQ_NOTIFICATIONS = 1005;

    private SharedPreferences prefs;
    private UpdateChecker updater;
    private YouTubeAuth ytAuth;
    private YouTubeLive ytLive;
    private Button btLogin;
    private Button btLoginCode;
    private Button btLogout;
    private Button btHomeLogout;
    private TextView tvAccount;
    private EditText etTitle;
    private EditText etDescription;
    private ImageView ivThumbnail;
    private TextView tvThumbnail;
    private TextView tvLiveLink;
    private TextView tvThumbnailWarning;
    private TextView tvYouTubeStatus;
    private ScrollView mainScroll;
    // Páginas de verdade: a barra esquerda troca o centro inteiro,
    // mostrando só a página escolhida (nada empilhado com rolagem).
    private LinearLayout[] pages;
    private Button[] navButtons;
    private int currentPage;
    private TextView tvHomeAccount;
    private TextView tvHomeLive;
    private TextView tvSideLive;
    // Lista "Ao vivo agora" no Início + opção de esconder a própria
    // live pública da lista (Fazer live).
    private LinearLayout liveNowList;
    private TextView tvLiveNowEmpty;
    // Cards com imagem da capa: cache simples em memória para a
    // atualização de 30s não baixar nem piscar a imagem de novo.
    private final Map<String, Bitmap> liveThumbCache = new HashMap<>();
    private final Set<String> liveThumbLoading = new HashSet<>();
    private String liveNowSignature = "";
    private CheckBox cbShowInList;
    private final Runnable liveNowRefresh = new Runnable() {
        @Override
        public void run() {
            if (currentPage == 0) {
                refreshLiveNow();
                handler.postDelayed(this, 30000);
            }
        }
    };
    private Button btHomeLogin;
    private Bitmap cachedLogo;
    private android.view.View cardPlatform;
    private android.view.View cardLive;
    private android.view.View cardChat;
    private Button btCopyLink;
    private Button btShareLink;
    private String thumbnailUri = "";
    private RadioButton rbPrivacyPublic;
    private RadioButton rbPrivacyUnlisted;
    private RadioButton rbPrivacyPrivate;
    // Endereço RTMP já criado pela conta do YouTube, esperando a
    // permissão de captura para começar o envio.
    private String pendingAccountUrl;
    private boolean creatingBroadcast;
    private CheckBox cbYoutube;
    private CheckBox cbTwitch;
    private CheckBox cbTiktok;
    private CheckBox cbKick;
    private TextView tvPlatformHint;
    private RadioButton rbAudioMix;
    private RadioButton rbAudioMic;
    private RadioButton rbAudioGame;
    private RadioButton rbAudioExperimental;
    private RadioButton rbQuality720;
    private RadioButton rbQuality1080;
    private RadioButton rbFps30;
    private RadioButton rbFps60;
    private RadioButton rbVoiceVolLow;
    private RadioButton rbVoiceVolNormal;
    private RadioButton rbVoiceVolHigh;
    private EditText etKey;
    private EditText etChannel;
    private EditText etTwitchKey;
    private EditText etTiktokServer;
    private EditText etTiktokKey;
    private EditText etTiktokUser;
    private EditText etKickServer;
    private EditText etKickKey;
    private EditText etKickUser;
    private TwitchAuth twitchAuth;
    private Button btTwitchLogin;
    private TextView tvTwitchStatus;
    private EditText etTwitchClientId;
    private String pendingTwitchKey;
    private TextView tvViewers;
    private TextView tvLastStats;
    private final android.os.Handler statsHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean statsActive;
    private long statsStartedAt;
    private int statsPeakViewers;
    private int statsBaselineSubs = -1;
    private int statsLastSubs = -1;
    private int statsBaselineFollowers = -1;
    private int statsLastFollowers = -1;
    private final java.util.Set<String> statsKnownFollowers =
            new java.util.HashSet<>();
    private boolean statsFirstPoll;
    private android.view.View ytAccountSection;
    private android.view.View twitchAccountSection;
    private android.view.View tiktokAccountSection;
    private android.view.View kickAccountSection;
    private android.view.View cardAccount;
    private android.view.View cardManual;
    private TextView tvAccountTitle;
    private Button btChat;
    private Button btStart;
    private TextView tvVoiceStatus;
    private RadioButton rbChatText;
    private RadioButton rbChatVoice;
    private RadioButton rbVoiceMale;
    private RadioButton rbVoiceFemale;
    private ViewGroup voiceOptions;
    private TextView tvStatus;
    private TextView tvBuffer;
    private TextView tvBufferState;
    private Button btBufferStart;
    private Button btBufferStop;
    private RadioButton rbReplayNormal;
    private RadioButton rbReplayStories;
    private RadioButton rbReplayQuality720;
    private RadioButton rbReplayQuality1080;
    // Galeria do aplicativo: vídeos salvos, corte e formato.
    private LinearLayout galleryList;
    private TextView tvGalleryStatus;
    private LinearLayout galleryEditor;
    private TextView tvGalleryEditorTitle;
    private VideoView galleryPreview;
    private SeekBar seekTrimStart;
    private SeekBar seekTrimEnd;
    private TextView tvTrimStart;
    private TextView tvTrimEnd;
    private RadioButton rbGalleryNormal;
    private RadioButton rbGalleryStories;
    private RadioButton rbGalleryQuality720;
    private RadioButton rbGalleryQuality1080;
    private Button btGalleryExport;
    private File gallerySelected;
    private long gallerySelectedDurationMs;
    private boolean galleryBusy;
    private TextView tvChat;
    private Button btViewChat;
    private android.view.View chatPanel;
    private ScrollView chatScroll;
    private TextView tvChatMessages;
    private boolean chatPanelVisible = true;
    private boolean askedNotifications;
    private TextView tvNoticeStatus;
    private Button btNoticePermission;
    private final ChatNoticeManager.BannerFallback bannerFallback =
            (user, text) -> enqueueChatBanner(user, text);
    // Aviso grande de texto no meio da tela (modo texto): fila de
    // mensagens, uma de cada vez, some sozinho.
    private LinearLayout chatBanner;
    private TextView tvBannerUser;
    private TextView tvBannerText;
    private final ArrayDeque<String[]> chatBannerQueue = new ArrayDeque<>();
    private boolean chatBannerShowing;
    private final Runnable hideChatBanner = () -> {
        chatBannerShowing = false;
        if (chatBanner != null) {
            chatBanner.setVisibility(android.view.View.GONE);
        }
        showNextChatBanner();
    };
    private final StringBuilder chatLog = new StringBuilder();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refreshStatus();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("obs_live_vr", MODE_PRIVATE);
        ytAuth = new YouTubeAuth(this);
        ytLive = new YouTubeLive(this, ytAuth);
        twitchAuth = new TwitchAuth(this);
        updater = new UpdateChecker(this);
        updater.register();

        // Visual: degradê escuro, menu lateral e cartões arredondados,
        // identidade própria do OBS Live VR.
        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.BLACK, Color.rgb(2, 6, 14),
                        Color.rgb(4, 12, 28)});
        shell.setBackground(bg);

        LinearLayout sidebar = new LinearLayout(this);
        sidebar.setOrientation(LinearLayout.VERTICAL);
        sidebar.setPadding(30, 44, 30, 44);
        GradientDrawable sideBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.rgb(2, 10, 24), Color.BLACK});
        sidebar.setBackground(sideBg);
        // Logo escolhida pelo Pedro (óculos azul neon com play e
        // luzinha vermelha, nome embaixo), desenho nosso.
        ImageView logo = new ImageView(this);
        Bitmap logoBitmap = logoBitmap();
        if (logoBitmap != null) logo.setImageBitmap(logoBitmap);
        logo.setAdjustViewBounds(true);
        LinearLayout.LayoutParams logoParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 250);
        logoParams.setMargins(0, 0, 0, 10);
        sidebar.addView(logo, logoParams);
        TextView badge = label("●  AO VIVO DO QUEST", 13,
                Color.rgb(255, 90, 110));
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        sidebar.addView(badge);
        sidebar.addView(label("Transmita a tela do Quest, sem PC.", 14,
                Color.rgb(170, 205, 220)));
        // Barra esquerda: cada item abre a sua página no centro.
        String[] navLabels = {"⌂   Início", "👤   Conta",
                "▶   Fazer live", "💬   Chat", "⏪   Replay",
                "🖼   Galeria"};
        navButtons = new Button[navLabels.length];
        for (int i = 0; i < navLabels.length; i++) {
            final int page = i;
            navButtons[i] = button(navLabels[i]);
            navButtons[i].setOnClickListener(v -> showPage(page));
            sidebar.addView(navButtons[i]);
        }
        // Estado da live sempre visível na barra, em qualquer página.
        tvSideLive = label("", 15, Color.rgb(140, 255, 170));
        tvSideLive.setTypeface(Typeface.DEFAULT_BOLD);
        sidebar.addView(tvSideLive);
        TextView sideHint = label("YouTube e Twitch direto do Quest. "
                + "Chat por texto ou voz, replay igual console.", 14,
                Color.rgb(150, 180, 200));
        sidebar.addView(sideHint);
        shell.addView(sidebar, new LinearLayout.LayoutParams(320,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(40, 36, 40, 48);

        // Uma página por item da barra esquerda; só a escolhida fica
        // visível no centro. Os cartões atuais moram cada um na sua
        // página, então nenhuma função some na reorganização.
        pages = new LinearLayout[6];
        for (int i = 0; i < pages.length; i++) {
            pages[i] = new LinearLayout(this);
            pages[i].setOrientation(LinearLayout.VERTICAL);
            pages[i].setVisibility(android.view.View.GONE);
            root.addView(pages[i]);
        }
        LinearLayout pageHome = pages[0];
        LinearLayout pageConta = pages[1];
        LinearLayout pageLive = pages[2];
        LinearLayout pageChat = pages[3];
        LinearLayout pageReplay = pages[4];
        LinearLayout pageGallery = pages[5];

        // Página principal totalmente nova: logo em destaque num
        // painel azul/preto, boas-vindas, conta, botão grande para
        // fazer live, estado da live e compartilhar (cartão abaixo).
        // Nada do layout empilhado antigo aqui.
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        hero.setPadding(48, 44, 48, 44);
        GradientDrawable heroBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.rgb(4, 24, 58), Color.BLACK});
        heroBg.setCornerRadius(36);
        heroBg.setStroke(3, Color.rgb(40, 140, 255));
        hero.setBackground(heroBg);
        LinearLayout.LayoutParams heroParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        heroParams.setMargins(0, 6, 0, 14);
        hero.setLayoutParams(heroParams);
        ImageView heroLogo = new ImageView(this);
        if (logoBitmap != null) heroLogo.setImageBitmap(logoBitmap);
        heroLogo.setAdjustViewBounds(true);
        hero.addView(heroLogo, new LinearLayout.LayoutParams(430, 430));
        TextView welcome = label("Bem-vindo ao OBS Live VR!", 30,
                Color.WHITE);
        welcome.setTypeface(Typeface.DEFAULT_BOLD);
        welcome.setGravity(Gravity.CENTER);
        hero.addView(welcome);
        TextView welcomeSub = label("Faça live do seu Meta Quest para o "
                + "YouTube ou a Twitch, direto do aparelho, sem "
                + "computador.", 17, Color.rgb(180, 215, 245));
        welcomeSub.setGravity(Gravity.CENTER);
        hero.addView(welcomeSub);
        tvHomeAccount = label("", 18, Color.rgb(140, 255, 170));
        tvHomeAccount.setGravity(Gravity.CENTER);
        hero.addView(tvHomeAccount);
        btHomeLogin = button("Entrar com minha conta do YouTube");
        btHomeLogin.setOnClickListener(v -> onLoginClicked());
        hero.addView(btHomeLogin);
        // Sair também no Início, logo abaixo da conta conectada,
        // para não precisar procurar na página Conta.
        btHomeLogout = button("Sair da conta");
        styleLogout(btHomeLogout);
        btHomeLogout.setOnClickListener(v -> confirmLogout());
        hero.addView(btHomeLogout);
        Button btHomeLive = button("▶  FAZER LIVE");
        stylePrimary(btHomeLive);
        btHomeLive.setTextSize(28);
        btHomeLive.setMinHeight(130);
        btHomeLive.setOnClickListener(v -> showPage(2));
        hero.addView(btHomeLive);
        tvHomeLive = label("", 18, Color.rgb(140, 255, 170));
        tvHomeLive.setGravity(Gravity.CENTER);
        hero.addView(tvHomeLive);
        pageHome.addView(hero);

        // Quem está fazendo live pública pelo aplicativo agora:
        // tocar num nome abre a live para assistir.
        LinearLayout liveNowCard = card();
        liveNowCard.addView(section("🔴 Ao vivo agora"));
        tvLiveNowEmpty = label("Ninguém ao vivo agora pelo OBS Live VR.",
                16, Color.LTGRAY);
        liveNowCard.addView(tvLiveNowEmpty);
        liveNowList = new LinearLayout(this);
        liveNowList.setOrientation(LinearLayout.VERTICAL);
        liveNowCard.addView(liveNowList);
        pageHome.addView(liveNowCard);

        pageConta.addView(groupHeader("CONTA E REGISTRO"));
        LinearLayout platformCard = card();
        cardPlatform = platformCard;
        platformCard.addView(section("Onde fazer live"));
        platformCard.addView(label("Marque um ou mais lugares: pode "
                + "fazer live em todos ao mesmo tempo, com um "
                + "codificador só.", 15, Color.LTGRAY));
        LinearLayout platform = new LinearLayout(this);
        platform.setOrientation(LinearLayout.HORIZONTAL);
        cbYoutube = platformCheck("▶  YouTube");
        cbTwitch = platformCheck("◉  Twitch");
        cbTiktok = platformCheck("♪  TikTok");
        cbKick = platformCheck("K  Kick");
        for (CheckBox cb : new CheckBox[]{cbYoutube, cbTwitch, cbTiktok, cbKick}) {
            cb.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            platform.addView(cb);
        }
        boolean oldYoutube = prefs.getBoolean("youtube", true);
        cbYoutube.setChecked(prefs.getBoolean("plat_youtube", oldYoutube));
        cbTwitch.setChecked(prefs.getBoolean("plat_twitch", !oldYoutube));
        cbTiktok.setChecked(prefs.getBoolean("plat_tiktok", false));
        cbKick.setChecked(prefs.getBoolean("plat_kick", false));
        for (CheckBox cb : new CheckBox[]{cbYoutube, cbTwitch, cbTiktok, cbKick}) {
            cb.setOnCheckedChangeListener((v, checked) -> refreshPlatform());
        }
        platformCard.addView(platform);
        tvPlatformHint = label("", 14, Color.rgb(255, 214, 90));
        platformCard.addView(tvPlatformHint);
        pageConta.addView(platformCard);

        LinearLayout accountCard = card();
        cardAccount = accountCard;
        tvAccountTitle = section("Sua conta do YouTube");
        accountCard.addView(tvAccountTitle);

        LinearLayout ytSection = new LinearLayout(this);
        ytSection.setOrientation(LinearLayout.VERTICAL);
        ytAccountSection = ytSection;
        accountCard.addView(ytSection);

        // Conta conectada e Sair no topo do cartão, bem visíveis:
        // antes o Sair ficava no fim, depois de todos os botões de
        // entrar, e o Pedro não achou.
        tvAccount = label("", 15, Color.rgb(140, 255, 170));
        tvAccount.setTextSize(17);
        ytSection.addView(tvAccount);
        btLogout = button("Sair da conta");
        styleLogout(btLogout);
        btLogout.setOnClickListener(v -> confirmLogout());
        ytSection.addView(btLogout);

        btLogin = button("Entrar com minha conta do YouTube");
        btLogin.setOnClickListener(v -> onLoginClicked());
        // Reserva escondida: segurar o botão abre a credencial manual.
        btLogin.setOnLongClickListener(v -> {
            showCredentialDialog();
            return true;
        });
        ytSection.addView(btLogin);
        ytSection.addView(label("Sem configurar nada e sem celular: "
                + "apertando o botão, abre a tela de contas do Google "
                + "aqui no Quest, você escolhe a conta do seu canal e "
                + "aceita. Ao entrar, o aplicativo acessa seu canal só "
                + "para criar a live e mostrar o chat. O token fica "
                + "guardado só neste Quest.", 15,
                Color.LTGRAY));
        btLoginCode = button("Entrar com código no celular");
        btLoginCode.setOnClickListener(v -> startYouTubeLogin());
        ytSection.addView(btLoginCode);
        ytSection.addView(label("Alternativa: se a tela de contas não "
                + "abrir aqui, use o código no celular em "
                + "google.com/device.", 14, Color.LTGRAY));
        Button btPrivacy = button("Política de privacidade");
        btPrivacy.setOnClickListener(v -> openPrivacyPolicy());
        ytSection.addView(btPrivacy);

        LinearLayout twitchSection = new LinearLayout(this);
        twitchSection.setOrientation(LinearLayout.VERTICAL);
        twitchAccountSection = twitchSection;
        twitchSection.addView(label("Toque em Entrar com a Twitch: "
                + "abre a tela oficial da Twitch aqui no Quest, você "
                + "digita seu login e sua senha LA, na página da "
                + "Twitch, e volta conectado. Sua senha nunca é "
                + "digitada nem guardada neste aplicativo. Depois o "
                + "aplicativo pega a chave sozinho, sem colar nada.", 15, Color.LTGRAY));
        btTwitchLogin = button("Entrar com a Twitch");
        btTwitchLogin.setOnClickListener(v -> startTwitchLogin());
        twitchSection.addView(btTwitchLogin);
        Button btTwitchCode = button("Alternativa: entrar com código");
        btTwitchCode.setOnClickListener(v -> startTwitchCodeLogin());
        twitchSection.addView(btTwitchCode);
        tvTwitchStatus = label("", 15, Color.LTGRAY);
        twitchSection.addView(tvTwitchStatus);
        twitchSection.addView(label("ID do aplicativo da Twitch "
                + "(configuração única, só se o login pedir):", 14,
                Color.LTGRAY));
        etTwitchClientId = new EditText(this);
        etTwitchClientId.setHint("Client ID de dev.twitch.tv (público)");
        etTwitchClientId.setTextColor(Color.WHITE);
        etTwitchClientId.setHintTextColor(Color.GRAY);
        etTwitchClientId.setTextSize(16);
        etTwitchClientId.setText(prefs.getString("twitch_client_id", ""));
        fieldStyle(etTwitchClientId);
        twitchSection.addView(etTwitchClientId, matchWrap());
        twitchSection.addView(label("Alternativa manual: nome do canal "
                + "e chave de transmissão (dashboard.twitch.tv, em "
                + "Configurações > Transmissão). Fica salva só neste "
                + "Quest.", 15, Color.LTGRAY));
        twitchSection.addView(label("Nome do seu canal na Twitch:", 16,
                Color.WHITE));
        etChannel = new EditText(this);
        etChannel.setHint("Ex.: pedrobalavr (só o nome do canal)");
        etChannel.setTextColor(Color.WHITE);
        etChannel.setHintTextColor(Color.GRAY);
        etChannel.setTextSize(18);
        etChannel.setText(prefs.getString("twitch_channel", ""));
        fieldStyle(etChannel);
        twitchSection.addView(etChannel, matchWrap());
        twitchSection.addView(label("Chave de transmissão da Twitch:", 16,
                Color.WHITE));
        etTwitchKey = new EditText(this);
        etTwitchKey.setHint("Chave da Twitch (fica só neste aparelho)");
        etTwitchKey.setTextColor(Color.WHITE);
        etTwitchKey.setHintTextColor(Color.GRAY);
        etTwitchKey.setTextSize(18);
        etTwitchKey.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etTwitchKey.setText(prefs.getString("twitch_key", ""));
        fieldStyle(etTwitchKey);
        twitchSection.addView(etTwitchKey, matchWrap());
        twitchSection.addView(label("Com o login, o título da live vai "
                + "do campo Nome da live e o chat conecta sozinho. "
                + "Com a chave manual, o título muda no painel da "
                + "Twitch.", 15, Color.LTGRAY));
        accountCard.addView(twitchSection);

        LinearLayout tiktokSection = new LinearLayout(this);
        tiktokSection.setOrientation(LinearLayout.VERTICAL);
        tiktokAccountSection = tiktokSection;
        tiktokSection.addView(label("No TikTok a live de aplicativo "
                + "externo entra com servidor + chave, e a conta "
                + "precisa da aprovação do TikTok para transmitir por "
                + "outro programa. Atenção: a chave do TikTok muda a "
                + "cada live — pegue uma nova no LIVE Center do TikTok "
                + "antes de começar e cole aqui. Fica salva só neste "
                + "Quest. Live só no TikTok sai em pé (9:16), no "
                + "formato do celular.", 15, Color.LTGRAY));
        tiktokSection.addView(label("Servidor do TikTok (RTMP):", 16,
                Color.WHITE));
        etTiktokServer = new EditText(this);
        etTiktokServer.setHint("Ex.: rtmp://... (endereço do LIVE Center)");
        etTiktokServer.setTextColor(Color.WHITE);
        etTiktokServer.setHintTextColor(Color.GRAY);
        etTiktokServer.setTextSize(18);
        etTiktokServer.setText(prefs.getString("tiktok_server", ""));
        fieldStyle(etTiktokServer);
        tiktokSection.addView(etTiktokServer, matchWrap());
        tiktokSection.addView(label("Chave de transmissão do TikTok:",
                16, Color.WHITE));
        etTiktokKey = new EditText(this);
        etTiktokKey.setHint("Chave nova desta live (fica só neste aparelho)");
        etTiktokKey.setTextColor(Color.WHITE);
        etTiktokKey.setHintTextColor(Color.GRAY);
        etTiktokKey.setTextSize(18);
        etTiktokKey.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etTiktokKey.setText(prefs.getString("tiktok_key", ""));
        fieldStyle(etTiktokKey);
        tiktokSection.addView(etTiktokKey, matchWrap());
        tiktokSection.addView(label("Seu usuário no TikTok (opcional):",
                16, Color.WHITE));
        etTiktokUser = new EditText(this);
        etTiktokUser.setHint("Ex.: pedrobalavr (sem o @)");
        etTiktokUser.setTextColor(Color.WHITE);
        etTiktokUser.setHintTextColor(Color.GRAY);
        etTiktokUser.setTextSize(18);
        etTiktokUser.setText(prefs.getString("tiktok_user", ""));
        fieldStyle(etTiktokUser);
        tiktokSection.addView(etTiktokUser, matchWrap());
        accountCard.addView(tiktokSection);

        LinearLayout kickSection = new LinearLayout(this);
        kickSection.setOrientation(LinearLayout.VERTICAL);
        kickAccountSection = kickSection;
        kickSection.addView(label("Na Kick a live entra com servidor "
                + "+ chave do seu painel da Kick (Configurações > "
                + "Transmissão / Stream). O servidor já vem preenchido; "
                + "cole só a chave. Fica salva só neste Quest. O login "
                + "oficial da Kick exige um segredo de aplicativo que "
                + "não pode ficar dentro de um app público, por isso "
                + "aqui é com a chave, igual ao TikTok.", 15, Color.LTGRAY));
        kickSection.addView(label("Servidor da Kick (RTMPS):", 16, Color.WHITE));
        etKickServer = new EditText(this);
        etKickServer.setHint("Servidor da Kick");
        etKickServer.setTextColor(Color.WHITE);
        etKickServer.setHintTextColor(Color.GRAY);
        etKickServer.setTextSize(16);
        etKickServer.setText(prefs.getString("kick_server",
                "rtmps://fa723fc1b171.global-contribute.live-video.net:443/app"));
        fieldStyle(etKickServer);
        kickSection.addView(etKickServer, matchWrap());
        kickSection.addView(label("Chave de transmissão da Kick:", 16, Color.WHITE));
        etKickKey = new EditText(this);
        etKickKey.setHint("Chave da Kick (fica só neste aparelho)");
        etKickKey.setTextColor(Color.WHITE);
        etKickKey.setHintTextColor(Color.GRAY);
        etKickKey.setTextSize(18);
        etKickKey.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etKickKey.setText(prefs.getString("kick_key", ""));
        fieldStyle(etKickKey);
        kickSection.addView(etKickKey, matchWrap());
        kickSection.addView(label("Seu usuário na Kick (opcional):", 16, Color.WHITE));
        etKickUser = new EditText(this);
        etKickUser.setHint("Ex.: pedrobalavr (sem o @)");
        etKickUser.setTextColor(Color.WHITE);
        etKickUser.setHintTextColor(Color.GRAY);
        etKickUser.setTextSize(18);
        etKickUser.setText(prefs.getString("kick_user", ""));
        fieldStyle(etKickUser);
        kickSection.addView(etKickUser, matchWrap());
        accountCard.addView(kickSection);
        pageConta.addView(accountCard);

        LinearLayout shareCard = card();
        shareCard.addView(section("Compartilhar com amigos"));
        shareCard.addView(label("Mande o aplicativo para um amigo testar: "
                + "ele baixa pelo link, instala no Quest e entra com a "
                + "conta do YouTube dele na tela de contas do Google, sem "
                + "configurar nada.",
                15, Color.LTGRAY));
        LinearLayout shareRow = new LinearLayout(this);
        shareRow.setOrientation(LinearLayout.HORIZONTAL);
        Button btShareApp = button("Compartilhar app");
        btShareApp.setOnClickListener(v -> shareApp());
        btShareApp.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        shareRow.addView(btShareApp);
        Button btCopyApp = button("Copiar link do app");
        btCopyApp.setOnClickListener(v -> copyAppLink());
        btCopyApp.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        shareRow.addView(btCopyApp);
        shareCard.addView(shareRow);
        pageHome.addView(shareCard);

        pageLive.addView(groupHeader("FAZER LIVE"));
        LinearLayout liveCard = card();
        cardLive = liveCard;
        liveCard.addView(section("Sua live no YouTube"));
        liveCard.addView(label("Nome da live:", 16, Color.WHITE));
        etTitle = new EditText(this);
        etTitle.setHint("Nome da live (ex.: Jogando no Meta Quest)");
        etTitle.setTextColor(Color.WHITE);
        etTitle.setHintTextColor(Color.GRAY);
        etTitle.setTextSize(18);
        etTitle.setText(prefs.getString("live_title",
                "Live no Meta Quest - OBS Live VR"));
        fieldStyle(etTitle);
        liveCard.addView(etTitle, matchWrap());
        liveCard.addView(label("Descrição da live:", 16, Color.WHITE));
        etDescription = new EditText(this);
        etDescription.setHint("Descrição da live (pode deixar em branco)");
        etDescription.setTextColor(Color.WHITE);
        etDescription.setHintTextColor(Color.GRAY);
        etDescription.setTextSize(17);
        etDescription.setMinLines(3);
        etDescription.setGravity(android.view.Gravity.TOP);
        etDescription.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        etDescription.setText(prefs.getString("live_description", ""));
        fieldStyle(etDescription);
        liveCard.addView(etDescription, matchWrap());
        TextWatcher saveLiveText = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int a, int b, int d) {}
            @Override public void onTextChanged(CharSequence c, int a, int b, int d) {}
            @Override public void afterTextChanged(Editable c) {
                prefs.edit()
                        .putString("live_title", etTitle.getText().toString().trim())
                        .putString("live_description",
                                etDescription.getText().toString().trim())
                        .apply();
            }
        };
        etTitle.addTextChangedListener(saveLiveText);
        etDescription.addTextChangedListener(saveLiveText);
        liveCard.addView(label("Imagem de capa da live:", 16, Color.WHITE));
        ivThumbnail = new ImageView(this);
        ivThumbnail.setScaleType(ImageView.ScaleType.CENTER_CROP);
        ivThumbnail.setBackgroundColor(Color.rgb(35, 35, 45));
        ivThumbnail.setVisibility(android.view.View.GONE);
        liveCard.addView(ivThumbnail, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 360));
        tvThumbnail = label("", 15, Color.LTGRAY);
        liveCard.addView(tvThumbnail);
        LinearLayout thumbRow = new LinearLayout(this);
        thumbRow.setOrientation(LinearLayout.HORIZONTAL);
        Button btPickImage = button("Escolher imagem da capa");
        btPickImage.setOnClickListener(v -> pickThumbnail());
        btPickImage.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        thumbRow.addView(btPickImage);
        Button btRemoveImage = button("Remover imagem");
        btRemoveImage.setOnClickListener(v -> {
            thumbnailUri = "";
            prefs.edit().remove("live_thumbnail_uri").apply();
            refreshThumbnailPreview();
        });
        btRemoveImage.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        thumbRow.addView(btRemoveImage);
        liveCard.addView(thumbRow);
        thumbnailUri = prefs.getString("live_thumbnail_uri", "");
        refreshThumbnailPreview();
        liveCard.addView(label("Quem pode assistir:", 16, Color.WHITE));
        RadioGroup privacy = new RadioGroup(this);
        privacy.setOrientation(LinearLayout.HORIZONTAL);
        rbPrivacyPublic = radio("Pública");
        rbPrivacyUnlisted = radio("Não listada");
        rbPrivacyPrivate = radio("Privada");
        privacy.addView(rbPrivacyPublic);
        privacy.addView(rbPrivacyUnlisted);
        privacy.addView(rbPrivacyPrivate);
        String savedPrivacy = prefs.getString("live_privacy", "public");
        rbPrivacyPublic.setChecked("public".equals(savedPrivacy));
        rbPrivacyUnlisted.setChecked("unlisted".equals(savedPrivacy));
        rbPrivacyPrivate.setChecked("private".equals(savedPrivacy));
        liveCard.addView(privacy);
        cbShowInList = new CheckBox(this);
        cbShowInList.setText("Mostrar minha live pública na lista "
                + "\"Ao vivo agora\" do aplicativo");
        cbShowInList.setTextColor(Color.WHITE);
        cbShowInList.setTextSize(17);
        cbShowInList.setTypeface(Typeface.DEFAULT_BOLD);
        cbShowInList.setPadding(26, 22, 26, 22);
        cbShowInList.setMinHeight(88);
        cbShowInList.setChecked(prefs.getBoolean("show_in_live_list", true));
        cbShowInList.setOnCheckedChangeListener((v, checked) -> {
            prefs.edit().putBoolean("show_in_live_list", checked).apply();
            LivePresence.setVisible(checked);
        });
        liveCard.addView(cbShowInList);
        liveCard.addView(label("Quem abrir o OBS Live VR vê seu canal "
                + "na tela inicial e pode tocar para assistir. Live "
                + "privada ou não listada nunca aparece na lista.",
                14, Color.LTGRAY));
        tvLiveLink = label("", 16, Color.rgb(140, 210, 255));
        tvLiveLink.setTextIsSelectable(true);
        liveCard.addView(tvLiveLink);
        LinearLayout linkRow = new LinearLayout(this);
        linkRow.setOrientation(LinearLayout.HORIZONTAL);
        btCopyLink = button("Copiar link da live");
        btCopyLink.setOnClickListener(v -> copyLiveLink());
        btCopyLink.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        linkRow.addView(btCopyLink);
        btShareLink = button("Compartilhar link");
        btShareLink.setOnClickListener(v -> shareLiveLink());
        btShareLink.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        linkRow.addView(btShareLink);
        liveCard.addView(linkRow);
        tvThumbnailWarning = label("", 15, Color.rgb(255, 200, 90));
        liveCard.addView(tvThumbnailWarning);
        tvYouTubeStatus = label("", 17, Color.rgb(140, 255, 170));
        liveCard.addView(tvYouTubeStatus);
        refreshLiveLink();
        refreshAccount();

        pageLive.addView(liveCard);

        LinearLayout manualCard = card();
        cardManual = manualCard;
        manualCard.addView(section("Chave manual do YouTube (alternativa)"));
        etKey = new EditText(this);
        etKey.setHint("Chave de transmissão (fica só neste aparelho)");
        etKey.setTextColor(Color.WHITE);
        etKey.setHintTextColor(Color.GRAY);
        etKey.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etKey.setText(prefs.getString("stream_key", ""));
        fieldStyle(etKey);
        manualCard.addView(etKey, matchWrap());
        // Chave manual é parte da conta/registro: fica na página
        // Conta, junto do login.
        pageConta.addView(manualCard);

        LinearLayout startCard = card();
        startCard.addView(section("Qualidade, áudio e entrar ao vivo"));
        startCard.addView(label("Qualidade da imagem da live:", 16,
                Color.WHITE));
        RadioGroup quality = new RadioGroup(this);
        quality.setOrientation(LinearLayout.HORIZONTAL);
        rbQuality720 = radio("720p");
        rbQuality1080 = radio("1080p");
        quality.addView(rbQuality720);
        quality.addView(rbQuality1080);
        boolean fullHd = "1080".equals(prefs.getString("live_quality",
                "720"));
        rbQuality1080.setChecked(fullHd);
        rbQuality720.setChecked(!fullHd);
        quality.setOnCheckedChangeListener((group, checkedId) ->
                prefs.edit().putString("live_quality", liveQuality())
                        .apply());
        startCard.addView(quality);
        startCard.addView(label("Quadros por segundo (fluidez):", 16,
                Color.WHITE));
        RadioGroup fpsGroup = new RadioGroup(this);
        fpsGroup.setOrientation(LinearLayout.HORIZONTAL);
        rbFps30 = radio("30 quadros");
        rbFps60 = radio("60 quadros");
        fpsGroup.addView(rbFps30);
        fpsGroup.addView(rbFps60);
        boolean fps60 = !"30".equals(prefs.getString("live_fps", "60"));
        rbFps60.setChecked(fps60);
        rbFps30.setChecked(!fps60);
        fpsGroup.setOnCheckedChangeListener((group, checkedId) ->
                prefs.edit().putString("live_fps", liveFps()).apply());
        startCard.addView(fpsGroup);
        startCard.addView(label("Jogo de tiro fica bem mais liso com "
                + "60 quadros — o recomendado é 720p com 60 quadros. "
                + "1080p deixa a imagem mais nítida, mas pede internet "
                + "de envio mais forte. Se a live travar ou engasgar, "
                + "baixe a qualidade ou os quadros. Se a internet "
                + "apertar no meio da live, o aplicativo baixa a "
                + "qualidade sozinho para não travar.",
                14, Color.rgb(255, 214, 90)));
        startCard.addView(label("Áudio da live:", 16, Color.WHITE));
        RadioGroup audio = new RadioGroup(this);
        audio.setOrientation(LinearLayout.HORIZONTAL);
        rbAudioMix = radio("Jogo + microfone");
        rbAudioMic = radio("Só microfone");
        rbAudioGame = radio("Só jogo");
        rbAudioExperimental = radio("Vozes (experimental)");
        audio.addView(rbAudioMix);
        audio.addView(rbAudioMic);
        audio.addView(rbAudioGame);
        audio.addView(rbAudioExperimental);
        String audioMode = prefs.getString("audio_mode", "mix");
        rbAudioMix.setChecked("mix".equals(audioMode));
        rbAudioMic.setChecked("microfone".equals(audioMode));
        rbAudioGame.setChecked("jogo".equals(audioMode));
        rbAudioExperimental.setChecked("experimental".equals(audioMode));
        startCard.addView(audio);
        startCard.addView(label("Voz dos amigos (ex.: ExfilZone): selecione "
                + "Vozes (experimental), use o Quest SEM fone e com o "
                + "volume bem alto, e fale com os amigos no jogo. O "
                + "microfone capta a voz deles pelos alto-falantes, com "
                + "ganho alto e sem cancelamento. Pode dar um pouco de "
                + "eco do som do jogo; se ecoar demais, volte para "
                + "Jogo + microfone.",
                14, Color.rgb(255, 214, 90)));

        btStart = button("▶  INICIAR LIVE");
        stylePrimary(btStart);
        btStart.setTextSize(26);
        btStart.setMinHeight(120);
        btStart.setOnClickListener(v -> requestCapture(REQ_CAPTURE_LIVE));
        startCard.addView(btStart);
        Button btStop = button("■  Encerrar live");
        btStop.setOnClickListener(v -> {
            Intent svc = new Intent(this, LiveService.class);
            svc.setAction("STOP");
            startService(svc);
            LivePresence.end();
            ChatReader.get().stop();
            ChatReader.get().clearHistory();
            chatLog.setLength(0);
            if (tvChatMessages != null) {
                tvChatMessages.setText("Ainda sem mensagens.");
            }
            finishLiveStats();
            ytLive.completeBroadcast();
            tvYouTubeStatus.setText("Live encerrada.");
            refreshLiveLink();
        });
        startCard.addView(btStop);

        tvStatus = label(LiveService.status, 21, Color.rgb(140, 255, 170));
        startCard.addView(tvStatus);
        tvViewers = label("", 19, Color.rgb(140, 220, 255));
        startCard.addView(tvViewers);
        tvLastStats = label(prefs.getString("last_live_stats", ""), 15,
                Color.LTGRAY);
        startCard.addView(tvLastStats);

        pageLive.addView(startCard);

        LinearLayout replayCard = card();
        replayCard.addView(section("Replay (gravação em segundo plano)"));
        replayCard.addView(label("Igual ao PS5/Xbox: comece a gravar, "
                + "jogue, e quando acontecer algo legal salve os "
                + "últimos 30 segundos, 1 minuto ou 3 minutos. O "
                + "vídeo fica primeiro na Galeria do aplicativo — "
                + "não vai direto para a galeria do Quest. Lá você "
                + "corta, escolhe o formato e só então manda para a "
                + "galeria do aparelho.", 14, Color.LTGRAY));
        tvBufferState = label("⚪ Parado — não está gravando.", 20,
                Color.rgb(255, 214, 90));
        tvBufferState.setTypeface(Typeface.DEFAULT_BOLD);
        replayCard.addView(tvBufferState);
        LinearLayout recordRow = new LinearLayout(this);
        recordRow.setOrientation(LinearLayout.HORIZONTAL);
        btBufferStart = button("●  Começar a gravar");
        btBufferStart.setOnClickListener(v -> {
            if (LiveService.bufferOn) {
                Toast.makeText(this, "Já está gravando o replay.",
                        Toast.LENGTH_LONG).show();
                return;
            }
            if (LiveService.streaming) {
                Intent svc = new Intent(this, LiveService.class);
                svc.setAction("BUFFER_START_LIVE");
                startService(svc);
                Toast.makeText(this, "Começou a gravar o replay "
                        + "junto com a live.", Toast.LENGTH_LONG).show();
                return;
            }
            requestCapture(REQ_CAPTURE_BUFFER);
        });
        LinearLayout.LayoutParams recordHalf = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        recordHalf.setMargins(0, 8, 8, 8);
        btBufferStart.setLayoutParams(recordHalf);
        recordRow.addView(btBufferStart);
        btBufferStop = button("■  Parar de gravar");
        btBufferStop.setOnClickListener(v -> {
            if (!LiveService.bufferOn) {
                Toast.makeText(this, "Não está gravando.",
                        Toast.LENGTH_LONG).show();
                return;
            }
            Intent svc = new Intent(this, LiveService.class);
            svc.setAction("BUFFER_STOP");
            startService(svc);
            Toast.makeText(this, "Gravação parada. O que gravou "
                    + "ficou guardado para salvar.", Toast.LENGTH_LONG).show();
        });
        LinearLayout.LayoutParams recordHalf2 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        recordHalf2.setMargins(8, 8, 0, 8);
        btBufferStop.setLayoutParams(recordHalf2);
        recordRow.addView(btBufferStop);
        replayCard.addView(recordRow);
        replayCard.addView(label("Qualidade da gravação:", 15,
                Color.LTGRAY));
        RadioGroup replayQualityGroup = new RadioGroup(this);
        replayQualityGroup.setOrientation(LinearLayout.HORIZONTAL);
        rbReplayQuality720 = radio("720p");
        rbReplayQuality1080 = radio("1080p");
        replayQualityGroup.addView(rbReplayQuality720);
        replayQualityGroup.addView(rbReplayQuality1080);
        boolean replayFullHd = "1080".equals(prefs.getString(
                "replay_quality", prefs.getString("live_quality", "720")));
        rbReplayQuality1080.setChecked(replayFullHd);
        rbReplayQuality720.setChecked(!replayFullHd);
        replayQualityGroup.setOnCheckedChangeListener((group, checkedId) ->
                prefs.edit().putString("replay_quality",
                        replayQuality()).apply());
        replayCard.addView(replayQualityGroup);
        replayCard.addView(label("Formato do vídeo salvo:", 15,
                Color.LTGRAY));
        RadioGroup replayFormat = new RadioGroup(this);
        replayFormat.setOrientation(LinearLayout.HORIZONTAL);
        rbReplayNormal = radio("Deitado");
        rbReplayStories = radio("Em pé");
        replayFormat.addView(rbReplayNormal);
        replayFormat.addView(rbReplayStories);
        boolean storiesFormat = "stories".equals(
                prefs.getString("replay_format", "normal"));
        rbReplayStories.setChecked(storiesFormat);
        rbReplayNormal.setChecked(!storiesFormat);
        replayFormat.setOnCheckedChangeListener((group, checkedId) ->
                applyReplayFormat(rbReplayStories.isChecked()));
        replayCard.addView(replayFormat);
        LinearLayout saveRow = new LinearLayout(this);
        saveRow.setOrientation(LinearLayout.HORIZONTAL);
        saveRow.addView(saveButton("Salvar 30s", 30));
        saveRow.addView(saveButton("Salvar 1 min", 60));
        saveRow.addView(saveButton("Salvar 3 min", 180));
        replayCard.addView(saveRow);
        Button btOpenGallery = button("🖼  Abrir a Galeria do aplicativo");
        btOpenGallery.setOnClickListener(v -> showPage(5));
        replayCard.addView(btOpenGallery);
        tvBuffer = label(LiveService.bufferStatus, 16,
                Color.rgb(160, 210, 255));
        replayCard.addView(tvBuffer);

        pageChat.addView(groupHeader("CHAT DA LIVE"));
        LinearLayout chatCard = card();
        cardChat = chatCard;
        chatCard.addView(section("Chat da live"));
        chatCard.addView(label("Como você quer receber as mensagens do chat? "
                + "Escolha só um: texto na tela ou voz lendo.", 15, Color.LTGRAY));
        RadioGroup chatMode = new RadioGroup(this);
        chatMode.setOrientation(LinearLayout.HORIZONTAL);
        rbChatText = radio("Texto na tela");
        rbChatVoice = radio("Voz lendo");
        chatMode.addView(rbChatText);
        chatMode.addView(rbChatVoice);
        boolean voiceMode = "voz".equals(prefs.getString("chat_mode",
                prefs.getBoolean("voice_on", false) ? "voz" : "texto"));
        rbChatVoice.setChecked(voiceMode);
        rbChatText.setChecked(!voiceMode);
        chatMode.setOnCheckedChangeListener(
                (group, checkedId) -> applyChatMode(true));
        chatCard.addView(chatMode);

        // Aviso na tela do JOGO (modo texto): o caminho principal e a
        // notificacao de sistema do Quest, que aparece por cima do
        // jogo. Aqui ficam o status das permissoes, os botoes guiados
        // e um teste que chega em 8 segundos (tempo de entrar no jogo).
        chatCard.addView(label("No modo texto, a mensagem chega como "
                + "notificação do sistema do Quest, por cima de onde "
                + "você estiver (jogo, YouTube, outro app), com nome + "
                + "mensagem, sem escurecer a tela. Para isso, permita "
                + "as notificações do chat.", 15, Color.LTGRAY));
        tvNoticeStatus = label("", 15, Color.rgb(255, 214, 90));
        chatCard.addView(tvNoticeStatus);
        btNoticePermission = button("🔔  Permitir notificações do chat");
        btNoticePermission.setOnClickListener(
                v -> requestNoticePermission(true));
        chatCard.addView(btNoticePermission);
        Button btTestNotice = button(
                "🎮  Testar notificação no jogo (chega em 8 segundos)");
        btTestNotice.setOnClickListener(v -> {
            ChatNoticeManager.get(this).init();
            if (!ChatNoticeManager.get(this).notificationsAllowed()) {
                Toast.makeText(this, "Primeiro permita as "
                        + "notificações do chat no botão acima.",
                        Toast.LENGTH_LONG).show();
                requestNoticePermission(true);
                return;
            }
            // Teste pelo MESMO caminho da live real (showNotice):
            // so a notificacao do Quest, sem escurecer nada.
            ChatNoticeManager.get(this).scheduleTestNotice(8);
            Toast.makeText(this, "Teste agendado: entre no jogo agora. "
                    + "Em 8 segundos a notificação de teste chega, "
                    + "sem escurecer a tela.",
                    Toast.LENGTH_LONG).show();
        });
        chatCard.addView(btTestNotice);

        voiceOptions = new LinearLayout(this);
        ((LinearLayout) voiceOptions).setOrientation(LinearLayout.VERTICAL);
        voiceOptions.addView(label("Escolha a voz:", 15, Color.LTGRAY));
        RadioGroup voiceGender = new RadioGroup(this);
        voiceGender.setOrientation(LinearLayout.HORIZONTAL);
        rbVoiceMale = radio("Masculina");
        rbVoiceFemale = radio("Feminina");
        voiceGender.addView(rbVoiceMale);
        voiceGender.addView(rbVoiceFemale);
        boolean female = "feminina".equals(prefs.getString("voice_gender", "feminina"));
        rbVoiceFemale.setChecked(female);
        rbVoiceMale.setChecked(!female);
        voiceGender.setOnCheckedChangeListener((group, checkedId) -> applyVoiceGender());
        voiceOptions.addView(voiceGender);
        voiceOptions.addView(label("Volume da voz do chat:", 15,
                Color.LTGRAY));
        RadioGroup voiceVolume = new RadioGroup(this);
        voiceVolume.setOrientation(LinearLayout.HORIZONTAL);
        rbVoiceVolLow = radio("Baixo");
        rbVoiceVolNormal = radio("Normal");
        rbVoiceVolHigh = radio("Bem alto");
        voiceVolume.addView(rbVoiceVolLow);
        voiceVolume.addView(rbVoiceVolNormal);
        voiceVolume.addView(rbVoiceVolHigh);
        String savedVolume = prefs.getString("voice_volume", "alto");
        rbVoiceVolLow.setChecked("baixo".equals(savedVolume));
        rbVoiceVolNormal.setChecked("normal".equals(savedVolume));
        rbVoiceVolHigh.setChecked(!"baixo".equals(savedVolume)
                && !"normal".equals(savedVolume));
        voiceVolume.setOnCheckedChangeListener((group, checkedId) ->
                applyVoiceVolume());
        voiceOptions.addView(voiceVolume);
        voiceOptions.addView(label("Voz própria do aplicativo, offline "
                + "(feminina e masculina em português). Na primeira vez "
                + "baixa cerca de 132 MB e guarda no Quest; depois fala "
                + "sem internet, mesmo sem motor de voz do sistema.",
                14, Color.LTGRAY));
        Button btDownloadVoice = button("⬇  Baixar as vozes (132 MB)");
        btDownloadVoice.setOnClickListener(v -> {
            applyVoiceGender();
            tvVoiceStatus.setText("Preparando o download das vozes...");
            VoiceReader.get(this).ensureVoices(message ->
                    runOnUiThread(() -> tvVoiceStatus.setText(message)));
        });
        voiceOptions.addView(btDownloadVoice);
        Button btTestVoice = button("Ouvir a voz escolhida");
        btTestVoice.setOnClickListener(v -> {
            applyVoiceGender();
            tvVoiceStatus.setText("Testando a voz...");
            VoiceReader.get(this).testVoice(message ->
                    runOnUiThread(() -> tvVoiceStatus.setText(message)));
        });
        voiceOptions.addView(btTestVoice);
        tvVoiceStatus = label("", 15, Color.rgb(255, 214, 90));
        voiceOptions.addView(tvVoiceStatus);
        chatCard.addView(voiceOptions);

        btChat = button("Conectar no chat da Twitch");
        btChat.setOnClickListener(v -> connectChat());
        chatCard.addView(btChat);

        // Ver chat dentro do app (nos dois modos, texto ou voz) e o
        // painel flutuante pequeno para deixar ao lado do jogo.
        LinearLayout chatButtons = new LinearLayout(this);
        chatButtons.setOrientation(LinearLayout.HORIZONTAL);
        btViewChat = button("👁  Esconder chat");
        btViewChat.setOnClickListener(v -> toggleChatPanel());
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        half.setMargins(0, 8, 8, 8);
        btViewChat.setLayoutParams(half);
        chatButtons.addView(btViewChat);
        Button btFloatingChat = button("💬  Chat flutuante");
        btFloatingChat.setOnClickListener(v -> openFloatingChat());
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        half2.setMargins(8, 8, 0, 8);
        btFloatingChat.setLayoutParams(half2);
        chatButtons.addView(btFloatingChat);
        chatCard.addView(chatButtons);

        tvChat = label("Chat: ainda não conectado. Na Twitch, toque no botão "
                + "acima; no YouTube com a conta logada, o chat conecta "
                + "sozinho quando a live começa.", 15,
                Color.rgb(255, 214, 90));
        chatCard.addView(tvChat);

        chatPanel = new LinearLayout(this);
        ((LinearLayout) chatPanel).setOrientation(LinearLayout.VERTICAL);
        ((LinearLayout) chatPanel).setPadding(24, 16, 24, 16);
        chatPanel.setBackground(rounded(Color.rgb(4, 8, 16),
                Color.rgb(35, 80, 140), 24, 2));
        TextView chatPanelTitle = label("Mensagens do chat (mais recentes "
                + "embaixo):", 15, Color.rgb(120, 225, 255));
        ((LinearLayout) chatPanel).addView(chatPanelTitle);
        tvChatMessages = label("Ainda sem mensagens. Quando alguém "
                + "escrever no chat da live, aparece aqui.", 18, Color.WHITE);
        tvChatMessages.setLineSpacing(6, 1.15f);
        chatScroll = new ScrollView(this);
        chatScroll.addView(tvChatMessages);
        ((LinearLayout) chatPanel).addView(chatScroll,
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, 430));
        chatCard.addView(chatPanel);

        pageChat.addView(chatCard);

        pageReplay.addView(groupHeader("REPLAY"));
        pageReplay.addView(replayCard);

        pageGallery.addView(groupHeader("GALERIA DO APLICATIVO"));
        LinearLayout galleryCard = card();
        galleryCard.addView(section("Vídeos salvos no aplicativo"));
        galleryCard.addView(label("Aqui ficam os replays que você "
                + "salvou. Toque em Cortar/configurar, escolha onde "
                + "começa e onde termina, o formato (deitado ou "
                + "em pé) e toque em salvar: aí sim o vídeo "
                + "vai para a galeria do Quest.", 14, Color.LTGRAY));
        tvGalleryStatus = label("", 16, Color.rgb(160, 210, 255));
        galleryCard.addView(tvGalleryStatus);
        galleryList = new LinearLayout(this);
        galleryList.setOrientation(LinearLayout.VERTICAL);
        galleryCard.addView(galleryList);
        pageGallery.addView(galleryCard);

        galleryEditor = card();
        galleryEditor.setVisibility(android.view.View.GONE);
        tvGalleryEditorTitle = section("Cortar vídeo");
        galleryEditor.addView(tvGalleryEditorTitle);
        galleryPreview = new VideoView(this);
        galleryEditor.addView(galleryPreview,
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, 420));
        LinearLayout previewRow = new LinearLayout(this);
        previewRow.setOrientation(LinearLayout.HORIZONTAL);
        Button btPreviewPlay = button("▶  Assistir");
        btPreviewPlay.setOnClickListener(v -> {
            if (gallerySelected == null) return;
            galleryPreview.seekTo(seekTrimStart.getProgress() * 1000);
            galleryPreview.start();
        });
        btPreviewPlay.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        previewRow.addView(btPreviewPlay);
        Button btPreviewPause = button("⏸  Pausar");
        btPreviewPause.setOnClickListener(v -> galleryPreview.pause());
        btPreviewPause.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        previewRow.addView(btPreviewPause);
        galleryEditor.addView(previewRow);
        tvTrimStart = label("Começa em: 0:00", 16, Color.WHITE);
        galleryEditor.addView(tvTrimStart);
        seekTrimStart = new SeekBar(this);
        seekTrimStart.setMinHeight(70);
        galleryEditor.addView(seekTrimStart);
        tvTrimEnd = label("Termina em: 0:00", 16, Color.WHITE);
        galleryEditor.addView(tvTrimEnd);
        seekTrimEnd = new SeekBar(this);
        seekTrimEnd.setMinHeight(70);
        galleryEditor.addView(seekTrimEnd);
        SeekBar.OnSeekBarChangeListener trimListener =
                new SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(SeekBar bar,
                                                  int progress,
                                                  boolean fromUser) {
                        updateTrimLabels();
                    }

                    @Override
                    public void onStartTrackingTouch(SeekBar bar) {
                    }

                    @Override
                    public void onStopTrackingTouch(SeekBar bar) {
                        galleryPreview.seekTo(bar.getProgress() * 1000);
                    }
                };
        seekTrimStart.setOnSeekBarChangeListener(trimListener);
        seekTrimEnd.setOnSeekBarChangeListener(trimListener);
        galleryEditor.addView(label("Formato:", 15, Color.LTGRAY));
        RadioGroup galleryFormat = new RadioGroup(this);
        galleryFormat.setOrientation(LinearLayout.HORIZONTAL);
        rbGalleryNormal = radio("Deitado");
        rbGalleryStories = radio("Em pé");
        galleryFormat.addView(rbGalleryNormal);
        galleryFormat.addView(rbGalleryStories);
        rbGalleryStories.setChecked(storiesFormat);
        rbGalleryNormal.setChecked(!storiesFormat);
        galleryFormat.setOnCheckedChangeListener((group, checkedId) ->
                applyReplayFormat(rbGalleryStories.isChecked()));
        galleryEditor.addView(galleryFormat);
        galleryEditor.addView(label("Qualidade do vídeo:", 15,
                Color.LTGRAY));
        RadioGroup galleryQualityGroup = new RadioGroup(this);
        galleryQualityGroup.setOrientation(LinearLayout.HORIZONTAL);
        rbGalleryQuality720 = radio("720p");
        rbGalleryQuality1080 = radio("1080p");
        galleryQualityGroup.addView(rbGalleryQuality720);
        galleryQualityGroup.addView(rbGalleryQuality1080);
        boolean galleryFullHd = "1080".equals(prefs.getString(
                "gallery_quality", prefs.getString("replay_quality",
                        prefs.getString("live_quality", "720"))));
        rbGalleryQuality1080.setChecked(galleryFullHd);
        rbGalleryQuality720.setChecked(!galleryFullHd);
        galleryQualityGroup.setOnCheckedChangeListener((group, checkedId) ->
                prefs.edit().putString("gallery_quality",
                        galleryQuality()).apply());
        galleryEditor.addView(galleryQualityGroup);
        btGalleryExport = button(
                "💾  Salvar corte e mandar para a galeria do Quest");
        stylePrimary(btGalleryExport);
        btGalleryExport.setOnClickListener(v -> exportGalleryVideo());
        galleryEditor.addView(btGalleryExport);
        Button btGalleryDelete = button("🗑  Apagar este vídeo do aplicativo");
        btGalleryDelete.setOnClickListener(v -> confirmDeleteGalleryVideo());
        galleryEditor.addView(btGalleryDelete);
        pageGallery.addView(galleryEditor);

        mainScroll = new ScrollView(this);
        mainScroll.addView(root);
        shell.addView(mainScroll, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        // Camada por cima de tudo para o aviso grande do chat (modo
        // texto): bem no alto, centralizado, longe da arma/mira, sem
        // capturar clique/foco dos botões.
        FrameLayout frame = new FrameLayout(this);
        frame.addView(shell, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        chatBanner = buildChatBanner();
        FrameLayout.LayoutParams bannerParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        bannerParams.setMargins(240, 40, 240, 0);
        frame.addView(chatBanner, bannerParams);

        // Tela de abertura: logo girando/brilhando por cerca de 2
        // segundos e depois entra na página principal. É só uma
        // camada visual por cima: passado o tempo, ela some de
        // qualquer jeito e nada trava (atualização e conta logada
        // seguem normais). Voltando do login direto, sem abertura.
        boolean fromDirectLogin = getIntent() != null
                && getIntent().getData() != null
                && (GoogleConfig.DIRECT_REDIRECT_SCHEME.equals(
                getIntent().getData().getScheme())
                || "obslivevr".equals(getIntent().getData().getScheme()));
        if (!fromDirectLogin) {
            LinearLayout splash = new LinearLayout(this);
            splash.setOrientation(LinearLayout.VERTICAL);
            splash.setGravity(Gravity.CENTER);
            GradientDrawable splashBg = new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{Color.rgb(2, 10, 30), Color.BLACK});
            splash.setBackground(splashBg);
            ImageView splashLogo = new ImageView(this);
            if (logoBitmap != null) splashLogo.setImageBitmap(logoBitmap);
            splashLogo.setAdjustViewBounds(true);
            splash.addView(splashLogo,
                    new LinearLayout.LayoutParams(520, 520));
            TextView splashName = label("OBS LIVE VR", 40, Color.WHITE);
            splashName.setTypeface(Typeface.DEFAULT_BOLD);
            splashName.setGravity(Gravity.CENTER);
            splash.addView(splashName);
            TextView splashSub = label("Carregando...", 18,
                    Color.rgb(140, 200, 255));
            splashSub.setGravity(Gravity.CENTER);
            splash.addView(splashSub);
            frame.addView(splash, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            splashLogo.setAlpha(0f);
            splashLogo.setScaleX(0.7f);
            splashLogo.setScaleY(0.7f);
            splashLogo.animate()
                    .alpha(1f).scaleX(1f).scaleY(1f).rotationY(360f)
                    .setDuration(1600).start();
            splashName.setAlpha(0f);
            splashName.animate().alpha(1f).setStartDelay(500)
                    .setDuration(800).start();
            handler.postDelayed(() -> {
                splash.animate().alpha(0f).setDuration(300)
                        .withEndAction(() -> frame.removeView(splash))
                        .start();
                // Rede de segurança: some de qualquer jeito.
                handler.postDelayed(() -> frame.removeView(splash), 600);
            }, 2000);
        }
        setContentView(frame);

        ChatReader.get().addListener(this);
        // Aviso global do chat (modo texto): notificacao de sistema
        // por cima de qualquer app, mesmo com
        // este app em segundo plano durante a live.
        ChatNoticeManager.get(this).init();
        ChatNoticeManager.get(this).setBannerFallback(bannerFallback);
        styleOptionGroup(new RadioButton[]{rbPrivacyPublic,
                rbPrivacyUnlisted, rbPrivacyPrivate},
                Color.rgb(12, 70, 160), Color.rgb(90, 180, 255));
        styleOptionGroup(new RadioButton[]{rbAudioMix, rbAudioMic,
                rbAudioGame, rbAudioExperimental}, Color.rgb(12, 70, 160),
                Color.rgb(90, 180, 255));
        styleOptionGroup(new RadioButton[]{rbChatText, rbChatVoice},
                Color.rgb(12, 70, 160), Color.rgb(90, 180, 255));
        styleOptionGroup(new RadioButton[]{rbVoiceMale, rbVoiceFemale},
                Color.rgb(12, 70, 160), Color.rgb(90, 180, 255));
        styleOptionGroup(new RadioButton[]{rbQuality720, rbQuality1080,
                rbFps30, rbFps60},
                Color.rgb(12, 70, 160), Color.rgb(90, 180, 255));
        styleOptionGroup(new RadioButton[]{rbVoiceVolLow,
                rbVoiceVolNormal, rbVoiceVolHigh},
                Color.rgb(12, 70, 160), Color.rgb(90, 180, 255));
        styleOptionGroup(new RadioButton[]{rbReplayNormal,
                rbReplayStories}, Color.rgb(12, 70, 160),
                Color.rgb(90, 180, 255));
        styleOptionGroup(new RadioButton[]{rbGalleryNormal,
                rbGalleryStories}, Color.rgb(12, 70, 160),
                Color.rgb(90, 180, 255));
        styleOptionGroup(new RadioButton[]{rbReplayQuality720,
                rbReplayQuality1080, rbGalleryQuality720,
                rbGalleryQuality1080}, Color.rgb(12, 70, 160),
                Color.rgb(90, 180, 255));
        refreshPlatform();
        applyChatMode();
        applyVoiceGender();
        refreshAccount();
        refreshStatus();
        showPage(0);
        // Se o app abriu pela volta do login direto (navegador ->
        // esquema personalizado), conclui a entrada agora.
        handleDirectLoginIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleDirectLoginIntent(intent);
    }

    private void handleDirectLoginIntent(Intent intent) {
        if (intent == null || intent.getData() == null) return;
        Uri data = intent.getData();
        if ("obslivevr".equals(data.getScheme())) {
            if (tvTwitchStatus != null) {
                tvTwitchStatus.setText("Voltou da Twitch, concluindo a entrada...");
            }
            twitchAuth.handleDirectRedirect(data, (ok, message) ->
                    runOnUiThread(() -> {
                        if (tvTwitchStatus != null) tvTwitchStatus.setText(message);
                        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                        if (ok && etChannel.getText().toString().trim().isEmpty()) {
                            etChannel.setText(twitchAuth.loginName());
                        }
                        refreshTwitchAccount();
                    }));
            return;
        }
        if (!GoogleConfig.DIRECT_REDIRECT_SCHEME.equals(data.getScheme())) {
            return;
        }
        tvAccount.setText("Voltou do Google, concluindo a entrada...");
        ytAuth.handleDirectRedirect(data, new YouTubeAuth.LoginCallback() {
            @Override
            public void onCode(String userCode, String verificationUrl) {
                // Login direto não mostra código.
            }

            @Override
            public void onLoggedIn(String channelName) {
                runOnUiThread(() -> {
                    refreshAccount();
                    Toast.makeText(MainActivity.this,
                            "Conta conectada"
                                    + (channelName.isEmpty() ? "."
                                    : ": " + channelName),
                            Toast.LENGTH_LONG).show();
                });
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> {
                    refreshAccount();
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle("Não deu para entrar")
                            .setMessage(message)
                            .setPositiveButton("Entendi", null)
                            .setNeutralButton("Entrar com código",
                                    (d, w) -> startYouTubeLogin())
                            .show();
                });
            }
        });
    }

    // ---------- login com a conta do YouTube ----------
    private void refreshAccount() {
        boolean logged = ytAuth.isLoggedIn();
        String name = ytAuth.channelName();
        tvAccount.setText(logged
                ? "Conta do YouTube conectada"
                + (name.isEmpty() ? "." : ": " + name)
                + " A live é criada sozinha, sem colar chave."
                : "Sem conta conectada: entre com o YouTube ou cole a chave "
                + "manual aqui embaixo.");
        btLogin.setText(logged
                ? "Entrar com outra conta do YouTube"
                : "Entrar com minha conta do YouTube");
        btLogout.setVisibility(logged
                ? android.view.View.VISIBLE : android.view.View.GONE);
        if (tvHomeAccount != null) {
            tvHomeAccount.setText(logged
                    ? "Conta do YouTube conectada"
                    + (name.isEmpty() ? "." : ": " + name)
                    : "Sem conta conectada. Entre com o YouTube para a "
                    + "live ser criada sozinha, sem colar chave.");
        }
        if (btHomeLogin != null) {
            btHomeLogin.setText(logged
                    ? "Entrar com outra conta do YouTube"
                    : "Entrar com minha conta do YouTube");
        }
        if (btHomeLogout != null) {
            btHomeLogout.setVisibility(logged
                    ? android.view.View.VISIBLE : android.view.View.GONE);
        }
    }

    // Sair da conta: confirma antes (para não sair sem querer com o
    // controle) e bloqueia durante a live, para não derrubar a
    // transmissão. Limpa só os tokens/conta salva; título, descrição,
    // capa e configurações de chat continuam como estão.
    private void confirmLogout() {
        if (!ytAuth.isLoggedIn()) return;
        if (LiveService.streaming || creatingBroadcast) {
            new AlertDialog.Builder(this)
                    .setTitle("Você está ao vivo")
                    .setMessage("Para sair da conta, encerre a live "
                            + "primeiro na página Fazer live. Assim a "
                            + "transmissão não cai sem aviso.")
                    .setPositiveButton("Entendi", null)
                    .show();
            return;
        }
        String name = ytAuth.channelName();
        new AlertDialog.Builder(this)
                .setTitle("Sair da conta?")
                .setMessage("Você vai desconectar"
                        + (name.isEmpty() ? " a conta do YouTube"
                                : " a conta " + name)
                        + " deste Quest. Para fazer live de novo, é só "
                        + "entrar outra vez. O nome, a descrição e a capa "
                        + "da live continuam salvos.")
                .setPositiveButton("Sim, sair", (d, w) -> {
                    ytAuth.logout();
                    refreshAccount();
                    Toast.makeText(this,
                            "Você saiu da conta do YouTube.",
                            Toast.LENGTH_LONG).show();
                })
                .setNegativeButton("Não", null)
                .show();
    }

    // Visual do botão Sair: vermelho escuro com borda vermelha,
    // diferente dos botões azuis de entrar, foco amarelo do controle.
    private void styleLogout(Button button) {
        button.setTextSize(20);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setMinHeight(96);
        button.setBackground(rounded(Color.rgb(70, 14, 24),
                Color.rgb(255, 90, 110), 24, 3));
        button.setOnFocusChangeListener((v, hasFocus) ->
                v.setBackground(rounded(Color.rgb(70, 14, 24),
                        hasFocus ? Color.rgb(255, 214, 90)
                                : Color.rgb(255, 90, 110),
                        24, hasFocus ? 6 : 3)));
    }

    private boolean twitchLoggedIn() {
        return twitchAuth != null && twitchAuth.isLoggedIn();
    }

    private void refreshTwitchAccount() {
        if (btTwitchLogin == null || tvTwitchStatus == null) return;
        if (twitchLoggedIn()) {
            btTwitchLogin.setText("Sair da conta da Twitch ("
                    + twitchAuth.displayName() + ")");
            tvTwitchStatus.setText("Conta da Twitch conectada: "
                    + twitchAuth.displayName()
                    + ". Na live, a chave entra automática.");
        } else {
            btTwitchLogin.setText("Entrar com a Twitch");
            tvTwitchStatus.setText(twitchAuth.hasClientId()
                    ? "Sem conta conectada. Toque para entrar, ou cole "
                    + "a chave manual abaixo."
                    : "Para o login direto funcionar, falta a "
                    + "configuração única do aplicativo da Twitch: "
                    + "cole o Client ID no campo abaixo (veja o passo "
                    + "a passo tocando em Entrar). A chave manual "
                    + "abaixo continua funcionando sem isso.");
        }
    }

    private void startTwitchLogin() {
        savePrefs();
        if (twitchLoggedIn()) {
            twitchAuth.signOut();
            refreshTwitchAccount();
            Toast.makeText(this, "Conta da Twitch desconectada.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (!twitchAuth.hasClientId()) {
            showTwitchSetupDialog();
            return;
        }
        tvTwitchStatus.setText("Abrindo a tela oficial da Twitch. "
                + "Digite seu login e senha lá, na página da Twitch.");
        try {
            startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse(twitchAuth.directLoginUrl())));
        } catch (Exception e) {
            tvTwitchStatus.setText("Não consegui abrir o navegador. "
                    + "Use a alternativa de entrar com código.");
        }
    }

    private void showTwitchSetupDialog() {
        new AlertDialog.Builder(this)
                .setTitle("Configuração única da Twitch")
                .setMessage("A Twitch exige registrar o aplicativo "
                        + "uma vez (grátis, 2 minutos):\n\n"
                        + "1. No celular ou computador, abra "
                        + "dev.twitch.tv e entre com sua conta.\n"
                        + "2. Toque em Your Console > Register "
                        + "Your Application.\n"
                        + "3. Nome: OBS Live VR. Categoria: "
                        + "Broadcasting Suite.\n"
                        + "4. Em OAuth Redirect URLs, coloque estas "
                        + "duas linhas:\n"
                        + "https://obs-live-vr-auth.domsshub.workers.dev/twitch-auth\n"
                        + "https://www.twitch.tv/activate\n"
                        + "5. Copie o Client ID que aparecer e cole "
                        + "no campo ID do aplicativo da Twitch aqui "
                        + "na página Conta.\n\n"
                        + "É só o ID público — nunca cole segredo "
                        + "(Client Secret) em lugar nenhum. Depois "
                        + "disso, toque em Entrar com a Twitch: abre "
                        + "a tela oficial dela para você digitar "
                        + "login e senha lá.")
                .setPositiveButton("Entendi", null)
                .show();
    }

    private void startTwitchCodeLogin() {
        savePrefs();
        if (twitchLoggedIn()) {
            twitchAuth.signOut();
            refreshTwitchAccount();
            Toast.makeText(this, "Conta da Twitch desconectada.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (!twitchAuth.hasClientId()) {
            showTwitchSetupDialog();
            return;
        }
        tvTwitchStatus.setText("Pedindo o código de login à Twitch...");
        twitchAuth.startLogin(
                (userCode, verificationUrl) -> runOnUiThread(() -> {
                    tvTwitchStatus.setText("Código da Twitch: "
                            + userCode + " — digite em "
                            + "twitch.tv/activate");
                    new AlertDialog.Builder(this)
                            .setTitle("Entrar na Twitch")
                            .setMessage("Código: " + userCode
                                    + "\n\nAbra twitch.tv/activate no "
                                    + "navegador do Quest ou no celular, "
                                    + "entre na sua conta e digite esse "
                                    + "código. O aplicativo percebe "
                                    + "sozinho quando você autorizar.")
                            .setPositiveButton("Abrir twitch.tv/activate",
                                    (d, w) -> openUrl(verificationUrl))
                            .setNegativeButton("Cancelar login",
                                    (d, w) -> twitchAuth.cancelLogin())
                            .show();
                }),
                (ok, message) -> runOnUiThread(() -> {
                    tvTwitchStatus.setText(message);
                    Toast.makeText(this, message, Toast.LENGTH_LONG)
                            .show();
                    if (ok && etChannel.getText().toString().trim()
                            .isEmpty()) {
                        etChannel.setText(twitchAuth.loginName());
                    }
                    refreshTwitchAccount();
                }));
    }

    private boolean useYouTubeAccount() {
        return cbYoutube.isChecked() && ytAuth.isLoggedIn();
    }

    private String privacy() {
        if (rbPrivacyPrivate.isChecked()) return "private";
        if (rbPrivacyUnlisted.isChecked()) return "unlisted";
        return "public";
    }

    private void onLoginClicked() {
        // Login direto: abre a tela de contas do Google no navegador
        // do Quest. A volta chega pelo esquema personalizado em
        // handleDirectLoginIntent. O código no celular continua no
        // botão de baixo, como alternativa.
        tvAccount.setText("Abrindo a tela de contas do Google aqui no "
                + "Quest. Escolha a conta do seu canal e aceite; você "
                + "volta para o aplicativo já conectado.");
        try {
            startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse(ytAuth.directLoginUrl())));
        } catch (Exception e) {
            refreshAccount();
            new AlertDialog.Builder(this)
                    .setTitle("Não deu para abrir a tela de contas")
                    .setMessage("Não consegui abrir o navegador do "
                            + "Quest para escolher a conta do Google. "
                            + "Você pode entrar pelo código no celular, "
                            + "que continua funcionando.")
                    .setPositiveButton("Entrar com código",
                            (d, w) -> startYouTubeLogin())
                    .setNegativeButton("Agora não", null)
                    .show();
        }
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, "Abra no navegador: " + url,
                    Toast.LENGTH_LONG).show();
        }
    }

    private void openPrivacyPolicy() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse(GoogleConfig.PRIVACY_URL)));
        } catch (Exception e) {
            Toast.makeText(this, "Política de privacidade: "
                    + GoogleConfig.PRIVACY_URL, Toast.LENGTH_LONG).show();
        }
    }

    private String appShareText() {
        return "Baixa o OBS Live VR, aplicativo para fazer live do Meta "
                + "Quest direto para o YouTube ou Twitch, sem computador:\n"
                + GoogleConfig.DOWNLOAD_URL
                + "\nInstala o APK no Quest, abre o aplicativo e toca em "
                + "\"Entrar com minha conta do YouTube\" e escolhe a "
                + "conta na tela do Google que abre no Quest.";
    }

    private void shareApp() {
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_SUBJECT, "OBS Live VR");
        intent.putExtra(Intent.EXTRA_TEXT, appShareText());
        startActivity(Intent.createChooser(intent,
                "Compartilhar o OBS Live VR"));
    }

    private void copyAppLink() {
        ClipboardManager clipboard =
                (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText(
                "OBS Live VR", appShareText()));
        Toast.makeText(this, "Link do aplicativo copiado.",
                Toast.LENGTH_LONG).show();
    }

    // Reserva escondida (segurar o botão de login): credencial própria
    // colada aqui, salva só neste aparelho. Normalmente não é preciso.
    private void showCredentialDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(48, 24, 48, 0);
        TextView text = label("Isto é só uma reserva avançada. "
                + "Normalmente você não precisa colar nada aqui: o login "
                + "funciona direto pelo servidor do aplicativo.\n\n"
                + "Se você criou sua própria credencial no Google Cloud "
                + "(tipo \"TVs e dispositivos de entrada limitada\"), cole "
                + "o ID e o segredo aqui embaixo. Eles ficam salvos só "
                + "neste Quest e passam a ser usados no lugar do servidor.",
                15, Color.WHITE);
        box.addView(text);
        EditText etClientId = new EditText(this);
        etClientId.setHint("ID do cliente (termina com .apps.googleusercontent.com)");
        etClientId.setText(ytAuth.clientId());
        box.addView(etClientId, matchWrap());
        EditText etClientSecret = new EditText(this);
        etClientSecret.setHint("Segredo do cliente");
        etClientSecret.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etClientSecret.setText(ytAuth.clientSecret());
        box.addView(etClientSecret, matchWrap());
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        new AlertDialog.Builder(this)
                .setTitle("Credencial manual (reserva)")
                .setView(scroll)
                .setPositiveButton("Salvar e entrar", (dialog, which) -> {
                    String id = etClientId.getText().toString().trim();
                    String secret = etClientSecret.getText().toString().trim();
                    if (id.isEmpty() || secret.isEmpty()) {
                        Toast.makeText(this, "Cole o ID e o segredo para "
                                + "continuar.", Toast.LENGTH_LONG).show();
                        return;
                    }
                    ytAuth.saveCredential(id, secret);
                    startYouTubeLogin();
                })
                .setNegativeButton("Agora não", null)
                .show();
    }

    private void startYouTubeLogin() {
        tvAccount.setText("Pedindo o código de login ao Google...");
        ytAuth.startLogin(new YouTubeAuth.LoginCallback() {
            private AlertDialog codeDialog;

            @Override
            public void onCode(String userCode, String verificationUrl) {
                runOnUiThread(() -> {
                    TextView text = label("No celular, abra " + verificationUrl
                            + " e digite este código:\n\n" + userCode
                            + "\n\nDepois escolha a conta do seu canal e "
                            + "aceite. Esta tela fecha sozinha quando der "
                            + "certo.", 20, Color.WHITE);
                    text.setPadding(48, 24, 48, 24);
                    codeDialog = new AlertDialog.Builder(MainActivity.this)
                            .setTitle("Entrar com o YouTube")
                            .setView(text)
                            .setNegativeButton("Cancelar", (d, w) ->
                                    ytAuth.cancelLogin())
                            .setCancelable(false)
                            .show();
                });
            }

            @Override
            public void onLoggedIn(String channelName) {
                runOnUiThread(() -> {
                    if (codeDialog != null) codeDialog.dismiss();
                    refreshAccount();
                    Toast.makeText(MainActivity.this,
                            "Conta conectada"
                                    + (channelName.isEmpty() ? "."
                                    : ": " + channelName),
                            Toast.LENGTH_LONG).show();
                });
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> {
                    if (codeDialog != null) codeDialog.dismiss();
                    refreshAccount();
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle("Não deu para entrar")
                            .setMessage(message)
                            .setPositiveButton("Entendi", null)
                            .show();
                });
            }
        });
    }


    // ---------- capa e link da live ----------
    private void pickThumbnail() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQ_PICK_IMAGE);
        } catch (Exception e) {
            Toast.makeText(this, "Não consegui abrir a galeria de imagens "
                    + "do Quest.", Toast.LENGTH_LONG).show();
        }
    }

    private void refreshThumbnailPreview() {
        if (ivThumbnail == null || tvThumbnail == null) return;
        if (thumbnailUri == null || thumbnailUri.isEmpty()) {
            ivThumbnail.setImageBitmap(null);
            ivThumbnail.setVisibility(android.view.View.GONE);
            tvThumbnail.setText("Capa automática: como você não escolheu "
                    + "imagem, o app tira um print da tela do jogo logo "
                    + "depois que a live começar e usa como capa. Se "
                    + "preferir, escolha uma imagem aqui.");
            return;
        }
        try {
            Bitmap bitmap = decodeSampled(Uri.parse(thumbnailUri), 1024);
            if (bitmap == null) throw new Exception("imagem vazia");
            ivThumbnail.setImageBitmap(bitmap);
            ivThumbnail.setVisibility(android.view.View.VISIBLE);
            tvThumbnail.setText("Capa escolhida por você (imagem acima). "
                    + "Ela fica salva para a próxima live. Para voltar à "
                    + "capa automática do jogo, toque em Remover imagem.");
        } catch (Exception e) {
            ivThumbnail.setImageBitmap(null);
            ivThumbnail.setVisibility(android.view.View.GONE);
            tvThumbnail.setText("Não consegui abrir a imagem salva. "
                    + "Escolha a imagem de novo.");
        }
    }

    private Bitmap decodeSampled(Uri uri, int maxSize) throws Exception {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(in, null, bounds);
        }
        int sample = 1;
        while (bounds.outWidth / sample > maxSize
                || bounds.outHeight / sample > maxSize) {
            sample *= 2;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
            return BitmapFactory.decodeStream(in, null, options);
        }
    }

    private void refreshLiveLink() {
        if (tvLiveLink == null) return;
        String url = ytLive.liveUrl();
        boolean has = !url.isEmpty();
        tvLiveLink.setText(has
                ? "Link da sua live: " + url
                : "O link da live aparece aqui quando ela começar.");
        if (btCopyLink != null) btCopyLink.setEnabled(has);
        if (btShareLink != null) btShareLink.setEnabled(has);
    }

    private void copyLiveLink() {
        String url = ytLive.liveUrl();
        if (url.isEmpty()) return;
        ClipboardManager clipboard =
                (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText("Link da live", url));
        Toast.makeText(this, "Link da live copiado: " + url,
                Toast.LENGTH_LONG).show();
    }

    private void shareLiveLink() {
        String url = ytLive.liveUrl();
        if (url.isEmpty()) return;
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_TEXT, url);
        startActivity(Intent.createChooser(intent, "Compartilhar link da live"));
    }

    // Formato escolhido vale para o replay e para o corte da
    // Galeria (mesma preferência, os dois lugares sincronizados).
    private void applyReplayFormat(boolean stories) {
        prefs.edit().putString("replay_format",
                stories ? "stories" : "normal").apply();
        if (rbReplayStories != null
                && rbReplayStories.isChecked() != stories) {
            rbReplayStories.setChecked(stories);
            rbReplayNormal.setChecked(!stories);
        }
        if (rbGalleryStories != null
                && rbGalleryStories.isChecked() != stories) {
            rbGalleryStories.setChecked(stories);
            rbGalleryNormal.setChecked(!stories);
        }
    }

    private void refreshGallery() {
        if (galleryList == null) return;
        galleryList.removeAllViews();
        java.util.List<File> videos = VideoLibrary.listVideos(this);
        if (videos.isEmpty()) {
            galleryList.addView(label("Nenhum vídeo ainda. Na aba "
                    + "Replay, comece a gravar, jogue e salve os "
                    + "últimos 30s, 1 min ou 3 min — o vídeo aparece "
                    + "aqui.", 16, Color.LTGRAY));
            return;
        }
        for (File video : videos) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(16, 14, 16, 14);
            row.setBackground(rounded(Color.rgb(4, 10, 20),
                    Color.rgb(35, 80, 140), 24, 2));
            LinearLayout.LayoutParams rowParams =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            rowParams.setMargins(0, 8, 0, 8);
            row.setLayoutParams(rowParams);
            ImageView thumb = new ImageView(this);
            Bitmap frame = VideoLibrary.thumbnail(video);
            if (frame != null) thumb.setImageBitmap(frame);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            row.addView(thumb, new LinearLayout.LayoutParams(300, 170));
            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            info.setPadding(24, 0, 0, 0);
            TextView name = label(video.getName(), 17, Color.WHITE);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            info.addView(name);
            long duration = VideoLibrary.durationMs(video);
            info.addView(label("Duração: "
                    + (duration > 0
                    ? VideoLibrary.formatDuration(duration)
                    : "não deu para ler")
                    + "  •  " + VideoLibrary.formatSize(video.length())
                    + "  •  " + new java.text.SimpleDateFormat(
                    "dd/MM HH:mm", Locale.getDefault()).format(
                    new java.util.Date(video.lastModified())),
                    15, Color.LTGRAY));
            Button btOpen = button("✂  Cortar / configurar");
            btOpen.setOnClickListener(v -> openGalleryEditor(video));
            info.addView(btOpen);
            row.addView(info, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            galleryList.addView(row);
        }
    }

    private void openGalleryEditor(File video) {
        gallerySelected = video;
        gallerySelectedDurationMs = VideoLibrary.durationMs(video);
        int durationSec = (int) Math.max(1,
                gallerySelectedDurationMs / 1000);
        tvGalleryEditorTitle.setText("Cortar: " + video.getName());
        seekTrimStart.setMax(durationSec);
        seekTrimEnd.setMax(durationSec);
        seekTrimStart.setProgress(0);
        seekTrimEnd.setProgress(durationSec);
        updateTrimLabels();
        galleryPreview.setVideoPath(video.getAbsolutePath());
        galleryPreview.seekTo(0);
        galleryEditor.setVisibility(android.view.View.VISIBLE);
        tvGalleryStatus.setText("Vídeo aberto abaixo: arraste onde "
                + "começa e onde termina, escolha o formato e salve.");
        if (mainScroll != null) {
            mainScroll.post(() -> mainScroll.smoothScrollTo(0,
                    galleryEditor.getTop()));
        }
    }

    private void updateTrimLabels() {
        if (tvTrimStart == null || seekTrimStart == null) return;
        int start = seekTrimStart.getProgress();
        int end = seekTrimEnd.getProgress();
        tvTrimStart.setText("Começa em: "
                + VideoLibrary.formatDuration(start * 1000L));
        tvTrimEnd.setText("Termina em: "
                + VideoLibrary.formatDuration(end * 1000L)
                + "  (corte de "
                + VideoLibrary.formatDuration(
                Math.max(0, end - start) * 1000L) + ")");
    }

    // Salvar o corte: gera o vídeo cortado/no formato escolhido,
    // guarda na Galeria do app e manda para a galeria do Quest,
    // conferindo. Se qualquer passo falhar, avisa com o motivo e
    // o original continua guardado aqui.
    private void exportGalleryVideo() {
        if (galleryBusy) {
            Toast.makeText(this, "Já estou processando um vídeo. "
                    + "Espere terminar.", Toast.LENGTH_LONG).show();
            return;
        }
        if (gallerySelected == null || !gallerySelected.exists()) {
            tvGalleryStatus.setText("⚠️ Abra um vídeo da lista primeiro.");
            return;
        }
        int startSec = seekTrimStart.getProgress();
        int endSec = seekTrimEnd.getProgress();
        if (endSec <= startSec) {
            tvGalleryStatus.setText("⚠️ O fim precisa ser depois do "
                    + "começo. Arraste as barrinhas e tente de novo.");
            Toast.makeText(this, "O fim precisa ser depois do começo.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        boolean stories = rbGalleryStories.isChecked();
        boolean wholeVideo = startSec == 0
                && endSec * 1000L >= gallerySelectedDurationMs - 1000;
        galleryBusy = true;
        btGalleryExport.setEnabled(false);
        galleryPreview.pause();
        if (false && wholeVideo && !stories) {
            tvGalleryStatus.setText("⏳ Mandando o vídeo inteiro para "
                    + "a galeria do Quest...");
            File source = gallerySelected;
            new Thread(() -> {
                try {
                    VideoLibrary.exportToQuestGallery(this, source);
                    runOnUiThread(() -> {
                        galleryBusy = false;
                        btGalleryExport.setEnabled(true);
                        tvGalleryStatus.setText("✅ Pronto! O vídeo foi "
                                + "para a galeria do Quest (pasta OBS "
                                + "Live VR) e continua guardado aqui "
                                + "também.");
                        Toast.makeText(this, "Vídeo salvo na galeria "
                                + "do Quest.", Toast.LENGTH_LONG).show();
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        galleryBusy = false;
                        btGalleryExport.setEnabled(true);
                        tvGalleryStatus.setText("⚠️ Não consegui mandar "
                                + "para a galeria do Quest: "
                                + e.getMessage()
                                + " O vídeo continua guardado aqui.");
                        Toast.makeText(this, "Não consegui mandar para "
                                + "a galeria do Quest. Veja o aviso na "
                                + "tela.", Toast.LENGTH_LONG).show();
                    });
                }
            }).start();
            return;
        }
        String base = gallerySelected.getName().replace(".mp4", "");
        String stamp = new java.text.SimpleDateFormat("HHmmss",
                Locale.getDefault()).format(new java.util.Date());
        File out = new File(VideoLibrary.galleryDir(this),
                base + "-corte" + stamp
                        + (stories ? "-stories" : "") + ".mp4");
        tvGalleryStatus.setText("⏳ Cortando"
                + (stories ? " e convertendo para em pé" : "")
                + "... pode demorar um pouco, não feche o aplicativo.");
        VideoLibrary.trimConvert(this, gallerySelected,
                startSec * 1000L, endSec * 1000L, stories,
                galleryQuality(), out,
                new VideoLibrary.Callback() {
                    @Override
                    public void onDone(File file, String message) {
                        tvGalleryStatus.setText("⏳ " + message
                                + " Mandando para a galeria do Quest...");
                        new Thread(() -> {
                            try {
                                VideoLibrary.exportToQuestGallery(
                                        MainActivity.this, file);
                                runOnUiThread(() -> {
                                    galleryBusy = false;
                                    btGalleryExport.setEnabled(true);
                                    tvGalleryStatus.setText("✅ Pronto! "
                                            + message
                                            + " Foi para a galeria do "
                                            + "Quest (pasta OBS Live VR) "
                                            + "e o corte ficou guardado "
                                            + "aqui também.");
                                    Toast.makeText(MainActivity.this,
                                            "Corte salvo na galeria do Quest.",
                                            Toast.LENGTH_LONG).show();
                                    refreshGallery();
                                });
                            } catch (Exception e) {
                                runOnUiThread(() -> {
                                    galleryBusy = false;
                                    btGalleryExport.setEnabled(true);
                                    tvGalleryStatus.setText("⚠️ O corte "
                                            + "ficou pronto e guardado "
                                            + "aqui, mas não consegui "
                                            + "mandar para a galeria do "
                                            + "Quest: " + e.getMessage());
                                    refreshGallery();
                                });
                            }
                        }).start();
                    }

                    @Override
                    public void onError(String message) {
                        galleryBusy = false;
                        btGalleryExport.setEnabled(true);
                        tvGalleryStatus.setText("⚠️ " + message
                                + " O vídeo original continua guardado "
                                + "aqui, sem alteração.");
                        Toast.makeText(MainActivity.this, message,
                                Toast.LENGTH_LONG).show();
                    }
                });
    }

    private void confirmDeleteGalleryVideo() {
        if (gallerySelected == null) return;
        File video = gallerySelected;
        new AlertDialog.Builder(this)
                .setTitle("Apagar do aplicativo?")
                .setMessage("Apagar " + video.getName()
                        + " da Galeria do aplicativo? Se ele já foi "
                        + "para a galeria do Quest, lá ele continua.")
                .setPositiveButton("Apagar", (dialog, which) -> {
                    galleryPreview.stopPlayback();
                    if (video.delete()) {
                        gallerySelected = null;
                        galleryEditor.setVisibility(
                                android.view.View.GONE);
                        tvGalleryStatus.setText("Vídeo apagado do "
                                + "aplicativo.");
                        refreshGallery();
                    } else {
                        tvGalleryStatus.setText("⚠️ Não consegui apagar "
                                + "o vídeo.");
                    }
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private Button saveButton(String text, int seconds) {
        Button button = button(text);
        button.setOnClickListener(v -> {
            Intent svc = new Intent(this, LiveService.class);
            svc.setAction("SAVE_REPLAY");
            svc.putExtra("seconds", seconds);
            svc.putExtra("stories", rbReplayStories != null
                    && rbReplayStories.isChecked());
            startService(svc);
            Toast.makeText(this, "Salvando o replay de " + seconds
                    + " segundos na Galeria do aplicativo...",
                    Toast.LENGTH_LONG).show();
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        button.setLayoutParams(params);
        return button;
    }

    // Chat exclusivo: ou texto na tela, ou voz lendo. Nunca os dois.
    private boolean chatVoiceMode() {
        return rbChatVoice != null && rbChatVoice.isChecked();
    }

    private void applyChatMode() {
        applyChatMode(false);
    }

    private void applyChatMode(boolean fromUser) {
        boolean voice = chatVoiceMode();
        prefs.edit().putString("chat_mode", voice ? "voz" : "texto")
                .putBoolean("voice_on", voice).apply();
        VoiceReader.get(this).setEnabled(voice);
        if (voiceOptions != null) {
            // Sempre visível: a escolha masculina/feminina precisa estar
            // na tela, mesmo antes de selecionar o modo voz.
            voiceOptions.setVisibility(android.view.View.VISIBLE);
        }
        if (tvChat != null && !ChatReader.get().isRunning()
                && chatLog.length() == 0) {
            tvChat.setText(voice
                    ? "Chat por voz: as mensagens serão lidas em voz alta "
                    + "(sem aviso de texto). O painel Ver chat abaixo "
                    + "mostra as mensagens quando você abrir. Escolha "
                    + "masculina ou feminina e toque em Ouvir a voz "
                    + "escolhida."
                    : "Chat por texto: cada mensagem nova chega como "
                    + "notificação do Quest por cima de onde você "
                    + "estiver (jogo, YouTube, outro app), com nome + "
                    + "mensagem, sem voz e sem escurecer a tela. "
                    + "Também fica no painel Ver chat abaixo.");
        }
        if (voice && !VoiceReader.get(this).offlineInstalled()
                && tvVoiceStatus != null) {
            // Ativou o modo voz: baixa as vozes proprias uma vez, com
            // progresso na tela (o Quest pode nao ter voz do sistema).
            VoiceReader.get(this).ensureVoices(message ->
                    runOnUiThread(() -> tvVoiceStatus.setText(message)));
        }
        if (!voice) {
            ChatNoticeManager.get(this).init();
            refreshNoticeStatus();
            if (fromUser) maybePromptNoticePermission();
        }
    }

    // Ao escolher "Texto na tela", explica uma vez (em portugues
    // simples) que o aviso chega onde ele estiver como notificacao
    // do Quest, sem escurecer a tela, e pede a permissao de
    // notificacao. Negar nao trava nada.
    private void maybePromptNoticePermission() {
        if (ChatNoticeManager.get(this).notificationsAllowed()) return;
        if (prefs.getBoolean("asked_system_notice_permission", false)) {
            return;
        }
        prefs.edit().putBoolean("asked_system_notice_permission", true)
                .apply();
        new AlertDialog.Builder(this)
                .setTitle("Aviso do chat onde você estiver")
                .setMessage("No modo texto, a mensagem do chat chega "
                        + "como notificação do Quest por cima do jogo, "
                        + "do YouTube ou de outro aplicativo, com nome "
                        + "+ mensagem e sem escurecer a tela.\n\n"
                        + "Para isso, permita as notificações do chat.")
                .setPositiveButton("Permitir agora",
                        (dialog, which) -> requestNoticePermission(true))
                .setNegativeButton("Agora não", null)
                .show();
    }

    private void requestNoticePermission(boolean fromButton) {
        ChatNoticeManager.get(this).init();
        if (ChatNoticeManager.get(this).notificationsAllowed()) {
            Toast.makeText(this, "Notificações do chat já permitidas.",
                    Toast.LENGTH_LONG).show();
            refreshNoticeStatus();
            return;
        }
        if (!askedNotifications
                || shouldShowRequestPermissionRationale(
                        Manifest.permission.POST_NOTIFICATIONS)) {
            askedNotifications = true;
            requestPermissions(new String[]{
                    Manifest.permission.POST_NOTIFICATIONS},
                    REQ_NOTIFICATIONS);
        } else if (fromButton) {
            // Ja negou antes: abre a tela de notificacoes do app.
            try {
                Intent intent = new Intent(
                        Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                intent.putExtra(Settings.EXTRA_APP_PACKAGE,
                        getPackageName());
                startActivity(intent);
                Toast.makeText(this, "Ative as notificações do "
                        + "OBS Live VR nesta tela e volte.",
                        Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                Toast.makeText(this, "Não consegui abrir a tela de "
                        + "notificações neste aparelho.",
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    private void refreshNoticeStatus() {
        if (tvNoticeStatus == null) return;
        ChatNoticeManager manager = ChatNoticeManager.get(this);
        boolean notices = manager.notificationsAllowed();
        tvNoticeStatus.setText((notices
                ? "✓ Notificações permitidas: o aviso chega onde você "
                        + "estiver, sem escurecer a tela."
                : "✕ Notificações ainda não permitidas: toque no botão "
                        + "de notificações abaixo para o aviso chegar "
                        + "dentro do jogo/outro app.")
                );
        if (btNoticePermission != null) {
            btNoticePermission.setText(notices
                    ? "🔔  Notificações do chat permitidas ✓"
                    : "🔔  Permitir notificações do chat");
        }
    }

    private void toggleChatPanel() {
        chatPanelVisible = !chatPanelVisible;
        if (chatPanel != null) {
            chatPanel.setVisibility(chatPanelVisible
                    ? android.view.View.VISIBLE : android.view.View.GONE);
        }
        if (btViewChat != null) {
            btViewChat.setText(chatPanelVisible
                    ? "👁  Esconder chat" : "👁  Ver chat");
        }
        if (chatPanelVisible) scrollChatToBottom();
    }

    // Painel pequeno em janela separada do Horizon OS, para posicionar
    // ao lado do jogo. Só mostra mensagens: não captura os controles.
    private void openFloatingChat() {
        Intent intent = new Intent(this, ChatActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_MULTIPLE_TASK
                | Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT);
        try {
            startActivity(intent);
            Toast.makeText(this, "Chat flutuante aberto: arraste o "
                    + "painel para o canto da visão e ajuste o tamanho "
                    + "com os controles do Quest.", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "Não consegui abrir o chat flutuante "
                    + "neste aparelho. Use o painel Ver chat aqui dentro "
                    + "do app.", Toast.LENGTH_LONG).show();
        }
    }

    private void scrollChatToBottom() {
        if (chatScroll == null) return;
        chatScroll.post(() -> chatScroll.fullScroll(ScrollView.FOCUS_DOWN));
    }

    // Volume da voz do chat: padrão bem alto (pedido do Pedro),
    // guardado no aparelho. A voz offline lê a preferência ao
    // falar, então vale também para o botão de ouvir a voz.
    private void applyVoiceVolume() {
        String volume = rbVoiceVolLow != null && rbVoiceVolLow.isChecked()
                ? "baixo"
                : rbVoiceVolNormal != null && rbVoiceVolNormal.isChecked()
                ? "normal" : "alto";
        prefs.edit().putString("voice_volume", volume).apply();
    }

    private String replayQuality() {
        return rbReplayQuality1080 != null
                && rbReplayQuality1080.isChecked() ? "1080" : "720";
    }

    private String galleryQuality() {
        return rbGalleryQuality1080 != null
                && rbGalleryQuality1080.isChecked() ? "1080" : "720";
    }

    private String liveQuality() {
        return rbQuality1080 != null && rbQuality1080.isChecked()
                ? "1080" : "720";
    }

    private String liveFps() {
        return rbFps30 != null && rbFps30.isChecked() ? "30" : "60";
    }

    private void applyVoiceGender() {
        String gender = rbVoiceMale != null && rbVoiceMale.isChecked()
                ? "masculina" : "feminina";
        prefs.edit().putString("voice_gender", gender).apply();
        VoiceReader.get(this).setGender(gender);
    }

    private void connectChat() {
        String channel = etChannel.getText().toString().trim();
        if (channel.isEmpty()) {
            Toast.makeText(this, "Escreva o nome do seu canal na Twitch primeiro.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        prefs.edit().putString("twitch_channel", channel).apply();
        applyChatMode();
        applyVoiceGender();
        ChatReader.get().startTwitch(channel);
    }

    private void savePrefs() {
        prefs.edit()
                .putBoolean("youtube", cbYoutube.isChecked())
                .putBoolean("plat_youtube", cbYoutube.isChecked())
                .putBoolean("plat_twitch", cbTwitch.isChecked())
                .putBoolean("plat_tiktok", cbTiktok.isChecked())
                .putBoolean("plat_kick", cbKick.isChecked())
                .putString("kick_server", etKickServer.getText().toString().trim())
                .putString("kick_key", etKickKey.getText().toString().trim())
                .putString("kick_user", etKickUser.getText().toString().trim())
                .putString("tiktok_server",
                        etTiktokServer.getText().toString().trim())
                .putString("tiktok_key",
                        etTiktokKey.getText().toString().trim())
                .putString("tiktok_user",
                        etTiktokUser.getText().toString().trim())
                .putString("stream_key", etKey.getText().toString().trim())
                .putString("twitch_key",
                        etTwitchKey.getText().toString().trim())
                .putString("twitch_channel", etChannel.getText().toString().trim())
                .putString("twitch_client_id",
                        etTwitchClientId == null ? ""
                                : etTwitchClientId.getText().toString()
                                .trim())
                .putString("live_title", etTitle.getText().toString().trim())
                .putString("live_description",
                        etDescription.getText().toString().trim())
                .putString("live_thumbnail_uri", thumbnailUri)
                .putString("live_privacy", privacy())
                .putString("audio_mode", audioMode())
                .putString("live_quality", liveQuality())
                .putString("live_fps", liveFps())
                .apply();
        applyVoiceVolume();
    }

    private String audioMode() {
        if (rbAudioExperimental.isChecked()) return "experimental";
        if (rbAudioMic.isChecked()) return "microfone";
        if (rbAudioGame.isChecked()) return "jogo";
        return "mix";
    }

    // ----- Espectadores, alertas e estatisticas da live -----

    private void startLiveStats() {
        statsActive = true;
        statsStartedAt = System.currentTimeMillis();
        statsPeakViewers = 0;
        statsBaselineSubs = -1;
        statsLastSubs = -1;
        statsBaselineFollowers = -1;
        statsLastFollowers = -1;
        statsKnownFollowers.clear();
        statsFirstPoll = true;
        if (tvViewers != null) {
            tvViewers.setText("👁  Espectadores: contando...");
        }
        statsHandler.removeCallbacks(statsPoll);
        statsHandler.postDelayed(statsPoll, 15000);
    }

    private final Runnable statsPoll = new Runnable() {
        @Override
        public void run() {
            if (!statsActive) return;
            new Thread(() -> pollLiveStats(), "live-stats").start();
            statsHandler.postDelayed(this, 45000);
        }
    };

    // Pergunta as plataformas quantas pessoas assistem e se entrou
    // inscrito/seguidor novo. A cada 45 segundos, para nao estourar
    // cota nenhuma. So numero de verdade, medido na API.
    private void pollLiveStats() {
        int totalViewers = 0;
        boolean anyViewers = false;
        StringBuilder detail = new StringBuilder();
        try {
            if (cbYoutube.isChecked() && ytAuth.isLoggedIn()
                    && ytLive.currentBroadcastId() != null
                    && !ytLive.currentBroadcastId().isEmpty()) {
                String token = ytAuth.accessTokenBlocking();
                org.json.JSONObject video = YouTubeAuth.getJson(
                        "https://www.googleapis.com/youtube/v3/videos"
                                + "?part=liveStreamingDetails&id="
                                + ytLive.currentBroadcastId(), token);
                org.json.JSONArray items = video.optJSONArray("items");
                if (items != null && items.length() > 0) {
                    org.json.JSONObject details = items.optJSONObject(0)
                            .optJSONObject("liveStreamingDetails");
                    String concurrent = details == null ? ""
                            : details.optString("concurrentViewers", "");
                    if (!concurrent.isEmpty()) {
                        int viewers = Integer.parseInt(concurrent);
                        totalViewers += viewers;
                        anyViewers = true;
                        detail.append("YouTube ").append(viewers);
                    }
                }
                org.json.JSONObject channel = YouTubeAuth.getJson(
                        "https://www.googleapis.com/youtube/v3/channels"
                                + "?part=statistics&mine=true", token);
                org.json.JSONArray channels = channel.optJSONArray("items");
                if (channels != null && channels.length() > 0) {
                    org.json.JSONObject statistics = channels
                            .optJSONObject(0).optJSONObject("statistics");
                    String subs = statistics == null ? ""
                            : statistics.optString("subscriberCount", "");
                    if (!subs.isEmpty()) {
                        onSubscriberCount(Integer.parseInt(subs));
                    }
                }
            }
        } catch (Exception ignored) {
        }
        try {
            if (cbTwitch.isChecked() && twitchLoggedIn()) {
                String token = twitchAuth.accessTokenBlocking();
                org.json.JSONObject stream = twitchAuth.helixGet(
                        "/streams?user_id=" + twitchAuth.userId(), token);
                org.json.JSONArray data = stream == null ? null
                        : stream.optJSONArray("data");
                if (data != null && data.length() > 0) {
                    int viewers = data.optJSONObject(0)
                            .optInt("viewer_count", 0);
                    totalViewers += viewers;
                    anyViewers = true;
                    if (detail.length() > 0) detail.append("  •  ");
                    detail.append("Twitch ").append(viewers);
                }
                org.json.JSONObject followers = twitchAuth.helixGet(
                        "/channels/followers?broadcaster_id="
                                + twitchAuth.userId() + "&first=20", token);
                if (followers != null && followers.has("total")) {
                    onFollowerList(followers);
                }
            }
        } catch (Exception ignored) {
        }
        final int total = totalViewers;
        final boolean known = anyViewers;
        final String detailText = detail.toString();
        statsFirstPoll = false;
        runOnUiThread(() -> {
            if (!statsActive || tvViewers == null) return;
            if (known) {
                if (total > statsPeakViewers) statsPeakViewers = total;
                tvViewers.setText("👁  " + total
                        + (total == 1 ? " pessoa assistindo" : " pessoas assistindo")
                        + (detailText.isEmpty() ? ""
                        : "  (" + detailText + ")"));
            } else {
                tvViewers.setText("👁  Espectadores: a plataforma ainda "
                        + "nao liberou o numero (live comecando ou sem "
                        + "login da conta).");
            }
        });
    }

    // O YouTube nao diz QUEM se inscreveu na hora; o alerta avisa
    // que o numero subiu, sem inventar nome.
    private void onSubscriberCount(int subs) {
        if (statsBaselineSubs < 0) {
            statsBaselineSubs = subs;
            statsLastSubs = subs;
            return;
        }
        if (subs > statsLastSubs && !statsFirstPoll) {
            int gained = subs - statsLastSubs;
            ChatReader.get().emitAlert("Novo inscrito",
                    gained == 1
                            ? "Seu canal ganhou um inscrito novo! Total: "
                            + subs
                            : "Seu canal ganhou " + gained
                            + " inscritos novos! Total: " + subs,
                    "youtube");
        }
        statsLastSubs = subs;
    }

    private void onFollowerList(org.json.JSONObject followers) {
        int total = followers.optInt("total", -1);
        org.json.JSONArray data = followers.optJSONArray("data");
        if (statsBaselineFollowers < 0) {
            statsBaselineFollowers = total;
            statsLastFollowers = total;
            if (data != null) {
                for (int i = 0; i < data.length(); i++) {
                    statsKnownFollowers.add(data.optJSONObject(i)
                            .optString("user_id"));
                }
            }
            return;
        }
        if (data != null && !statsFirstPoll) {
            for (int i = 0; i < data.length(); i++) {
                org.json.JSONObject follower = data.optJSONObject(i);
                String id = follower.optString("user_id");
                if (!id.isEmpty() && !statsKnownFollowers.contains(id)) {
                    statsKnownFollowers.add(id);
                    String name = follower.optString("user_name",
                            follower.optString("user_login", "Alguem"));
                    ChatReader.get().emitAlert("Novo seguidor: " + name,
                            name + " seguiu seu canal na Twitch!",
                            "twitch");
                }
            }
        }
        if (total >= 0) statsLastFollowers = total;
    }

    private void finishLiveStats() {
        if (!statsActive) return;
        statsActive = false;
        statsHandler.removeCallbacks(statsPoll);
        long minutes = Math.max(0,
                (System.currentTimeMillis() - statsStartedAt) / 60000);
        String duration = minutes >= 60
                ? (minutes / 60) + "h" + (minutes % 60) + "min"
                : minutes + " min";
        StringBuilder summary = new StringBuilder();
        summary.append("Tempo de live: ").append(duration).append("\n");
        summary.append("Pico de espectadores: ")
                .append(statsPeakViewers).append("\n");
        summary.append("Mensagens no chat: ")
                .append(ChatReader.get().messageCount()).append("\n");
        if (statsBaselineSubs >= 0 && statsLastSubs >= 0) {
            summary.append("Novos inscritos no YouTube: ")
                    .append(Math.max(0, statsLastSubs - statsBaselineSubs))
                    .append("\n");
        }
        if (statsBaselineFollowers >= 0 && statsLastFollowers >= 0) {
            summary.append("Novos seguidores na Twitch: ")
                    .append(Math.max(0,
                            statsLastFollowers - statsBaselineFollowers))
                    .append("\n");
        }
        String text = summary.toString().trim();
        prefs.edit().putString("last_live_stats",
                "Ultima live — " + text.replace("\n", "  •  ")).apply();
        if (tvLastStats != null) {
            tvLastStats.setText("Ultima live — "
                    + text.replace("\n", "  •  "));
        }
        if (tvViewers != null) tvViewers.setText("");
        new AlertDialog.Builder(this)
                .setTitle("Resumo da live")
                .setMessage(text)
                .setPositiveButton("Fechar", null)
                .show();
    }

    private void requestCapture(int requestCode) {
        savePrefs();
        if (requestCode == REQ_CAPTURE_LIVE && useYouTubeAccount()
                && pendingAccountUrl == null) {
            // Com a conta logada, cria a transmissão no YouTube primeiro
            // (a chave vem automática) e só depois pede a captura.
            if (creatingBroadcast) return;
            creatingBroadcast = true;
            tvStatus.setText("Criando a live no seu canal do YouTube...");
            String title = etTitle.getText().toString().trim();
            if (title.isEmpty()) title = "Live no Meta Quest - OBS Live VR";
            String description = etDescription.getText().toString().trim();
            tvThumbnailWarning.setText("");
            ytLive.createBroadcast(title, description, privacy(), thumbnailUri,
                    new YouTubeLive.CreateCallback() {
                        @Override
                        public void onCreated(String rtmpUrl,
                                              String broadcastId,
                                              String liveChatId,
                                              String thumbnailWarning) {
                            runOnUiThread(() -> {
                                creatingBroadcast = false;
                                pendingAccountUrl = rtmpUrl;
                                refreshLiveLink();
                                if (thumbnailWarning != null
                                        && !thumbnailWarning.isEmpty()) {
                                    tvThumbnailWarning.setText(thumbnailWarning);
                                    Toast.makeText(MainActivity.this,
                                            thumbnailWarning,
                                            Toast.LENGTH_LONG).show();
                                }
                                requestCapture(REQ_CAPTURE_LIVE);
                            });
                        }

                        @Override
                        public void onError(String message) {
                            runOnUiThread(() -> {
                                creatingBroadcast = false;
                                tvStatus.setText(message);
                                new AlertDialog.Builder(MainActivity.this)
                                        .setTitle("Não deu para criar a live")
                                        .setMessage(message + "\n\nVocê ainda "
                                                + "pode transmitir colando a "
                                                + "chave manual.")
                                        .setPositiveButton("Entendi", null)
                                        .show();
                            });
                        }
                    });
            return;
        }
        if (requestCode == REQ_CAPTURE_LIVE && !cbYoutube.isChecked()
                && !cbTwitch.isChecked() && !cbTiktok.isChecked()
                && !cbKick.isChecked()) {
            Toast.makeText(this, "Marque pelo menos um lugar para a "
                    + "live: YouTube, Twitch, TikTok ou Kick.",
                    Toast.LENGTH_LONG).show();
            showPage(1);
            return;
        }
        if (requestCode == REQ_CAPTURE_LIVE && cbTwitch.isChecked()
                && twitchLoggedIn() && pendingTwitchKey == null
                && etTwitchKey.getText().toString().trim().isEmpty()) {
            // Login direto: busca a chave automatica e o titulo,
            // depois volta para ca ja com a chave na mao.
            tvStatus.setText("Pegando sua chave da Twitch "
                    + "automaticamente...");
            String title = etTitle.getText().toString().trim();
            new Thread(() -> {
                String key = twitchAuth.streamKeyBlocking();
                if (!key.isEmpty()) {
                    twitchAuth.updateTitleBlocking(title.isEmpty()
                            ? "Live no Meta Quest - OBS Live VR" : title);
                }
                runOnUiThread(() -> {
                    if (key.isEmpty()) {
                        new AlertDialog.Builder(this)
                                .setTitle("Não consegui pegar a chave "
                                        + "da Twitch")
                                .setMessage("Confira a internet e se "
                                        + "a conta continua conectada "
                                        + "na página Conta. Você ainda "
                                        + "pode colar a chave manual.")
                                .setPositiveButton("Entendi", null)
                                .show();
                        return;
                    }
                    pendingTwitchKey = key;
                    requestCapture(REQ_CAPTURE_LIVE);
                });
            }, "twitch-key").start();
            return;
        }
        if (requestCode == REQ_CAPTURE_LIVE && cbTwitch.isChecked()
                && etTwitchKey.getText().toString().trim().isEmpty()
                && pendingTwitchKey == null
                && !twitchLoggedIn()) {
            Toast.makeText(this, "Entre com sua conta da Twitch ou cole "
                    + "a chave de transmissão dela na página Conta "
                    + "primeiro.", Toast.LENGTH_LONG).show();
            showPage(1);
            return;
        }
        if (requestCode == REQ_CAPTURE_LIVE && cbTiktok.isChecked()
                && (etTiktokServer.getText().toString().trim().isEmpty()
                || etTiktokKey.getText().toString().trim().isEmpty())) {
            Toast.makeText(this, "Cole o servidor e a chave nova do "
                    + "TikTok na página Conta primeiro (a chave muda "
                    + "a cada live).", Toast.LENGTH_LONG).show();
            showPage(1);
            return;
        }
        if (requestCode == REQ_CAPTURE_LIVE && cbKick.isChecked()
                && (etKickServer.getText().toString().trim().isEmpty()
                || etKickKey.getText().toString().trim().isEmpty())) {
            Toast.makeText(this, "Cole a chave da Kick na página Conta "
                    + "primeiro (o servidor já vem preenchido).",
                    Toast.LENGTH_LONG).show();
            showPage(1);
            return;
        }
        if (requestCode == REQ_CAPTURE_LIVE && cbYoutube.isChecked()
                && !useYouTubeAccount()
                && etKey.getText().toString().trim().isEmpty()) {
            Toast.makeText(this, "Entre com a conta do YouTube ou cole sua "
                    + "chave de transmissão primeiro.", Toast.LENGTH_LONG).show();
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            Toast.makeText(this, "Permita o microfone e toque de novo.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        MediaProjectionManager mpm =
                (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        startActivityForResult(mpm.createScreenCaptureIntent(), requestCode);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_IMAGE) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                Uri uri = data.getData();
                try {
                    getContentResolver().takePersistableUriPermission(uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Exception ignored) {
                }
                thumbnailUri = uri.toString();
                prefs.edit().putString("live_thumbnail_uri", thumbnailUri).apply();
                refreshThumbnailPreview();
                Toast.makeText(this, "Imagem de capa escolhida.",
                        Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (requestCode != REQ_CAPTURE_LIVE && requestCode != REQ_CAPTURE_BUFFER) return;
        if (resultCode != RESULT_OK || data == null) {
            pendingAccountUrl = null;
            tvStatus.setText("Permissão de captura negada. Sem ela não dá para "
                    + "transmitir nem gravar a tela.");
            return;
        }
        Intent svc = new Intent(this, LiveService.class);
        svc.setAction(requestCode == REQ_CAPTURE_BUFFER ? "BUFFER_START" : "START");
        svc.putExtra("result_code", resultCode);
        svc.putExtra("result_data", data);
        svc.putExtra("audio_mode", audioMode());
        svc.putExtra("live_quality", liveQuality());
        svc.putExtra("replay_quality", replayQuality());
        svc.putExtra("live_fps", liveFps());
        boolean accountLive = false;
        if (requestCode == REQ_CAPTURE_LIVE) {
            java.util.List<String> urls = new java.util.ArrayList<>();
            java.util.List<String> names = new java.util.ArrayList<>();
            java.util.List<String[]> presence = new java.util.ArrayList<>();
            String title = etTitle.getText().toString().trim();
            boolean showInList = prefs.getBoolean("show_in_live_list", true);
            applyChatMode();
            applyVoiceGender();
            ChatReader.get().resetMessageCount();
            ChatReader.get().clearHistory();
            chatLog.setLength(0);
            if (cbYoutube.isChecked()) {
                if (pendingAccountUrl != null) {
                    urls.add(pendingAccountUrl);
                    pendingAccountUrl = null;
                    accountLive = true;
                    connectYouTubeChat();
                    if ("public".equals(privacy())) {
                        presence.add(new String[]{ytAuth.channelName(),
                                title, "youtube", ytLive.liveUrl()});
                    }
                } else {
                    urls.add("rtmp://a.rtmp.youtube.com/live2/"
                            + etKey.getText().toString().trim());
                }
                names.add("YouTube");
            }
            if (cbTwitch.isChecked()) {
                String twitchKey = pendingTwitchKey != null
                        ? pendingTwitchKey
                        : etTwitchKey.getText().toString().trim();
                pendingTwitchKey = null;
                urls.add("rtmp://live.twitch.tv/app/" + twitchKey);
                names.add("Twitch");
                String channel = twitchLoggedIn()
                        ? twitchAuth.loginName()
                        : etChannel.getText().toString().trim();
                if (!channel.isEmpty()) {
                    ChatReader.get().startTwitch(channel);
                    presence.add(new String[]{channel, title, "twitch",
                            "https://www.twitch.tv/"
                                    + channel.toLowerCase(Locale.ROOT)});
                }
            }
            if (cbTiktok.isChecked()) {
                String server = etTiktokServer.getText().toString().trim();
                String key = etTiktokKey.getText().toString().trim();
                if (!server.endsWith("/") && !key.startsWith("/")) {
                    server += "/";
                }
                urls.add(server + key);
                names.add("TikTok");
                // Presenca do TikTok ainda nao entra na lista: o
                // servidor da lista so aceita YouTube/Twitch por
                // enquanto.
            }
            if (cbKick.isChecked()) {
                String server = etKickServer.getText().toString().trim();
                String key = etKickKey.getText().toString().trim();
                if (!server.endsWith("/") && !key.startsWith("/")) server += "/";
                urls.add(server + key);
                names.add("Kick");
                // Presença da Kick ainda não entra na lista: o servidor
                // da lista só aceita YouTube/Twitch por enquanto.
            }
            svc.putExtra("urls", urls.toArray(new String[0]));
            svc.putExtra("names", names.toArray(new String[0]));
            // Em pe (9:16) so quando a live e so no TikTok; junto
            // com os outros, o codificador unico fica deitado.
            svc.putExtra("vertical", cbTiktok.isChecked()
                    && !cbYoutube.isChecked() && !cbTwitch.isChecked()
                    && !cbKick.isChecked());
            if (!presence.isEmpty()) {
                LivePresence.beginMultiple(presence, showInList);
            }
            startLiveStats();
        }
        startForegroundService(svc);
        if (accountLive) {
            tvYouTubeStatus.setText("Live programada no YouTube, "
                    + "aguardando a imagem chegar...");
            ytLive.watchUntilLive((message, live) -> runOnUiThread(() -> {
                tvYouTubeStatus.setText(message);
                refreshLiveLink();
                if (live) {
                    Toast.makeText(MainActivity.this, message,
                            Toast.LENGTH_LONG).show();
                    // Live no ar de verdade: se o chat ainda não conectou
                    // (o liveChatId pode só aparecer agora), tenta de novo.
                    if (!ChatReader.get().isYouTubeRunning()) {
                        connectYouTubeChat();
                    }
                }
            }));
            scheduleAutoThumbnail();
        }
    }

    private void refreshStatus() {
        String text = LiveService.status;
        if (LiveService.streaming && LiveService.startedAt > 0) {
            long seconds = (System.currentTimeMillis() - LiveService.startedAt) / 1000;
            text += String.format(Locale.getDefault(), "  •  %02d:%02d:%02d",
                    seconds / 3600, (seconds % 3600) / 60, seconds % 60);
        }
        tvStatus.setText(text);
        tvBuffer.setText(LiveService.bufferStatus);
        if (tvBufferState != null) {
            if (LiveService.bufferSaving) {
                tvBufferState.setText("⏳ Salvando o replay...");
            } else if (LiveService.bufferOn) {
                long elapsed = LiveService.bufferStartedAt > 0
                        ? (System.currentTimeMillis()
                        - LiveService.bufferStartedAt) / 1000 : 0;
                tvBufferState.setText("🔴 Gravando há "
                        + VideoLibrary.formatDuration(elapsed * 1000)
                        + " — guardando os últimos 3 minutos.");
            } else {
                tvBufferState.setText("⚪ Parado — não está gravando.");
            }
            btBufferStart.setEnabled(!LiveService.bufferOn);
            btBufferStop.setEnabled(LiveService.bufferOn);
        }
        // Estado da live visível no Início e na barra esquerda, em
        // qualquer página, mesmo trocando de página ao vivo.
        if (tvHomeLive != null) tvHomeLive.setText(text);
        if (tvSideLive != null) {
            tvSideLive.setText(LiveService.streaming
                    ? "● AO VIVO" + (LiveService.startedAt > 0
                    ? text.substring(text.lastIndexOf("•")) : "")
                    : LiveService.bufferOn ? "🔴 Gravando replay" : "");
        }
    }

    @Override
    public void onMessage(String user, String text, String platform) {
        // O painel Ver chat recebe sempre (nos dois modos). O aviso
        // automático é exclusivo: texto OU voz, nunca os dois.
        boolean voice = "voz".equals(prefs.getString("chat_mode", "texto"));
        runOnUiThread(() -> {
            chatLog.append("twitch".equals(platform) ? "[Twitch] "
                    : "[YouTube] ").append(user).append(": ")
                    .append(text).append("\n");
            if (chatLog.length() > 6000) {
                chatLog.delete(0, chatLog.length() - 6000);
            }
            if (tvChatMessages != null) {
                tvChatMessages.setText(chatLog.toString());
            }
            scrollChatToBottom();
        });
        if (voice) {
            // Modo voz: fala, sem notificação/aviso de texto.
            // Voz diz de onde veio: "fulano no YouTube falou...".
            String where = "twitch".equals(platform) ? " na Twitch"
                    : "youtube".equals(platform) ? " no YouTube" : "";
            VoiceReader.get(this).speakChat(user + where, text);
        }
        // Modo texto: quem avisa e o ChatNoticeManager (notificacao
        // de sistema do Quest + banner no app), escutando o chat
        // sozinho mesmo com este app em segundo plano.
    }

    // Banner grande dentro do app: fallback quando ele esta no app.
    // O aviso que chega onde o Pedro estiver e a notificacao de
    // sistema do Quest (sem escurecer a tela).
    private void enqueueChatBanner(String user, String text) {
        runOnUiThread(() -> {
            while (chatBannerQueue.size() >= 12) {
                chatBannerQueue.pollFirst();
            }
            chatBannerQueue.addLast(new String[]{user, text});
            showNextChatBanner();
        });
    }

    // Cartão grande do aviso de texto: nome em destaque + mensagem em
    // fonte grande, sem fundo preto, sombra forte. Não é clicável nem
    // focável, então não rouba o controle dos botões do app/jogo.
    private LinearLayout buildChatBanner() {
        LinearLayout banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.VERTICAL);
        banner.setPadding(48, 36, 48, 40);
        banner.setBackground(rounded(Color.TRANSPARENT,
                Color.rgb(80, 200, 235), 36, 4));
        banner.setElevation(0f);
        banner.setClickable(false);
        banner.setFocusable(false);
        TextView header = label("💬  CHAT DA LIVE", 17,
                Color.rgb(120, 225, 255));
        header.setTypeface(Typeface.DEFAULT_BOLD);
        header.setPadding(0, 0, 0, 4);
        header.setShadowLayer(10f, 0f, 0f, Color.BLACK);
        banner.addView(header);
        tvBannerUser = label("", 27, Color.rgb(255, 214, 90));
        tvBannerUser.setTypeface(Typeface.DEFAULT_BOLD);
        tvBannerUser.setPadding(0, 2, 0, 2);
        tvBannerUser.setShadowLayer(10f, 0f, 0f, Color.BLACK);
        banner.addView(tvBannerUser);
        tvBannerText = label("", 36, Color.WHITE);
        tvBannerText.setTypeface(Typeface.DEFAULT_BOLD);
        tvBannerText.setLineSpacing(6, 1.15f);
        tvBannerText.setPadding(0, 2, 0, 0);
        tvBannerText.setShadowLayer(10f, 0f, 0f, Color.BLACK);
        banner.addView(tvBannerText);
        banner.setVisibility(android.view.View.GONE);
        return banner;
    }

    private void showNextChatBanner() {
        if (chatBannerShowing || chatBanner == null) return;
        String[] next = chatBannerQueue.pollFirst();
        if (next == null) return;
        chatBannerShowing = true;
        tvBannerUser.setText(next[0]);
        tvBannerText.setText(next[1]);
        chatBanner.setVisibility(android.view.View.VISIBLE);
        chatBanner.bringToFront();
        // Tempo para ler: base de 4,5s + tempo pelo tamanho da
        // mensagem, até 11s. Some sozinho e mostra a próxima da fila.
        long millis = 4500L + Math.min(6500L, next[1].length() * 55L);
        handler.removeCallbacks(hideChatBanner);
        handler.postDelayed(hideChatBanner, millis);
    }

    @Override
    public void onChatStatus(String text) {
        runOnUiThread(() -> {
            if (tvChat != null) tvChat.setText(text);
        });
    }

    // Atualiza a lista "Ao vivo agora" do Início sem travar a tela:
    // busca em segundo plano e monta um card com a imagem da capa
    // por live (duas caixinhas por linha). Se nada mudou desde a
    // última busca, não remonta: nada de piscar a cada 30 segundos.
    private void refreshLiveNow() {
        if (liveNowList == null) return;
        LivePresence.fetchList(lives -> {
            if (liveNowList == null) return;
            StringBuilder sig = new StringBuilder();
            for (LivePresence.LiveNow live : lives) {
                sig.append(live.url).append('|').append(live.channel)
                        .append('|').append(live.title).append('|')
                        .append(live.platform).append(';');
                // A prévia da Twitch muda com o tempo: renova a
                // imagem a cada 5 minutos, sem piscar antes disso.
                if ("twitch".equals(live.platform)) {
                    sig.append(System.currentTimeMillis() / 300000L);
                }
            }
            if (sig.toString().equals(liveNowSignature)
                    && liveNowList.getChildCount() > 0) {
                return;
            }
            liveNowSignature = sig.toString();
            liveNowList.removeAllViews();
            if (tvLiveNowEmpty != null) {
                tvLiveNowEmpty.setVisibility(lives.isEmpty()
                        ? android.view.View.VISIBLE
                        : android.view.View.GONE);
            }
            LinearLayout row = null;
            for (int i = 0; i < lives.size(); i++) {
                if (i % 2 == 0) {
                    row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    liveNowList.addView(row);
                }
                row.addView(liveNowCardView(lives.get(i)));
            }
            // Linha com uma live só: completa com espaço vazio para
            // a caixinha manter o mesmo tamanho das outras.
            if (row != null && lives.size() % 2 == 1) {
                android.view.View spacer = new android.view.View(this);
                spacer.setLayoutParams(new LinearLayout.LayoutParams(
                        0, 1, 1f));
                row.addView(spacer);
            }
        });
    }

    // Caixinha de uma live: imagem da capa em cima (16:9), canal e
    // título embaixo. Tocar em qualquer parte abre a live.
    private android.view.View liveNowCardView(LivePresence.LiveNow live) {
        String platformName = "twitch".equals(live.platform)
                ? "Twitch" : "YouTube";
        LinearLayout cardView = new LinearLayout(this);
        cardView.setOrientation(LinearLayout.VERTICAL);
        cardView.setPadding(18, 18, 18, 18);
        cardView.setClickable(true);
        cardView.setFocusable(true);
        focusStyle(cardView, Color.rgb(7, 16, 32),
                Color.rgb(35, 100, 180));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        params.setMargins(8, 8, 8, 8);
        cardView.setLayoutParams(params);
        cardView.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW,
                        Uri.parse(live.url)));
            } catch (Exception e) {
                Toast.makeText(this, "Não consegui abrir a live "
                        + "neste aparelho.", Toast.LENGTH_LONG).show();
            }
        });

        ImageView cover = new ImageView(this);
        cover.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 340));
        cover.setBackground(rounded(Color.rgb(4, 10, 24),
                Color.rgb(28, 92, 165), 20, 2));
        // Enquanto a capa não chega (ou se ela falhar), mostra a
        // logo do aplicativo sobre o fundo azul/preto.
        Bitmap logo = logoBitmap();
        if (logo != null) cover.setImageBitmap(logo);
        cover.setScaleType(ImageView.ScaleType.FIT_CENTER);
        cardView.addView(cover);
        loadLiveCover(cover, liveCoverUrl(live));

        TextView channel = label("🔴  " + live.channel, 21, Color.WHITE);
        channel.setTypeface(Typeface.DEFAULT_BOLD);
        channel.setMaxLines(1);
        channel.setEllipsize(TextUtils.TruncateAt.END);
        cardView.addView(channel);
        if (!live.title.isEmpty()) {
            TextView title = label(live.title, 17, Color.LTGRAY);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            cardView.addView(title);
        }
        cardView.addView(label(platformName + "  •  tocar para assistir",
                15, Color.rgb(120, 200, 255)));
        return cardView;
    }

    // Endereço público da imagem da capa, montado só a partir do
    // link/canal já registrados: miniatura do vídeo no YouTube e
    // prévia do canal na Twitch. Nada novo vai para o servidor.
    private String liveCoverUrl(LivePresence.LiveNow live) {
        if ("twitch".equals(live.platform)) {
            String channel = live.channel.toLowerCase(Locale.US)
                    .replaceAll("[^a-z0-9_]", "");
            if (channel.isEmpty()) return "";
            return "https://static-cdn.jtvnw.net/previews-ttv/"
                    + "live_user_" + channel + "-640x360.jpg?t="
                    + (System.currentTimeMillis() / 300000L);
        }
        String id = "";
        try {
            Uri uri = Uri.parse(live.url);
            id = uri.getQueryParameter("v");
            if (id == null || id.isEmpty()) {
                String path = uri.getPath() == null ? "" : uri.getPath();
                int slash = path.lastIndexOf('/');
                if (slash >= 0 && slash + 1 < path.length()) {
                    id = path.substring(slash + 1);
                }
            }
        } catch (Exception ignored) {
        }
        if (id == null || !id.matches("[A-Za-z0-9_-]{6,}")) return "";
        return "https://i.ytimg.com/vi/" + id + "/hqdefault.jpg";
    }

    // Baixa a capa em segundo plano (nunca trava a tela) e guarda
    // em cache. Se falhar, fica a logo sobre o fundo azul/preto.
    private void loadLiveCover(ImageView cover, String imageUrl) {
        if (imageUrl == null || imageUrl.isEmpty()) return;
        cover.setTag(imageUrl);
        Bitmap cached = liveThumbCache.get(imageUrl);
        if (cached != null) {
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cover.setImageBitmap(cached);
            return;
        }
        if (!liveThumbLoading.add(imageUrl)) return;
        new Thread(() -> {
            Bitmap bitmap = null;
            try {
                java.net.HttpURLConnection conn =
                        (java.net.HttpURLConnection) new java.net.URL(
                                imageUrl).openConnection();
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(6000);
                conn.setRequestProperty("User-Agent", "OBS Live VR");
                if (conn.getResponseCode() == 200) {
                    try (java.io.InputStream in = conn.getInputStream()) {
                        bitmap = BitmapFactory.decodeStream(in);
                    }
                }
                conn.disconnect();
            } catch (Exception ignored) {
            }
            final Bitmap result = bitmap;
            handler.post(() -> {
                liveThumbLoading.remove(imageUrl);
                if (result == null) return;
                if (liveThumbCache.size() > 40) liveThumbCache.clear();
                liveThumbCache.put(imageUrl, result);
                if (imageUrl.equals(cover.getTag())) {
                    cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    cover.setImageBitmap(result);
                }
            });
        }).start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updater.onResume();
        refreshLiveLink();
        refreshNoticeStatus();
        handler.post(tick);
        if (currentPage == 0) {
            handler.removeCallbacks(liveNowRefresh);
            handler.post(liveNowRefresh);
        }
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(tick);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(hideChatBanner);
        ChatNoticeManager.get(this).clearBannerFallback(bannerFallback);
        ChatReader.get().removeListener(this);
        updater.unregister();
        super.onDestroy();
    }

    // ---------- helpers de tela ----------
    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private TextView label(String text, float size, int color) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setPadding(0, 10, 0, 10);
        return view;
    }

    private TextView section(String text) {
        TextView view = label(text, 23, Color.rgb(90, 180, 255));
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setPadding(0, 6, 0, 14);
        return view;
    }

    // Cabeçalho de cada parte da tela (conta, live, chat, replay),
    // para tudo da mesma parte ficar junto e fácil de achar.
    private TextView groupHeader(String text) {
        TextView view = label(text, 20, Color.rgb(90, 180, 255));
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setPadding(6, 34, 0, 2);
        return view;
    }

    private LinearLayout card() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        view.setPadding(36, 28, 36, 32);
        view.setBackground(rounded(Color.argb(238, 7, 12, 22),
                Color.rgb(28, 92, 165), 30, 2));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 14, 0, 14);
        view.setLayoutParams(params);
        return view;
    }

    private GradientDrawable rounded(int fill, int stroke, float radius,
                                     int strokeWidth) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(radius);
        drawable.setStroke(strokeWidth, stroke);
        return drawable;
    }

    // Foco bem visível para navegar com o controle do Quest.
    private void focusStyle(android.view.View view, int fill, int stroke) {
        view.setBackground(rounded(fill, stroke, 24, 2));
        view.setOnFocusChangeListener((v, hasFocus) -> v.setBackground(
                rounded(fill, hasFocus ? Color.rgb(255, 214, 90) : stroke,
                        24, hasFocus ? 5 : 2)));
    }

    private void fieldStyle(EditText field) {
        field.setPadding(28, 22, 28, 22);
        focusStyle(field, Color.rgb(4, 8, 16), Color.rgb(35, 80, 140));
    }

    private void stylePrimary(Button button) {
        GradientDrawable drawable = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.rgb(230, 30, 70), Color.rgb(255, 90, 40)});
        drawable.setCornerRadius(28);
        drawable.setStroke(2, Color.rgb(255, 150, 130));
        button.setBackground(drawable);
        button.setTextColor(Color.WHITE);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setOnFocusChangeListener((v, hasFocus) -> {
            GradientDrawable d = new GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{Color.rgb(230, 30, 70), Color.rgb(255, 90, 40)});
            d.setCornerRadius(28);
            d.setStroke(hasFocus ? 6 : 2,
                    hasFocus ? Color.rgb(255, 214, 90)
                            : Color.rgb(255, 150, 130));
            v.setBackground(d);
        });
    }

    // Troca de plataforma de verdade: muda o cartão de conta, esconde o
    // que é só do YouTube (login, nome/descrição/capa, chave manual) e
    // mostra o que é da Twitch (canal + chave).
    private void refreshPlatform() {
        if (cbYoutube == null || cbTwitch == null || cbTiktok == null
                || cbKick == null) {
            return;
        }
        boolean youtube = cbYoutube.isChecked();
        boolean twitch = cbTwitch.isChecked();
        boolean tiktok = cbTiktok.isChecked();
        boolean kick = cbKick.isChecked();
        styleCheck(cbYoutube, Color.rgb(150, 20, 35),
                Color.rgb(255, 90, 110));
        styleCheck(cbTwitch, Color.rgb(80, 40, 150),
                Color.rgb(190, 140, 255));
        styleCheck(cbTiktok, Color.rgb(10, 90, 100),
                Color.rgb(80, 225, 235));
        styleCheck(cbKick, Color.rgb(20, 90, 20),
                Color.rgb(120, 255, 120));
        if (ytAccountSection != null) {
            ytAccountSection.setVisibility(youtube
                    ? android.view.View.VISIBLE : android.view.View.GONE);
        }
        if (twitchAccountSection != null) {
            twitchAccountSection.setVisibility(twitch
                    ? android.view.View.VISIBLE : android.view.View.GONE);
        }
        if (tiktokAccountSection != null) {
            tiktokAccountSection.setVisibility(tiktok
                    ? android.view.View.VISIBLE : android.view.View.GONE);
        }
        if (kickAccountSection != null) {
            kickAccountSection.setVisibility(kick
                    ? android.view.View.VISIBLE : android.view.View.GONE);
        }
        if (tvAccountTitle != null) {
            tvAccountTitle.setText("Suas contas");
        }
        if (cardLive != null) {
            cardLive.setVisibility(youtube
                    ? android.view.View.VISIBLE : android.view.View.GONE);
        }
        if (cardManual != null) {
            cardManual.setVisibility(youtube
                    ? android.view.View.VISIBLE : android.view.View.GONE);
        }
        if (btChat != null) {
            btChat.setVisibility(twitch
                    ? android.view.View.VISIBLE : android.view.View.GONE);
        }
        int count = (youtube ? 1 : 0) + (twitch ? 1 : 0)
                + (tiktok ? 1 : 0) + (kick ? 1 : 0);
        if (tvPlatformHint != null) {
            tvPlatformHint.setText(count == 0
                    ? "Marque pelo menos um lugar para fazer live."
                    : tiktok && count == 1
                    ? "Live só no TikTok: imagem em pé (9:16)."
                    : tiktok
                    ? "Live em vários lugares ao mesmo tempo: a imagem "
                    + "vai deitada (16:9) para todos, inclusive o "
                    + "TikTok. A internet precisa aguentar o envio "
                    + "para cada lugar."
                    : count > 1
                    ? "Live em vários lugares ao mesmo tempo: a "
                    + "internet precisa aguentar o envio para cada um."
                    : "");
        }
        if (btStart != null) {
            StringBuilder where = new StringBuilder();
            if (youtube) where.append("YOUTUBE");
            if (twitch) {
                if (where.length() > 0) where.append(" + ");
                where.append("TWITCH");
            }
            if (tiktok) {
                if (where.length() > 0) where.append(" + ");
                where.append("TIKTOK");
            }
            if (kick) {
                if (where.length() > 0) where.append(" + ");
                where.append("KICK");
            }
            btStart.setText(where.length() == 0
                    ? "▶  INICIAR LIVE"
                    : "▶  INICIAR LIVE: " + where);
        }
        refreshTwitchAccount();
        prefs.edit()
                .putBoolean("youtube", youtube)
                .putBoolean("plat_youtube", youtube)
                .putBoolean("plat_twitch", twitch)
                .putBoolean("plat_tiktok", tiktok)
                .putBoolean("plat_kick", kick)
                .apply();
    }

    private CheckBox platformCheck(String text) {
        CheckBox view = new CheckBox(this);
        view.setText(text);
        view.setTextColor(Color.WHITE);
        view.setTextSize(18);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setPadding(26, 22, 26, 22);
        view.setMinHeight(88);
        view.setClickable(true);
        view.setFocusable(true);
        view.setButtonDrawable(null);
        focusStyle(view, Color.rgb(10, 16, 28), Color.rgb(35, 80, 140));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(6, 6, 6, 6);
        view.setLayoutParams(params);
        return view;
    }

    private void styleCheck(CheckBox box, int selectedFill,
                            int selectedStroke) {
        boolean selected = box.isChecked();
        String text = box.getText().toString();
        if (text.startsWith("✓  ")) text = text.substring(3);
        box.setText(selected ? "✓  " + text : text);
        int fill = selected ? selectedFill : Color.rgb(10, 16, 28);
        int stroke = selected ? selectedStroke : Color.rgb(35, 80, 140);
        box.setBackground(rounded(fill, stroke, 24, selected ? 4 : 2));
        box.setOnFocusChangeListener((v, hasFocus) -> v.setBackground(
                rounded(fill, hasFocus ? Color.rgb(255, 214, 90) : stroke,
                        24, hasFocus ? 6 : (selected ? 4 : 2))));
    }

    // Opção selecionada bem visível (fundo colorido + borda clara), para
    // o clique do controle nunca parecer que "não aconteceu nada".
    private void styleOption(RadioButton button, boolean selected,
                             int selectedFill, int selectedStroke) {
        String text = button.getText().toString();
        if (text.startsWith("✓  ")) text = text.substring(3);
        button.setText(selected ? "✓  " + text : text);
        int fill = selected ? selectedFill : Color.rgb(10, 16, 28);
        int stroke = selected ? selectedStroke : Color.rgb(35, 80, 140);
        button.setBackground(rounded(fill, stroke, 24, selected ? 4 : 2));
        button.setOnFocusChangeListener((v, hasFocus) -> v.setBackground(
                rounded(fill, hasFocus ? Color.rgb(255, 214, 90) : stroke,
                        24, hasFocus ? 6 : (selected ? 4 : 2))));
    }

    private void styleOptionGroup(RadioButton[] buttons, int selectedFill,
                                  int selectedStroke) {
        for (RadioButton button : buttons) {
            // Clique explicito do controle do Quest: marca a opcao e
            // atualiza o visual na hora, sem depender do comportamento
            // padrao do RadioButton.
            button.setOnClickListener(v -> {
                button.setChecked(true);
                for (RadioButton other : buttons) {
                    styleOption(other, other.isChecked(), selectedFill,
                            selectedStroke);
                }
            });
            button.setOnCheckedChangeListener((b, checked) -> {
                for (RadioButton other : buttons) {
                    styleOption(other, other.isChecked(), selectedFill,
                            selectedStroke);
                }
            });
            styleOption(button, button.isChecked(), selectedFill,
                    selectedStroke);
        }
    }

    // Chat do YouTube: o liveChatId pode demorar a aparecer; se não vier,
    // avisa que os comentários/chat estão desativados, com o caminho para
    // ativar, em vez de ficar vazio sem explicação.
    private void connectYouTubeChat() {
        tvChat.setText("Procurando o chat da live no YouTube...");
        ytLive.ensureLiveChatId(chatId -> runOnUiThread(() -> {
            if (chatId != null && !chatId.isEmpty()) {
                ChatReader.get().startYouTube(ytAuth, chatId);
            } else {
                ChatReader.get().startYouTube(ytAuth, "");
            }
        }));
    }

    // Sem imagem escolhida: depois que a live começa, tira um print da
    // tela do jogo e usa como capa. Dá tempo de abrir o jogo.
    private void scheduleAutoThumbnail() {
        if (thumbnailUri != null && !thumbnailUri.isEmpty()) return;
        tvThumbnailWarning.setText("Capa automática: vou tirar um print "
                + "da tela em 10 segundos. Abra o jogo para a capa ficar "
                + "com a imagem dele.");
        handler.postDelayed(() -> {
            boolean asked = LiveService.takeFramePhoto(bitmap -> {
                if (bitmap == null) {
                    runOnUiThread(() -> tvThumbnailWarning.setText(
                            "Não consegui tirar o print do jogo para a "
                                    + "capa automática. A live continua "
                                    + "normal, sem a imagem."));
                    return;
                }
                ytLive.uploadAutoThumbnail(bitmap, warning ->
                        runOnUiThread(() -> {
                            tvThumbnailWarning.setText(warning.isEmpty()
                                    ? "Capa automática enviada: print da "
                                    + "tela do jogo."
                                    : warning);
                            if (!warning.isEmpty()) {
                                Toast.makeText(MainActivity.this, warning,
                                        Toast.LENGTH_LONG).show();
                            }
                        }));
            });
            if (!asked) {
                tvThumbnailWarning.setText("Não consegui tirar o print "
                        + "do jogo para a capa automática. A live "
                        + "continua normal, sem a imagem.");
            }
        }, 10000);
    }


    // Logo do aplicativo (assets/logo.png.b64, o mesmo arquivo do
    // icone do launcher), decodificada uma vez e reutilizada na
    // barra esquerda, na pagina principal e na abertura.
    private Bitmap logoBitmap() {
        if (cachedLogo != null) return cachedLogo;
        try (java.io.InputStream in = getAssets().open("logo.png.b64")) {
            java.io.ByteArrayOutputStream out =
                    new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
            byte[] png = android.util.Base64.decode(
                    out.toString("UTF-8"), android.util.Base64.DEFAULT);
            cachedLogo = BitmapFactory.decodeByteArray(png, 0, png.length);
        } catch (Exception e) {
            cachedLogo = null;
        }
        return cachedLogo;
    }

    // Troca a página do centro: só a escolhida fica visível, o item
    // dela fica destacado na barra esquerda e a rolagem volta ao
    // topo. Não mexe em live, chat nem conta: é só visibilidade.
    private void showPage(int page) {
        if (pages == null || page < 0 || page >= pages.length) return;
        currentPage = page;
        for (int i = 0; i < pages.length; i++) {
            pages[i].setVisibility(i == page
                    ? android.view.View.VISIBLE : android.view.View.GONE);
            if (navButtons != null && navButtons[i] != null) {
                styleNav(navButtons[i], i == page);
            }
        }
        if (mainScroll != null) {
            mainScroll.post(() -> mainScroll.scrollTo(0, 0));
        }
        // Lista "Ao vivo agora": atualiza ao abrir o Início e a
        // cada 30 segundos enquanto estiver nele.
        handler.removeCallbacks(liveNowRefresh);
        if (page == 0) handler.post(liveNowRefresh);
        if (page == 5) refreshGallery();
    }

    private void styleNav(Button button, boolean selected) {
        int fill = selected ? Color.rgb(12, 90, 190)
                : Color.rgb(10, 16, 28);
        int stroke = selected ? Color.rgb(120, 200, 255)
                : Color.rgb(35, 80, 140);
        button.setBackground(rounded(fill, stroke, 24, selected ? 4 : 2));
        button.setOnFocusChangeListener((v, hasFocus) -> v.setBackground(
                rounded(fill, hasFocus ? Color.rgb(255, 214, 90) : stroke,
                        24, hasFocus ? 6 : (selected ? 4 : 2))));
    }

    private RadioButton radio(String text) {
        RadioButton view = new RadioButton(this);
        view.setText(text);
        view.setTextColor(Color.WHITE);
        view.setTextSize(18);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setPadding(26, 22, 26, 22);
        view.setMinHeight(88);
        view.setClickable(true);
        view.setFocusable(true);
        view.setButtonDrawable(null);
        focusStyle(view, Color.rgb(10, 16, 28), Color.rgb(35, 80, 140));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(6, 6, 6, 6);
        view.setLayoutParams(params);
        return view;
    }

    private Button button(String text) {
        Button view = new Button(this);
        view.setText(text);
        view.setTextSize(18);
        view.setAllCaps(false);
        view.setTextColor(Color.WHITE);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setPadding(28, 20, 28, 20);
        view.setMinHeight(84);
        view.setClickable(true);
        view.setFocusable(true);
        focusStyle(view, Color.rgb(10, 52, 110), Color.rgb(60, 150, 255));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 8, 0, 8);
        view.setLayoutParams(params);
        return view;
    }
}
