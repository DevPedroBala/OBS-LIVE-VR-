# OBS Live VR — deixar o login do YouTube pronto para qualquer pessoa

Este documento reúne o que falta para qualquer pessoa baixar o aplicativo e
entrar com a conta do YouTube, sem precisar ser adicionada como testadora e
sem colar credencial nenhuma no Quest.

## Como o login funciona agora

- O aplicativo pede o código de login a um servidor pequeno do próprio
  OBS Live VR (Cloudflare Worker `obs-live-vr-auth`), que guarda o ID e o
  segredo do cliente OAuth do Google como **secrets** e conversa com o
  Google. O segredo não fica no APK nem neste repositório.
- A pessoa só abre o aplicativo, toca em **Entrar com minha conta do
  YouTube**, abre `google.com/device` no celular, digita o código mostrado
  no Quest e aceita. O token fica guardado só no Quest dela.
- Enquanto o servidor não estiver configurado, quem já tinha a credencial
  colada no aparelho continua entrando pelo caminho antigo (reserva
  automática), e a chave manual continua funcionando para todo mundo.

## O que o Google exige para abrir para o público

A permissão usada é `https://www.googleapis.com/auth/youtube` ("gerenciar
sua conta do YouTube"). Ela é necessária porque criar/encerrar a live
(`liveBroadcasts.insert`, `liveStreams.insert`, `liveBroadcasts.bind`,
`liveBroadcasts.transition`) exige essa permissão ou
`youtube.force-ssl`, e o fluxo de código de dispositivo (TVs e dispositivos
de entrada limitada) **não aceita** `youtube.force-ssl`. A permissão de
somente leitura (`youtube.readonly`) não cria live.

Enquanto o projeto estiver em **Teste (Testing)**, só entram os e-mails
adicionados como testadores (até 100) e a autorização vence em 7 dias.
Para qualquer pessoa entrar, o caminho é:

1. **Publicar o aplicativo** no Google Auth Platform (Audience > Publish
   app). Isso tira a lista de testadores e o vencimento de 7 dias. Sem a
   verificação concluída, o Google mostra a tela de "aplicativo não
   verificado" e limita a **100 novos usuários no total** do projeto.
2. **Verificação de marca (brand verification):** página inicial pública
   descrevendo o aplicativo, política de privacidade no mesmo domínio,
   ligadas entre si e na tela de consentimento, e o domínio verificado como
   seu no Google Search Console pela mesma conta dona do projeto.
   **Atenção:** domínio compartilhado gratuito (`*.workers.dev`,
   `*.github.io`) costuma ser recusado porque não é um domínio seu. Para a
   verificação, o caminho seguro é um **domínio próprio** (comprado, por
   exemplo na Cloudflare) apontando para as páginas deste repositório
   (`docs/index.html`, `docs/privacidade.html`, `docs/termos.html`).
3. **Verificação do escopo sensível:** declarar o escopo em Data Access,
   enviar a justificativa (texto pronto abaixo), um **vídeo de
   demonstração** não listado no YouTube mostrando o fluxo completo em
   inglês (tela de consentimento com o nome do aplicativo e o ID do
   cliente visível) e o uso da permissão no aplicativo (entrar, criar a
   live, mostrar/ler o chat, encerrar a live, sair da conta).
4. **Prazos:** o Google informa que a verificação de marca costuma levar
   2–3 dias úteis e a de escopo sensível **até 10 dias**, mas pode pedir
   correções e demorar mais. **A aprovação não é garantida.**
5. **Avaliação de segurança (CASA):** só é exigida para escopos
   **restritos** (por exemplo, leitura de Gmail/Drive). O escopo do
   YouTube usado aqui é tratado como **sensível**, então em princípio não
   há essa avaliação paga anual. Confirme a classificação na tela
   **Data Access** do seu projeto: é ela que vale. Se aparecer como
   restrito, o Google pode exigir avaliação de segurança anual paga e o
   prazo sobe para várias semanas.
6. **Cota da API:** o projeto começa com 10.000 unidades/dia para todos os
   usuários juntos. Criar a live custa poucas unidades, mas ler o chat pela
   conexão de baixa latência custa 5 unidades por abertura (reabre a cada
   ~10 segundos), ou seja, cerca de 1.800 unidades por hora de live com
   chat. Com muita gente usando, a cota acaba no mesmo dia. Para crescer,
   peça extensão de cota pelo formulário de auditoria do YouTube
   (YouTube API Services – Audit and Quota Extension Form), explicando o
   uso. Isso é separado da verificação do OAuth.

## Justificativa do escopo (colar no formulário, em inglês)

> OBS Live VR is a Meta Quest application that lets a user livestream their
> headset screen to their own YouTube channel without a computer. The app
> requests the `https://www.googleapis.com/auth/youtube` scope for three
> user-facing features, all started by the user inside the app:
>
> 1. After the user signs in with the device-code flow
>    (google.com/device), the app shows the connected channel name
>    (`channels.list` with `mine=true`) so the user can confirm which
>    account is connected.
> 2. When the user taps "Start live", the app creates the broadcast on the
>    user's own channel with the title, description, privacy status and
>    thumbnail the user chose in the app (`liveBroadcasts.insert`,
>    `liveStreams.insert`, `liveBroadcasts.bind`,
>    `liveBroadcasts.transition`, `thumbnails.set`), and ends that same
>    broadcast when the user taps "End live".
> 3. During the user's own livestream, the app reads that livestream's
>    chat (`liveChatMessages.streamList`) and shows each message as a
>    notification inside the headset or reads it aloud, according to the
>    user's setting.
>
> A narrower scope is not sufficient: `youtube.readonly` cannot create or
> end a livestream, and `youtube.force-ssl`, although accepted by the
> livestream endpoints, is not supported by the OAuth 2.0 flow for TVs and
> limited-input devices, which is the sign-in flow this headset app must
> use. The app does not delete videos, does not read email, files or
> contacts, does not sell or share Google user data, does not use it for
> advertising and does not use it to train AI models. The refresh token is
> stored only on the user's headset; a small server operated by the
> developer only relays the token exchange/refresh to Google so the OAuth
> client secret is never shipped in the app, and that server stores no
> tokens or user data. Users can disconnect in the app ("Sair da conta do
> YouTube") and revoke access at myaccount.google.com/permissions.

## Roteiro do vídeo de demonstração (não listado no YouTube)

Grave a tela do Quest e do celular, com a tela de consentimento em inglês:

1. Abrir o OBS Live VR e mostrar a tela inicial com o nome do aplicativo.
2. Tocar em **Entrar com minha conta do YouTube** e mostrar o código.
3. No celular, abrir `google.com/device`, digitar o código, escolher a
   conta e mostrar a tela de consentimento completa em inglês, com o nome
   OBS Live VR e a permissão pedida. Se possível, mostrar também a barra
   de endereço com o ID do cliente.
4. Voltar ao Quest e mostrar "Conta do YouTube conectada: <canal>".
5. Escolher nome/privacidade da live, tocar em **INICIAR LIVE**, permitir
   a captura de tela e mostrar a live criada (link na tela).
6. Escrever uma mensagem no chat da live pelo celular e mostrar ela
   chegando no Quest (notificação no modo texto ou voz lendo).
7. Encerrar a live no aplicativo.
8. Tocar em **Sair da conta do YouTube** para mostrar como desconectar.

## Passos que só o dono do projeto pode fazer

1. **Colocar os secrets no Worker** (sem mandar segredo por chat ou print):
   Cloudflare > Workers & Pages > `obs-live-vr-auth` > Settings >
   Variables and Secrets > Add > Secret, criando `GOOGLE_CLIENT_ID` e
   `GOOGLE_CLIENT_SECRET` com os valores da credencial "TVs e dispositivos
   de entrada limitada" do Google Cloud. Depois abrir
   `https://obs-live-vr-auth.domsshub.workers.dev/health` e conferir
   `{"ok":true,"configured":true}`.
2. **Domínio próprio** para a página inicial e a privacidade (ver item 2
   acima), verificado no Google Search Console com a mesma conta dona do
   projeto `obs-live-vr-519504`.
3. **Google Cloud > Google Auth Platform:** conferir Branding (nome
   OBS Live VR, e-mail de suporte, página inicial, privacidade, termos,
   domínios autorizados), Data Access (declarar o escopo do YouTube),
   Audience > **Publish app**, e enviar a verificação com a justificativa
   e o vídeo acima. Responder rápido aos e-mails da equipe do Google.
4. Se a cota apertar, enviar o formulário de auditoria/extensão de cota
   do YouTube.

## Alternativas mais simples (com limites)

- **Publicar sem verificar:** qualquer pessoa tenta entrar, mas vê a tela
  de aplicativo não verificado e o projeto aceita no máximo 100 novos
  usuários no total. Serve para testar com amigos sem cadastrar e-mails,
  não serve como versão final pública.
- **Chave manual do YouTube / chave da Twitch:** já funciona para qualquer
  pessoa, sem login e sem verificação, mas a pessoa precisa pegar a chave
  no painel e a live não é criada sozinha pelo aplicativo.
- **Cada pessoa criar a própria credencial no Google Cloud:** funciona sem
  verificação do projeto do dono, mas é complicado demais para o público.
- **Serviço de terceiros que empresta o login verificado:** existe, mas
  custa dinheiro, coloca dados dos usuários na mão de outra empresa e pode
  não aceitar o fluxo de código de dispositivo.

Fontes consultadas em 01/01/2027: documentação do Google sobre
verificação de escopo sensível, requisitos de verificação, aplicativos não
verificados, autorização da API de lives do YouTube e cota da YouTube
Data API v3 (developers.google.com e support.google.com).
