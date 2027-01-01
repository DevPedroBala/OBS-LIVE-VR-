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
import android.net.Uri;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

// Tela inicial do OBS Live VR (painel 2D no Quest):
// plataforma, chave (salva só no aparelho), áudio, chat com voz de IA,
// replay buffer e atualização automática.
public class MainActivity extends Activity implements ChatReader.Listener {
    private static final int REQ_CAPTURE_LIVE = 1001;
    private static final int REQ_CAPTURE_BUFFER = 1002;
    private static final int REQ_MIC = 1003;
    private static final int REQ_PICK_IMAGE = 1004;

    private SharedPreferences prefs;
    private UpdateChecker updater;
    private YouTubeAuth ytAuth;
    private YouTubeLive ytLive;
    private Button btLogin;
    private Button btLogout;
    private TextView tvAccount;
    private EditText etTitle;
    private EditText etDescription;
    private ImageView ivThumbnail;
    private TextView tvThumbnail;
    private TextView tvLiveLink;
    private TextView tvThumbnailWarning;
    private TextView tvYouTubeStatus;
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
    private RadioButton rbYoutube;
    private RadioButton rbTwitch;
    private RadioButton rbAudioMix;
    private RadioButton rbAudioMic;
    private RadioButton rbAudioGame;
    private EditText etKey;
    private EditText etChannel;
    private RadioButton rbChatText;
    private RadioButton rbChatVoice;
    private RadioButton rbVoiceMale;
    private RadioButton rbVoiceFemale;
    private ViewGroup voiceOptions;
    private TextView tvStatus;
    private TextView tvBuffer;
    private TextView tvChat;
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
        updater = new UpdateChecker(this);
        updater.register();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(48, 40, 48, 40);
        root.setBackgroundColor(Color.rgb(18, 18, 24));

        TextView title = label("OBS Live VR", 30, Color.WHITE);
        root.addView(title);
        root.addView(label("Transmita a tela do Quest ao vivo, sem PC.", 16,
                Color.LTGRAY));

        root.addView(section("Plataforma"));
        RadioGroup platform = new RadioGroup(this);
        platform.setOrientation(LinearLayout.HORIZONTAL);
        rbYoutube = radio("YouTube");
        rbTwitch = radio("Twitch");
        RadioButton rbTiktok = radio("TikTok (em breve)");
        rbTiktok.setEnabled(false);
        platform.addView(rbYoutube);
        platform.addView(rbTwitch);
        platform.addView(rbTiktok);
        boolean youtube = prefs.getBoolean("youtube", true);
        rbYoutube.setChecked(youtube);
        rbTwitch.setChecked(!youtube);
        root.addView(platform);

        btLogin = button("Entrar com minha conta do YouTube");
        btLogin.setOnClickListener(v -> onLoginClicked());
        root.addView(btLogin);
        tvAccount = label("", 15, Color.rgb(140, 255, 170));
        root.addView(tvAccount);
        btLogout = button("Sair da conta do YouTube");
        btLogout.setOnClickListener(v -> {
            ytAuth.logout();
            refreshAccount();
            Toast.makeText(this, "Você saiu da conta do YouTube.",
                    Toast.LENGTH_LONG).show();
        });
        root.addView(btLogout);

