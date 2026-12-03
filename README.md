# Tecla

Teclado Android com IA na barra: responde, traduz, corrige e reescreve o texto copiado, selecionado ou do campo, em qualquer aplicativo. Você usa a sua própria chave de API (OpenAI, OpenRouter, Gemini, Claude, Groq, DeepSeek, Ollama ou qualquer serviço compatível com o formato da OpenAI) e escolhe o modelo.

É um fork pessoal do [LeanType](https://github.com/LeanBitLab/LeanType), que por sua vez vem do HeliBoard/OpenBoard/AOSP. Toda a parte de digitação (layouts, dicionários, correção, gestos) é a deles; o Tecla acrescenta o painel de IA e a tela do app.

## Como usar

1. Instale o APK da última [Release](../../releases) (baixe pelo celular e abra o arquivo).
2. Abra o app **Tecla** e siga os três passos: ativar o teclado, escolher como teclado atual e colar a chave da API.
3. Em qualquer campo de texto, toque no **✦** da barra do teclado.

No painel:

- **Origem do texto**: o chip no topo mostra de onde vem o texto (seleção, copiado, texto do campo ou nenhum). Toque para trocar.
- **Ações rápidas**: Responder, Traduzir, Corrigir, Melhorar, Escrever resposta, Formal, Resumir. Dá para editar, reordenar e criar as suas no app.
- **Pedido livre**: digite qualquer coisa no campo do painel (o teclado continua embaixo) e envie.
- **Resposta**: aparece enquanto é gerada. Depois, *Substituir* (quando o texto veio do campo ou da seleção), *Inserir*, *Copiar* ou *Gerar de novo*.
- **Ajustes**: com a resposta na tela, toque em "Mais curto", "Outra versão" etc., ou escreva o ajuste no campo.
- **Histórico**: as últimas 40 respostas, guardadas só no celular.
- **Colar e Copiados**: o botão de colar dentro do campo (e a tecla de colar do teclado) insere o que está copiado. O chip *Copiados* abre os últimos textos da área de transferência do teclado; toque para inserir no campo.
- **Sugestões de palavras**: acima do campo aparecem até 3 sugestões do dicionário do teclado para a palavra sob o cursor. Tocar troca a palavra e já põe o espaço.
- **Modo conversa**: o chip *Conversa* monta uma conversa para a IA sugerir a sua próxima resposta. Dá para colar a conversa do WhatsApp (as mensagens são separadas por autor), copiar as mensagens uma a uma (Instagram e outros) ou digitar. Toque no balão para trocar de quem é a mensagem, em *Eu sou* marque o seu nome, e toque em *Sugerir resposta*. O rascunho fica guardado no celular até você limpar, e a resposta inserida entra nele como sua.

A IA fica desligada em campos de senha. A chave da API é cifrada com o Android Keystore.

## Acessibilidade

- **Leitor de tela (TalkBack)**: todo botão tem nome e papel; abas, opções e interruptores dizem se estão marcados; os títulos de seção são navegáveis. No painel, o TalkBack avisa quando ele abre (as teclas passam a ir para o pedido), quando a resposta fica pronta, quando dá erro e quando o campo chega ao limite.
- **Contraste**: as cores do app e do painel passam de 4,5:1 (WCAG AA). Com tema de teclado de terceiros, o painel reforça sozinho as cores que ficariam apagadas.
- **Toque**: botões pequenos têm área de toque de 48 dp no app e 44 dp no painel, mesmo quando o desenho é menor.
- **Fonte grande e animações**: o painel cresce com a fonte do sistema em vez de cortar o texto, e o cursor para de piscar com "Remover animações" ligado.

Os testes em `TeclaAcessibilidadeTest` conferem o contraste e se todo elemento tocável tem nome.

## Código

| Onde | O quê |
| --- | --- |
| `app/src/main/java/br/com/palora/tecla/core` | Configurações, chave cifrada, cliente de Chat Completions com streaming, prompts, histórico |
| `app/src/main/java/br/com/palora/tecla/panel` | O painel de IA dentro do teclado |
| `app/src/main/java/br/com/palora/tecla/app` | A tela do app (Compose) |
| `app/src/test/java/br/com/palora/tecla` | Testes e capturas de tela |

Ligações com o LeanType: `KeyCode.TECLA_AI`, `ToolbarKey.TECLA_AI`, o painel em `main_keyboard_frame.xml` e o roteamento das teclas em `KeyboardSwitcher` (o mesmo caminho da busca de GIFs).

## Build

A CI (`.github/workflows/tecla.yml`) roda os testes do Tecla, publica as capturas de tela na branch `capturas` e gera o APK assinado numa Release a cada push na `main`.

Localmente: `./gradlew :app:assembleStandardRelease` (JDK 17 e Android SDK 36).

## Licença

GPL-3.0, como o LeanType e o HeliBoard (ver `LICENSE`). Fontes Inter e Space Grotesk sob a SIL Open Font License 1.1 (`app/src/main/assets/tecla`).
