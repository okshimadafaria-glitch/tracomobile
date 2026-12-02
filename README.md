# Traço — aplicativo de anotações para Android (Fase 1: Fundação)

Projeto nativo em Kotlin, com motor de tinta próprio, voltado ao REDMI Pad 2 + REDMI Smart Pen.
Esta entrega cobre a **Fase 1** do plano (seção 16 do documento de requisitos). As fases 2–4 estão
listadas em "Pendências".

> **Status honesto:** o código foi escrito, mas **ainda não foi compilado nem executado**. O ambiente
> onde ele foi produzido não tinha acesso ao Android SDK nem aos repositórios Maven do Google, então
> não foi possível gerar o APK, rodar os testes unitários nem medir nada num aparelho. A primeira
> compilação no Android Studio pode apontar pequenos erros, que devem ser corrigidos antes de qualquer
> avaliação. Nenhuma métrica de desempenho deste documento foi medida: a seção "Testes e métricas"
> descreve **como** medir, e o app traz um painel de diagnóstico para isso.

---

## Novidades — Fase 2, entrega 2 (interface nova aprovada no protótipo)

**Barra principal (escura, 54 dp)**
- À esquerda: biblioteca, título e página atual.
- No centro, as ferramentas, com ícones próprios do protótipo aprovado:
  - **Caneta:** um botão só, que mostra o tipo atual. Tocando de novo, abre o menu de tipo: tinteiro, esferográfica, pincel, lápis e caneta técnica.
  - Marca-texto, borracha, **laser** e **formas**.
  - Botão **+**, que abre "Sua barra" para ligar/desligar ferramentas e mudar a ordem.
- À direita: desfazer, refazer, modo aula, nova página e mais opções.

**Barra de opções** (logo abaixo, muda conforme a ferramenta)
- Caneta e marca-texto: tipo, 4 espessuras e 8 cores favoritas (toque longo grava a cor atual na posição), mais a **roda de cores** em três anéis de círculos planos.
- Borracha: traço inteiro ou precisão, 4 tamanhos.
- Laser: 5 cores. O rastro some sozinho em 1 segundo e nada é gravado.
- Formas: forma atual, abertura da galeria, espessuras e cores.

**Formas**
- **Desenhar e segurar:** com qualquer caneta, pare a ponta no fim do traço por cerca de 0,5 s. O traço vira linha, círculo, elipse, triângulo, retângulo ou polígono limpo. Há vibração de confirmação, e o tempo é ajustável em Ajustes.
- **Galeria** com 25 formas em quatro grupos: básicas, setas (inclusive equilíbrio químico), química (benzeno, béquer, erlenmeyer, tubo de ensaio) e matemática (eixos, cubo, cilindro, cone). Arraste para dimensionar ou toque para inserir no tamanho padrão.
- As formas viram traços comuns, então borracha, desfazer e exportação funcionam normalmente.

**Canetas novas:** pincel (muito sensível à pressão) e caneta técnica (espessura constante).

**Papel:** tom branco, marfim (padrão) ou reciclado, e **textura (grão) do papel**, ligável em *Mais opções*.

**Modo aula:** tela cheia de verdade, sem barras do sistema. Fica só uma faixa de 42 dp no topo com as ferramentas da sua barra, 10 cores, 3 espessuras, desfazer e refazer. A barra de opções some. Não há menu de gravação, porque a gravação fica com o OBS.

**Ainda não feito (e por isso fora da barra):** laço/seleção, texto, imagem e régua. Também falta a textura do papel interagir com a tinta (lápis e pincel "falhando" nos vales), que é o próximo passo do motor. A fonte arredondada do protótipo (Nunito) ainda não está embutida no app.

---

## Novidades — Fase 2, entrega 1 (motor fluido + PDF)

**Corrigido: zoom travando e tinta "sumindo" depois do zoom.** Na Fase 1, cada zoom ou rolagem
redesenhava a página inteira pelo processador, na mesma thread que desenha a tinta. Em zoom alto isso
levava segundos, e a tinta nova ficava presa na fila atrás desse redesenho.