        root.addView(section("Sua live no YouTube"));
        root.addView(label("Nome da live:", 16, Color.WHITE));
        etTitle = new EditText(this);
        etTitle.setHint("Nome da live (ex.: Jogando no Meta Quest)");
        etTitle.setTextColor(Color.WHITE);
        etTitle.setHintTextColor(Color.GRAY);
        etTitle.setTextSize(18);
        etTitle.setText(prefs.getString("live_title",
                "Live no Meta Quest - OBS Live VR"));
        root.addView(etTitle, matchWrap());
        root.addView(label("Descrição da live:", 16, Color.WHITE));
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
        root.addView(etDescription, matchWrap());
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
        root.addView(label("Imagem de capa da live:", 16, Color.WHITE));
        ivThumbnail = new ImageView(this);
        ivThumbnail.setScaleType(ImageView.ScaleType.CENTER_CROP);
        ivThumbnail.setBackgroundColor(Color.rgb(35, 35, 45));
        ivThumbnail.setVisibility(android.view.View.GONE);
        root.addView(ivThumbnail, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 360));
        tvThumbnail = label("", 15, Color.LTGRAY);
        root.addView(tvThumbnail);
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
        root.addView(thumbRow);
        thumbnailUri = prefs.getString("live_thumbnail_uri", "");
        refreshThumbnailPreview();
        root.addView(label("Quem pode assistir:", 16, Color.WHITE));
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
        root.addView(privacy);
        tvLiveLink = label("", 16, Color.rgb(140, 210, 255));
        tvLiveLink.setTextIsSelectable(true);
        root.addView(tvLiveLink);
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
        root.addView(linkRow);
        tvThumbnailWarning = label("", 15, Color.rgb(255, 200, 90));
        root.addView(tvThumbnailWarning);
        tvYouTubeStatus = label("", 17, Color.rgb(140, 255, 170));
        root.addView(tvYouTubeStatus);
        refreshLiveLink();
        refreshAccount();

        etKey = new EditText(this);
        etKey.setHint("Chave de transmissão (fica só neste aparelho)");
        etKey.setTextColor(Color.WHITE);
        etKey.setHintTextColor(Color.GRAY);
        etKey.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etKey.setText(prefs.getString("stream_key", ""));
        root.addView(etKey, matchWrap());

        etChannel = new EditText(this);
        etChannel.setHint("Nome do seu canal na Twitch (para ler o chat)");
        etChannel.setTextColor(Color.WHITE);
        etChannel.setHintTextColor(Color.GRAY);
        etChannel.setText(prefs.getString("twitch_channel", ""));
        root.addView(etChannel, matchWrap());

        root.addView(section("Áudio da live"));
        RadioGroup audio = new RadioGroup(this);
        audio.setOrientation(LinearLayout.HORIZONTAL);
        rbAudioMix = radio("Jogo + microfone");
        rbAudioMic = radio("Só microfone");
        rbAudioGame = radio("Só jogo");
        audio.addView(rbAudioMix);
        audio.addView(rbAudioMic);
        audio.addView(rbAudioGame);
        String audioMode = prefs.getString("audio_mode", "mix");
        rbAudioMix.setChecked("mix".equals(audioMode));
        rbAudioMic.setChecked("microfone".equals(audioMode));
        rbAudioGame.setChecked("jogo".equals(audioMode));
        root.addView(audio);

        Button btStart = button("▶  Iniciar live");
        btStart.setOnClickListener(v -> requestCapture(REQ_CAPTURE_LIVE));
        root.addView(btStart);
        Button btStop = button("■  Encerrar live");
        btStop.setOnClickListener(v -> {
            Intent svc = new Intent(this, LiveService.class);
            svc.setAction("STOP");
            startService(svc);
            ChatReader.get().stop();
            ytLive.completeBroadcast();
            tvYouTubeStatus.setText("Live encerrada.");
            refreshLiveLink();
        });
        root.addView(btStop);

        tvStatus = label(LiveService.status, 17, Color.rgb(140, 255, 170));
        root.addView(tvStatus);

        root.addView(section("Replay (gravação em segundo plano)"));
        root.addView(label("Igual ao PS5/Xbox: grava o tempo todo e você salva "
                + "os últimos segundos quando acontecer algo legal, mesmo sem live.",
                14, Color.LTGRAY));
        Button btBuffer = button("Ativar replay");
        btBuffer.setOnClickListener(v -> requestCapture(REQ_CAPTURE_BUFFER));
        root.addView(btBuffer);
        LinearLayout saveRow = new LinearLayout(this);
        saveRow.setOrientation(LinearLayout.HORIZONTAL);
        saveRow.addView(saveButton("Salvar 30s", 30));
        saveRow.addView(saveButton("Salvar 1 min", 60));
        saveRow.addView(saveButton("Salvar 3 min", 180));
        root.addView(saveRow);
        Button btBufferOff = button("Desativar replay");
        btBufferOff.setOnClickListener(v -> {
            Intent svc = new Intent(this, LiveService.class);
            svc.setAction("BUFFER_STOP");
            startService(svc);
        });
        root.addView(btBufferOff);
        tvBuffer = label(LiveService.bufferStatus, 15, Color.rgb(160, 210, 255));
        root.addView(tvBuffer);

        root.addView(section("Chat da live"));
        root.addView(label("Como você quer receber as mensagens do chat? "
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
        chatMode.setOnCheckedChangeListener((group, checkedId) -> applyChatMode());
        root.addView(chatMode);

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
        Button btTestVoice = button("Ouvir a voz escolhida");
        btTestVoice.setOnClickListener(v -> {
            applyVoiceGender();
            VoiceReader.get(this).testVoice();
        });
        voiceOptions.addView(btTestVoice);
        root.addView(voiceOptions);

        Button btChat = button("Conectar no chat da Twitch");
        btChat.setOnClickListener(v -> connectChat());
        root.addView(btChat);
        tvChat = label("Chat: ainda não conectado. Na Twitch, toque no botão "
                + "acima; no YouTube com a conta logada, o chat conecta "
                + "sozinho quando a live começa.", 15, Color.LTGRAY);
        root.addView(tvChat);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);

        ChatReader.get().addListener(this);
        applyChatMode();
        applyVoiceGender();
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
    }

    private boolean useYouTubeAccount() {
        return rbYoutube.isChecked() && ytAuth.isLoggedIn();
    }

    private String privacy() {
        if (rbPrivacyPrivate.isChecked()) return "private";
        if (rbPrivacyUnlisted.isChecked()) return "unlisted";
        return "public";
    }

    private void onLoginClicked() {
        if (!ytAuth.hasCredential()) {
            showCredentialDialog();
            return;
        }
        startYouTubeLogin();
    }

    // Sem credencial do Google ainda: explica o passo que falta e deixa
    // colar o ID e o segredo aqui mesmo (ficam só neste aparelho).
    private void showCredentialDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(48, 24, 48, 0);
        TextView text = label("Falta um passo único: criar a credencial "
                + "grátis do aplicativo no Google Cloud e colar aqui.\n\n"
                + "1. No celular ou PC, abra console.cloud.google.com e "
                + "crie um projeto.\n"
                + "2. Ative a \"YouTube Data API v3\".\n"
                + "3. Configure a tela de consentimento OAuth (externa, "
                + "em teste) e adicione seu e-mail como usuário de teste.\n"
                + "4. Em Credenciais, crie um ID do cliente OAuth do tipo "
                + "\"TVs e dispositivos de entrada limitada\".\n"
                + "5. Cole o ID e o segredo aqui embaixo. Eles ficam salvos "
                + "só neste Quest.\n\n"
                + "Enquanto isso, a live continua funcionando com a chave "
                + "manual.", 15, Color.WHITE);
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
                .setTitle("Falta a credencial do Google")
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
            tvThumbnail.setText("Sem imagem de capa. Você pode iniciar a "
                    + "live assim mesmo, ou escolher uma imagem.");
            return;
        }
        try {
            Bitmap bitmap = decodeSampled(Uri.parse(thumbnailUri), 1024);
            if (bitmap == null) throw new Exception("imagem vazia");
            ivThumbnail.setImageBitmap(bitmap);
            ivThumbnail.setVisibility(android.view.View.VISIBLE);
            tvThumbnail.setText("Imagem de capa escolhida. Ela fica salva "
                    + "para a próxima live.");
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

    private Button saveButton(String text, int seconds) {
        Button button = button(text);
        button.setOnClickListener(v -> {
            Intent svc = new Intent(this, LiveService.class);
            svc.setAction("SAVE_REPLAY");
            svc.putExtra("seconds", seconds);
            startService(svc);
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
        boolean voice = chatVoiceMode();
        prefs.edit().putString("chat_mode", voice ? "voz" : "texto")
                .putBoolean("voice_on", voice).apply();
        VoiceReader.get(this).setEnabled(voice);
        if (voiceOptions != null) {
            voiceOptions.setVisibility(voice ? android.view.View.VISIBLE
                    : android.view.View.GONE);
        }
        if (tvChat != null) {
            tvChat.setText(voice
                    ? "Chat por voz: as mensagens serão lidas em voz alta."
                    : chatLog.length() > 0 ? chatLog.toString()
                    : "Chat por texto: as mensagens aparecem aqui na tela.");
        }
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
                .putBoolean("youtube", rbYoutube.isChecked())
                .putString("stream_key", etKey.getText().toString().trim())
                .putString("twitch_channel", etChannel.getText().toString().trim())
                .putString("live_title", etTitle.getText().toString().trim())
                .putString("live_description",
                        etDescription.getText().toString().trim())
                .putString("live_thumbnail_uri", thumbnailUri)
                .putString("live_privacy", privacy())
                .putString("audio_mode", audioMode())
                .apply();
    }

    private String audioMode() {
        if (rbAudioMic.isChecked()) return "microfone";
        if (rbAudioGame.isChecked()) return "jogo";
        return "mix";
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
        if (requestCode == REQ_CAPTURE_LIVE && !useYouTubeAccount()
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
        boolean accountLive = false;
        if (requestCode == REQ_CAPTURE_LIVE) {
            String url;
            if (pendingAccountUrl != null) {
                // Live criada pela conta: endereço e chave automáticos.
                url = pendingAccountUrl;
                pendingAccountUrl = null;
                accountLive = true;
                applyChatMode();
                applyVoiceGender();
                ChatReader.get().startYouTube(ytAuth,
                        ytLive.currentLiveChatId());
            } else {
                String key = etKey.getText().toString().trim();
                url = rbYoutube.isChecked()
                        ? "rtmp://a.rtmp.youtube.com/live2/" + key
                        : "rtmp://live.twitch.tv/app/" + key;
                if (!rbYoutube.isChecked()
                        && !etChannel.getText().toString().trim().isEmpty()) {
                    connectChat();
                }
            }
            svc.putExtra("url", url);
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
                }
            }));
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
    }

    @Override
    public void onMessage(String user, String text) {
        if (chatVoiceMode()) {
            // Modo voz: só lê em voz alta, não mostra o texto.
            VoiceReader.get(this).speakChat(user, text);
            return;
        }
        // Modo texto: só mostra na tela, não lê em voz alta.
        runOnUiThread(() -> {
            chatLog.append(user).append(": ").append(text).append("\n");
            if (chatLog.length() > 3000) {
                chatLog.delete(0, chatLog.length() - 3000);
            }
            tvChat.setText(chatLog.toString());
        });
    }

    @Override
    public void onChatStatus(String text) {
        runOnUiThread(() -> tvChat.setText(chatVoiceMode() ? text
                : text + "\n" + chatLog));
    }

    @Override
    protected void onResume() {
        super.onResume();
        updater.onResume();
        refreshLiveLink();
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(tick);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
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
        TextView view = label(text, 19, Color.rgb(255, 200, 90));
        view.setPadding(0, 34, 0, 6);
        return view;
    }

    private RadioButton radio(String text) {
        RadioButton view = new RadioButton(this);
        view.setText(text);
        view.setTextColor(Color.WHITE);
        view.setTextSize(17);
        return view;
    }

    private Button button(String text) {
        Button view = new Button(this);
        view.setText(text);
        view.setTextSize(17);
        view.setAllCaps(false);
        return view;
    }
}
