package com.obs.livevr;

// =====================================================================
// LOGIN COM A CONTA DO YOUTUBE (versao para compartilhar)
//
// Quem baixa o aplicativo NAO precisa configurar nada: o login passa
// pelo servidor do OBS Live VR (Cloudflare Worker), que guarda o ID e o
// segredo do cliente OAuth do Google como secrets e conversa com o
// Google. O segredo nunca fica neste aplicativo nem no repositorio
// publico. A pessoa so digita o codigo em google.com/device.
//
// Reserva escondida: segurando o botao de login, da para colar uma
// credencial propria (ID + segredo) que fica salva so no aparelho. Ela
// tambem e usada automaticamente se o servidor ainda nao estiver
// configurado, para nao quebrar a conta de quem ja usava assim.
// =====================================================================
public final class GoogleConfig {
    // Servidor de login (Worker na Cloudflare do dono do aplicativo).
    public static final String AUTH_BASE_URL =
            "https://obs-live-vr-auth.domsshub.workers.dev";

    // Pagina do aplicativo e politica de privacidade (mesmo servidor).
    public static final String HOME_URL = AUTH_BASE_URL + "/";
    public static final String PRIVACY_URL = AUTH_BASE_URL + "/privacidade";

    // Link direto do APK mais novo, para compartilhar com amigos.
    public static final String DOWNLOAD_URL =
            "https://github.com/DevPedroBala/OBS-LIVE-VR-"
                    + "/releases/latest/download/OBS-Live-VR.apk";
    public static final String RELEASES_URL =
            "https://github.com/DevPedroBala/OBS-LIVE-VR-/releases/latest";

    // Credencial manual de reserva (normalmente vazia; ver comentario
    // acima). NAO cole segredo aqui em versao publica.
    public static final String CLIENT_ID = "";
    public static final String CLIENT_SECRET = "";

    // Permissão pedida ao usuário. É um dos poucos escopos que o Google
    // aceita no fluxo de dispositivo (código na tela + autorização no
    // celular) e cobre criar a live e ler o chat. O escopo mais estreito
    // youtube.force-ssl nao e aceito nesse fluxo, e youtube.readonly nao
    // cria live.
    public static final String SCOPE =
            "https://www.googleapis.com/auth/youtube";

    private GoogleConfig() {
    }
}