O motor novo funciona assim:
- **Blocos (tiles) de 512 px por nível de zoom**, feitos numa thread própria (`render/TileEngine`). A tela só
  compõe bitmaps prontos. Enquanto o bloco do zoom atual não fica pronto, aparece o de outro nível (um pouco
  borrado, por uma fração de segundo), nunca uma área vazia.
- **Fundo em cache separado** (folha, pauta e PDF). Ao escrever ou apagar, só os traços do bloco são refeitos,
  sem reprocessar o PDF.
- **Tinta recém-escrita como vetor por cima** até o bloco ser atualizado: ela nunca desaparece.
- **Caminhos de traço em resolução fixa**, gerados uma vez e reaproveitados em qualquer zoom.
- **Rolagem contínua** entre páginas (verticais, como no Goodnotes) com **inércia** ao soltar o dedo.
- Quadros sincronizados com a tela (vsync): vários pedidos no mesmo quadro viram um só.
- Teclado: Page Up/Down rolam; Ctrl+roda do mouse dá zoom.

**PDF**
- *Biblioteca → Importar PDF*: o arquivo é copiado para o app (o original não é alterado) e cada página vira
  uma página do caderno, no tamanho real.
- Escrita, borracha, desfazer e marca-texto direto sobre o PDF, alinhados em qualquer zoom.
- É possível adicionar páginas em branco no meio de um PDF.
- *Mais opções → Exportar caderno em PDF*: a tinta sai em vetor, e as páginas do PDF original saem
  rasterizadas a 200 dpi (veja as limitações).
- *Mais opções → Exportar esta página em PNG*.

**Diagnóstico:** novo indicador "Composição da página p50/p95", o tempo para montar cada quadro da página.

**Ainda não testado em aparelho** (mesmo aviso da Fase 1): compile e me envie os erros, se houver.

---

## 1. Como compilar e instalar

Requisitos: Android Studio Ladybug (2024.2) ou mais recente, JDK 17, Android SDK 35.

1. Abra a pasta `traco/` no Android Studio (File → Open). Ele baixa o Gradle 8.11.1 e as dependências.
2. Para testar no tablet: ative *Opções do desenvolvedor → Depuração USB* no REDMI Pad 2, conecte o cabo
   e clique em **Run**.
3. Para gerar o APK:
   - pelo menu: *Build → Build App Bundle(s) / APK(s) → Build APK(s)*; ou
   - pelo terminal: `./gradlew assembleRelease`, com o resultado em `app/build/outputs/apk/release/app-release.apk`.
   O build de release é assinado com a chave de debug só para permitir instalar manualmente. Para publicar,
   crie uma chave própria (*Build → Generate Signed Bundle/APK*).
4. Testes do núcleo (rodam na JVM, sem aparelho): `./gradlew test`.

Se alguma versão de dependência não for encontrada (por exemplo `input-motionprediction:1.0.0-beta05`),
troque pela versão mais recente disponível em `app/build.gradle.kts`.

---

## 2. O que foi implementado (Fase 1)

