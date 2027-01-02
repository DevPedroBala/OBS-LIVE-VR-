package com.obs.livevr;

import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.provider.MediaStore;

import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.effect.Presentation;
import androidx.media3.transformer.Composition;
import androidx.media3.transformer.EditedMediaItem;
import androidx.media3.transformer.Effects;
import androidx.media3.transformer.ExportException;
import androidx.media3.transformer.ExportResult;
import androidx.media3.transformer.Transformer;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

// Galeria de vídeos DENTRO do aplicativo + ferramentas de vídeo.
//
// Regra do Pedro: salvar o replay NÃO manda direto para a galeria do
// Quest. O vídeo fica primeiro aqui dentro (pasta privada do app,
// filesDir/galeria, que o sistema não apaga como apaga cache), ele
// corta/configura o formato na aba Galeria e só ao salvar o corte é
// que o arquivo vai para a galeria do aparelho (MediaStore,
// Movies/OBS Live VR), com conferência de tamanho e aviso claro se
// falhar — nunca perder o vídeo em silêncio.
public final class VideoLibrary {
    private VideoLibrary() {
    }

    public interface Callback {
        void onDone(File file, String message);

        void onError(String message);
    }

    // Pasta dos vídeos salvos dentro do app (não é cache: sobrevive).
    public static File galleryDir(Context context) {
        File dir = new File(context.getFilesDir(), "galeria");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public static List<File> listVideos(Context context) {
        File[] files = galleryDir(context).listFiles(
                (dir, name) -> name.toLowerCase(Locale.ROOT).endsWith(".mp4"));
        List<File> list = new ArrayList<>();
        if (files != null) {
            for (File file : files) {
                if (file.isFile() && file.length() > 0) list.add(file);
            }
        }
        list.sort((a, b) -> Long.compare(b.lastModified(),
                a.lastModified()));
        return list;
    }

    // Duração em milissegundos; 0 se não deu para ler (arquivo
    // ainda sendo fechado pelo gravador, por exemplo).
    public static long durationMs(File file) {
        if (file == null || !file.exists() || file.length() == 0) return 0;
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(file.getAbsolutePath());
            String value = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION);
            return value == null ? 0 : Long.parseLong(value);
        } catch (Exception e) {
            return 0;
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
            }
        }
    }

    public static Bitmap thumbnail(File file) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(file.getAbsolutePath());
            Bitmap frame = retriever.getFrameAtTime(500000,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (frame == null) return null;
            int width = 320;
            int height = Math.max(1,
                    frame.getHeight() * width / Math.max(1, frame.getWidth()));
            Bitmap scaled = Bitmap.createScaledBitmap(frame, width, height,
                    true);
            if (scaled != frame) frame.recycle();
            return scaled;
        } catch (Exception e) {
            return null;
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
            }
        }
    }

    public static String formatDuration(long ms) {
        long seconds = Math.max(0, ms / 1000);
        return String.format(Locale.getDefault(), "%d:%02d",
                seconds / 60, seconds % 60);
    }

    public static String formatSize(long bytes) {
        if (bytes >= 1024L * 1024L) {
            return String.format(Locale.getDefault(), "%.1f MB",
                    bytes / (1024.0 * 1024.0));
        }
        return Math.max(1, bytes / 1024) + " KB";
    }

    // Junta os pedaços de 30s do replay num vídeo só, sem
    // recodificar (copia as amostras e acerta os tempos de cada
    // pedaço). Antes cada pedaço ia solto para a galeria e o
    // salvamento de 3 minutos podia falhar/perder pedaços no meio.
    public static void mergeSegments(List<File> parts, File out)
            throws Exception {
        if (parts == null || parts.isEmpty()) {
            throw new Exception("nenhum pedaço gravado para juntar");
        }
        if (parts.size() == 1) {
            copyFile(parts.get(0), out);
            verifyVideo(out);
            return;
        }
        MediaMuxer muxer = null;
        boolean muxerStarted = false;
        try {
            muxer = new MediaMuxer(out.getAbsolutePath(),
                    MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            // Faixas (vídeo/áudio) vêm do primeiro pedaço; todos os
            // pedaços saem do mesmo codificador, com o mesmo formato.
            int[] muxTrackByKind = new int[]{-1, -1}; // 0 vídeo, 1 áudio
            MediaExtractor first = new MediaExtractor();
            try {
                first.setDataSource(parts.get(0).getAbsolutePath());
                for (int i = 0; i < first.getTrackCount(); i++) {
                    MediaFormat format = first.getTrackFormat(i);
                    String mime = format.getString(MediaFormat.KEY_MIME);
                    if (mime == null) continue;
                    if (mime.startsWith("video/")
                            && muxTrackByKind[0] < 0) {
                        muxTrackByKind[0] = muxer.addTrack(format);
                        if (format.containsKey(
                                MediaFormat.KEY_ROTATION)) {
                            muxer.setOrientationHint(format.getInteger(
                                    MediaFormat.KEY_ROTATION));
                        }
                    } else if (mime.startsWith("audio/")
                            && muxTrackByKind[1] < 0) {
                        muxTrackByKind[1] = muxer.addTrack(format);
                    }
                }
            } finally {
                first.release();
            }
            if (muxTrackByKind[0] < 0) {
                throw new Exception("o pedaço gravado não tem vídeo");
            }
            muxer.start();
            muxerStarted = true;
            ByteBuffer buffer = ByteBuffer.allocate(2 * 1024 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long offsetUs = 0;
            for (File part : parts) {
                MediaExtractor extractor = new MediaExtractor();
                try {
                    extractor.setDataSource(part.getAbsolutePath());
                    int[] kindByTrack = new int[extractor.getTrackCount()];
                    Arrays.fill(kindByTrack, -1);
                    for (int i = 0; i < extractor.getTrackCount(); i++) {
                        String mime = extractor.getTrackFormat(i)
                                .getString(MediaFormat.KEY_MIME);
                        if (mime == null) continue;
                        int kind = mime.startsWith("video/") ? 0
                                : mime.startsWith("audio/") ? 1 : -1;
                        if (kind >= 0 && muxTrackByKind[kind] >= 0) {
                            kindByTrack[i] = kind;
                            extractor.selectTrack(i);
                        }
                    }
                    long maxTimeUs = 0;
                    while (true) {
                        int track = extractor.getSampleTrackIndex();
                        if (track < 0) break;
                        buffer.clear();
                        int size = extractor.readSampleData(buffer, 0);
                        if (size < 0) break;
                        long timeUs = extractor.getSampleTime();
                        int flags = extractor.getSampleFlags();
                        int kind = kindByTrack[track];
                        // Amostra de configuração (SPS/PPS) já vai no
                        // formato da faixa; escrever de novo quebra
                        // o arquivo em alguns aparelhos.
                        if (kind >= 0 && size > 0
                                && (flags & MediaCodec
                                .BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            info.set(0, size, offsetUs + timeUs, flags);
                            muxer.writeSampleData(muxTrackByKind[kind],
                                    buffer, info);
                            if (timeUs > maxTimeUs) maxTimeUs = timeUs;
                        }
                        extractor.advance();
                    }
                    long partMs = durationMs(part);
                    long partUs = Math.max(maxTimeUs + 33333,
                            partMs * 1000);
                    offsetUs += partUs;
                } finally {
                    extractor.release();
                }
            }
            muxer.stop();
            muxerStarted = false;
        } finally {
            if (muxer != null) {
                try {
                    if (muxerStarted) muxer.stop();
                } catch (Exception ignored) {
                }
                try {
                    muxer.release();
                } catch (Exception ignored) {
                }
            }
        }
        verifyVideo(out);
    }

    private static void verifyVideo(File file) throws Exception {
        if (!file.exists() || file.length() == 0) {
            throw new Exception("o arquivo ficou vazio");
        }
        if (durationMs(file) <= 0) {
            throw new Exception(
                    "o arquivo não abriu como vídeo depois de salvar");
        }
    }

    public static void copyFile(File source, File dest) throws Exception {
        File parent = dest.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        long written = 0;
        try (FileInputStream in = new FileInputStream(source);
             FileOutputStream out = new FileOutputStream(dest)) {
            byte[] buffer = new byte[65536];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
                written += read;
            }
            out.flush();
            out.getFD().sync();
        }
        if (written != source.length()) {
            throw new Exception("a cópia ficou incompleta ("
                    + written + " de " + source.length() + " bytes)");
        }
    }

    // Manda o arquivo para a galeria DO QUEST (Movies/OBS Live VR)
    // conferindo cada passo: marca pendente, escreve, confere o
    // tamanho escrito e só então libera. Se falhar, apaga a entrada
    // vazia e devolve o motivo — o original continua no app.
    public static void exportToQuestGallery(Context context, File source)
            throws Exception {
        if (!source.exists() || source.length() == 0) {
            throw new Exception("o vídeo não existe mais no aplicativo");
        }
        ContentValues values = new ContentValues();
        values.put(MediaStore.Video.Media.DISPLAY_NAME, source.getName());
        values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.put(MediaStore.Video.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_MOVIES + "/OBS Live VR");
            values.put(MediaStore.Video.Media.IS_PENDING, 1);
        }
        Uri uri = context.getContentResolver().insert(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) {
            throw new Exception(
                    "a galeria do Quest recusou criar o arquivo");
        }
        try {
            long written = 0;
            try (FileInputStream in = new FileInputStream(source);
                 OutputStream out = context.getContentResolver()
                         .openOutputStream(uri)) {
                if (out == null) {
                    throw new Exception(
                            "a galeria do Quest não abriu para escrever");
                }
                byte[] buffer = new byte[65536];
                int read;
                while ((read = in.read(buffer)) > 0) {
                    out.write(buffer, 0, read);
                    written += read;
                }
                out.flush();
            }
            if (written != source.length()) {
                throw new Exception("a cópia para a galeria ficou "
                        + "incompleta (" + written + " de "
                        + source.length() + " bytes)");
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues done = new ContentValues();
                done.put(MediaStore.Video.Media.IS_PENDING, 0);
                context.getContentResolver().update(uri, done, null, null);
            }
        } catch (Exception e) {
            try {
                context.getContentResolver().delete(uri, null, null);
            } catch (Exception ignored) {
            }
            throw e;
        }
    }

    // Corta (início/fim) e/ou converte o formato: normal (deitado,
    // como gravou) ou Stories/Instagram em pé 9:16 (720x1280,
    // cortando as laterais para preencher, sem esticar a imagem).
    // Roda em segundo plano; o resultado fica na galeria do app e
    // quem chamou decide mandar para a galeria do Quest depois.
    public static void trimConvert(Context context, File source,
                                   long startMs, long endMs,
                                   boolean stories, String quality,
                                   File out, Callback callback) {
        Handler main = new Handler(Looper.getMainLooper());
        HandlerThread thread = new HandlerThread("obs-video-edit");
        thread.start();
        Handler worker = new Handler(thread.getLooper());
        worker.post(() -> {
            try {
                if (out.exists()) out.delete();
                MediaItem.ClippingConfiguration.Builder clipping =
                        new MediaItem.ClippingConfiguration.Builder();
                if (startMs > 0) clipping.setStartPositionMs(startMs);
                if (endMs > 0) clipping.setEndPositionMs(endMs);
                MediaItem item = new MediaItem.Builder()
                        .setUri(Uri.fromFile(source))
                        .setClippingConfiguration(clipping.build())
                        .build();
                EditedMediaItem.Builder edited =
                        new EditedMediaItem.Builder(item);
                boolean fullHd = "1080".equals(quality);
                int outWidth = stories ? (fullHd ? 1080 : 720)
                        : (fullHd ? 1920 : 1280);
                int outHeight = stories ? (fullHd ? 1920 : 1280)
                        : (fullHd ? 1080 : 720);
                edited.setEffects(new Effects(
                        Collections.emptyList(),
                        Collections.singletonList(
                                Presentation
                                        .createForWidthAndHeight(
                                                outWidth, outHeight,
                                                Presentation
                                                        .LAYOUT_SCALE_TO_FIT_WITH_CROP))));
                Transformer transformer = new Transformer.Builder(context)
                        .setVideoMimeType(MimeTypes.VIDEO_H264)
                        .setAudioMimeType(MimeTypes.AUDIO_AAC)
                        .addListener(new Transformer.Listener() {
                            @Override
                            public void onCompleted(
                                    Composition composition,
                                    ExportResult result) {
                                thread.quitSafely();
                                try {
                                    verifyVideo(out);
                                    main.post(() -> callback.onDone(out,
                                            "Vídeo pronto: "
                                                    + formatDuration(
                                                    durationMs(out))
                                                    + (stories
                                                    ? ", em pé, " + quality + "p."
                                                    : ", deitado, " + quality + "p.")));
                                } catch (Exception e) {
                                    main.post(() -> callback.onError(
                                            "O corte terminou, mas o "
                                                    + "arquivo não abriu: "
                                                    + e.getMessage()));
                                }
                            }

                            @Override
                            public void onError(Composition composition,
                                                ExportResult result,
                                                ExportException exception) {
                                thread.quitSafely();
                                if (out.exists()) out.delete();
                                main.post(() -> callback.onError(
                                        "Não consegui cortar/converter: "
                                                + exception.getMessage()));
                            }
                        })
                        .build();
                transformer.start(edited.build(),
                        out.getAbsolutePath());
            } catch (Exception e) {
                thread.quitSafely();
                main.post(() -> callback.onError(
                        "Não consegui começar o corte: "
                                + e.getMessage()));
            }
        });
    }
}
