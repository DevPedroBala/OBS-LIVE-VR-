package com.obs.livevr;

// =====================================================================
// LOGIN COM A CONTA DO YOUTUBE (versao para compartilhar)
//
// Quem baixa o aplicativo NAO precisa configurar nada. O login
// principal e direto: o botao abre o navegador do Quest na tela de
// contas do Google (cliente OAuth tipo Android, com PKCE e esquema de
// URL personalizado ligado no Google Cloud) e a pessoa escolhe a conta
// ali mesmo, sem celular. O ID do cliente Android e publico e nao tem
// segredo. Como alternativa continua o login por codigo
// (google.com/device), que passa pelo servidor do OBS Live VR
// (Cloudflare Worker), onde o segredo do cliente de TV fica guardado
// como secret. Segredo nenhum fica neste aplicativo nem no
// repositorio publico.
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

    // Cliente OAuth tipo Android (pacote com.obs.livevr), para o login
    // direto no navegador do Quest. ID publico, sem segredo: cliente
    // Android nao tem segredo, a troca do codigo usa PKCE.
    public static final String ANDROID_CLIENT_ID =
            "493466570935-6qqhvhbtjhsqp8abtnasnjpso2rftap8"
                    + ".apps.googleusercontent.com";

    // Volta do login direto: esquema personalizado no formato que o
    // Google exige para cliente Android (ID do cliente invertido),
    // com "Ativar esquema de URL personalizado" ligado nas
    // configuracoes avancadas do cliente no Google Cloud.
    public static final String DIRECT_REDIRECT_SCHEME =
            "com.googleusercontent.apps."
                    + "493466570935-6qqhvhbtjhsqp8abtnasnjpso2rftap8";
    public static final String DIRECT_REDIRECT_URI =
            DIRECT_REDIRECT_SCHEME + ":/oauth2redirect";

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