| Requisito | Implementação | Onde |
|---|---|---|
| Motor de tinta vetorial próprio | Traços em arrays primitivos (x, y, pressão, tempo); interpolação Catmull-Rom com passo ≈1,5 px de tela em qualquer zoom | `core/ink` |
| Baixa latência | Camada frontal (*front buffer*) do `androidx.graphics`: o traço ativo é desenhado direto no buffer exibido. Também usa `requestUnbufferedDispatch`, todos os pontos históricos do `MotionEvent` e previsão de movimento (`MotionEventPredictor`, desligável) | `render/SceneRenderer`, `ui/canvas/InkCanvasView` |
| Suavização sem atraso excessivo | Filtro One-Euro (suaviza o tremor lento e quase não atrasa o movimento rápido). No fim, o ponto bruto final é acrescentado para o traço terminar exatamente na ponta | `core/ink/StrokeBuilder` |
| Pressão | Curva de pressão com sensibilidade ajustável; a curva usada fica gravada em cada traço (mudar a sensibilidade depois não altera traços antigos) | `StrokeWidth`, Ajustes |
| Canetas | Esferográfica, tinteiro (pena caligráfica a 45°), lápis (textura granulada), marca-texto translúcido; cor, espessura e opacidade por caneta, salvas como preset | `PenType`, `PenPanel` |
| Renderização incremental | Cache da página em bitmap: traço novo → desenhado só ele; borracha/desfazer → redesenho só da região afetada (consulta no índice espacial). Reconstrução completa só ao mudar zoom/rolagem | `SceneRenderer` |
| Zoom sem perda | Durante o gesto, mostra o cache transformado; ao parar (140 ms) ou soltar, rasteriza de novo os vetores na nova escala | `InkCanvasView.sendPreview` |
| Índice espacial | Grade uniforme; borracha e redesenho consultam só as células tocadas | `SpatialGrid` |
| Borracha | Traço inteiro e precisão (corta o traço, com fronteira exata por busca binária); tamanho ajustável; a borracha é uma "cápsula" entre eventos, então movimentos rápidos não pulam traços | `core/ink/Eraser` |
| Apagar com o dedo | 3 modos: **Dedo apaga**, **Dedo rola**, **Inteligente** (se o toque começa sobre a tinta, apaga; se começa no vazio, rola). Dois dedos sempre navegam. A caneta continua escrevendo | `InkCanvasView` |
| Diferenciar caneta × dedo × palma | `TOOL_TYPE_STYLUS/ERASER/FINGER`. A caneta tem prioridade e cancela um gesto de dedo em andamento | `InkCanvasView` |
| Rejeição de palma | Ignora o dedo enquanto a caneta está encostada ou pairando, e por uma janela configurável depois disso; ignora contatos acima de um tamanho (mm); reverte um apagamento se o sistema marcar o toque como cancelado (`FLAG_CANCELED`, Android 13+) ou se o contato crescer | `rejectFinger`, `rejectBySize` |
| Botões da caneta | Detecta `BUTTON_STYLUS_PRIMARY/SECONDARY`, `TOOL_TYPE_ERASER`, `ACTION_BUTTON_PRESS` e as teclas `KEYCODE_STYLUS_BUTTON_*`. Ação configurável: apagar enquanto pressiona, alternar caneta/borracha ou nada | `handleKeyEvent`, Ajustes |
| Detecção de capacidades | Lista os dispositivos de caneta e a faixa de pressão; sem caneta detectada, o dedo pode escrever (configurável) | `detectStylusDevices` |
| Desfazer/refazer instantâneo | Toda alteração é um `Edit` (removidos + adicionados); desfazer = aplicar o inverso, com redesenho só da região. Toque com 2 dedos desfaz, 3 refazem; Ctrl+Z / Ctrl+Shift+Z / Ctrl+Y no teclado | `History` |
| Salvamento local e recuperação | Cada alteração vai para um *journal* com CRC numa thread de E/S, imediatamente; um instantâneo binário é gravado de forma atômica (tmp + fsync + rename) após 4 s sem edição, ao trocar de página e ao sair do app. Ao abrir, o journal é reaplicado e registros corrompidos no final são descartados | `core/store/PageStore` |
| Biblioteca | Criar cadernos (capa, cor, papel, tamanho A4/A5/Carta), renomear, duplicar, favoritar, buscar, ordenar, lixeira com restauração e expurgo após 30 dias | `ui/library`, `data/LibraryRepository` |
| Páginas | Múltiplas páginas por caderno, navegação, adicionar página, papel por página (em branco, pautado, quadriculado, pontilhado) | `EditorScreen` |
| Interface | Barra compacta, recolhível, no topo ou na base, com ferramentas a um toque, paleta favorita (toque longo grava a cor), modo foco (oculta tudo, inclusive as barras do sistema), temas claro/escuro/sistema | `ui/editor` |
| Diagnóstico | Painel com latência entrada→desenho p50/p95, tempo de CPU por quadro, taxa de amostragem, pressão, inclinação, botões, última tecla e palmas rejeitadas | `diag/InputStats`, `DiagnosticsOverlay` |

---

## 3. Arquitetura

