package com.obs.livevr;

import android.content.Context;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

// Voz de IA que le as mensagens do chat em voz alta (TTS do proprio Quest).
// Robusto para o Quest: espera a inicializacao, escolhe a melhor voz
// disponivel (pt-BR, depois pt, depois qualquer uma), diferencia
// masculina/feminina pela voz quando existe e pelo tom quando nao existe,
// e avisa em portugues quando o aparelho nao tem motor de voz utilizavel,
// em vez de ficar em silencio.
public class VoiceReader {
    public interface StatusCallback {
        void onStatus(String message);
    }

    private static VoiceReader instance;
    private final Context context;
    private TextToSpeech tts;
    private volatile boolean initDone = false;
    private volatile boolean ready = false;
    private volatile String problem = "";
    private volatile boolean enabled = false;
    private String gender = "feminina";
    private String pendingTest = null;
    private StatusCallback pendingTestCallback;
    private final List<String> pendingChat = new ArrayList<>();

    public static synchronized VoiceReader get(Context context) {
        if (instance == null) {
            instance = new VoiceReader(context.getApplicationContext());
        }
        return instance;
    }

    private VoiceReader(Context context) {
        this.context = context;
        try {
            tts = new TextToSpeech(context, status -> {
                initDone = true;
                if (status != TextToSpeech.SUCCESS) {
                    ready = false;
                    problem = "Este aparelho não tem um motor de voz "
                            + "funcionando, então não consigo ler o chat "
                            + "em voz alta aqui. Use o chat por texto na "
                            + "tela.";
                    flushPending();
                    return;
                }
                ready = chooseLanguageAndVoice();
                flushPending();
            });
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) { }
                @Override public void onDone(String id) { }
                @Override public void onError(String id) {
                    problem = "A voz do aparelho falhou ao falar. "
                            + "Confira o volume do Quest e tente de novo.";
                }
            });
        } catch (Exception e) {
            initDone = true;
            ready = false;
            problem = "Este aparelho não tem um motor de voz utilizável, "
                    + "então não consigo ler o chat em voz alta aqui. "
                    + "Use o chat por texto na tela.";
        }
    }

    // Escolhe idioma e voz. Devolve false (com o motivo em problem) quando
    // nao ha voz nenhuma utilizavel no aparelho.
    private boolean chooseLanguageAndVoice() {
        try {
            List<Voice> voices = new ArrayList<>();
            if (tts.getVoices() != null) voices.addAll(tts.getVoices());
            if (voices.isEmpty()) {
                problem = "Não encontrei nenhuma voz instalada neste "
                        + "aparelho, então não consigo ler o chat em voz "
                        + "alta aqui. Use o chat por texto na tela.";
                return false;
            }
            Voice chosen = pickVoice(voices);
            if (chosen != null) {
                tts.setVoice(chosen);
                tts.setLanguage(chosen.getLocale());
            } else {
                int result = tts.setLanguage(new Locale("pt", "BR"));
                if (result == TextToSpeech.LANG_MISSING_DATA
                        || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                    result = tts.setLanguage(new Locale("pt"));
                }
                if (result == TextToSpeech.LANG_MISSING_DATA
                        || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts.setLanguage(Locale.getDefault());
                }
            }
            applyPitch();
            problem = "";
            return true;
        } catch (Exception e) {
            problem = "A voz do aparelho não respondeu. Use o chat por "
                    + "texto na tela ou tente de novo.";
            return false;
        }
    }

    // Melhor voz para o genero escolhido: pt-BR > pt > qualquer idioma;
    // dentro disso, nome que indique o genero.
    private Voice pickVoice(List<Voice> voices) {
        boolean male = "masculina".equals(gender);
        Voice best = null;
        int bestScore = -1;
        for (Voice voice : voices) {
            Locale locale = voice.getLocale();
            if (locale == null) continue;
            int score = 0;
            if ("pt".equals(locale.getLanguage())) {
                score += 40;
                if ("BR".equalsIgnoreCase(locale.getCountry())) score += 20;
            }
            String name = voice.getName() == null ? ""
                    : voice.getName().toLowerCase(Locale.ROOT);
            boolean femaleName = name.contains("female")
                    || name.contains("feminina") || name.contains("-afs")
                    || name.contains("_afs") || name.contains("mulher");
            boolean maleName = (name.contains("male")
                    && !name.contains("female"))
                    || name.contains("masculina") || name.contains("-afd")
                    || name.contains("_afd") || name.contains("homem");
            if (male && maleName) score += 30;
            if (!male && femaleName) score += 30;
            if (voice.isNetworkConnectionRequired()) score -= 5;
            if (score > bestScore) {
                bestScore = score;
                best = voice;
            }
        }
        return best;
    }

    private void applyPitch() {
        if (tts == null) return;
        try {
            // Tom bem diferente, para masculina/feminina se distinguirem
            // mesmo quando o Quest so tem uma voz em portugues.
            tts.setPitch("masculina".equals(gender) ? 0.72f : 1.28f);
            tts.setSpeechRate(1.0f);
        } catch (Exception ignored) {
        }
    }

    private void flushPending() {
        if (pendingTest != null) {
            String text = pendingTest;
            StatusCallback callback = pendingTestCallback;
            pendingTest = null;
            pendingTestCallback = null;
            speakNow(text, callback);
        }
        synchronized (pendingChat) {
            for (String text : pendingChat) speakNow(text, null);
            pendingChat.clear();
        }
    }

    public void setEnabled(boolean value) {
        enabled = value;
        if (!value && tts != null) {
            try { tts.stop(); } catch (Exception ignored) { }
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    // Voz masculina ou feminina, conforme a escolha nas configuracoes.
    public void setGender(String value) {
        gender = "masculina".equals(value) ? "masculina" : "feminina";
        if (initDone && ready) chooseLanguageAndVoice();
    }

    public String gender() {
        return gender;
    }

    // Nomes das vozes instaladas (para diagnostico).
    public List<String> availableVoices() {
        List<String> names = new ArrayList<>();
        if (!initDone || tts == null) return names;
        try {
            if (tts.getVoices() != null) {
                for (Voice voice : tts.getVoices()) {
                    Locale locale = voice.getLocale();
                    names.add(voice.getName() + " ("
                            + (locale == null ? "?" : locale.toString())
                            + ")");
                }
            }
        } catch (Exception ignored) {
        }
        return names;
    }

    public void speakChat(String user, String text) {
        if (!enabled) return;
        String clean = text.replaceAll("https?://\\S+", "link");
        if (clean.length() > 180) clean = clean.substring(0, 180);
        String spoken = user + " disse: " + clean;
        if (!initDone) {
            synchronized (pendingChat) {
                if (pendingChat.size() < 5) pendingChat.add(spoken);
            }
            return;
        }
        speakNow(spoken, null);
    }

    public void testVoice() {
        testVoice(null);
    }

    public void testVoice(StatusCallback callback) {
        String text = "Olá, Pedro. Eu sou a voz "
                + ("masculina".equals(gender) ? "masculina" : "feminina")
                + " e vou ler as mensagens do seu chat durante a live.";
        if (!initDone) {
            pendingTest = text;
            pendingTestCallback = callback;
            if (callback != null) {
                callback.onStatus("Preparando a voz do aparelho...");
            }
            return;
        }
        speakNow(text, callback);
    }

    private void speakNow(String text, StatusCallback callback) {
        if (!ready || tts == null) {
            if (callback != null) {
                callback.onStatus(problem.isEmpty()
                        ? "A voz ainda não está pronta. Tente de novo em "
                        + "alguns segundos."
                        : problem);
            }
            return;
        }
        try {
            applyPitch();
            int result = tts.speak(text, TextToSpeech.QUEUE_FLUSH, null,
                    "obs-" + System.currentTimeMillis());
            if (callback != null) {
                callback.onStatus(result == TextToSpeech.SUCCESS
                        ? "Falando com a voz "
                        + ("masculina".equals(gender)
                        ? "masculina" : "feminina")
                        + ". Se não ouvir, aumente o volume do Quest."
                        : "A voz do aparelho recusou falar agora. "
                        + "Confira o volume do Quest e tente de novo.");
            }
        } catch (Exception e) {
            if (callback != null) {
                callback.onStatus("A voz do aparelho falhou: "
                        + e.getMessage());
            }
        }
    }
}
