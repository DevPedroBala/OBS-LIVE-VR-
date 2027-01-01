// OBS Live VR - servidor de login do YouTube (Cloudflare Worker)
//
// Guarda o ID e o segredo do cliente OAuth do Google como SECRETS do
// Worker (GOOGLE_CLIENT_ID e GOOGLE_CLIENT_SECRET). O aplicativo nunca
// recebe o segredo: ele pede o código de aparelho e consulta/renova o
// token por aqui, e este servidor conversa com o Google.
//
// Endpoints (somente estes):
//   GET  /                  página do aplicativo
//   GET  /privacidade       política de privacidade
//   GET  /termos            termos de uso
//   GET  /health            { ok, configured } sem nenhum segredo
//   POST /auth/device-code  pede o código que a pessoa digita no celular
//   POST /auth/token        consulta se o código já foi autorizado
//   POST /auth/refresh      renova o token de acesso
//
// Protecoes: escopo fixo, tipos de concessão fixos, corpo pequeno,
// campos validados, nenhuma resposta contem o segredo e nenhum token e
// guardado neste servidor (o refresh token fica só no Quest da pessoa).

const SCOPE = "https://www.googleapis.com/auth/youtube";
const DEVICE_CODE_URL = "https://oauth2.googleapis.com/device/code";
const TOKEN_URL = "https://oauth2.googleapis.com/token";
const MAX_BODY_BYTES = 8192;

// Freio simples por endereco, dentro da mesma instancia do Worker.
// Não substitui as regras de limite da Cloudflare, mas corta abusó bobo.
const hits = new Map();
function rateLimited(request, limitPerMinute) {
  const ip = request.headers.get("cf-connecting-ip") || "sem-ip";
  const now = Date.now();
  const windowStart = now - 60000;
  const list = (hits.get(ip) || []).filter((t) => t > windowStart);
  list.push(now);
  hits.set(ip, list);
  if (hits.size > 5000) hits.clear();
  return list.length > limitPerMinute;
}

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      "content-type": "application/json; charset=utf-8",
      "cache-control": "no-store",
      "x-content-type-options": "nosniff",
    },
  });
}

function html(body) {
  return new Response(body, {
    headers: {
      "content-type": "text/html; charset=utf-8",
      "cache-control": "public, max-age=3600",
      "x-content-type-options": "nosniff",
    },
  });
}

function configured(env) {
  return Boolean(env.GOOGLE_CLIENT_ID && env.GOOGLE_CLIENT_SECRET);
}

async function readJson(request) {
  const text = await request.text();
  if (text.length > MAX_BODY_BYTES) throw new Error("corpo grande demais");
  if (!text.trim()) return {};
  return JSON.parse(text);
}

function validTokenValue(value) {
  return typeof value === "string" && value.length >= 8 && value.length <= 2048
    && !/\s/.test(value);
}

// Chama o Google e devolve somente os campos que o app precisa.
async function googleForm(url, form, keepFields) {
  const response = await fetch(url, {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams(form).toString(),
  });
  let data = {};
  try {
    data = await response.json();
  } catch (_) {
    return json({ error: "resposta_inesperada_do_google" }, 502);
  }
  const out = {};
  for (const field of keepFields) {
    if (data[field] !== undefined) out[field] = data[field];
  }
  if (data.error) {
    out.error = typeof data.error === "string" ? data.error : "erro_do_google";
    // error_description pode ajudar a pessoa, mas nunca traz o segredo.
    if (typeof data.error_description === "string") {
      out.error_description = data.error_description.slice(0, 300);
    }
    return json(out, response.status >= 400 ? response.status : 400);
  }
  return json(out, 200);
}

