# OBS Live VR

Aplicativo para Meta Quest para transmitir ao vivo a tela do Quest para
YouTube ou Twitch, direto do aparelho, sem PC no meio. TikTok: em breve.

## O que já tem
- Logo própria (óculos azul neon com play e luzinha vermelha, nome embaixo) como ícone do aplicativo, na barra esquerda, na página principal e na tela de abertura animada (logo girando/brilhando por cerca de 2 segundos ao abrir).
- Painel em português dentro do Quest, abrindo em janela grande, com barra esquerda com páginas de verdade (**Início, Conta, Fazer live, Chat, Replay** — clicar troca o centro inteiro e mostra só aquela página, com o item selecionado destacado; o estado AO VIVO fica visível na barra em qualquer página), cartões arredondados e tema azul com preto: escolha YouTube ou Twitch (o cartão de conta muda junto: login do YouTube ou canal + chave da Twitch). Todas as opções (plataforma, privacidade, áudio, chat texto/voz, voz masculina/feminina) mostram o selecionado bem visível.
- **Login direto com a conta do YouTube**: apertando o botão, abre a
  tela de contas do Google no navegador do próprio Quest (cliente
  OAuth tipo Android, com PKCE), você escolhe a conta e volta para o
  app já conectado, sem celular. Como alternativa continua o login
  por código (igual às TVs, em google.com/device pelo celular). Nos
  dois jeitos a live é criada sozinha no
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

## Login do YouTube e compartilhar com amigos
Quem baixa o aplicativo **não configura nada**: toca em **Entrar com minha
conta do YouTube** e escolhe a conta na tela do Google que abre no
próprio Quest. O login direto usa o cliente OAuth tipo Android (ID
público, sem segredo, com PKCE). A alternativa por código
(<https://google.com/device> no celular) passa pelo servidor do
aplicativo (`auth-worker/`, Cloudflare Worker), que guarda o segredo
do cliente OAuth de TV como secret — segredo nenhum fica no APK nem
neste repositório. O token fica guardado só no Quest de cada pessoa, e
quem já estava conectado continua conectado ao atualizar.

O botão **Compartilhar app** (e **Copiar link do app**) manda o link direto
do APK mais novo para um amigo baixar e testar.

Para qualquer pessoa conseguir entrar — sem ser adicionada como testadora —
o dono do projeto precisa publicar o aplicativo no Google e passar pela
verificação do Google (página inicial e privacidade em domínio próprio,
justificativa do escopo e vídeo de demonstração). O passo a passo, os textos
prontos e os prazos estão em
[`docs/verificacao-google.md`](docs/verificacao-google.md). Enquanto isso,
a chave manual do YouTube e a chave da Twitch funcionam para todo mundo.
Reserva escondida: segurando o botão de login, dá para colar uma credencial
própria do Google Cloud, salva só no aparelho.

Obs.: o canal precisa estar liberado para transmissões ao vivo no
YouTube (na primeira vez pode levar até 24 horas após ativar).

## Como usar
1. Instale o APK da última Release no Quest.
2. YouTube: entre com a conta na tela do Google no Quest (ou pelo
   código no celular) **ou** cole a chave manual.
   Twitch: cole a chave e o nome do canal para o chat.
3. Escolha o nome, a descrição e a imagem de capa da live (ficam salvos para a próxima) e toque em **Iniciar live** e permita a captura de tela. Com a conta
   logada, a transmissão é criada automaticamente; o app acompanha o YouTube e só avisa AO VIVO quando ele confirma (se ficar programada, ele coloca no ar sozinho); ao encerrar no app, ela termina no YouTube também.
4. Para o replay, toque em **Ativar replay** e depois em
   **Salvar 30s / 1 min / 3 min** quando quiser guardar o momento.

## v1.46 — TikTok, live em vários lugares e chat junto
- TikTok com servidor + chave (a chave muda a cada live e a conta precisa da aprovação do TikTok). Live só no TikTok sai em pé 9:16.
- Seleção múltipla de plataformas: YouTube + Twitch + TikTok ao mesmo tempo, um codificador só, estado de cada destino na tela; se um cair, os outros continuam.
- Chat do YouTube e da Twitch juntos no painel, na notificação e na voz, indicando a plataforma.

## Login direto da Twitch
- Botão "Entrar com a conta da Twitch": código em twitch.tv/activate, token só no aparelho, chave automática pela API e título da live enviado do app.
- A Twitch exige registrar um aplicativo uma vez em dev.twitch.tv e colar o Client ID público na página Conta (configuração única). Segredo nunca entra no app. A chave manual continua como alternativa.

## Espectadores, alertas e resumo da live
- Contador de espectadores durante a live (YouTube e Twitch somados no multistream), atualizado a cada 45 segundos.
- Alerta de novo inscrito (YouTube avisa o número, não o nome) e de novo seguidor com nome (Twitch), pelo mesmo caminho do chat: texto ou voz.
- Ao encerrar, resumo com tempo de live, pico de espectadores, mensagens no chat e novos inscritos/seguidores medidos de verdade.