```
app/src/main/java/app/traco/
├── core/                  Kotlin puro (sem Android) — testável na JVM
│   ├── ink/               Model (Stroke, estilos, Box), Geometry (distâncias, Catmull-Rom),
│   │                      StrokeBuilder (One-Euro), PageModel (+SpatialGrid, Edit, History), Eraser
│   ├── store/             PageCodec (formato binário "TRCP" v1), Journal, PageStore
│   └── doc/               PaperType, PageSize, PageSpec
├── render/                StrokePainter (ao vivo × consolidado), SceneRenderer (front buffer + cache), PaperPainter
├── ui/
│   ├── canvas/            InkCanvasView (entrada, palma, gestos, orquestração), Viewport
│   ├── editor/            EditorScreen, Toolbar, painéis, DiagnosticsOverlay
│   ├── library/           LibraryScreen
│   ├── settings/          SettingsDialog
│   ├── components/        Glyphs (ícones próprios das ferramentas)
│   └── theme/
├── data/                  LibraryRepository (índice JSON com AtomicFile)
├── settings/              AppSettings (SharedPreferences observáveis pelo Compose)
└── diag/                  InputStats
```

**Threads**
- **Principal:** entrada, modelo da página, histórico. O modelo nunca é tocado por outra thread.
- **Renderização** (da biblioteca `androidx.graphics`): recebe `RenderOp` imutáveis. Os pontos do traço
  ativo são compartilhados sem cópia, porque o `StrokeBuilder` só acrescenta pontos e nunca reescreve índices já publicados.
- **E/S** (thread única): journal, instantâneos e o índice da biblioteca. A escrita nunca espera disco.

**Duas camadas de desenho**
1. *Frontal:* só o traço ativo (mais a previsão), redesenhado a cada evento. É o caminho crítico de latência.
2. *Multi-buffer:* apresenta um bitmap da página. Ao levantar a caneta, o traço é consolidado no bitmap e a camada frontal é limpa (`commit`).

**Geometria idêntica nas duas camadas.** Ao vivo, os segmentos com pontas arredondadas são agrupados por
espessura em `drawLines` (barato na GPU). No cache, o traço vira um único `Path` preenchido (união de
cápsulas com orientação controlada, sem "buracos"), guardado num cache LRU limitado a cerca de 24 MB. Traços
translúcidos não escurecem nas sobreposições do próprio traço.

**Formato de arquivo:** `index.json` (biblioteca) + `nb_<id>/<pagina>.ink` (instantâneo) + `<pagina>.journal`.
O cabeçalho tem versão, permitindo migrar a estrutura depois.

**Tecnologias e justificativas**
- Kotlin + Jetpack Compose (interface) e `SurfaceView` próprio (escrita): o núcleo da escrita não usa WebView nem Compose Canvas.
- `androidx.graphics:graphics-core`: é a API oficial de *front buffer* no Android; sem ela, cada ponto esperaria o ciclo normal de 2–3 quadros.
- `androidx.input:input-motionprediction`: previsão mantida pelo Google e ajustada por dispositivo.
- Sem banco de dados, sem bibliotecas de terceiros: só os pacotes AndroidX acima, Compose e JUnit.

---

## 4. Testes e métricas

**Testes unitários (escritos, ainda não executados):** `app/src/test/.../CoreTest.kt`. Eles cobrem
distância entre segmentos, Catmull-Rom passando pelos pontos, término do traço na ponta, borracha de traço
(inclusive movimento rápido entre eventos), divisão na borracha de precisão, desfazer/refazer de apagamento,
reversão de gesto de palma, consulta espacial com 1.000 traços, ida e volta do formato binário e
recuperação do journal com final corrompido.

**No REDMI Pad 2 (a fazer — nada foi medido):** ative *Ajustes → Painel de diagnóstico* e registre:

| Teste | Como | Registrar |
|---|---|---|
| Latência | Escreva rabiscos contínuos por 30 s, depois anote | p50/p95 entrada→desenho e CPU/quadro |
| Câmera (opcional, latência real até o pixel) | Grave a ponta a 240 fps; conte quadros entre ponta e tinta | ms |
| Amostragem | Traço longo | Hz (o REDMI Smart Pen deve reportar acima da taxa de tela) |
| Pressão | Leve → forte | faixa de pressão reportada e espessura |
| Palma | Escrever com a mão apoiada por 2 min | marcas acidentais, "palmas rejeitadas" |
| Dedo-borracha | Modos apaga/rola/inteligente | acertos e erros de intenção |
| Botão da caneta | Pressionar o botão | o que aparece em "Botões" e em "última tecla" |
| Página pesada | Encha uma página (milhares de traços) | p95 depois de encher, tempo de reconstrução ao dar zoom |
| Recuperação | Escreva e force a parada do app (Ajustes → Apps → Forçar parada) | nenhum traço perdido |
| Rotação | Girar com a página aberta | nada perdido, histórico mantido |

