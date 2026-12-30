# QuestVR: navegador em VR para ZEISS VR One Plus

## Stack
Kotlin nativo + OpenGL ES 2.0 + Android WebView, sem bibliotecas externas.

| Opção | Prós | Contras |
|---|---|---|
| **Kotlin + OpenGL (este projeto)** | WebView nativa vira textura; APK pequeno; controle total | Distorção e tracking são nossos |
| Kotlin + Cardboard SDK (NDK) | Distorção e tracking do Google; perfil por QR code | Exige C++/JNI |
| Unity + plugin de WebView | Cenas 3D fáceis | WebView em textura depende de plugin de terceiros; app mais pesado |

Evolução recomendada: se a calibração manual não ficar boa, trocar a lente e o
tracking pelo Cardboard SDK (https://github.com/googlevr/cardboard).

## Arquitetura
    Sensores -> HeadTracker -> VrRenderer (thread GL)
    WebView -> WebPanelHost -> SurfaceTexture -> painel curvo
    VrRenderer: céu + painéis + cursor -> textura por olho -> distorção -> tela

| Arquivo | Função |
|---|---|
| MainActivity.kt | tela imersiva, toque, gamepad |
| HeadTracker.kt | vetor de rotação + predição pelo giroscópio |
| VrRenderer.kt | cena, olhar fixo, ações, estéreo |
| WebPanelHost.kt | navegador e injeção de cliques e texto |
| Panel.kt / Ui.kt | painéis curvos, ícones, dock, teclado |
| Shaders.kt / Gl.kt | céu 360°, vidro fosco, lentes |

## Como compilar
1. Android Studio: File > Open > pasta `QuestVR`, aguarde o Gradle sincronizar.
2. Ative a Depuração USB no celular e clique em Run.

Sem Android Studio: envie o conteúdo desta pasta para um repositório no GitHub
(inclusive `.github`). A aba Actions gera o APK para baixar.

## Jogar no PC (aba PC)

Com o programa **Quest VR PC** aberto no computador (repositório
`Sparce2/Quest-vr-pc`, botão Ligar servidor) e os dois na mesma rede
(Wi-Fi 5 GHz ou cabo USB), abra a aba **PC** no menu e toque em
Conectar. Dois modos, trocáveis sem desconectar:

- **Tela plana**: monitor gigante no VR para jogos sem suporte 360°
  (ex. Death Stranding). A cabeça não gira a câmera do jogo.
- **360° Imersivo**: tela larga e envolvente e a cabeça gira a câmera
  (ex. Minecraft). Ande pelo controle ou teclado.

Na primeira vez o PC pergunta se o celular pode entrar: clique em **Sim**.

- O som do PC toca no celular.
- O controle ligado no celular joga no PC (mapa das teclas no README do
  Quest-vr-pc). **Share + Options** volta ao menu.
- **Olhe para baixo** para ver a barra (menu, modo, centralizar, som, sair).
- No 360°, a tela fica parada no espaço; o botão "Tela:" faz ela seguir a cabeça.
- Se a rede piscar, o app reconecta sozinho.

## SteamVR (visão total)

No PC: Steam, SteamVR e **ALVR 20.x** (testado na compilação com 20.14.1).
No celular: aba **PC** > **SteamVR**. No painel do ALVR, clique em **Trust**
no aparelho que aparecer. Os dois precisam estar na mesma rede.

| PS4 | Na SteamVR |
|---|---|
| Analógicos / L3 R3 | analógicos dos controles de VR |
| L2 R2 | gatilhos |
| L1 R1 | segurar (grip) |
| ✕ ○ | A, B (mão direita) |
| □ △ | X, Y (mão esquerda) |
| Options | menu |
| Share | centralizar |
| Share + Options | sair |

Tocar na tela clica (gatilho direito). As "mãos" não têm sensor: ficam à
frente e apontam para onde você olha. Celular de 64 bits.

## Uso
- Olhar fixo: 1,3 s nos botões, 2 s na página (o ícone do olho desliga).
- Toque curto na tela: clicar. Toque longo: recentralizar.
- Gamepad: A clicar, B voltar, Y centrar, X teclado, Start teatro,
  L1/R1 histórico, direcional ou analógico rola.
- Barra de endereço: olhe para ela e digite no teclado virtual.
- Campo dentro de um site: clique nele e depois abra o teclado pelo dock.

## Calibração para o VR One Plus
No dock: **L−/L+** move o centro das lentes (ajuste até não ver imagem dupla);
**D−/D+** muda a distorção (ajuste até as bordas dos painéis parecerem naturais).
Os valores ficam salvos. São pontos de partida genéricos, não medidas oficiais
da ZEISS. `screenToLensMm`, `k1`, `k2` e `eyeTan` estão em VrRenderer.kt.

## Limitações conhecidas
- Vídeo HTML5 pode aparecer preto em alguns aparelhos, e o botão de tela cheia
  do próprio site não é tratado. Use o modo teatro.
- Conteúdo protegido por DRM não deve funcionar.
- O teclado virtual não digita dentro de iframes de outro domínio.
- O desfoque de vidro é do cenário, não dos painéis que estão atrás.
- Exige giroscópio. Sem chromatic aberration correction.

## Jogo
O botão **▶ Jogo** do dock abre o Cidade em Conflito (cópia em `app/src/main/assets/game`).

## Jogos incluídos

- **Cidade em Conflito** (`app/src/main/assets/game`): tiro em VR.
- **Mundo de Blocos** (`app/src/main/assets/mundo`): cópia de Sparce2/Mundo-de-blocos; `vr.js` acrescenta
  tela dupla, giroscópio e controle PS4 sem alterar o `index.html`.

Mundo de Blocos no PS4: analógicos andar/virar, R2 quebrar/bater, L2 colocar/usar, L1/R1 trocar item,
✕ pular (duas vezes voa no criativo), ○ descer, □ inventário, △ voar (criativo) ou escudo,
L3 correr, R3 centralizar, OPTIONS pausa, SHARE + direcional ajusta as lentes.
