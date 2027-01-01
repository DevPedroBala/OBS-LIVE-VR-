# Servidor de login do OBS Live VR (Cloudflare Worker)

Este Worker guarda o ID e o segredo do cliente OAuth do Google como
**secrets** e faz a conversa de login com o Google pelo aplicativo. Assim,
quem baixa o OBS Live VR só digita o código em `google.com/device` — não
precisa colar credencial nenhuma, e o segredo não fica no APK nem neste
repositório.

Endereço esperado: `https://obs-live-vr-auth.domsshub.workers.dev`

- `GET /` — página do aplicativo
- `GET /privacidade` — política de privacidade
- `GET /termos` — termos de uso
- `GET /health` — `{"ok":true,"configured":true}` quando os secrets existem
- `POST /auth/device-code`, `POST /auth/token`, `POST /auth/refresh` —
  usados pelo aplicativo (escopo e tipos de concessão fixos; nenhum token
  é guardado no servidor)

## Publicar e configurar (dono do projeto)

1. Publique o Worker com o nome `obs-live-vr-auth` (pelo painel da
   Cloudflare, colando o conteúdo de `worker.js`, ou com
   `wrangler deploy` nesta pasta).
2. No painel: **Workers & Pages > obs-live-vr-auth > Settings >
   Variables and Secrets > Add > Secret**. Crie dois secrets:
   - `GOOGLE_CLIENT_ID` — ID do cliente OAuth "TVs e dispositivos de
     entrada limitada" do Google Cloud.
   - `GOOGLE_CLIENT_SECRET` — segredo desse mesmo cliente.
   Não envie esses valores por chat, print ou e-mail para ninguém.
3. Abra `https://obs-live-vr-auth.domsshub.workers.dev/health` e confira
   `configured:true`.
4. Para abrir o login para qualquer pessoa, siga
   [`../docs/verificacao-google.md`](../docs/verificacao-google.md)
   (publicar o aplicativo no Google e passar pela verificação).
