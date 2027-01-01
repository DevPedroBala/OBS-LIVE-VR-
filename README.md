# OBS Live VR

Aplicativo para Meta Quest para transmitir ao vivo a tela do Quest para
YouTube ou Twitch, direto do aparelho, sem PC no meio. TikTok: em breve.

## O que já tem
- Painel em português dentro do Quest, abrindo em janela grande, com menu lateral (Início, Fazer live, Configurações), cartões arredondados e tema escuro em degradê: escolha YouTube ou Twitch (o cartão de conta muda junto: login do YouTube ou canal + chave da Twitch). Todas as opções (plataforma, privacidade, áudio, chat texto/voz, voz masculina/feminina) mostram o selecionado bem visível.
- **Login com a conta do YouTube** pelo fluxo de código de dispositivo
  (igual às TVs): o app mostra um código, você autoriza em
  google.com/device pelo celular e pronto — a live é criada sozinha no
  seu canal (nome, descrição, privacidade e imagem de capa escolhidos no app — sem imagem escolhida, a capa é automática: um print da tela do jogo tirado logo depois que a live começa; o link da live aparece na tela com botão de copiar/compartilhar), sem colar chave.
  O token fica salvo só no aparelho.
- Chave de transmissão manual continua como alternativa (salva só no
  aparelho, nunca no GitHub).
- Áudio do jogo + microfone misturados (ou só um dos dois). A voz das
  outras pessoas no chat de voz/ligação de outro app não sai na live:
  é limitação da Meta/Android, que exclui a voz de comunicação da
  captura de áudio de outros apps (acontece em todos os apps de
  live/gravação). O modo **Vozes (experimental)** tenta captar essa voz
  pelos alto-falantes do Quest com o microfone sem cancelamento — pode
  dar eco, teste numa live curta com volume moderado. Outro teste
  prático: live com fone/adaptador de áudio USB-C ligado (no Quest 3S,
  que não tem porta 3,5 mm), que em alguns Quest faz a voz remota
  voltar nas gravações.
- Chat da live com escolha exclusiva nas configurações: texto na tela OU
  voz de IA lendo as mensagens (voz masculina ou feminina), nunca os dois
  ao mesmo tempo. No modo **texto**, cada mensagem nova chega como
  **notificação do sistema do Quest** por cima de onde você estiver —
  jogo, YouTube ou outro aplicativo — com o OBS Live VR em segundo
  plano durante a live, sem voz e **sem escurecer a tela**: nome +
  mensagem completa. É preciso permitir as notificações do chat
  (botão **Permitir notificações do chat** no cartão de chat; o botão
  **Testar notificação no jogo** agenda um teste em 8 segundos pelo
  mesmo caminho da live real, para conferir dentro do jogo). A posição do aviso é a
  do próprio Quest. A antiga "janelinha por cima" foi removida de
  vez (no Horizon OS ela virava um painel opaco com fundo preto e
  escurecia a tela do jogo): o aviso é só a notificação, igual no
  teste e na live real. Sem a permissão, nada trava: banner dentro do
  app + painel **Ver chat** continuam.
  O painel **Ver chat** dentro do app mostra as mensagens rolando (nome
  + mensagem, mais recentes embaixo) nos dois modos, e o botão **Chat
  flutuante** abre um painel pequeno em janela separada (última
  mensagem em destaque) para abrir/fixar antes de entrar no jogo e
  posicionar ao lado dele com os controles do Quest. Vale para Twitch e
  para o YouTube (chat da live criada pela conta, que já nasce com o
  chat ativado, leitura contínua durante toda a live sem descartar
  mensagens novas, nem as do próprio canal; se os comentários estiverem
  desativados ou der erro de limite/permissão, o app avisa em português
  no cartão de chat em vez de ficar em silêncio). A voz é própria do
  aplicativo e offline (sherpa-onnx + Kokoro, feminina e masculina em
  português): ela fala o nome de quem escreveu, faz uma pausinha e lê a
  mensagem inteira um pouco mais devagar, quebrada em pedaços curtos
  para mensagem maior não sumir; o chat do YouTube chega pela conexão
  de baixa latência do YouTube (streamList), sem esperar o polling de
  5 segundos. Na primeira vez que o modo voz é ativado, baixa o pacote
  de vozes (cerca de 132 MB, com progresso na tela) e guarda no Quest —
  depois fala sem internet, mesmo que o aparelho não tenha motor de voz
  do sistema (o TTS do sistema fica só como alternativa enquanto as
  vozes não baixam).
- Replay buffer igual PS5/Xbox: gravação contínua em segundo plano,
  salvar os últimos 30 segundos, 1 minuto ou 3 minutos na galeria,
  mesmo sem estar em live.
- Atualização automática igual ao TV2V: push na `main` gera Release com
  APK assinado com a chave fixa e o app avisa a atualização ao abrir.

## Login do YouTube: passo único no Google Cloud (grátis)
Para o login funcionar, o aplicativo precisa de uma credencial OAuth
própria. Crie uma vez e cole dentro do app (botão "Entrar com minha conta
do YouTube"); o ID e o segredo ficam salvos só no Quest — **não** coloque
a credencial neste repositório público.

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
