package com.obs.livevr;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.media.projection.MediaProjection;
import android.media.MediaRecorder;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import com.pedro.common.ConnectChecker;
import com.pedro.encoder.input.audio.CustomAudioEffect;
import com.pedro.encoder.input.sources.audio.AudioSource;
import com.pedro.encoder.input.sources.audio.InternalAudioSource;
import com.pedro.encoder.input.sources.audio.MicrophoneSource;
import com.pedro.encoder.input.sources.audio.MixAudioSource;
import com.pedro.encoder.input.sources.video.NoVideoSource;
import com.pedro.encoder.input.sources.video.ScreenSource;
import com.pedro.library.multiple.MultiStream;
import com.pedro.library.multiple.MultiType;
import com.pedro.library.view.TakePhotoCallback;
import com.pedro.common.StreamingStatsReport;
import com.pedro.library.util.QueueAwareBitrateAdapter;

// Serviço em primeiro plano que segura a captura de tela e transmite via RTMP
// para YouTube ou Twitch, com áudio do jogo + microfone misturados (MixAudioSource).
public class LiveService extends Service {
    public static volatile String status = "Pronto para começar.";
    public static volatile boolean streaming = false;
    public static volatile long startedAt = 0;
    // Replay buffer (igual PS5/Xbox): grava continuamente em pedaços de 30s
    // e guarda os últimos 3 minutos para salvar quando o Pedro apertar.
    public static volatile boolean bufferOn = false;
    public static volatile String bufferStatus = "Replay desligado.";
    public static volatile long bufferStartedAt = 0;
    public static volatile boolean bufferSaving = false;

    private static final int SEGMENT_MS = 30000;
    // 8 pedaços completos (4 min) + o atual: com só 6, ao salvar
    // 3 minutos o pedaço mais antigo já podia ter sido apagado ou
    // o atual ainda estava curto, e o replay saía faltando/falhava.
    private static final int MAX_SEGMENTS = 9;

    private static volatile LiveService instance;
    // MultiStream: um codificador só enviando para até 3 destinos
    // RTMP ao mesmo tempo (YouTube, Twitch, TikTok). Se um destino
    // cair, os outros continuam.
    private MultiStream stream;
    private String[] destNames = new String[0];
    private final boolean[] destLive = new boolean[3];
    private final String[] destState = new String[3];

