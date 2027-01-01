package com.obs.livevr;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.media.projection.MediaProjection;
import android.media.MediaRecorder;
import android.media.projection.MediaProjectionManager;
import android.content.ContentValues;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import com.pedro.common.ConnectChecker;
import com.pedro.encoder.input.audio.CustomAudioEffect;
import com.pedro.encoder.input.sources.audio.InternalAudioSource;
import com.pedro.encoder.input.sources.audio.MicrophoneSource;
import com.pedro.encoder.input.sources.audio.MixAudioSource;
import com.pedro.encoder.input.sources.video.NoVideoSource;
import com.pedro.encoder.input.sources.video.ScreenSource;
import com.pedro.library.generic.GenericStream;
import com.pedro.library.view.TakePhotoCallback;

// Serviço em primeiro plano que segura a captura de tela e transmite via RTMP
// para YouTube ou Twitch, com áudio do jogo + microfone misturados (MixAudioSource).
public class LiveService extends Service implements ConnectChecker {
    public static volatile String status = "Pronto para começar.";
    public static volatile boolean streaming = false;
    public static volatile long startedAt = 0;
    // Replay buffer (igual PS5/Xbox): grava continuamente em pedaços de 30s
    // e guarda os últimos 3 minutos para salvar quando o Pedro apertar.
    public static volatile boolean bufferOn = false;
    public static volatile String bufferStatus = "Replay desligado.";

    private static final int SEGMENT_MS = 30000;
    private static final int MAX_SEGMENTS = 7; // 6 completos (3 min) + o atual

