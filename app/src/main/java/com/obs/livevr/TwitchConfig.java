package com.obs.livevr;

// =====================================================================
// LOGIN DIRETO DA TWITCH
//
// A Twitch exige um "aplicativo" registrado no site de
// desenvolvedores dela (dev.twitch.tv) para qualquer programa entrar
// com a conta de alguem. O ID desse aplicativo (Client ID) e publico
// e pode ficar aqui; segredo nenhum e necessario, porque o login usa
// o fluxo de codigo de aparelho (a pessoa digita um codigo curto em
// twitch.tv/activate), igual ao login por codigo do YouTube.
//
// Enquanto o ID estiver vazio aqui, quem usa pode colar o ID do
// proprio aplicativo na pagina Conta (configuracao unica, fica salvo
// so no aparelho). Depois que o dono registrar o aplicativo oficial
// do OBS Live VR, basta colar o ID aqui e ninguem mais configura
// nada.
// =====================================================================
public final class TwitchConfig {
    public static final String CLIENT_ID = "";

    private TwitchConfig() {
    }
}
