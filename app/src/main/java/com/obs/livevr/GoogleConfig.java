package com.obs.livevr;

// =====================================================================
// CREDENCIAL DO GOOGLE (login com a conta do YouTube)
//
// Para o botão "Entrar com minha conta do YouTube" funcionar, é preciso
// uma credencial OAuth criada no Google Cloud Console:
//   APIs e serviços > Credenciais > Criar credenciais > ID do cliente OAuth
//   Tipo do aplicativo: "TVs e dispositivos de entrada limitada"
//   (TVs and Limited Input devices)
// Também é preciso ativar a "YouTube Data API v3" no projeto e configurar
// a tela de consentimento OAuth (externa, em teste, com o e-mail do dono
// do canal como usuário de teste).
//
// NÃO cole a credencial aqui se o repositório for público: o segredo
// ficaria visível para qualquer pessoa. O jeito certo é colar o ID e o
// segredo dentro do próprio aplicativo, na tela que abre ao tocar no
// botão de login: eles ficam salvos só no aparelho, igual à chave de
// transmissão. Estas constantes existem só como alternativa para uma
// versão privada do app; deixe vazias na versão pública.
// =====================================================================
public final class GoogleConfig {
    public static final String CLIENT_ID = "";
    public static final String CLIENT_SECRET = "";

    // Permissão pedida ao usuário. É um dos poucos escopos que o Google
    // aceita no fluxo de dispositivo (código na tela + autorização no
    // celular) e cobre criar a live e ler o chat.
    public static final String SCOPE =
            "https://www.googleapis.com/auth/youtube";

    private GoogleConfig() {
    }
}