    private static volatile LiveService instance;
    private GenericStream stream;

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
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<File> segments = new ArrayList<>();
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
        stream = new GenericStream(getBaseContext(), this,
                new NoVideoSource(), new MicrophoneSource());
        // A captura só gera quadros quando a tela muda; força render contínuo.
        stream.getGlInterface().setForceRender(true, 30);
        try {
            // echoCanceler=false, noiseSuppressor=false explicitos:
            // nenhum efeito do Android abafando o microfone (no modo
            // Vozes experimental isso apagaria a voz dos amigos
            // vindo dos alto-falantes).
            prepared = stream.prepareVideo(1280, 720, 4500 * 1000, 30, 2, 0)
                    && stream.prepareAudio(44100, true, 128 * 1000, false, false);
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
            if (!streaming) stopSelf();
            return START_NOT_STICKY;
        }
        if ("SAVE_REPLAY".equals(intent.getAction())) {
            int seconds = intent.getIntExtra("seconds", 30);
            saveReplay(seconds);
            return START_STICKY;
        }
        boolean bufferOnly = "BUFFER_START".equals(intent.getAction());
        startForegroundWithNotification();
        if (!prepared) {
            status = "Configuração de vídeo/áudio recusada neste aparelho.";
            return START_NOT_STICKY;
        }
        try {
            if (stream.isStreaming()) stream.stopStream();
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
                stream.changeAudioSource(new InternalAudioSource(projection, null));
            } else if ("microfone".equals(audio)) {
                stream.changeAudioSource(new MicrophoneSource());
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
                // Pode dar eco; por isso e opcao separada e rotulada,
                // nunca o padrao.
                MixAudioSource mix = new MixAudioSource(projection, null,
                        MediaRecorder.AudioSource.UNPROCESSED);
                mix.setMicrophoneVolume(2.6f);
                mix.setInternalVolume(0.55f);
                mix.setAudioEffect(new SoftLimiter());
                stream.changeAudioSource(mix);
            } else {
                // Padrão: áudio do jogo + microfone juntos.
                stream.changeAudioSource(new MixAudioSource(projection, null, MediaRecorder.AudioSource.DEFAULT));
            }
            if (bufferOnly) {
                startBuffer();
                return START_STICKY;
            }
            String url = intent.getStringExtra("url");
            status = "Conectando na plataforma...";
            stream.startStream(url);
            // Se o replay estava ligado, ele continua gravando durante a live.
            if (bufferOn && !stream.isRecording()) startBufferRecording();
        } catch (Exception e) {
            status = "Erro ao iniciar a live: " + e.getMessage();
            streaming = false;
        }
        return START_STICKY;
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
    private File bufferDir() {
        File dir = new File(getCacheDir(), "replay");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private void startBuffer() {
        bufferOn = true;
        bufferStatus = "Replay gravando em segundo plano (últimos 3 minutos).";
        startBufferRecording();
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
            bufferStatus = "Replay não conseguiu gravar: " + e.getMessage();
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
            segments.add(currentSegment);
        }
        while (segments.size() > MAX_SEGMENTS - 1) {
            File old = segments.remove(0);
            //noinspection ResultOfMethodCallIgnored
            old.delete();
        }
        handler.postDelayed(this::startBufferRecording, 600);
    }

    private void stopBuffer() {
        bufferOn = false;
        handler.removeCallbacks(rotateSegment);
        try {
            if (stream != null && stream.isRecording()) stream.stopRecord();
        } catch (Exception ignored) {
        }
        for (File segment : segments) {
            //noinspection ResultOfMethodCallIgnored
            segment.delete();
        }
        segments.clear();
        if (currentSegment != null) {
            //noinspection ResultOfMethodCallIgnored
            currentSegment.delete();
            currentSegment = null;
        }
        bufferStatus = "Replay desligado.";
    }

    // Salva os últimos 30s, 1min ou 3min na galeria (Movies/OBS Live VR).
    // Na v1 cada pedaço de 30s vai como um arquivo, na ordem; juntar tudo
    // num vídeo só fica para a próxima versão.
    private void saveReplay(int seconds) {
        if (!bufferOn) {
            bufferStatus = "Ative o replay primeiro para poder salvar.";
            return;
        }
        // Fecha o pedaço atual para ele entrar no salvamento.
        handler.removeCallbacks(rotateSegment);
        try {
            if (stream.isRecording()) stream.stopRecord();
        } catch (Exception ignored) {
        }
        if (currentSegment != null && currentSegment.exists()
                && currentSegment.length() > 0) {
            segments.add(currentSegment);
            currentSegment = null;
        }
        int wanted = Math.max(1, seconds / 30);
        int from = Math.max(0, segments.size() - wanted);
        List<File> toSave = new ArrayList<>(segments.subList(from, segments.size()));
        if (toSave.isEmpty()) {
            bufferStatus = "Ainda não tem gravação suficiente. Espere alguns segundos.";
            handler.postDelayed(this::startBufferRecording, 600);
            return;
        }
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.getDefault())
                .format(new Date());
        new Thread(() -> {
            int saved = 0;
            for (int i = 0; i < toSave.size(); i++) {
                String name = "replay-" + stamp + "-" + seconds + "s-parte" + (i + 1) + ".mp4";
                if (copyToGallery(toSave.get(i), name)) saved++;
            }
            bufferStatus = saved > 0
                    ? "Replay salvo na galeria: últimos " + seconds + " segundos ("
                    + saved + (saved == 1 ? " arquivo)." : " arquivos, na ordem).")
                    : "Não consegui salvar o replay na galeria.";
        }).start();
        handler.postDelayed(this::startBufferRecording, 600);
    }

    private boolean copyToGallery(File source, String displayName) {
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Video.Media.DISPLAY_NAME, displayName);
            values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.put(MediaStore.Video.Media.RELATIVE_PATH,
                        Environment.DIRECTORY_MOVIES + "/OBS Live VR");
            }
            Uri uri = getContentResolver().insert(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) return false;
            try (FileInputStream in = new FileInputStream(source);
                 OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out == null) return false;
                byte[] buffer = new byte[65536];
                int read;
                while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void stopLive() {
        try {
            if (stream != null && stream.isStreaming()) stream.stopStream();
        } catch (Exception ignored) {
        }
        streaming = false;
        startedAt = 0;
        status = "Live encerrada.";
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

    // ConnectChecker
    @Override public void onConnectionStarted(String url) {
        status = "Conectando na plataforma...";
    }

    @Override public void onConnectionSuccess() {
        streaming = true;
        startedAt = System.currentTimeMillis();
        status = "Enviando imagem para a plataforma...";
    }

    @Override public void onConnectionFailed(String reason) {
        streaming = false;
        status = "Falha na conexão: " + reason
                + " (confira a chave de transmissão e a internet)";
        try {
            if (stream != null && stream.isStreaming()) stream.stopStream();
        } catch (Exception ignored) {
        }
    }

    @Override public void onDisconnect() {
        if (streaming) status = "Conexão encerrada.";
        streaming = false;
    }

    @Override public void onAuthError() {
        streaming = false;
        status = "A plataforma recusou a chave de transmissão.";
    }

    @Override public void onAuthSuccess() {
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
}
