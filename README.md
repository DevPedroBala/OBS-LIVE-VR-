# OBS Live VR

Aplicativo para Meta Quest para transmitir ao vivo a tela do Quest para
YouTube ou Twitch, direto do aparelho, sem PC no meio. TikTok: em breve.

## O que já tem
- Painel em português dentro do Quest, abrindo em janela grande, com menu lateral (Início, Fazer live, Configurações), cartões arredondados e tema escuro em degradê: escolha YouTube ou Twitch (o cartão de conta muda junto: login do YouTube ou canal + chave da Twitch). Todas as opções (plataforma, privacidade, áudio, chat texto/voz, voz masculina/feminina) mostram o selecionado bem visível.
- **Login com a conta do YouTube direto pelo navegador** (igual ao
  BeamXR): toca em entrar, o navegador do Quest abre, você toca na sua
  conta e volta para o app já logado (OAuth com PKCE, cliente Android,
  retorno por `com.obs.livevr:/oauth2redirect`). O login antigo por
  código (google.com/device) continua como alternativa logo abaixo do
  botão. Com a conta logada, a live é criada sozinha no
  seu canal (nome, descrição, privacidade e imagem de capa escolhidos no app — sem imagem escolhida, a capa é automática: um print da tela do jogo tirado logo depois que a live começa; o link da live aparece na tela com botão de copiar/compartilhar), sem colar chave.
  O token fica salvo só no aparelho.
- Chave de transmissão manual continua como alternativa (salva só no
  aparelho, nunca no GitHub).
- Áudio do jogo + microfone misturados (ou só um dos dois).
- Chat da live com escolha exclusiva nas configurações: texto na tela OU
  voz de IA lendo as mensagens (voz masculina ou feminina), nunca os dois
  ao mesmo tempo. Vale para Twitch e para o YouTube (chat da live criada
  pela conta, que já nasce com o chat ativado; se os comentários estiverem desativados no YouTube, o app avisa em português). A voz usa a melhor voz instalada no Quest e diferencia masculina/feminina pela voz ou pelo tom; se o aparelho não tiver voz utilizável, o app avisa em vez de ficar em silêncio.
- Replay buffer igual PS5/Xbox: gravação contínua em segundo plano,
  salvar os últimos 30 segundos, 1 minuto ou 3 minutos na galeria,
  mesmo sem estar em live.
- Atualização automática igual ao TV2V: push na `main` gera Release com
  APK assinado com a chave fixa e o app avisa a atualização ao abrir.

## Login do YouTube: passo único no Google Cloud (grátis)
Para o login direto pelo navegador, crie uma credencial OAuth do tipo
**Android** no projeto: Clientes > Criar cliente > Android, nome
"OBS Live VR", pacote `com.obs.livevr`, impressão digital SHA-1
`D0:B8:2E:7C:B7:4B:32:BD:69:10:C1:A4:0B:06:E7:A8:7D:F3:D7:32`.
Depois abra o cliente criado e, em Configurações avançadas, ative o
esquema de URI personalizado (custom URI scheme). Cole o ID do cliente
no app (botão "Entrar com minha conta do YouTube"); ele fica salvo só
no Quest — **não** coloque credencial neste repositório público.
A credencial antiga do tipo TVs/dispositivos limitados continua servindo
para a entrada alternativa com código, descrita abaixo.

1. Abra <https://console.cloud.google.com> e crie um projeto (ex.:
   "OBS Live VR").
2. Em **APIs e serviços > Biblioteca**, ative a **YouTube Data API v3**.
3. Em **APIs e serviços > Tela de consentimento OAuth**: tipo **Externo**,
   nome do app "OBS Live VR", seu e-mail nos campos pedidos. Deixe o
   status **Em teste** e adicione o e-mail da conta do canal em
   **Usuários de teste**. (Em teste, o login pode vencer em 7 dias; é só
   entrar de novo. Publicar o app remove isso, mas pede verificação do
   Google.)
4. Em **APIs e serviços > Credenciais > Criar credenciais > ID do
   cliente OAuth**, escolha o tipo **TVs e dispositivos de entrada
   limitada** (TVs and Limited Input devices) e crie.
5. Copie o **ID do cliente** e o **segredo do cliente** e cole no app
   quando ele pedir.
6. Toque em **Entrar com minha conta do YouTube**, abra
   <https://google.com/device> no celular, digite o código mostrado no
   Quest e aceite. A permissão pedida é
   `https://www.googleapis.com/auth/youtube` (gerenciar a conta do
   YouTube: criar a live e ler o chat).

Obs.: o canal precisa estar liberado para transmissões ao vivo no
YouTube (na primeira vez pode levar até 24 horas após ativar).

## Como usar
1. Instale o APK da última Release no Quest.
2. YouTube: entre com a conta (acima) **ou** cole a chave manual.
   Twitch: cole a chave e o nome do canal para o chat.
3. Escolha o nome, a descrição e a imagem de capa da live (ficam salvos para a próxima) e toque em **Iniciar live** e permita a captura de tela. Com a conta
   logada, a transmissão é criada automaticamente; o app acompanha o YouTube e só avisa AO VIVO quando ele confirma (se ficar programada, ele coloca no ar sozinho); ao encerrar no app, ela termina no YouTube também.
4. Para o replay, toque em **Ativar replay** e depois em
   **Salvar 30s / 1 min / 3 min** quando quiser guardar o momento.