    // Tira um print do quadro atual da captura (a tela do jogo/live).
    // Usado para a capa automatica da live no YouTube.
    public static boolean takeFramePhoto(TakePhotoCallback callback) {
        LiveService service = instance;
        if (service == null || service.stream == null) return false;
        try {
            service.stream.getGlInterface().takePhoto(callback);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
    private MediaProjection projection;
    private boolean prepared = false;
    private String preparedConfig = "720/60";
    private QueueAwareBitrateAdapter bitrateAdapter;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<File> segments = new ArrayList<>();
    // Pedaços que estão sendo salvos: a rotação e o parar de gravar
    // NÃO podem apagá-los no meio do salvamento (era uma das causas
    // do replay de 3 minutos não salvar: copiar 6 pedaços demora e
    // a rotação apagava os mais antigos antes da cópia chegar neles).
    private final java.util.Set<File> protectedSegments =
            java.util.Collections.synchronizedSet(new java.util.HashSet<>());
    private File currentSegment;
    private final Runnable rotateSegment = this::rotateSegment;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        // Aviso de chat (modo texto) sai daqui tambem, mesmo com a
        // tela principal em segundo plano e o Pedro dentro do jogo:
        // so a notificacao de sistema do Quest, sem escurecer nada.
        ChatNoticeManager.get(this).init();
        ConnectChecker[] checkers = new ConnectChecker[]{
                new DestinationChecker(0), new DestinationChecker(1),
                new DestinationChecker(2)};
        stream = new MultiStream(getBaseContext(), checkers,
                null, null, null,
                new NoVideoSource(), new MicrophoneSource());
        // A captura só gera quadros quando a tela muda; força render
        // contínuo na taxa escolhida (ajustado em prepareForQuality).
        stream.getGlInterface().setForceRender(true, 60);
        try {
            // Preparo inicial sem efeitos; o tratamento de cada modo
            // de audio e aplicado na hora de comecar (ver
            // changeAudioSourceClean): modos normais com
            // cancelamento de eco + supressao de ruido ligados
            // (sem isso o chiado/barulhinho de fundo do microfone
            // vai direto para a live), Vozes experimental cru.
            String quality = getSharedPreferences("obs_live_vr",
                    MODE_PRIVATE).getString("live_quality", "720");
            String fps = getSharedPreferences("obs_live_vr",
                    MODE_PRIVATE).getString("live_fps", "60");
            prepared = prepareForQuality(quality, fps, false);
        } catch (Exception e) {
            prepared = false;
        }
        if (!prepared) status = "Este aparelho não aceitou a configuração de vídeo/áudio.";
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_NOT_STICKY;
        if ("STOP".equals(intent.getAction())) {
            stopLive();
            if (!bufferOn) stopSelf();
            return START_NOT_STICKY;
        }
        if ("BUFFER_STOP".equals(intent.getAction())) {
            stopBuffer();
            if (!streaming && !bufferSaving) stopSelf();
            return START_NOT_STICKY;
        }
        if ("BUFFER_START_LIVE".equals(intent.getAction())) {
            // Live já andando: o replay usa a mesma captura, sem
            // pedir permissão de novo nem derrubar a transmissão.
            startForegroundWithNotification();
            if (!bufferOn) {
                clearOldBuffer();
                bufferOn = true;
                bufferStartedAt = System.currentTimeMillis();
                bufferStatus = "🔴 Gravando o replay em segundo plano "
                        + "(últimos 3 minutos).";
                startBufferRecording();
            }
            return START_STICKY;
        }
        if ("SAVE_REPLAY".equals(intent.getAction())) {
            int seconds = intent.getIntExtra("seconds", 30);
            boolean stories = intent.getBooleanExtra("stories", false);
            saveReplay(seconds, stories);
            return START_STICKY;
        }
        boolean bufferOnly = "BUFFER_START".equals(intent.getAction());
        if (bufferOnly && bufferOn) {
            bufferStatus = "🔴 Já está gravando o replay.";
            return START_STICKY;
        }
        if (bufferOnly && streaming) {
            // Nunca trocar a captura no meio da live: grava com a
            // captura que já está andando.
            startForegroundWithNotification();
            clearOldBuffer();
            bufferOn = true;
            bufferStartedAt = System.currentTimeMillis();
            bufferStatus = "🔴 Gravando o replay em segundo plano "
                    + "(últimos 3 minutos).";
            startBufferRecording();
            return START_STICKY;
        }
        startForegroundWithNotification();
        if (!prepared) {
            status = "Configuração de vídeo/áudio recusada neste aparelho.";
            return START_NOT_STICKY;
        }
        try {
            stopAllDestinations();
            // Qualidade escolhida na tela Fazer live (720p ou
            // 1080p): reprepara o encoder antes de começar, sem
            // mexer em live já andando. Se o replay estava
            // gravando, para a gravação e ela recomeça depois
            // (startBufferRecording mais abaixo).
            // Replay sozinho usa a qualidade escolhida no Replay;
            // live usa a qualidade da live.
            String quality = bufferOnly
                    ? intent.getStringExtra("replay_quality")
                    : intent.getStringExtra("live_quality");
            if (quality == null) {
                quality = getSharedPreferences("obs_live_vr",
                        MODE_PRIVATE).getString(bufferOnly
                                ? "replay_quality" : "live_quality",
                                "720");
            }
            String fps = intent.getStringExtra("live_fps");
            if (fps == null) {
                fps = getSharedPreferences("obs_live_vr",
                        MODE_PRIVATE).getString("live_fps", "60");
            }
            boolean vertical = intent.getBooleanExtra("vertical", false)
                    && !bufferOnly;
            String wantedConfig = quality + "/" + fps
                    + (vertical ? "/v" : "/h");
            if (!wantedConfig.equals(preparedConfig)) {
                if (stream.isRecording()) {
                    try { stream.stopRecord(); } catch (Exception ignored) { }
                }
                prepared = prepareForQuality(quality, fps, vertical);
                if (!prepared) {
                    status = "Este aparelho não aceitou a qualidade "
                            + "escolhida. Tente 720p.";
                    return START_NOT_STICKY;
                }
            }
            if (projection != null) projection.stop();
            MediaProjectionManager mpm = getSystemService(MediaProjectionManager.class);
            int resultCode = intent.getIntExtra("result_code", 0);
            Intent resultData = intent.getParcelableExtra("result_data");
            projection = mpm.getMediaProjection(resultCode, resultData);
            if (projection == null) {
                status = "Não consegui pegar a captura de tela. Tente de novo.";
                return START_NOT_STICKY;
            }
            stream.changeVideoSource(new ScreenSource(getApplicationContext(), projection));
            String audio = intent.getStringExtra("audio_mode");
            // Captura interna (RootEncoder/AudioPlaybackCapture): pede
            // todos os usos que a plataforma permite capturar (jogo,
            // mídia e desconhecido). Voz de comunicação (chat de voz/
            // ligação de outro app) o Android/Meta exclui da captura
            // por privacidade: nenhum app de live consegue pegá-la
            // direto, nem pedindo esse uso.
            if ("jogo".equals(audio)) {
                // So jogo: sem microfone, sem tratamento.
                changeAudioSourceClean(new InternalAudioSource(projection, null), false);
            } else if ("microfone".equals(audio)) {
                // So microfone: cancelamento de eco + supressao de
                // ruido do Android ligados e gate suave, para o
                // barulhinho de fundo sumir quando ninguem fala.
                MicrophoneSource mic = new MicrophoneSource();
                mic.setAudioEffect(new NoiseGate(200, 700, 0.15f, false));
                changeAudioSourceClean(mic, true);
            } else if ("experimental".equals(audio)) {
                // Vozes (experimental): para jogos como ExfilZone, em
                // que a voz dos amigos nao entra na captura interna.
                // Caminho legitimo: o microfone captando os
                // alto-falantes do Quest (usar sem fone, volume alto).
                // - UNPROCESSED: fonte mais crua, sem cancelamento de
                //   eco, sem supressao de ruido e sem ganho automatico
                //   abafando a voz dos amigos (prepareAudio tambem
                //   vai com echo/noise desligados).
                // - Ganho do microfone bem alto (2.6x) para a voz dos
                //   amigos ficar audivel; jogo interno mais baixo
                //   (0.55x) para a voz se destacar e reduzir a
                //   duplicacao/eco do som do jogo.
                // - Limiter suave no resultado: segura os picos
                //   quando o Pedro fala perto do microfone, sem
                //   estourar/distorcer a live.
                // - Gate leve (sem supressao do Android, que
                //   apagaria os amigos): no silencio abaixa o
                //   barulhinho de fundo amplificado pelo ganho,
                //   sem fechar de vez para nao perder voz baixa.
                // Pode dar eco; por isso e opcao separada e rotulada,
                // nunca o padrao.
                MixAudioSource mix = new MixAudioSource(projection, null,
                        MediaRecorder.AudioSource.UNPROCESSED);
                mix.setMicrophoneVolume(2.6f);
                mix.setInternalVolume(0.55f);
                mix.setAudioEffect(new NoiseGate(500, 1600, 0.30f, true));
                changeAudioSourceClean(mix, false);
            } else {
                // Padrão: áudio do jogo + microfone juntos, com
                // cancelamento de eco + supressao de ruido do
                // Android ligados (antes iam desligados e o
                // chiado do microfone aparecia no fundo da live)
                // e gate suave no resultado: com o jogo tocando ou
                // o Pedro falando nao mexe; no silencio abaixa o
                // ruido de fundo.
                MixAudioSource mix = new MixAudioSource(projection, null,
                        MediaRecorder.AudioSource.DEFAULT);
                mix.setAudioEffect(new NoiseGate(250, 900, 0.22f, false));
                changeAudioSourceClean(mix, true);
            }
            if (bufferOnly) {
                startBuffer();
                return START_STICKY;
            }
            String[] urls = intent.getStringArrayExtra("urls");
            String[] names = intent.getStringArrayExtra("names");
            if (urls == null || urls.length == 0) {
                String single = intent.getStringExtra("url");
                urls = single == null ? new String[0]
                        : new String[]{single};
                names = new String[]{"Live"};
            }
            destNames = names == null ? new String[0] : names;
            for (int i = 0; i < 3; i++) {
                destLive[i] = false;
                destState[i] = i < urls.length ? "conectando" : null;
            }
            updateDestStatus();
            for (int i = 0; i < urls.length && i < 3; i++) {
                stream.startStream(MultiType.RTMP, i, urls[i]);
            }
            // Se o replay estava ligado, ele continua gravando durante a live.
            if (bufferOn && !stream.isRecording()) startBufferRecording();
        } catch (Exception e) {
            status = "Erro ao iniciar a live: " + e.getMessage();
            streaming = false;
        }
        return START_STICKY;
    }

    // Prepara vídeo+áudio na qualidade e taxa de quadros
    // escolhidas. Padrão recomendado: 720p a 60 quadros — jogo de
    // tiro fica liso sem pesar no Quest nem na internet. Bitrates
    // equilibrados (faixa que YouTube/Twitch recomendam, sem
    // exagerar: bitrate alto demais em internet fraca faz a live
    // travar para quem assiste):
    //   720p30 4,5 Mbps | 720p60 6 Mbps
    //   1080p30 8 Mbps  | 1080p60 12 Mbps
    // Keyframe a cada 2s, como o YouTube pede. As duas resoluções
    // são 16:9, mesma proporção da captura: nada estica. Se o
    // aparelho recusar a combinação, desce um degrau de cada vez
    // (1080p60 -> 1080p30 -> 720p60 -> 720p30) em vez de não
    // transmitir.
    // Bitrate adaptativo: se a internet apertar durante a live, o
    // adaptador da biblioteca percebe a fila de envio enchendo e
    // baixa o bitrate do vídeo sozinho (e volta a subir quando a
    // rede melhora), em vez de a live travar/engasgar.
    private boolean prepareForQuality(String quality, String fpsText,
                                      boolean vertical) {
        boolean fullHd = "1080".equals(quality);
        int fps = "30".equals(fpsText) ? 30 : 60;
        int bitrateKbps = fullHd ? (fps == 60 ? 12000 : 8000)
                : (fps == 60 ? 6000 : 4500);
        try {
            // Render forçado na mesma taxa do encoder: sem isso a
            // captura entrega menos quadros do que o encoder pede e
            // a live fica pouco fluida mesmo a 60.
            stream.getGlInterface().setForceRender(true, fps);
            // TikTok sozinho: formato em pe 9:16 (720x1280 ou
            // 1080x1920). Junto com outras plataformas o codificador
            // fica deitado 16:9 para todos.
            int width = vertical ? (fullHd ? 1080 : 720)
                    : (fullHd ? 1920 : 1280);
            int height = vertical ? (fullHd ? 1920 : 1280)
                    : (fullHd ? 1080 : 720);
            boolean ok = stream.prepareVideo(width, height,
                    bitrateKbps * 1000, fps, 2, 0)
                    && stream.prepareAudio(44100, true, 128 * 1000,
                            false, false);
            if (ok) {
                preparedConfig = (fullHd ? "1080" : "720") + "/" + fps
                        + (vertical ? "/v" : "/h");
                // Orçamento total na rede = vídeo + áudio (128 kbps);
                // o adaptador devolve o total e descontamos o áudio
                // antes de aplicar no encoder de vídeo. Piso de 1/4
                // do alvo para a imagem não desmanchar.
                final int maxWire = bitrateKbps * 1000 + 128 * 1000;
                bitrateAdapter = new QueueAwareBitrateAdapter(
                        maxWire, maxWire / 4, adapted -> {
                    if (stream != null && stream.isStreaming()) {
                        stream.setVideoBitrateOnFly(Math.max(500 * 1000,
                                adapted - 128 * 1000));
                    }
                });
                return true;
            }
        } catch (Exception ignored) {
        }
        if (fullHd && fps == 60) {
            status = "1080p a 60 quadros não foi aceito neste "
                    + "aparelho; usando 1080p a 30 quadros.";
            return prepareForQuality("1080", "30", vertical);
        }
        if (fullHd) {
            status = "1080p não foi aceito neste aparelho; "
                    + "usando 720p a 60 quadros.";
            return prepareForQuality("720", "60", vertical);
        }
        if (fps == 60) {
            status = "60 quadros não foi aceito neste aparelho; "
                    + "usando 30 quadros.";
            return prepareForQuality("720", "30", vertical);
        }
        return false;
    }

    // Troca a fonte de audio ja com o tratamento certo do modo.
    // clean=true liga cancelamento de eco + supressao de ruido do
    // Android na sessao de gravacao; clean=false deixa cru.
    // Detalhe da biblioteca: changeAudioSource inicializa a fonte
    // nova copiando echo/noise da fonte atual, e a fonte so le os
    // campos ao iniciar a gravacao. Por isso ajusta a atual antes
    // da troca (vale mesmo se o replay ja estava gravando e a
    // troca reinicia a fonte na hora) e a nova depois dela.
    private void changeAudioSourceClean(AudioSource source, boolean clean) {
        try {
            AudioSource current = stream.getAudioSource();
            if (current != null) {
                current.setEchoCanceler(clean);
                current.setNoiseSuppressor(clean);
            }
        } catch (Exception ignored) {
        }
        stream.changeAudioSource(source);
        source.setEchoCanceler(clean);
        source.setNoiseSuppressor(clean);
    }

    private void startForegroundWithNotification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(new NotificationChannel(
                    "live", "Transmissão ao vivo", NotificationManager.IMPORTANCE_LOW));
        }
        Notification notification = new Notification.Builder(this, "live")
                .setContentTitle("OBS Live VR")
                .setContentText("Transmitindo a tela do Quest")
                .setSmallIcon(android.R.drawable.presence_video_online)
                .build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, notification,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                            | android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } else {
            startForeground(1, notification);
        }
    }

    // ---------- Replay buffer ----------
    // Pasta privada persistente, NÃO cache: o sistema pode apagar
    // o cache a qualquer hora (e apagava pedaços do replay).
    private File bufferDir() {
        File dir = new File(getFilesDir(), "replay-buffer");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private void clearOldBuffer() {
        synchronized (segments) {
            java.util.Iterator<File> it = segments.iterator();
            while (it.hasNext()) {
                File segment = it.next();
                if (!protectedSegments.contains(segment)) {
                    segment.delete();
                    it.remove();
                }
            }
        }
        // Limpa também a pasta antiga de cache das versões anteriores.
        File oldCache = new File(getCacheDir(), "replay");
        File[] old = oldCache.listFiles();
        if (old != null) {
            for (File file : old) file.delete();
        }
    }

    private void startBuffer() {
        clearOldBuffer();
        bufferOn = true;
        bufferStartedAt = System.currentTimeMillis();
        bufferStatus = "🔴 Gravando o replay em segundo plano "
                + "(últimos 3 minutos).";
        startBufferRecording();
    }

    private void toast(String message) {
        handler.post(() -> Toast.makeText(getApplicationContext(),
                message, Toast.LENGTH_LONG).show());
    }

    private void startBufferRecording() {
        if (!prepared || stream.isRecording()) return;
        try {
            currentSegment = new File(bufferDir(),
                    "seg-" + System.currentTimeMillis() + ".mp4");
            stream.startRecord(currentSegment.getAbsolutePath(), status -> {
            });
            handler.removeCallbacks(rotateSegment);
            handler.postDelayed(rotateSegment, SEGMENT_MS);
        } catch (Exception e) {
            bufferStatus = "⚠️ Replay não conseguiu gravar: "
                    + e.getMessage();
            toast(bufferStatus);
        }
    }

    private void rotateSegment() {
        if (!bufferOn) return;
        try {
            if (stream.isRecording()) stream.stopRecord();
        } catch (Exception ignored) {
        }
        if (currentSegment != null && currentSegment.exists()
                && currentSegment.length() > 0) {
            synchronized (segments) {
                segments.add(currentSegment);
            }
        }
        synchronized (segments) {
            while (segments.size() > MAX_SEGMENTS - 1) {
                File old = null;
                for (File segment : segments) {
                    if (!protectedSegments.contains(segment)) {
                        old = segment;
                        break;
                    }
                }
                if (old == null) break;
                segments.remove(old);
                old.delete();
            }
        }
        handler.postDelayed(this::startBufferRecording, 600);
    }

    private void stopBuffer() {
        boolean wasOn = bufferOn;
        bufferOn = false;
        bufferStartedAt = 0;
        handler.removeCallbacks(rotateSegment);
        try {
            if (stream != null && stream.isRecording()) stream.stopRecord();
        } catch (Exception ignored) {
        }
        // Parar de gravar NÃO apaga o que já gravou: os pedaços
        // ficam guardados e ainda dá para salvar os últimos
        // 30s/1min/3min depois de parar. Só somem quando começar
        // a gravar de novo (aí é uma gravação nova).
        if (currentSegment != null && currentSegment.exists()
                && currentSegment.length() > 0) {
            synchronized (segments) {
                segments.add(currentSegment);
            }
        }
        currentSegment = null;
        if (wasOn) {
            bufferStatus = "⏹ Gravação parada. O que gravou ficou "
                    + "guardado: salve os últimos 30s, 1 min ou 3 min, "
                    + "ou toque em Começar a gravar para gravar de novo.";
        }
    }

    // Salva os últimos 30s, 1min ou 3min NA GALERIA DO APLICATIVO
    // (aba Galeria), num vídeo só, sem mandar direto para a galeria
    // do Quest — isso só acontece depois do corte/configuração.
    // Correções do replay que não salvava:
    // - pedaços fora do cache (o sistema apagava o cache);
    // - pedaços protegidos durante o salvamento (a rotação apagava
    //   os antigos enquanto a cópia de 3 minutos ainda andava);
    // - espera o gravador fechar o pedaço atual (tamanho estável e
    //   duração legível) antes de juntar;
    // - guarda 4 minutos de pedaços para 3 minutos caberem;
    // - junta tudo num arquivo só e confere a duração no fim;
    // - se falhar, avisa na tela/toast com o motivo e guarda os
    //   pedaços na Galeria do app para não perder o vídeo.
    private void saveReplay(int seconds, boolean stories) {
        if (bufferSaving) {
            bufferStatus = "⏳ Já estou salvando um replay. "
                    + "Espere terminar para salvar outro.";
            toast(bufferStatus);
            return;
        }
        // Fecha o pedaço atual para ele entrar no salvamento.
        handler.removeCallbacks(rotateSegment);
        try {
            if (stream != null && stream.isRecording()) stream.stopRecord();
        } catch (Exception ignored) {
        }
        if (currentSegment != null && currentSegment.exists()
                && currentSegment.length() > 0) {
            synchronized (segments) {
                segments.add(currentSegment);
            }
            currentSegment = null;
        }
        final List<File> snapshot;
        synchronized (segments) {
            snapshot = new ArrayList<>(segments);
        }
        if (snapshot.isEmpty()) {
            bufferStatus = "⚠️ Não salvou: ainda não tem nada gravado. "
                    + "Toque em Começar a gravar, jogue um pouco e "
                    + "salve de novo.";
            toast(bufferStatus);
            if (bufferOn) handler.postDelayed(this::startBufferRecording, 600);
            return;
        }
        bufferSaving = true;
        bufferStatus = "⏳ Salvando o replay de " + seconds
                + " segundos na Galeria do aplicativo...";
        toast(bufferStatus);
        if (bufferOn) handler.postDelayed(this::startBufferRecording, 600);
        new Thread(() -> {
            List<File> selected = new ArrayList<>();
            try {
                // Espera os pedaços fecharem de verdade.
                for (File segment : snapshot) waitStable(segment);
                // Pega do mais novo para trás até juntar o tempo
                // pedido (pela duração real de cada pedaço).
                long totalMs = 0;
                for (int i = snapshot.size() - 1; i >= 0; i--) {
                    File segment = snapshot.get(i);
                    if (!segment.exists() || segment.length() == 0) {
                        continue;
                    }
                    selected.add(0, segment);
                    long duration = VideoLibrary.durationMs(segment);
                    totalMs += duration > 0 ? duration : SEGMENT_MS;
                    if (totalMs >= seconds * 1000L) break;
                }
                if (selected.isEmpty()) {
                    throw new Exception("os pedaços gravados sumiram "
                            + "ou ficaram vazios");
                }
                protectedSegments.addAll(selected);
                String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss",
                        Locale.getDefault()).format(new Date());
                File gallery = VideoLibrary.galleryDir(this);
                File merged = new File(gallery,
                        "replay-" + stamp + "-" + seconds + "s.mp4");
                VideoLibrary.mergeSegments(selected, merged);
                long savedMs = VideoLibrary.durationMs(merged);
                if (stories) {
                    File storiesFile = new File(gallery,
                            "replay-" + stamp + "-" + seconds
                                    + "s-stories.mp4");
                    VideoLibrary.trimConvert(this, merged, 0, 0, true,
                            getSharedPreferences("obs_live_vr",
                                    MODE_PRIVATE).getString(
                                    "replay_quality", "720"),
                            storiesFile, new VideoLibrary.Callback() {
                                @Override
                                public void onDone(File file,
                                                   String message) {
                                    merged.delete();
                                    bufferSaving = false;
                                    protectedSegments.removeAll(selected);
                                    bufferStatus = "✅ Replay salvo na "
                                            + "Galeria do aplicativo ("
                                            + VideoLibrary.formatDuration(
                                            VideoLibrary.durationMs(file))
                                            + ", em pé). Abra a "
                                            + "aba Galeria para cortar e "
                                            + "mandar para a galeria do Quest.";
                                    toast(bufferStatus);
                                }

                                @Override
                                public void onError(String message) {
                                    bufferSaving = false;
                                    protectedSegments.removeAll(selected);
                                    bufferStatus = "⚠️ O replay salvou "
                                            + "no formato normal ("
                                            + VideoLibrary.formatDuration(
                                            savedMs)
                                            + "), mas não deu para "
                                            + "converter para em pé: "
                                            + message
                                            + " Ele está na aba Galeria.";
                                    toast(bufferStatus);
                                }
                            });
                    return;
                }
                bufferSaving = false;
                protectedSegments.removeAll(selected);
                bufferStatus = "✅ Replay salvo na Galeria do "
                        + "aplicativo: " + VideoLibrary.formatDuration(savedMs)
                        + " de vídeo. Abra a aba Galeria para cortar, "
                        + "escolher o formato e mandar para a galeria "
                        + "do Quest.";
                toast(bufferStatus);
            } catch (Exception e) {
                // Não perde o vídeo em silêncio: guarda os pedaços
                // na Galeria do app e avisa o motivo na tela.
                int kept = 0;
                try {
                    String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss",
                            Locale.getDefault()).format(new Date());
                    File gallery = VideoLibrary.galleryDir(this);
                    List<File> toKeep = selected.isEmpty()
                            ? snapshot : selected;
                    for (int i = 0; i < toKeep.size(); i++) {
                        File part = toKeep.get(i);
                        if (part.exists() && part.length() > 0) {
                            VideoLibrary.copyFile(part, new File(gallery,
                                    "replay-" + stamp + "-parte"
                                            + (i + 1) + ".mp4"));
                            kept++;
                        }
                    }
                } catch (Exception ignored) {
                }
                bufferSaving = false;
                protectedSegments.removeAll(selected);
                bufferStatus = "⚠️ Não consegui juntar o replay num "
                        + "vídeo só: " + e.getMessage() + ". "
                        + (kept > 0
                        ? "Guardei " + kept + " pedaço(s) na aba "
                        + "Galeria para você não perder o vídeo."
                        : "Nenhum pedaço pôde ser guardado.");
                toast(bufferStatus);
            }
        }).start();
    }

    // Espera o arquivo parar de crescer e abrir como vídeo (o
    // gravador fecha o MP4 um pouco depois do stopRecord).
    private void waitStable(File file) {
        long lastSize = -1;
        int stableChecks = 0;
        for (int i = 0; i < 25; i++) {
            if (!file.exists()) return;
            long size = file.length();
            if (size > 0 && size == lastSize
                    && VideoLibrary.durationMs(file) > 0) {
                if (++stableChecks >= 2) return;
            } else {
                stableChecks = 0;
            }
            lastSize = size;
            try {
                Thread.sleep(400);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void stopAllDestinations() {
        if (stream == null) return;
        for (int i = 0; i < 3; i++) {
            try {
                stream.stopStream(MultiType.RTMP, i);
            } catch (Exception ignored) {
            }
            destLive[i] = false;
        }
    }

    private void stopLive() {
        stopAllDestinations();
        streaming = false;
        startedAt = 0;
        status = "Live encerrada.";
    }

    private boolean anyDestLive() {
        for (boolean live : destLive) if (live) return true;
        return false;
    }

    // Estado de cada destino, visivel na tela Fazer live:
    // "YouTube: ao vivo \u2022 Twitch: conectando".
    private void updateDestStatus() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < destNames.length && i < 3; i++) {
            if (destState[i] == null) continue;
            if (sb.length() > 0) sb.append("  \u2022  ");
            sb.append(destNames[i]).append(": ").append(destState[i]);
        }
        if (sb.length() > 0) status = sb.toString();
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        stopBuffer();
        stopLive();
        try {
            if (stream != null) stream.release();
        } catch (Exception ignored) {
        }
        if (projection != null) projection.stop();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // Um vigia por destino: se uma plataforma cair, so ela para;
    // as outras continuam ao vivo.
    private class DestinationChecker implements ConnectChecker {
        private final int index;

        DestinationChecker(int index) {
            this.index = index;
        }

        private String name() {
            return index < destNames.length ? destNames[index] : "Live";
        }

        @Override public void onConnectionStarted(String url) {
            destState[index] = "conectando";
            updateDestStatus();
        }

        @Override public void onStreamingStats(StreamingStatsReport report) {
            // Bitrate adaptativo so com um destino: com varios, o
            // codificador e o mesmo e baixar por causa de um
            // prejudicaria os outros.
            QueueAwareBitrateAdapter adapter = bitrateAdapter;
            if (adapter != null && streaming && destNames.length == 1) {
                try { adapter.onStreamingStats(report); }
                catch (Exception ignored) { }
            }
        }

        @Override public void onConnectionSuccess() {
            destLive[index] = true;
            destState[index] = "ao vivo";
            streaming = true;
            if (startedAt == 0) {
                startedAt = System.currentTimeMillis();
            }
            if (bitrateAdapter != null && destNames.length == 1) {
                try { bitrateAdapter.reset(); } catch (Exception ignored) { }
            }
            updateDestStatus();
        }

        @Override public void onConnectionFailed(String reason) {
            destLive[index] = false;
            destState[index] = "caiu (" + reason
                    + "; confira a chave e a internet)";
            try {
                stream.stopStream(MultiType.RTMP, index);
            } catch (Exception ignored) {
            }
            streaming = anyDestLive();
            if (!streaming) startedAt = 0;
            updateDestStatus();
        }

        @Override public void onDisconnect() {
            if (destLive[index]) destState[index] = "desconectou";
            destLive[index] = false;
            streaming = anyDestLive();
            if (!streaming && destNames.length > 0) {
                // Mantem o estado de cada destino na tela.
                updateDestStatus();
            }
        }

        @Override public void onAuthError() {
            destLive[index] = false;
            destState[index] = "chave recusada pela plataforma";
            streaming = anyDestLive();
            updateDestStatus();
        }

        @Override public void onAuthSuccess() {
        }
    }

    // Limiter suave (soft-knee) para o modo Vozes (experimental):
    // abaixo do limiar nao mexe em nada; acima, comprime forte o
    // excesso para a voz perto do microfone nao estourar a live.
    // PCM 16-bit little-endian, no proprio buffer.
    static class SoftLimiter extends CustomAudioEffect {
        private static final int THRESHOLD = 22000; // ~0.67 do maximo
        private static final int CEILING = 32000;

        @Override
        public byte[] process(byte[] pcmBuffer) {
            for (int i = 0; i + 1 < pcmBuffer.length; i += 2) {
                int sample = (pcmBuffer[i] & 0xFF) | (pcmBuffer[i + 1] << 8);
                int abs = Math.abs(sample);
                if (abs > THRESHOLD) {
                    int limited = THRESHOLD + (abs - THRESHOLD) / 4;
                    if (limited > CEILING) limited = CEILING;
                    sample = sample < 0 ? -limited : limited;
                    pcmBuffer[i] = (byte) (sample & 0xFF);
                    pcmBuffer[i + 1] = (byte) ((sample >> 8) & 0xFF);
                }
            }
            return pcmBuffer;
        }
    }

    // Gate/expansor suave contra o barulhinho de fundo: mede o
    // nivel (RMS) de cada bloco; abaixo do limiar baixo abaixa o
    // ganho ate o piso (nunca zero, para nao cortar voz baixa nem
    // deixar o fundo "respirando"), acima do limiar alto nao mexe
    // em nada, e entre os dois interpola macio. Envelope com
    // ataque rapido (nao come o comeco da fala) e soltura lenta
    // (nao bombeia nas pausas entre palavras); ganho rampado por
    // amostra para nao dar clique. PCM 16-bit estereo, no proprio
    // buffer. Com limit=true aplica tambem o limiter suave do
    // modo Vozes (experimental) depois do gate.
    static class NoiseGate extends CustomAudioEffect {
        private final double lowThreshold;
        private final double highThreshold;
        private final float floorGain;
        private final boolean limit;
        private double envelope = 0;
        private float gain = 1f;

        NoiseGate(double lowThreshold, double highThreshold,
                  float floorGain, boolean limit) {
            this.lowThreshold = lowThreshold;
            this.highThreshold = highThreshold;
            this.floorGain = floorGain;
            this.limit = limit;
        }

        @Override
        public byte[] process(byte[] pcmBuffer) {
            int frames = pcmBuffer.length / 4; // estereo 16-bit
            if (frames == 0) return pcmBuffer;
            double sumSquares = 0;
            for (int i = 0; i + 1 < frames * 4; i += 2) {
                int sample = (pcmBuffer[i] & 0xFF) | (pcmBuffer[i + 1] << 8);
                sumSquares += (double) sample * sample;
            }
            double rms = Math.sqrt(sumSquares / (frames * 2));
            // Blocos de ~46 ms: ataque quase imediato, soltura em
            // algumas centenas de ms.
            envelope += (rms - envelope) * (rms > envelope ? 0.7 : 0.12);
            float target;
            if (envelope <= lowThreshold) {
                target = floorGain;
            } else if (envelope >= highThreshold) {
                target = 1f;
            } else {
                double t = (envelope - lowThreshold)
                        / (highThreshold - lowThreshold);
                t = t * t * (3 - 2 * t); // smoothstep
                target = (float) (floorGain + (1f - floorGain) * t);
            }
            for (int f = 0; f < frames; f++) {
                gain += (target - gain) * 0.002f; // rampa ~11 ms
                for (int ch = 0; ch < 2; ch++) {
                    int i = f * 4 + ch * 2;
                    int sample = (pcmBuffer[i] & 0xFF) | (pcmBuffer[i + 1] << 8);
                    int out = Math.round(sample * gain);
                    if (limit) {
                        int abs = Math.abs(out);
                        if (abs > SoftLimiter.THRESHOLD) {
                            int limited = SoftLimiter.THRESHOLD
                                    + (abs - SoftLimiter.THRESHOLD) / 4;
                            if (limited > SoftLimiter.CEILING) {
                                limited = SoftLimiter.CEILING;
                            }
                            out = out < 0 ? -limited : limited;
                        }
                    }
                    if (out > 32767) out = 32767;
                    if (out < -32768) out = -32768;
                    pcmBuffer[i] = (byte) (out & 0xFF);
                    pcmBuffer[i + 1] = (byte) ((out >> 8) & 0xFF);
                }
            }
            return pcmBuffer;
        }
    }
}
