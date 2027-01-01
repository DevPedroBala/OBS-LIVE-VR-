package com.obs.livevr;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

import com.k2fsa.sherpa.onnx.GeneratedAudio;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsKittenModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsMatchaModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsPocketModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsZipVoiceModelConfig;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.concurrent.LinkedBlockingQueue;

// Voz propria do aplicativo, offline, para o Quest sem motor de voz do
// sistema: sherpa-onnx + Kokoro (vozes pt-BR pf_dora feminina e pm_alex
// masculina). O pacote de vozes (cerca de 132 MB) baixa uma unica vez,
// com progresso em portugues, fica guardado no aparelho e depois fala
// sem internet. Fonte publica oficial do sherpa-onnx no GitHub, com
// conferencia SHA-256 do arquivo baixado.
public class OfflineVoice {
    public interface StatusCallback {
        void onStatus(String message);
    }

    static final String MODEL_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/"
                    + "tts-models/kokoro-int8-multi-lang-v1_0.tar.bz2";
    static final long MODEL_BYTES = 132371493L;
    private static final String MODEL_SHA256 =
            "986f8279096a8feeba7debbb229c9d878cb52caed46ad53279b2a0557bf121d7";
    private static final String PREFIX = "kokoro-int8-multi-lang-v1_0/";
    // Kokoro v1.0: 42 = pf_dora (feminina pt-BR), 43 = pm_alex
    // (masculina pt-BR).
    static final int SID_FEMALE = 42;
    static final int SID_MALE = 43;

    private final Context context;
    private final File dir;
    private OfflineTts tts;
    private volatile boolean downloading = false;
    private volatile boolean speaking = false;
    private final LinkedBlockingQueue<String[]> queue =
            new LinkedBlockingQueue<>();
    private Thread worker;

    OfflineVoice(Context context) {
        this.context = context.getApplicationContext();
        dir = new File(this.context.getFilesDir(), "voz-kokoro-v1_0");
    }

    public boolean isInstalled() {
        return new File(dir, "model.int8.onnx").length() > 100_000_000L
                && new File(dir, "voices.bin").length() > 20_000_000L
                && new File(dir, "tokens.txt").exists()
                && new File(dir, "espeak-ng-data/phondata").exists();
    }

    public boolean isDownloading() {
        return downloading;
    }

    // Baixa e prepara as vozes uma unica vez. Se ja estiverem no
    // aparelho, avisa na hora. Falha de download nao quebra nada: avisa
    // em portugues e a pessoa pode tocar de novo para tentar outra vez.
    public synchronized void ensureDownloaded(StatusCallback callback) {
        if (isInstalled()) {
            if (callback != null) {
                callback.onStatus("Vozes do aplicativo prontas "
                        + "(funcionam sem internet).");
            }
            return;
        }
        if (downloading) {
            if (callback != null) {
                callback.onStatus("Baixando as vozes do aplicativo... "
                        + "aguarde terminar.");
            }
            return;
        }
        downloading = true;
        Thread thread = new Thread(() -> {
            try {
                downloadAndExtract(callback);
                if (callback != null) {
                    callback.onStatus("Vozes do aplicativo prontas! "
                            + "Toque em Ouvir a voz escolhida.");
                }
            } catch (Exception e) {
                if (callback != null) {
                    callback.onStatus("Não consegui baixar as vozes ("
                            + friendly(e) + "). Confira a internet do "
                            + "Quest e toque em Baixar as vozes para "
                            + "tentar de novo.");
                }
            } finally {
                downloading = false;
            }
        }, "voz-download");
        thread.setDaemon(true);
        thread.start();
    }

