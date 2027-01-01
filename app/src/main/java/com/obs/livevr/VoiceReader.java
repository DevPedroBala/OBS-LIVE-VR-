package com.obs.livevr;

import android.content.Context;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

// Voz de IA que lê as mensagens do chat em voz alta (TTS do próprio Quest),
// com escolha de voz entre as vozes instaladas no aparelho.
public class VoiceReader {
    private static VoiceReader instance;
    private TextToSpeech tts;
    private boolean ready = false;
    private volatile boolean enabled = false;
    private String voiceName = "";
    private String gender = "feminina";

    public static synchronized VoiceReader get(Context context) {
        if (instance == null) instance = new VoiceReader(context.getApplicationContext());
        return instance;
    }

    private VoiceReader(Context context) {
        tts = new TextToSpeech(context, status -> {
            ready = status == TextToSpeech.SUCCESS;
            if (ready) {
                tts.setLanguage(new Locale("pt", "BR"));
                applyVoice();
            }
        });
    }

    public void setEnabled(boolean value) {
        enabled = value;
        if (!value && tts != null) tts.stop();
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setVoiceName(String name) {
        voiceName = name == null ? "" : name;
        applyVoice();
    }

    // Voz masculina ou feminina, conforme a escolha nas configurações.
    public void setGender(String value) {
        gender = "masculina".equals(value) ? "masculina" : "feminina";
        applyVoice();
    }

    private void applyVoice() {
        if (!ready || tts == null) return;
        try {
            Voice chosen = null;
            String token = "masculina".equals(gender) ? "male" : "female";
            for (Voice voice : tts.getVoices()) {
                Locale locale = voice.getLocale();
                if (locale == null || !"pt".equals(locale.getLanguage())) continue;
                String name = voice.getName().toLowerCase(Locale.ROOT);
                if (!voiceName.isEmpty() && voice.getName().equals(voiceName)) {
                    chosen = voice;
                    break;
                }
                // Vozes do Android costumam trazer male/female no nome.
                if (chosen == null && name.contains(token)
                        && !name.contains("fe" + token)) {
                    chosen = voice;
                }
            }
            if (chosen != null) tts.setVoice(chosen);
            // Reforça a diferença quando o aparelho só tem uma voz em português.
            tts.setPitch("masculina".equals(gender) ? 0.85f : 1.15f);
        } catch (Exception ignored) {
        }
    }

    // Nomes das vozes em português instaladas (para o Pedro escolher).
    public List<String> portugueseVoices() {
        List<String> names = new ArrayList<>();
        if (!ready || tts == null) return names;
        try {
            for (Voice voice : tts.getVoices()) {
                Locale locale = voice.getLocale();
                if (locale != null && "pt".equals(locale.getLanguage())) {
                    names.add(voice.getName());
                }
            }
        } catch (Exception ignored) {
        }
        return names;
    }

    public void speakChat(String user, String text) {
        if (!enabled || !ready || tts == null) return;
        String clean = text.replaceAll("https?://\\S+", "link");
        if (clean.length() > 180) clean = clean.substring(0, 180);
        tts.speak(user + " disse: " + clean, TextToSpeech.QUEUE_ADD, null,
                "chat-" + System.currentTimeMillis());
    }

    public void testVoice() {
        if (!ready || tts == null) return;
        tts.speak("Olá, Pedro. Eu vou ler as mensagens do seu chat durante a live.",
                TextToSpeech.QUEUE_FLUSH, null, "teste");
    }
}
