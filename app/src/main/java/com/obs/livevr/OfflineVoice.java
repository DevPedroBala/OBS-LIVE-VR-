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
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;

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
    private volatile int generation = 0;
    private final AtomicBoolean warming = new AtomicBoolean(false);
    private final Object generateLock = new Object();
    private final LinkedBlockingQueue<Job> queue =
            new LinkedBlockingQueue<>();
    private Thread worker;

    // Um trabalho de fala: partes de texto (pedaços curtos) com pausa
    // opcional depois de cada parte. Quebrar em pedaços evita que uma
    // mensagem maior trave/suma na síntese e permite começar a falar o
    // primeiro pedaço enquanto os próximos ainda estão sendo gerados.
    private static class Part {
        final String text;
        final int pauseAfterMs;
        Part(String text, int pauseAfterMs) {
            this.text = text;
            this.pauseAfterMs = pauseAfterMs;
        }
    }

    private static class Job {
        final List<Part> parts;
        final boolean male;
        Job(List<Part> parts, boolean male) {
            this.parts = parts;
            this.male = male;
        }
    }

    private static class AudioPart {
        final float[] samples; // null = só pausa (silêncio)
        final int sampleRate;
        final int pauseMs;
        final boolean end;
        AudioPart(float[] samples, int sampleRate, int pauseMs) {
            this.samples = samples;
            this.sampleRate = sampleRate;
            this.pauseMs = pauseMs;
            this.end = false;
        }
        private AudioPart() {
            this.samples = null;
            this.sampleRate = 0;
            this.pauseMs = 0;
            this.end = true;
        }
        static AudioPart end() { return new AudioPart(); }
    }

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

    // Aquece o modelo (carrega os ~100 MB e gera um som curto) fora da
    // hora da mensagem, para a primeira fala não pagar esse custo.
    public void warmUp() {
        if (!isInstalled() || !warming.compareAndSet(false, true)) return;
        Thread thread = new Thread(() -> {
            try {
                synchronized (generateLock) {
                    tts().generate("Oi.", SID_FEMALE, 1.0f);
                }
            } catch (Exception ignored) {
            } finally {
                warming.set(false);
            }
        }, "voz-aquecendo");
        thread.setDaemon(true);
        thread.start();
    }

    // Fala o texto com a voz escolhida, em fila (uma mensagem de cada
    // vez), quebrando em pedaços curtos. Só chamar com as vozes já
    // baixadas.
    public synchronized void speak(String text, boolean male,
                                   StatusCallback callback) {
        List<Part> parts = new ArrayList<>();
        for (String chunk : splitChunks(text)) {
            parts.add(new Part(chunk, 120));
        }
        enqueue(new Job(parts, male), callback);
    }

    // Fala uma mensagem do chat do jeito que o Pedro pediu: nome +
    // "falou", pausa de cerca de 1 segundo, e só então a mensagem, um
    // pouco mais devagar. A mensagem vai em pedaços curtos e nenhum
    // pedaço é pulado.
    public synchronized void speakChat(String user, String text,
                                       boolean male) {
        List<Part> parts = new ArrayList<>();
        String intro = cleanName(user) + " falou.";
        parts.add(new Part(intro, 900));
        for (String chunk : splitChunks(text)) {
            parts.add(new Part(chunk, 120));
        }
        enqueue(new Job(parts, male), null);
    }

    private void enqueue(Job job, StatusCallback callback) {
        if (job.parts.isEmpty()) return;
        queue.offer(job);
        if (worker == null || !worker.isAlive()) {
            worker = new Thread(this::runQueue, "voz-falando");
            worker.setDaemon(true);
            worker.start();
        }
        if (callback != null) {
            callback.onStatus("Falando com a voz "
                    + (job.male ? "masculina" : "feminina")
                    + " do aplicativo. Se não ouvir, aumente o volume "
                    + "do Quest.");
        }
    }

    public void stop() {
        generation++;
        queue.clear();
        speaking = false;
    }

    private void runQueue() {
        while (true) {
            Job job;
            try {
                job = queue.take();
            } catch (InterruptedException e) {
                return;
            }
            int gen = generation;
            try {
                speaking = true;
                playJob(job, gen);
            } catch (Exception ignored) {
                // Uma mensagem que falha nao mata a fila das proximas.
            } finally {
                speaking = false;
            }
        }
    }

    // Pipeline: uma thread gera os pedaços de áudio e outra toca. Assim
    // a fala começa logo no primeiro pedaço (o nome) e, enquanto ele
    // toca e vem a pausa, o pedaço seguinte já está sendo gerado.
    private void playJob(Job job, int gen) throws InterruptedException {
        LinkedBlockingQueue<AudioPart> audio = new LinkedBlockingQueue<>();
        Thread producer = new Thread(() -> {
            try {
                for (Part part : job.parts) {
                    if (gen != generation) return;
                    generatePart(part.text, job.male, gen, audio);
                    if (part.pauseAfterMs > 0) {
                        audio.offer(new AudioPart(null, 24000,
                                part.pauseAfterMs));
                    }
                }
            } catch (Exception ignored) {
            } finally {
                audio.offer(AudioPart.end());
            }
        }, "voz-gerando");
        producer.setDaemon(true);
        producer.start();

        AudioTrack track = null;
        int trackRate = 0;
        long framesWritten = 0;
        try {
            while (gen == generation) {
                AudioPart part = audio.take();
                if (part.end) break;
                int rate = part.sampleRate > 0 ? part.sampleRate : 24000;
                if (track == null || rate != trackRate) {
                    if (track != null) {
                        waitPlayback(track, framesWritten, gen);
                        track.stop();
                        track.release();
                        framesWritten = 0;
                    }
                    track = newTrack(rate);
                    trackRate = rate;
                    track.play();
                }
                if (part.samples != null && part.samples.length > 0) {
                    framesWritten += writeSamples(track, part.samples, gen);
                }
                if (part.pauseMs > 0) {
                    framesWritten += writeSilence(track, rate,
                            part.pauseMs, gen);
                }
            }
            if (track != null && gen == generation) {
                waitPlayback(track, framesWritten, gen);
            }
        } finally {
            producer.interrupt();
            if (track != null) {
                try { track.stop(); } catch (Exception ignored) { }
                track.release();
            }
        }
    }

    // Gera um pedaço; se vier vazio ou der erro, quebra no meio e tenta
    // de novo, para nenhuma parte da mensagem sumir em silêncio.
    private void generatePart(String text, boolean male, int gen,
                              LinkedBlockingQueue<AudioPart> audio) {
        if (gen != generation || text.trim().isEmpty()) return;
        try {
            GeneratedAudio generated;
            synchronized (generateLock) {
                // 0,92 = um pouquinho mais devagar, como pedido.
                generated = tts().generate(text,
                        male ? SID_MALE : SID_FEMALE, 0.92f);
            }
            float[] samples = generated.getSamples();
            int rate = generated.getSampleRate();
            if (samples != null && samples.length > 0 && rate > 0) {
                audio.offer(new AudioPart(samples, rate, 0));
                return;
            }
            throw new IllegalStateException("áudio vazio");
        } catch (Exception e) {
            String[] words = text.trim().split("\\s+");
            if (words.length > 1) {
                int half = words.length / 2;
                generatePart(joinWords(words, 0, half), male, gen, audio);
                generatePart(joinWords(words, half, words.length),
                        male, gen, audio);
                return;
            }
            // Última tentativa: sem acento nem símbolo.
            String plain = Normalizer.normalize(text,
                    Normalizer.Form.NFD)
                    .replaceAll("\\p{M}", "")
                    .replaceAll("[^A-Za-z0-9 ]", " ").trim();
            if (!plain.isEmpty() && !plain.equals(text.trim())) {
                try {
                    GeneratedAudio generated;
                    synchronized (generateLock) {
                        generated = tts().generate(plain + ".",
                                male ? SID_MALE : SID_FEMALE, 0.92f);
                    }
                    float[] samples = generated.getSamples();
                    if (samples != null && samples.length > 0) {
                        audio.offer(new AudioPart(samples,
                                generated.getSampleRate(), 0));
                    }
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static String joinWords(String[] words, int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to; i++) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(words[i]);
        }
        String joined = sb.toString().trim();
        if (!joined.isEmpty()
                && ".!?".indexOf(joined.charAt(joined.length() - 1)) < 0) {
            joined += ".";
        }
        return joined;
    }

    private AudioTrack newTrack(int sampleRate) {
        int minBuffer = AudioTrack.getMinBufferSize(sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT);
        // Buffer pequeno: o som sai quase na hora, sem esperar juntar
        // a mensagem inteira.
        int buffer = Math.max(minBuffer, sampleRate / 2);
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
                .setBufferSizeInBytes(buffer)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
        // Volume da faixa no máximo; o ganho de verdade vai nas
        // amostras (voiceGain), com limiter.
        track.setVolume(1f);
        return track;
    }

    // Ganho da voz do chat conforme a escolha na página Chat.
    // Padrão bem alto (3x), como o Pedro pediu ("deixa altão"),
    // com limiter suave para não distorcer nos picos.
    private float voiceGain() {
        String volume = context.getSharedPreferences("obs_live_vr",
                Context.MODE_PRIVATE).getString("voice_volume", "alto");
        if ("baixo".equals(volume)) return 1.2f;
        if ("normal".equals(volume)) return 2.0f;
        return 3.2f;
    }

    private long writeSamples(AudioTrack track, float[] samples, int gen) {
        float gain = voiceGain();
        short[] pcm = new short[samples.length];
        for (int i = 0; i < samples.length; i++) {
            float value = samples[i] * gain;
            float abs = Math.abs(value);
            if (abs > 0.85f) {
                // Limiter suave: acima de 0,85 comprime em vez de
                // cortar seco, teto em 0,98 (alto sem distorcer).
                value = Math.signum(value)
                        * Math.min(0.98f, 0.85f + (abs - 0.85f) * 0.25f);
            }
            pcm[i] = (short) (value * 32767f);
        }
        long writtenTotal = 0;
        int offset = 0;
        while (offset < pcm.length && gen == generation) {
            int written = track.write(pcm, offset,
                    Math.min(4096, pcm.length - offset));
            if (written <= 0) break;
            offset += written;
            writtenTotal += written;
        }
        return writtenTotal;
    }

    private long writeSilence(AudioTrack track, int sampleRate,
                              int millis, int gen) {
        int frames = sampleRate * millis / 1000;
        short[] silence = new short[Math.min(frames, 4096)];
        long writtenTotal = 0;
        int remaining = frames;
        while (remaining > 0 && gen == generation) {
            int count = Math.min(remaining, silence.length);
            int written = track.write(silence, 0, count);
            if (written <= 0) break;
            remaining -= written;
            writtenTotal += written;
        }
        return writtenTotal;
    }

    // Espera só o que ainda falta tocar (pela posição real do áudio),
    // sem a espera duplicada que atrasava a próxima mensagem.
    private void waitPlayback(AudioTrack track, long framesWritten,
                              int gen) {
        long deadline = System.currentTimeMillis() + 30000;
        while (gen == generation
                && System.currentTimeMillis() < deadline) {
            long played = track.getPlaybackHeadPosition() & 0xffffffffL;
            if (played >= framesWritten) return;
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    // Nome falável: sem @, sem underline/ponto e com espaço antes de
    // maiúscula no meio (VrpedroBala -> Vrpedro Bala).
    static String cleanName(String user) {
        if (user == null) return "Alguém";
        String name = user.replace("@", " ")
                .replaceAll("[_\\-.]+", " ")
                .replaceAll("(?<=[a-zà-ÿ])(?=[A-ZÀ-Þ])", " ")
                .replaceAll("(?<=[A-Za-zÀ-ÿ])(?=[0-9])", " ")
                .replaceAll("(?<=[0-9])(?=[A-Za-zÀ-ÿ])", " ")
                .replaceAll("\\s+", " ").trim();
        return name.isEmpty() ? "Alguém" : name;
    }

    // Limpa e quebra a mensagem em pedaços curtos (até ~60 caracteres,
    // cortando em pontuação ou espaço), cada um terminando com
    // pontuação para a voz não travar em frase sem ponto final.
    static List<String> splitChunks(String raw) {
        List<String> chunks = new ArrayList<>();
        if (raw == null) return chunks;
        String text = raw
                .replaceAll("https?://\\S+", "link")
                // Emojis e símbolos que a voz offline não conhece.
                .replaceAll("[\\p{So}\\p{Sk}\\p{Cs}]", " ")
                .replaceAll("[*_~`#<>|\\\\^=]", " ")
                .replaceAll("\\s+", " ").trim();
        if (text.isEmpty()) return chunks;
        int max = 60;
        while (text.length() > max) {
            int cut = -1;
            for (int i = Math.min(max, text.length() - 1); i >= 20; i--) {
                char c = text.charAt(i);
                if (c == '.' || c == '!' || c == '?' || c == ','
                        || c == ';' || c == ':') {
                    cut = i + 1;
                    break;
                }
            }
            if (cut < 0) cut = text.lastIndexOf(' ', max);
            if (cut <= 0) cut = max;
            addChunk(chunks, text.substring(0, cut));
            text = text.substring(cut).trim();
        }
        addChunk(chunks, text);
        return chunks;
    }

    private static void addChunk(List<String> chunks, String chunk) {
        String clean = chunk.trim()
                .replaceAll("^[,;:]+", "").trim();
        if (clean.isEmpty()) return;
        char last = clean.charAt(clean.length() - 1);
        if (last == ',' || last == ';' || last == ':') {
            clean = clean.substring(0, clean.length() - 1).trim() + ".";
        } else if (".!?".indexOf(last) < 0) {
            clean += ".";
        }
        chunks.add(clean);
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
                    4, false, "cpu");
            OfflineTtsConfig config = new OfflineTtsConfig(model, "", "",
                    8, 0.2f);
            tts = new OfflineTts(null, config);
        }
        return tts;
    }

    private static String friendly(Exception e) {
        String message = e.getMessage();
        return message == null || message.isEmpty()
                ? "falha de conexão" : message;
    }
}