    private void downloadAndExtract(StatusCallback callback)
            throws Exception {
        File tmp = new File(context.getCacheDir(), "voz-kokoro.tar.bz2");
        HttpURLConnection conn = (HttpURLConnection)
                new URL(MODEL_URL).openConnection();
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(60000);
        conn.setInstanceFollowRedirects(true);
        int code = conn.getResponseCode();
        if (code < 200 || code >= 300) {
            throw new Exception("o servidor respondeu com o código " + code);
        }
        long total = conn.getContentLengthLong();
        if (total <= 0) total = MODEL_BYTES;
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        long done = 0;
        int lastPercent = -1;
        try (InputStream in = new BufferedInputStream(conn.getInputStream());
             OutputStream out = new FileOutputStream(tmp)) {
            byte[] buffer = new byte[65536];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                digest.update(buffer, 0, read);
                done += read;
                int percent = (int) (done * 100 / total);
                if (callback != null && percent != lastPercent
                        && percent % 2 == 0) {
                    lastPercent = percent;
                    callback.onStatus("Baixando as vozes do aplicativo "
                            + "(cerca de 132 MB, uma vez só): "
                            + percent + "%");
                }
            }
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : digest.digest()) hex.append(String.format("%02x", b));
        if (!MODEL_SHA256.equals(hex.toString())) {
            tmp.delete();
            throw new Exception("o arquivo baixado veio incompleto");
        }
        if (callback != null) {
            callback.onStatus("Download pronto. Preparando as vozes "
                    + "no aparelho...");
        }
        extract(tmp);
        tmp.delete();
        if (!isInstalled()) {
            throw new Exception("as vozes não ficaram completas no aparelho");
        }
    }

    // Extrai so o que a voz pt-BR usa (modelo, vozes, tokens, lexico
    // ingles e dados do espeak), pulando dicionarios de chines etc.
    private void extract(File tarBz2) throws Exception {
        if (!dir.exists()) dir.mkdirs();
        try (TarArchiveInputStream tar = new TarArchiveInputStream(
                new BZip2CompressorInputStream(
                        new BufferedInputStream(
                                new FileInputStream(tarBz2))))) {
            TarArchiveEntry entry;
            byte[] buffer = new byte[65536];
            while ((entry = tar.getNextEntry()) != null) {
                String name = entry.getName();
                if (!name.startsWith(PREFIX)) continue;
                String relative = name.substring(PREFIX.length());
                if (relative.isEmpty() || entry.isDirectory()) continue;
                boolean keep = relative.equals("model.int8.onnx")
                        || relative.equals("voices.bin")
                        || relative.equals("tokens.txt")
                        || relative.equals("lexicon-us-en.txt")
                        || relative.equals("LICENSE")
                        || relative.startsWith("espeak-ng-data/");
                if (!keep) continue;
                File target = new File(dir, relative);
                File parent = target.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();
                try (OutputStream out = new FileOutputStream(target)) {
                    int read;
                    while ((read = tar.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                    }
                }
            }
        }
    }

    // Fala o texto com a voz escolhida, em fila (uma mensagem de cada
    // vez). So chamar com as vozes ja baixadas.
    public synchronized void speak(String text, boolean male,
                                   StatusCallback callback) {
        queue.offer(new String[]{text, male ? "m" : "f"});
        if (worker == null || !worker.isAlive()) {
            worker = new Thread(this::runQueue, "voz-falando");
            worker.setDaemon(true);
            worker.start();
        }
        if (callback != null) {
            callback.onStatus("Falando com a voz "
                    + (male ? "masculina" : "feminina")
                    + " do aplicativo. Se não ouvir, aumente o volume "
                    + "do Quest.");
        }
    }

    public void stop() {
        queue.clear();
        speaking = false;
    }

    private void runQueue() {
        while (true) {
            String[] item;
            try {
                item = queue.take();
            } catch (InterruptedException e) {
                return;
            }
            try {
                speaking = true;
                speakNow(item[0], "m".equals(item[1]));
            } catch (Exception ignored) {
                // Uma mensagem que falha nao mata a fila das proximas.
            } finally {
                speaking = false;
            }
        }
    }

    private synchronized OfflineTts tts() {
        if (tts == null) {
            OfflineTtsKokoroModelConfig kokoro =
                    new OfflineTtsKokoroModelConfig(
                            new File(dir, "model.int8.onnx").getAbsolutePath(),
                            new File(dir, "voices.bin").getAbsolutePath(),
                            new File(dir, "tokens.txt").getAbsolutePath(),
                            new File(dir, "espeak-ng-data").getAbsolutePath(),
                            new File(dir, "lexicon-us-en.txt")
                                    .getAbsolutePath(),
                            "pt-br", "", 1.0f);
            OfflineTtsModelConfig model = new OfflineTtsModelConfig(
                    new OfflineTtsVitsModelConfig("", "", "", "", "",
                            0.667f, 0.8f, 1.0f),
                    new OfflineTtsMatchaModelConfig("", "", "", "", "", "",
                            1.0f, 1.0f),
                    kokoro,
                    new OfflineTtsZipVoiceModelConfig("", "", "", "", "",
                            "", 0.1f, 0.5f, 0.1f, 1.0f),
                    new OfflineTtsKittenModelConfig("", "", "", "", 1.0f),
                    new OfflineTtsPocketModelConfig("", "", "", "", "",
                            "", "", 50),
                    new OfflineTtsSupertonicModelConfig("", "", "", "",
                            "", "", ""),
                    2, false, "cpu");
            OfflineTtsConfig config = new OfflineTtsConfig(model, "", "",
                    1, 0.2f);
            tts = new OfflineTts(null, config);
        }
        return tts;
    }

    private void speakNow(String text, boolean male) {
        GeneratedAudio audio = tts().generate(text,
                male ? SID_MALE : SID_FEMALE, 1.0f);
        float[] samples = audio.getSamples();
        int sampleRate = audio.getSampleRate();
        if (samples == null || samples.length == 0 || sampleRate <= 0) {
            return;
        }
        short[] pcm = new short[samples.length];
        for (int i = 0; i < samples.length; i++) {
            float value = Math.max(-1f, Math.min(1f, samples[i]));
            pcm[i] = (short) (value * 32767f);
        }
        int minBuffer = AudioTrack.getMinBufferSize(sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT);
        AudioTrack track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build())
                .setBufferSizeInBytes(Math.max(minBuffer, pcm.length * 2))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
        try {
            track.play();
            int offset = 0;
            while (offset < pcm.length && speaking) {
                int written = track.write(pcm, offset,
                        Math.min(8192, pcm.length - offset));
                if (written <= 0) break;
                offset += written;
            }
            // Espera o som terminar de sair antes da proxima mensagem.
            long millis = (long) pcm.length * 1000L / sampleRate;
            Thread.sleep(Math.min(millis + 150, 30000));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            try { track.stop(); } catch (Exception ignored) { }
            track.release();
        }
    }

    private static String friendly(Exception e) {
        String message = e.getMessage();
        return message == null || message.isEmpty()
                ? "falha de conexão" : message;
    }
}