async function handleAuth(request, env, pathname) {
  if (request.method !== "POST") {
    return json({ error: "metodo_nao_permitido" }, 405);
  }
  // Cabecalho que o aplicativo manda; barra chamada casual de navegador.
  if (request.headers.get("x-obs-live-vr") !== "1") {
    return json({ error: "aplicativo_nao_reconhecido" }, 403);
  }
  if (!configured(env)) {
    return json({
      error: "configuracao_pendente",
      error_description: "O login do YouTube ainda está sendo preparado "
        + "pelo dono do aplicativo. Use a chave manual por enquanto.",
    }, 503);
  }

  let body;
  try {
    body = await readJson(request);
  } catch (_) {
    return json({ error: "pedido_invalido" }, 400);
  }

  if (pathname === "/auth/device-code") {
    if (rateLimited(request, 10)) {
      return json({ error: "muitas_tentativas" }, 429);
    }
    return googleForm(DEVICE_CODE_URL, {
      client_id: env.GOOGLE_CLIENT_ID,
      scope: SCOPE,
    }, ["device_code", "user_code", "verification_url", "verification_uri",
      "expires_in", "interval"]);
  }

  if (pathname === "/auth/token") {
    if (rateLimited(request, 120)) {
      return json({ error: "muitas_tentativas" }, 429);
    }
    if (!validTokenValue(body.device_code)) {
      return json({ error: "codigo_invalido" }, 400);
    }
    return googleForm(TOKEN_URL, {
      client_id: env.GOOGLE_CLIENT_ID,
      client_secret: env.GOOGLE_CLIENT_SECRET,
      device_code: body.device_code,
      grant_type: "urn:ietf:params:oauth:grant-type:device_code",
    }, ["access_token", "refresh_token", "expires_in", "token_type", "scope"]);
  }

  if (pathname === "/auth/refresh") {
    if (rateLimited(request, 60)) {
      return json({ error: "muitas_tentativas" }, 429);
    }
    if (!validTokenValue(body.refresh_token)) {
      return json({ error: "token_invalido" }, 400);
    }
    return googleForm(TOKEN_URL, {
      client_id: env.GOOGLE_CLIENT_ID,
      client_secret: env.GOOGLE_CLIENT_SECRET,
      refresh_token: body.refresh_token,
      grant_type: "refresh_token",
    }, ["access_token", "refresh_token", "expires_in", "token_type", "scope"]);
  }

  return json({ error: "nao_encontrado" }, 404);
}

const PAGE_STYLE = `body{font-family:system-ui,Arial,sans-serif;background:#05070d;color:#eaf2ff;`
  + `margin:0;padding:32px 20px;line-height:1.6}main{max-width:820px;margin:auto}`
  + `h1{color:#6db9ff}a{color:#6db9ff}.card{background:#0b1220;border:1px solid #1d4e89;`
  + `border-radius:16px;padding:20px;margin:18px 0}code{color:#ffd75e}`;

function page(title, content) {
  return `<!doctype html><html lang="pt-BR"><head><meta charset="utf-8">`
    + `<meta name="viewport" content="width=device-width,initial-scale=1">`
    + `<title>${title} - OBS Live VR</title><style>${PAGE_STYLE}</style></head>`
    + `<body><main>${content}</main></body></html>`;
}

const HOME = page("Aplicativo para lives no Meta Quest", `
  <h1>OBS Live VR</h1>
  <p>O <strong>OBS Live VR</strong> é um aplicativo para Meta Quest que transmite
  ao vivo a tela do Quest para o YouTube ou para a Twitch, direto do aparelho,
  sem precisar de computador.</p>
  <div class="card">
    <h2>O que o aplicativo faz</h2>
    <ul>
      <li>Entrar com a conta do YouTube por um código mostrado no Quest e
      digitado no celular em google.com/device.</li>
      <li>Criar a live no canal da pessoa, com nome, descrição, imagem de
      capa e privacidade escolhidos no aplicativo.</li>
      <li>Mostrar o chat da live dentro do Quest, em texto ou com voz lendo
      as mensagens, à escolha da pessoa.</li>
      <li>Salvar os ultimos 30 segundos, 1 minuto ou 3 minutos de jogo
      (replay), mesmo sem estar em live.</li>
      <li>Transmitir para a Twitch com a chave de transmissão da pessoa.</li>
    </ul>
  </div>
  <div class="card">
    <h2>Baixar</h2>
    <p>Baixe a versão mais nova na página de lançamentos:
    <a href="https://github.com/DevPedroBala/OBS-LIVE-VR-/releases/latest">
    github.com/DevPedroBala/OBS-LIVE-VR-/releases/latest</a></p>
  </div>
  <p><a href="/privacidade">Política de privacidade</a> ·
  <a href="/termos">Termos de uso</a></p>
  <p>OBS Live VR é um aplicativo independente, feito por Pedro Bala. Ele nao
  e afiliado ao YouTube, ao Google, a Meta nem a Twitch.</p>
`);