Observação: a latência medida pelo app vai do evento do kernel até o fim do desenho na camada frontal. Ela
não inclui a composição e a varredura do painel; essas partes só a câmera mostra.

---

## 5. Limitações conhecidas

**Fase 2, entrega 1**
- **PDF exportado:** o conteúdo das páginas originais sai como imagem de 200 dpi, então o texto deixa de ser
  selecionável e o arquivo fica maior. O Android não tem API pública para copiar páginas de PDF preservando
  texto e vetores. A alternativa é incluir uma biblioteca de PDF (ex.: PdfBox-Android, cerca de 6 MB), a avaliar.
  O PDF original continua intacto dentro do app.
- **PDF com senha não abre:** é uma limitação do `PdfRenderer` do Android.
- **Adicionar página** reabre o documento (leva uma fração de segundo).
- **Traço que passa da borda da página:** ele pertence à página onde começou e é cortado na borda.
- O histórico de desfazer agora vale para o documento inteiro, mas não sobrevive a fechar o caderno.

**Fase 1**

- **Não compilado e não testado em aparelho.** Ver o aviso no topo.
- **Sem alternativa ao front buffer:** se `CanvasFrontBufferedRenderer` falhar, o app mostra um erro em vez
  de usar um desenho convencional. No Android 10+ isso não deve acontecer, mas não foi verificado no HyperOS.
- **Botões da REDMI Smart Pen:** não se sabe se o HyperOS entrega o botão ao app. Se ele for capturado pelo sistema
  (atalho de captura, por exemplo), nenhum app de terceiros o recebe. O painel de diagnóstico mostra o que chega.
- O lápis tem espessura constante: a pressão não altera a textura.
- No retrato, a barra completa fica rolável horizontalmente.

---

## 6. Pendências (próximas fases)

- **Fase 2 (próximas entregas):** interface nova no estilo Goodnotes, a partir de um protótipo aprovado
  antes; formas (segurar a caneta para corrigir o traço) e ferramenta de formas; seleção com laço (mover,
  redimensionar, girar, copiar/colar, mudar cor); ponteiro laser, modo apresentação e fita (para gravar
  aulas); painel de miniaturas para reordenar, duplicar e excluir páginas; modelos de papel (Cornell,
  milimetrado, música); imagens e texto; marcadores e índice do PDF; pastas e etiquetas; múltiplas abas.
  O canvas infinito saiu da prioridade.
- **Fase 3:** gravação de áudio com vínculo temporal. Cada ponto já guarda o tempo e cada traço guarda `createdAt`,
  a base para "tocar a partir deste traço". Também: transcrição, OCR manuscrito (ML Kit Digital Ink roda
  offline), busca, assistente de IA opcional (só com autorização explícita) e sincronização (o journal de `Edit` é a base para resolver conflitos).
- **Fase 4:** tiles + carregamento progressivo, testes de estresse, acessibilidade, ajuste fino no REDMI Pad 2 com
  as métricas reais.

---

## 7. Documentação para evolução

- **Nova caneta:** adicione em `PenType` e defina o `PenProfile` (peso da pressão, mínimo, pena, modo, textura).
  Depois crie um ícone em `Glyphs.kt`, um rótulo e uma faixa em `Toolbar.kt`. Os arquivos antigos continuam legíveis.
- **Novo tipo de conteúdo** (imagem, texto, forma): crie um tipo de elemento no `core` com `bounds` e indexe-o no
  `SpatialGrid`. Toda alteração deve passar por um `Edit` generalizado, para ganhar desfazer e journal de graça.
  Suba `PageCodec.VERSION` e mantenha a leitura da versão 1.
- **Regra de ouro:** nada que bloqueie pode rodar na thread principal durante um traço. E/S vai para o executor do
  `PageStore`, e trabalho pesado de desenho vai para a thread de renderização ou para uma thread própria.