const PRIVACY = page("Política de privacidade", `
  <h1>Política de privacidade do OBS Live VR</h1>
  <p>Última atualização: 1 de janeiro de 2027.</p>
  <p>O OBS Live VR é um aplicativo para Meta Quest que permite transmitir ao
  vivo para o YouTube ou para a Twitch. Esta página explica quais dados o
  aplicativo acessa, como usa, onde guarda e com quem compartilha.</p>

  <h2>Dados do YouTube acessados</h2>
  <p>Quando a pessoa toca em "Entrar com minha conta do YouTube", o aplicativo
  pede autorização ao Google com a permissão
  <code>https://www.googleapis.com/auth/youtube</code>. Com essa autorização,
  o aplicativo acessa somente o necessário para as funções que a pessoa usa:</p>
  <ul>
    <li>o nome do canal conectado, para mostrar qual conta entrou;</li>
    <li>a criação e o encerramento da transmissão ao vivo no canal da pessoa,
    incluindo nome, descrição, privacidade e imagem de capa escolhidos por ela;</li>
    <li>as mensagens do chat da live da própria pessoa, para mostrar na tela
    ou ler em voz alta dentro do Quest.</li>
  </ul>
  <p>O aplicativo não le e-mails, arquivos, contatos nem qualquer outro dado
  da conta Google. Ele não apaga videos nem altera conteúdo fora das lives
  criadas por ele a pedido da pessoa.</p>

  <h2>Como os dados são usados</h2>
  <p>Os dados do YouTube são usados somente para oferecer as funções acima,
  visiveis no aplicativo: entrar na conta, criar e encerrar a live e mostrar
  ou ler o chat. Nenhum dado e vendido, usado para publicidade, usado para
  treinar modelos de inteligência artificial ou entregue a corretores de
  dados. Nenhuma pessoa le os dados da conta de outra pessoa.</p>

  <h2>Onde os dados ficam guardados</h2>
  <p>O token de acessó do YouTube fica guardado somente no Meta Quest da
  pessoa. Para renovar esse token sem expor o segredo do aplicativo, o Quest
  conversa com um servidor pequeno do OBS Live VR (Cloudflare Worker) que
  apenas repassa o pedido ao Google: esse servidor não guarda tokens, nao
  guarda mensagens do chat e não guarda dados do canal. As mensagens do chat
  são mostradas ou lidas no aparelho e não são enviadas para nenhum outro
  lugar. A chave de transmissão manual e a chave da Twitch, quando a pessoa
  as cola, também ficam somente no aparelho.</p>

  <h2>Compartilhamento</h2>
  <p>Os dados são compartilhados somente com o Google/YouTube (para criar a
  live e ler o chat, conforme a autorização dada) e, quando a pessoa escolhe
  transmitir para a Twitch, com a Twitch. Não ha outros compartilhamentos,
  exceto se a lei exigir.</p>

  <h2>Apagar os dados e revogar o acesso</h2>
  <p>Para sair da conta, toque em "Sair da conta do YouTube" no aplicativo:
  o token guardado no Quest é apagado. A pessoa também pode revogar o acesso
  do OBS Live VR a qualquer momento na página de permissões da conta Google
  (myaccount.google.com/permissions). Desinstalar o aplicativo apaga os dados
  guardados no aparelho.</p>

  <h2>Usó limitado dos dados do Google</h2>
  <p>O usó e a transferencia de informações recebidas das APIs do Google pelo
  OBS Live VR seguem a Política de Dados do Usuário dos Serviços de API do
  Google, incluindo os requisitos de Usó Limitado (Limited Use).</p>

  <h2>Contato</h2>
  <p>Dúvidas sobre privacidade: fale com o desenvolvedor pela página do
  projeto em
  <a href="https://github.com/DevPedroBala/OBS-LIVE-VR-">
  github.com/DevPedroBala/OBS-LIVE-VR-</a>.</p>
  <p><a href="/">Página do aplicativo</a> · <a href="/termos">Termos de uso</a></p>
`);

const TERMS = page("Termos de uso", `
  <h1>Termos de usó do OBS Live VR</h1>
  <p>Última atualização: 1 de janeiro de 2027.</p>
  <p>Ao usar o OBS Live VR, a pessoa concorda com estes termos.</p>
  <ul>
    <li>O aplicativo é fornecido como esta, sem garantia de funcionamento
    contínuo. Transmissões podem falhar por internet, limites das plataformas
    ou mudanças nas regras do YouTube e da Twitch.</li>
    <li>Cada pessoa e responsavel pelo conteúdo que transmite e por cumprir
    as regras do YouTube e da Twitch, incluindo direitos autorais e regras
    da comunidade.</li>
    <li>Ao usar os recursos do YouTube dentro do aplicativo, a pessoa também
    concorda com os Termos de Serviço do YouTube e com a Política de
    Privacidade do Google.</li>
    <li>O OBS Live VR é um aplicativo independente e não e afiliado ao
    YouTube, ao Google, a Meta nem a Twitch.</li>
  </ul>
  <p><a href="/">Página do aplicativo</a> ·
  <a href="/privacidade">Política de privacidade</a></p>
`);

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const pathname = url.pathname.replace(/\/+$/, "") || "/";

    if (pathname === "/" && request.method === "GET") return html(HOME);
    if (pathname === "/privacidade" && request.method === "GET") {
      return html(PRIVACY);
    }
    if (pathname === "/termos" && request.method === "GET") return html(TERMS);
    if (pathname === "/health" && request.method === "GET") {
      return json({ ok: true, configured: configured(env) });
    }
    if (pathname.startsWith("/auth/")) {
      return handleAuth(request, env, pathname);
    }
    return json({ error: "nao_encontrado" }, 404);
  },
};
