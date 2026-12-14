# Impulse Launcher no Android 9

## Nativo instalado com o ID original na central

O APK nativo `e985a15a` usou `com.havalh6.viewer`, o ID reconhecido
pelo Companion de código 94. Após a substituição da versão WebView, o
aplicativo recuperou o histórico de viagens, as áreas de trabalho e a
preferência de estimativa de autonomia pelo histórico. A central resolveu
os receptores de carroceria e de ajustes. O usuário confirmou que os
vidros responderam aos comandos pela interface. Os demais comandos
ainda precisam de confirmação física.

O pacote usa assinatura local de desenvolvimento. A mudança de assinatura
exigiu backup e reinstalação. A volta ao APK oficial também exige esse
procedimento. As medições de rotação a seguir pertencem à instalação
paralela, anterior à troca de ID.

## Central física com a versão 139fdf39

Com o carro em P, o nativo exibiu **80,0% mais quadros por segundo**
durante a rotação externa do modelo. O painel de 60 Hz deixa uma margem
teórica de 6,3 FPS acima da média do nativo. Ainda houve 241 intervalos
acima de 25 ms em 40,5 s. Vale acompanhar esses intervalos junto com a
média de FPS. Os dados não isolam o custo de CPU, GPU ou composição
de cada quadro.

| Rotação externa | Original 70ca62e2 | Nativo 139fdf39 |
|---|---:|---:|
| FPS apresentados por rodada | 30,45 · 29,01 · 29,48 · 30,41 | 55,17 · 53,87 · 53,28 · 52,53 |
| Média de FPS | 29,84 | 53,71 |
| Quadros apresentados | 1216 | 2176 |
| Duração das quatro medições (s) | 40,75 | 40,51 |
| Intervalos acima de 25 ms | 783 | 241 |
| PSS médio (MiB) | 318,62 | 114,79 |
| CPU média (%) | 162,63 | 76,86 |

Medimos as instalações 1.0.2 no Android 9, a 1920 × 720 e 160 dpi.
O WebView era o 91.0.4472.114. Cada bloco teve duas medições do nativo
seguidas de duas do original. Repetimos o bloco invertendo a direção
inicial dos gestos. Cada medição usou quatro arrastos horizontais
alternados de 410 pixels e 2,76 s na região do modelo. As duas áreas de
trabalho mantiveram seus ângulos, temas e indicadores. A comparação
abrange essas duas telas durante os gestos, com o carro estacionado.

`scripts/android9-live-perf.mjs` contou apresentações distintas da
janela em seis leituras sobrepostas do SurfaceFlinger. Somamos ao
processo do original o renderizador identificado pela associação ao
serviço WebView desse pacote em `dumpsys activity services`. Os processos
do mapa e do Companion ficaram de fora. A janela de CPU incluiu a leitura
dos contadores de processo. Um núcleo ocupado equivale a 100%.

Em uma janela com o modelo parado, o PSS foi de 306,03 MiB no original
e 113,22 MiB no nativo. Em separado, a rotação em raio X no nativo
registrou 52,87 FPS. O painel do nativo acompanhou a abertura e o
fechamento do vidro dianteiro direito pelo interruptor físico.
O Companion instalado, código 94, não declara suporte ao ID paralelo
e tem outra assinatura. O envio de comandos pelo nativo permaneceu
bloqueado. A atuação pelo aplicativo ainda precisa de validação.

## Comandos e desempenho da versão 139fdf39

### O que acontece quando o Companion demora ou muda de sessão

No Android 9 com um serviço de teste, o launcher recebeu zero leituras
no primeiro pedido, duas aos quatro segundos e 36 aos quinze segundos.
Ao mudar de sessão, o modelo parou de girar as rodas com base nos
62 km/h da conexão anterior. A troca descartou os estados antigos
dos vidros e do clima sem emitir comandos.

Alternamos os dois receptores entre habilitado e desabilitado no Android.
Em dez toques no vidro dianteiro esquerdo e no ar-condicionado, os seis
pedidos com canal disponível chegaram ao destino. Os outros quatro
ficaram bloqueados. O launcher descartou um ajuste pendente da sessão
anterior. Em outro teste, um pedido de ventilação sem resposta teve uma
única repetição após 2,002 s. Dois ajustes confirmados não se repetiram.

O primeiro ensaio de retorno falhou na verificação da leitura inicial.
A repetição com os mesmos APKs confirmou **50 de 50 retornos simulados**,
39 pelo painel e 11 pela API. A mediana do toque à entrada no receptor
foi de 17,04 ms e o P95 de 29,50 ms. Em nove percursos separados, 147
gestos produziram as 153 mensagens do WebView em ordem, com 81 combinações
de comando e valor. A mediana foi de 12,70 ms e o P95 de 321,56 ms,
incluindo a espera de 320 ms para agrupar ajustes.

Conferimos as assinaturas e os dois receptores do Companion `e2f48fba`
com o APK nativo em um emulador isolado. A central física estava fora
de alcance. Os [testes dos controles](testing.md) usam receptores
instrumentados e deixam pendente a validação dos atuadores no carro.

### Fluidez e consumo

Um par de execuções com o PHEV 34 em DEMO comparou o WebView de
`8ddc460` e a prévia nativa `76dcd458`. O emulador usou Android 9,
quatro núcleos virtuais, 1920 × 720 e 160 dpi. Em cada janela de dez
segundos, seis leituras sobrepostas do SurfaceFlinger permitiram
contar cada apresentação uma vez. Um intervalo longo excede 1,5 ciclo
nominal da tela, cerca de 25 ms. As setas vão do WebView ao nativo.

| Movimento | FPS exibidos | Intervalos longos | Maior intervalo (ms) |
|---|---:|---:|---:|
| Órbita | 54,48 → 55,10 | 56 → 48 | 33,33 → 33,33 |
| Condução | 54,68 → 55,60 | 52 → 45 | 33,33 → 33,33 |
| Raio X | 54,38 → 55,10 | 57 → 49 | 33,33 → 33,33 |

A frequência final do compositor passou de 55,81 para 57,19 Hz.
Essa variação excede a diferença de FPS nos três movimentos. Ainda
não é possível atribuir o ganho de FPS à migração. Em condução,
o nativo usou **61,5% menos memória e 43,2% menos CPU**. O PSS inclui
a parcela de memória compartilhada e o processo de renderização do
WebView. Um núcleo ocupado equivale a 100% de CPU.

| Cenário | PSS (MiB) | CPU (%) | Prazos perdidos |
|---|---:|---:|---:|
| Repouso | 347,89 → 131,99 | 18,41 → 1,54 | 4 → 1 |
| Órbita | 348,39 → 135,74 | 80,04 → 45,54 | 0 → 0 |
| Condução | 351,96 → 135,51 | 84,37 → 47,90 | 0 → 0 |
| Raio X | 352,40 → 158,70 | 81,48 → 50,95 | 0 → 0 |
| Potência | 359,62 → 167,75 | 47,72 → 18,51 | 67 → 1 |
| Painéis | 364,72 → 165,96 | 34,18 → 9,67 | 17 → 8 |
| Troca de área | 403,52 → 172,27 | 63,28 → 20,47 | 35 → 1 |

A mediana até o segundo quadro caiu de 39,85 para 32,20 ms nos
dez comandos dos painéis e de 49,75 para 33,65 ms nas quatro
trocas de área. A foto salva apareceu em **119 ms**. A preparação do
modelo levou 3545 ms no WebView e 271 ms no nativo, uma relação de
13,08× entre a primeira detecção pelo WebView e o evento do renderizador
nativo. O nativo enviou o primeiro quadro em 291 ms. O 3D assumiu a
posição da foto em **1285 ms**.

Os 64 cenários Android passaram na primeira execução. A primeira captura
de horários dos gestos 3D ficou incompleta com vários emuladores. Com
os mesmos APKs, repetimos a captura. Nos quatro modelos, os extremos de
48 trajetórias coincidiram com os da referência do WebView. O segundo
arrasto levou em média 973 ms até 99% da rotação no nativo e 910 ms
no WebView. Em 64 imagens comparadas à versão nativa anterior, no
máximo seis pixels por imagem diferiram mais de 12 níveis em algum
canal de 8 bits. Os 251 recursos permanecem idênticos, incluindo 32 GLB.

### Custo de atualizar a rotação das rodas

Em oito janelas de condução de dez segundos, alternamos a versão
nativa anterior (A) com atualizações individuais dos quatro pivôs
(B) na ordem ABBABAAB. A mediana de CPU por quadro gerado subiu de
8,73 para 9,15 ms e a de envio de 0,286 para 0,302 ms. O compositor
variou de 50,64 para 47,10 Hz entre os grupos. O APK mantém a
atualização conjunta das rodas.

## Comandos e desempenho da versão 09078d4d

### O que mudou na tela

Em condução, o consumo de memória caiu **61,0%** e o de CPU caiu
**44,6%**. O WebView usou 2,57 vezes a memória do nativo. A taxa de
quadros exibidos ficou próxima nas duas versões. A diferença no relógio
do compositor foi maior que a diferença de FPS nos três movimentos.

| Movimento | WebView (FPS) | Nativo (FPS) | Diferença (FPS) |
|---|---:|---:|---:|
| Órbita | 54,78 | 55,48 | +0,70 |
| Condução | 55,72 | 55,89 | +0,17 |
| Raio X | 55,33 | 55,70 | +0,37 |

Um par de execuções com o PHEV 34 em DEMO no Android 9 comparou
o WebView de `8ddc460` com a prévia instrumentada `c9fe0e7b`.
Usamos um emulador com quatro núcleos virtuais, 1920 × 720 e 160 dpi.
Cada cenário durou dez segundos. Nos três movimentos contamos uma
vez cada apresentação da janela em seis leituras sobrepostas do
SurfaceFlinger. A frequência final do compositor foi de 56,72 Hz
no WebView e 57,57 Hz no nativo. Uma única comparação com essa
variação não permite atribuir o pequeno ganho de FPS à migração.

As setas indicam a passagem do WebView para o nativo. O PSS inclui a
parcela de memória compartilhada e, no WebView, o processo de renderização.
Um núcleo ocupado corresponde a 100% de CPU.

| Cenário | PSS (MiB) | Redução do PSS | CPU (%) | Prazos perdidos |
|---|---:|---:|---:|---:|
| Repouso | 338,10 → 138,28 | 59,1% | 19,86 → 1,84 | 3 → 2 |
| Órbita | 341,45 → 136,58 | 60,0% | 81,02 → 46,22 | 0 → 0 |
| Condução | 349,64 → 136,22 | 61,0% | 83,99 → 46,54 | 1 → 0 |
| Raio X | 353,06 → 158,31 | 55,2% | 82,36 → 50,91 | 0 → 0 |
| Potência | 356,05 → 167,70 | 52,9% | 49,05 → 17,37 | 55 → 1 |
| Painéis | 362,05 → 165,84 | 54,2% | 37,64 → 9,59 | 12 → 2 |
| Troca de área | 395,32 → 172,34 | 56,4% | 67,29 → 22,41 | 33 → 1 |

A mediana até o segundo quadro após o comando caiu de 38,85 para
34,90 ms em dez ações dos painéis e de 44,35 para 36,25 ms nas
quatro trocas de área. Esse tempo exclui a conclusão da animação.

### Da foto ao 3D

A foto salva apareceu em **131 ms**. A preparação do modelo levou
3443 ms no WebView e 253 ms no nativo, uma relação de **13,61×**
nessa etapa. O WebView verifica a disponibilidade a cada quadro.
O nativo registra o evento no renderizador. O primeiro quadro foi
enviado em 266 ms e a cena assumiu a tela na posição salva em
**1261 ms**. A introdução do original inclui uma animação.

Em três aberturas de uma compilação separada, marcadores de conclusão
do driver gráfico indicaram 1096, 968 e 948 ms entre a conclusão do
envio dos recursos e a do primeiro desenho. A espera inclui trabalho
assíncrono e o intervalo entre consultas. Esses marcadores ficaram
fora do APK distribuído.

### Comandos e animações

O serviço simulado confirmou as **50 leituras de retorno** dos 39
envios pelo painel e das 11 chamadas diretas. Do toque à entrada no
receptor, a mediana do painel foi de 17,85 ms e o P95 de 35,09 ms.
Em nove percursos separados, 147 gestos produziram as 153 mensagens
previstas pelo WebView na mesma ordem. A mediana foi de 9,63 ms
e o P95 de 322,69 ms, incluindo os ajustes agrupados por 320 ms.
Os [testes dos controles](testing.md) também cobrem inversões durante
um toque e a diferença entre uma leitura repetida e a falta de resposta.

Dos 64 cenários Android, 61 passaram de primeira. Com quatro emuladores
ativos, `openingmotion`, `gthatch` e `motionpath` falharam. Os três
passaram na repetição com os mesmos APKs e critérios. Nos quatro modelos,
os pontos de início e fim de 48 trajetórias coincidiram com os da
referência do WebView. Em 64 imagens, a comparação com a versão nativa
anterior encontrou no máximo sete pixels por imagem com diferença
superior a 12 níveis em algum canal de 8 bits. Os 251 recursos,
incluindo 32 modelos GLB, são idênticos.

Verificamos os APKs assinados e os dois receptores do Companion
`e2f48fba` em um emulador isolado. As mensagens e respostas usaram
receptores instrumentados. A central física estava inacessível.
Ainda falta validar a instalação, a atuação e o desempenho no carro.

### Experimento com a alça de largura

Testamos uma camada gráfica temporária na alça de ajuste durante a
entrada do painel. Alternamos a versão anterior (A) e o experimento
(B) em oito janelas de dez segundos. Começando por Clima, na ordem
ABBA, os quadros acima de 16,67 ms caíram de 108 para 53 e os prazos
perdidos de 21 para 13. Começando por Autonomia, na ordem BAAB,
os quadros acima do limite subiram de 64 para 80 e os prazos perdidos
de 13 para 20. A melhora não se repetiu. Mantivemos a animação original.

## Comandos e desempenho da versão f9b1fcae

### Retorno dos comandos no Android 9

O emulador confirmou **50 de 50 retornos simulados**. O painel enviou
39 mensagens em 37 gestos, incluindo as duas ações conjuntas de teto e
cortina. As outras 11 mensagens vieram da API. O receptor registrou
cada pedido e o serviço de teste publicou o novo estado. Conferimos o
valor lido pelo launcher e os 20 estados dos quatro botões de vidro,
incluindo a indicação de movimento com o controle desabilitado.

A mediana do toque até o receptor foi de 13,76 ms no painel e o P95
foi de 21,76 ms. O relógio para na entrada do receptor. A espera pelo
retorno simulado fica fora desse intervalo. Nos nove percursos de
comparação com o WebView, 147 gestos produziram as 153 mensagens
esperadas na mesma ordem. A mediana foi de 13,06 ms e o P95 de 323,74 ms.
Há ajustes agrupados com atraso de 320 ms.

Uma mudança de posição com o clique na fila podia disparar um comando
no vidro dianteiro esquerdo. O botão Ventilar também podia enviar
25% antes do próximo redesenho. Com a leitura atualizada, nenhum dos 16
gestos em que o destino mudou chegou ao receptor. Os quatro toques
estáveis chegaram. O [teste offline](testing.md) compara os envios,
as leituras e as respostas da interface.

Os testes de comando usaram um launcher instrumentado e uma cópia dos
receptores do Companion com serviço simulado. Verificamos separadamente
a instalação dos APKs assinados do launcher e do Companion `e2f48fba`
em um emulador. A identidade da instalação na central e a atuação
física dos comandos seguem sem verificação.

### Um par de execuções com o PHEV 34

A referência é o WebView de `8ddc460`. A prévia nativa `c226283d`
usa os mesmos 251 recursos e 32 GLBs do launcher assinado.
As duas versões rodaram em DEMO no mesmo emulador Android 9, com
quatro núcleos virtuais, 1920 × 720 e 160 dpi. Os demais emuladores
estavam desligados. Cada cenário durou dez segundos.

O modelo ficou preparado em **3734 → 250 ms**,
uma relação de 14,94× nessa etapa. O WebView verifica a
disponibilidade por quadro e o nativo registra o evento no renderizador.
Na retomada após encerrar o processo, o nativo desenhou a foto salva em
129 ms e confirmou a cena 3D na posição anterior em
1264 ms. O tempo até o fim da introdução original inclui a animação.

Cada seta vai do WebView para o nativo. O PSS inclui a parcela de
memória compartilhada de cada processo. O WebView inclui o processo de
renderização. Em condução, o original usou 2,60 vezes
o PSS do nativo. A CPU equivale a 100% por núcleo.

| Cenário | PSS (MiB) | Redução do PSS | CPU (%) | Prazos perdidos |
|---|---:|---:|---:|---:|
| Repouso | 346,40 → 137,63 | 60,3% | 20,30 → 1,65 | 0 → 1 |
| Órbita | 349,43 → 136,32 | 61,0% | 86,36 → 44,90 | 0 → 0 |
| Condução | 353,05 → 135,95 | 61,5% | 86,28 → 44,53 | 0 → 0 |
| Raio X | 356,45 → 158,77 | 55,5% | 85,87 → 49,01 | 0 → 0 |
| Potência | 373,15 → 167,53 | 55,1% | 47,80 → 17,33 | 19 → 0 |
| Painéis | 361,91 → 165,97 | 54,1% | 35,32 → 9,55 | 8 → 5 |
| Trocas de área | 410,47 → 172,54 | 58,0% | 67,68 → 22,28 | 15 → 1 |

Os [FPS da janela completa](testing.md) usam seis históricos sobrepostos
da mesma camada de atividade no SurfaceFlinger. Cada instante de
apresentação conta uma vez. A frequência do compositor variou entre
as execuções. Um par de medições não estabelece uma tendência.

| Movimento | FPS exibidos | FPS gerados | Compositor no fim (Hz) |
|---|---:|---:|---:|
| Órbita | 57,17 → 57,30 | 58,49 → 58,60 | 58,49 → 58,63 |
| Condução | 57,37 → 57,50 | 58,50 → 58,60 | 58,49 → 58,63 |
| Raio X | 57,33 → 57,80 | 58,50 → 58,60 | 58,49 → 58,63 |

### Prioridade da renderização

Aumentamos a prioridade da thread de renderização em uma compilação
isolada. A configuração atual rodou primeiro e por último. A experimental
ocupou as duas rodadas intermediárias. Não houve prazos perdidos nas 12
janelas. As médias de FPS subiram de 1,45 a 1,84 e a média da frequência
final do compositor também subiu cerca de 1,5 Hz. O teste não isolou o
efeito da prioridade. O APK manteve a configuração atual.

| Movimento | FPS atuais | FPS experimentais | CPU por quadro atual (ms) | CPU por quadro experimental (ms) |
|---|---:|---:|---:|---:|
| Órbita | 54,00 | 55,70 | 8,82 | 8,22 |
| Condução | 54,59 | 56,05 | 8,58 | 8,13 |
| Raio X | 54,10 | 55,94 | 9,01 | 8,79 |

## WebView e nativo na versão 246b33a8

O modelo ficou preparado em **269 ms** no nativo e **3285 ms** no WebView
nas medianas de três pares alternados. A razão de **12,21×** vale
para essa etapa. O WebView verifica a disponibilidade por quadro e o nativo
registra o evento no renderizador. Após reiniciar o processo, a foto
apareceu em 171 ms e o 3D restaurado em 1269 ms. A abertura original, que
inclui a introdução, terminou em 21490 ms.

Usamos o PHEV 34 em DEMO no mesmo emulador Android 9, a 1920 × 720 e
160 dpi, com quatro núcleos virtuais e os demais emuladores desligados.
Os 39 arquivos web do APK de referência coincidiram com `8ddc460`.
A prévia instrumentada `ffa8e743` e o launcher `246b33a8`
compartilham os 251 arquivos de recursos, incluindo os 32 GLBs.

Em condução, o original usou **2,54 vezes** a memória
PSS do nativo. A CPU caiu **45,3%**. Cada seta vai do
WebView para o nativo. As taxas e as leituras de memória são medianas,
e os prazos perdidos são totais. Cada cenário durou dez segundos por
versão em cada par.

| Cenário | PSS (MiB) | Redução | CPU (%) | Prazos perdidos |
|---|---:|---:|---:|---:|
| Repouso | 342,73 → 140,23 | 59,1% | 19,45 → 1,57 | 9 → 4 |
| Órbita | 345,36 → 138,28 | 60,0% | 83,91 → 44,82 | 0 → 0 |
| Condução | 350,75 → 137,95 | 60,7% | 84,73 → 46,37 | 9 → 0 |
| Raio X | 352,95 → 159,51 | 54,8% | 82,52 → 51,50 | 19 → 0 |
| Potência | 360,39 → 168,89 | 53,1% | 49,10 → 16,26 | 82 → 1 |
| Painéis | 366,81 → 167,22 | 54,4% | 35,55 → 10,57 | 28 → 20 |
| Trocas de área | 397,46 → 173,82 | 56,3% | 67,22 → 22,43 | 59 → 39 |

Medimos a memória proporcional no fim da janela. A CPU equivale a 100%
por núcleo. O WebView inclui o app e o processo de renderização.
A coluna de FPS exibidos usa os últimos 1,5 a 2 segundos do histórico
da janela no SurfaceFlinger. A frequência do compositor variou entre
as execuções. Os FPS gerados medem a cena 3D em dez segundos.

| Movimento | FPS exibidos | Diferença | DispSync final (Hz) | FPS gerados |
|---|---:|---:|---:|---:|
| Órbita | 54,96 → 54,92 | -0,04 | 57,91 → 56,42 | 57,90 → 56,40 |
| Condução | 55,93 → 54,96 | -0,97 | 57,91 → 56,42 | 57,98 → 56,49 |
| Raio X | 55,90 → 53,90 | -2,00 | 57,91 → 56,42 | 57,89 → 55,60 |

A mediana até a segunda chamada de animação foi de
37,75 → 32,15 ms nas 30 ações de painel por versão e de
45,50 → 34,75 ms nas 12 trocas de área. A coleta adicional de
tempos da janela no nativo pode afetar as medições. Esses tempos não
medem a duração completa das animações.

### Comandos e movimento

Os 64 cenários passaram na primeira execução. Nos
[nove percursos](#comandos-da-interface-no-android-9), 147 gestos
produziram as mesmas 153 mensagens do original. O receptor de teste
registrou os pedidos após 9,87 ms na mediana e 322,08 ms no P95.
Os ajustes agrupados aguardam 320 ms. Os 11 comandos exclusivos da
API também chegaram ao receptor.

Com o serviço simulado, os dois IDs do launcher entregaram as 50
rotas ao Companion. Em quatro das seis falhas simuladas por ID, o
serviço anterior indicava sucesso apesar de uma exceção. Com a correção
as seis retornaram falha. A consulta de estado entregou as 34 leituras
esperadas em cada cliente quando o serviço ficou disponível.
O launcher e o Companion `e2f48fba` passaram na verificação de identidade
no emulador. A assinatura instalada e a resposta física da central
continuam sem verificação.

As 48 animações de abertura e fechamento dos quatro modelos chegaram às
posições esperadas. Nas 64 capturas comparadas com a prévia anterior,
a maior diferença por imagem foi de 117 pixels em 1.382.400.
Em até 3 pixels por imagem a variação excedeu 12 níveis em algum
canal de cor na escala de 0 a 255.

### FPS em dez segundos de movimento contínuo

Comparamos a prévia atual com uma cópia experimental que reutilizou
cálculos da câmera e das setas de energia e reduziu chamadas ao mover as
rodas. Os 251 recursos eram idênticos. A versão atual rodou primeiro e
por último, com a experimental nas duas rodadas do meio. A terceira
precisou ser repetida por falta de histórico recente de apresentação
na órbita. Cada valor é a média de duas janelas de dez segundos.

| Movimento | FPS atuais | FPS experimentais | CPU por quadro atual (ms) | CPU por quadro experimental (ms) |
|---|---:|---:|---:|---:|
| Órbita | 52,80 | 50,30 | 8,40 | 8,40 |
| Condução | 52,63 | 49,85 | 8,49 | 8,77 |
| Raio X | 52,44 | 50,04 | 9,52 | 9,43 |

Usamos seis históricos sobrepostos por janela e contamos cada horário
de apresentação uma vez. A frequência final do compositor foi de
51,64 e 55,31 Hz na atual, contra 50,73 e 49,77 Hz na experimental.
As duas versões tiveram zero prazos perdidos segundo o Android.
O teste não isolou um ganho em FPS. Em condução, o PSS passou de
135,44 para 138,06 MiB. As mudanças experimentais ficaram fora do APK.

## Comandos da versão fac77256

No Android 9 a 1920 × 720 e 160 dpi, os [nove percursos](#comandos-da-interface-no-android-9)
geraram a mesma sequência de 153 mensagens do WebView de `8ddc460`.
Foram 147 gestos nos 39 controles, com 81 combinações de comando e valor.
Chegaram também os 11 pedidos exclusivos da API. O receptor de teste
não recebeu nenhum dos sete toques bloqueados ou cinco pedidos inválidos.

| Tempo das 153 mensagens | Mediana | P95 | Máximo |
|---|---:|---:|---:|
| Do fim do gesto ao registro | 9,31 ms | 322,60 ms | 324,57 ms |
| Do envio ao registro | 1,28 ms | 3,83 ms | 6,23 ms |

Os nove tempos acima de 250 ms correspondem a ajustes com espera
de 320 ms para agrupar toques. Outros testes rodavam em paralelo.
A carga variou entre versões, o que limita a comparação das latências.

Mudamos a leitura dos vidros, teto, cortina e porta-malas durante o toque
e depois da soltura, antes do clique. O app cancelou as 16 ações que
tinham perdido o sentido original. Com a leitura estável, cada botão
de vidro enviou uma única mensagem. O clique pela API de acessibilidade
gerou oito entregas. Também conferimos a ordem dos ajustes pendentes,
o reenvio após 2,001 s sem confirmação e o descarte de um pedido
ao perder o receptor. O verificador rejeitou 22 relatórios alterados.

Os 164 pedidos do app chegaram aos métodos esperados no serviço
simulado do Companion. O teste incluiu ainda 256 combinações de estados
dos vidros e 101 posições de cada controle de teto e cortina.
No emulador, os APKs assinados `fac77256` e `b2166653` passaram na
verificação de identidade e de receptores. O modelo abriu em DEMO.
A [compatibilidade com o Companion da central](../architecture/android-shell.md#side-by-side-install-on-a-head-unit)
e a execução física dos comandos continuam sem confirmação.

### Movimento dos quatro modelos

As 48 animações de abertura e fechamento começaram e terminaram nas
mesmas posições da referência WebView. Em média, os vidros levaram
3.296,07 ms para abrir e 3.290,10 ms para fechar no nativo, frente a
3.292,06 e 3.293,44 ms no WebView gravado em outra execução.

A câmera preserva o passo de amortecimento quando o renderizador
recusa um quadro. Até 99% da trajetória, o maior desvio angular entre
quadros de mesmo índice foi de 0,000020°. Os tempos ainda variaram.
O segundo arrasto chegou a 99% em 1.002,50 ms no nativo e 910,48 ms
no WebView.

Comparamos 64 capturas com a prévia nativa anterior. A maior diferença
por imagem foi de 115 pixels em 1.382.400. Em até três pixels por imagem,
a diferença superou 12 níveis em algum canal de cor na escala de 0 a 255.

Na suíte do Android, 63 dos 64 cenários passaram de primeira.
O seletor de app padrão passou em uma repetição isolada com os
mesmos APKs e critérios. Uma tentativa anterior do grupo de 15
cenários foi interrompida pelo encerramento do emulador. Repetimos
o grupo inteiro.

### Retomada e animações da prévia f9a7bcda

Comparamos essa prévia com `f4982f2d` em quatro pares
alternados no mesmo emulador, com os demais desligados. Em cada rodada
retomamos o PHEV 34 com a foto da última posição, abrimos e fechamos cinco
painéis e medimos o diagrama Híbrido 4×4 ativo. Os painéis e o diagrama
tiveram janelas separadas de dez segundos. Os tempos, as taxas e o uso
de recursos são médias. Os prazos perdidos são totais.

| Métrica | Anterior | Atual |
|---|---:|---:|
| Foto da última posição | 148,00 ms | 165,25 ms |
| Modelo preparado | 252,75 ms | 265,25 ms |
| 3D ao vivo | 1242,25 ms | 1267,75 ms |
| CPU nos painéis | 10,13% | 10,67% |
| Memória PSS nos painéis | 146,22 MiB | 145,03 MiB |
| Primeiro quadro na abertura do painel | 37,23 ms | 40,77 ms |
| Prazos perdidos nos painéis | 32 / 735 | 43 / 724 |
| Quadros acima do orçamento da janela nos painéis | 166 / 735 | 116 / 724 |
| Diagrama híbrido ativo | 26,59 FPS | 30,37 FPS |
| CPU com o diagrama ativo | 13,85% | 14,96% |
| CPU por quadro da janela com o diagrama | 5,18 ms | 4,86 ms |
| Prazos perdidos com o diagrama | 6 / 1070 | 11 / 1232 |

Entre o desenho da foto e a retomada do 3D passaram em média
1.094,25 ms na prévia anterior e 1.102,50 ms na atual. Nesse intervalo,
a confirmação do quadro após a última atualização da textura levou
em média 0,64 e 0,69 ms, respectivamente.

Com a meta de 30 FPS, o diagrama apresentou 14,2% mais quadros
por segundo. O uso de CPU subiu 1,12 ponto percentual. O custo por
quadro caiu 6,2%, calculado pelo tempo de CPU do processo dividido
pelo número de quadros da janela. A coleta usou seis históricos de
apresentação sobrepostos em cada rodada de dez segundos. Contamos
cada quadro uma vez. As duas versões tiveram 372 intervalos maiores
que 2,5 períodos de tela. A medição se limita ao emulador.

## Comandos da versão b37ddea2

No emulador Android 9 a 1920 × 720 e 160 dpi, o launcher nativo enviou
as mesmas 153 mensagens que os manipuladores originais de `8ddc460` em
147 gestos aceitos. Os [nove percursos](#comandos-da-interface-no-android-9)
cobriram 81 pares de comando e valor para os 39 controles. O registrador
recebeu ainda os 11 pedidos exclusivos da API. Sete toques bloqueados e
cinco pedidos inválidos ficaram sem entrega.

| Tempo das 153 mensagens | Mediana | P95 | Máximo |
|---|---:|---:|---:|
| Do fim do gesto ao registro | 18,64 ms | 323,47 ms | 336,46 ms |
| Do envio ao registro | 3,39 ms | 54,88 ms | 239,76 ms |

Outros testes rodavam em paralelo. Dos 11 pedidos acima de 250 ms,
nove ajustavam temperatura ou ventilação com a espera de 320 ms para
agrupar toques. Em Ajustes, abrir o teto e a cortina levou 319,56 e
335,62 ms. Mantivemos os dois tempos na tabela. Repetimos o percurso
em quatro rodadas alternadas, com cinco mensagens por rodada. Na versão
anterior a mediana foi de 31,75 ms e o máximo de 47,01 ms. Na atual
foram 19,21 e 44,30 ms. A amostra é pequena e os dois atrasos iniciais
continuam sem causa confirmada.

O console cancelou oito toques quando a leitura do vidro mudou o sentido
da ação durante o gesto ou após a soltura, antes do clique. Com estados
estáveis, cada um dos quatro botões entregou uma mensagem. O clique via
API de acessibilidade entregou os oito pedidos esperados de abertura e
fechamento. O teste não incluiu leitor de tela.

Ao desligar e religar os receptores, conferimos seis entregas, quatro
bloqueios e o descarte de um ajuste pendente. Em outro teste, a ausência
de confirmação do ventilador produziu uma repetição após 1,989 s.
Dois pedidos confirmados e um cancelado ficaram sem repetição.
O [verificador dos comandos](testing.md) rejeitou 20 cópias alteradas
do relatório, incluindo troca de canais e reenvio ao reconectar.

Os métodos do Companion corresponderam aos 164 pedidos no serviço
simulado. Conferimos também sete ações para cada uma das 256 combinações
de estados dos vidros e 101 níveis para cada controle de teto e cortina.
O Android confirmou os arquivos instalados `b37ddea2` e `b2166653` e os
dois receptores ativos. O teste com os APKs assinados abriu o modelo em
DEMO. A [compatibilidade com o Companion da central](../architecture/android-shell.md#side-by-side-install-on-a-head-unit)
e a resposta física continuam sem verificação.

### Movimento dos quatro modelos

As 48 animações de abertura e fechamento começaram e terminaram nas
posições esperadas. Na média, os vidros abriram em 3.293,41 ms no nativo
e 3.292,06 ms no WebView. O fechamento levou 3.297,73 e 3.293,44 ms.
A referência do WebView foi gravada em outra execução.

Até 99% do movimento, o maior desvio angular entre quadros de mesmo
índice foi de 1,924° no arrasto do GT. Repetimos os dois arrastos nos
quatro modelos com horários de apresentação. Nessa repetição, o desvio
máximo foi de 0,000020° e a camada de exibição apresentou de 51,86 a
55,64 quadros por segundo. Os tempos diferiram entre as execuções.
A primeira coleta não identifica a causa do desvio.

Nas 64 capturas comparadas com a prévia nativa anterior, a maior
diferença por imagem foi de 80 pixels em 1.382.400. No máximo três
pixels por imagem variaram mais de 12 níveis em algum canal de cor
na escala de 0 a 255.

### Retomada e animações da prévia f4982f2d

Com os emuladores em paralelo, 59 dos 64 cenários passaram na primeira
execução. O raio X, a inversão de um gesto de troca de área, a transição
da climatização, a vista superior do GT e o rastro das luzes passaram
em uma repetição isolada com os mesmos APKs e critérios.

Comparamos essa prévia com `3affc710` em quatro pares
alternados no mesmo emulador, com os demais desligados. Em cada rodada
retomamos o PHEV 34 com a foto da última posição, abrimos e fechamos cinco
painéis e medimos o diagrama Híbrido 4×4 ativo. Os painéis e o diagrama
tiveram janelas separadas de dez segundos. Os tempos, as taxas e o uso
de recursos são médias. Os prazos perdidos são totais.

| Métrica | Anterior | Atual |
|---|---:|---:|
| Foto da última posição | 229,00 ms | 243,00 ms |
| Modelo preparado | 547,25 ms | 523,50 ms |
| 3D ao vivo | 2.032,50 ms | 2.072,00 ms |
| CPU nos painéis | 12,31% | 11,91% |
| Memória PSS nos painéis | 144,85 MiB | 144,79 MiB |
| Primeiro quadro na abertura do painel | 33,02 ms | 33,95 ms |
| Prazos perdidos nos painéis | 58 / 725 | 64 / 713 |
| Quadros acima do orçamento da janela nos painéis | 210 / 725 | 162 / 713 |
| Diagrama híbrido ativo | 29,82 FPS | 26,79 FPS |
| CPU com o diagrama ativo | 11,85% | 9,10% |
| CPU por quadro da janela com o diagrama | 3,93 ms | 3,31 ms |
| Prazos perdidos com o diagrama | 32 / 1.187 | 32 / 1.102 |

Depois da última atualização da textura, a confirmação do quadro
restaurado levou em média 0,92 ms na prévia anterior e
1,84 ms na atual. Esse intervalo faz parte do tempo até o 3D
ao vivo.

O diagrama recalcula a carga dos módulos quando o nível da bateria muda
e usa o mesmo gradiente nas duas células de cada fileira.
A taxa de apresentação caiu 10,2% e o uso médio de CPU do processo
caiu 2,74 pontos percentuais. O alvo do diagrama é 30 FPS. O histórico
de apresentação do Android cobriu os últimos 1,93 a 1,98 s por rodada.
O custo de CPU por quadro divide o tempo de CPU do processo pelo número de
quadros da janela nos dez segundos. A medição se limita ao emulador.

O 3D voltou 39,50 ms mais tarde e o primeiro quadro de abertura levou
0,93 ms a mais. O Android registrou seis prazos perdidos a mais nos
painéis. A medição de duração da janela registrou 48 quadros a menos
acima de 16,67 ms. São contadores diferentes.

No diagrama, uma das quatro rodadas anteriores registrou 20,70% de
CPU e 34,36 FPS. Mantivemos todas as rodadas. As medianas de uso de
CPU ficaram em 8,98% na anterior e 8,88% na atual. As medianas de
apresentação foram 28,85 e 26,80 FPS. A variação entre rodadas e o
número de amostras limitam a interpretação da diferença.

## Comandos da versão f0f5750f

No Android 9 a 1920 × 720 e 160 dpi, os [nove percursos](#comandos-da-interface-no-android-9)
da interface nativa produziram 153 mensagens em 147 gestos aceitos.
Executamos em memória os manipuladores originais de `8ddc460` e
conferimos a ordem e o valor das mensagens, incluindo os seis gestos
que geram dois pedidos. Os 81 pares distintos cobrem os 39 comandos
da interface. O registrador recebeu ainda os 11 comandos exclusivos da
API. Os sete toques bloqueados e os cinco pedidos inválidos não enviaram
mensagens. O [teste de contrato](testing.md) permite repetir a comparação
a partir do relatório JSON.

| Tempo das 153 mensagens | Mediana | P95 | Máximo |
|---|---:|---:|---:|
| Do fim do gesto ao registro | 12,55 ms | 322,51 ms | 331,18 ms |
| Do envio ao registro | 1,99 ms | 11,51 ms | 31,89 ms |

Havia outros testes em execução. Os nove casos acima de 250 ms eram
ajustes de temperatura e ventilação com espera de 320 ms para agrupar
toques. Os tempos terminam no registrador dos receptores de teste.

Em uma rodada separada, o receptor de teste recebeu o mesmo ajuste de
ventilação após 1,991 s e o pedido expirou sem uma terceira entrega. Outros
dois ajustes tiveram confirmação simulada e um perdeu a sessão. Nenhum
dos três se repetiu. Com o app aberto, alternamos a disponibilidade dos
dois receptores e conferimos seis entregas permitidas, quatro bloqueios
e o descarte de um ajuste pendente. Ao restabelecer a conexão, o app
manteve os bloqueios anteriores sem reenviar os pedidos.

Em memória, os métodos de comando do Companion produziram as ações
esperadas para as 164 mensagens da interface e da API. Verificamos
sete ações em cada uma das 256 combinações de estados dos quatro
vidros e todos os níveis de teto e cortina, de 0 a 100. O teste usa
um serviço simulado. No emulador, os APKs assinados `f0f5750f` e
`b2166653` corresponderam às versões instaladas, com os dois
receptores habilitados. O modelo abriu em DEMO. A compatibilidade
da central e o retorno físico do veículo continuam sem verificação.

### Retomada e animações da prévia 3affc710

Os 64 cenários Android passaram com a prévia `3affc710`. Na primeira
execução, o raio X não terminou a transição em cinco segundos e a câmera
mudou de posição durante a geração das miniaturas. Ambos passaram quando
repetidos isoladamente, com os mesmos APKs e critérios.

Comparamos essa prévia com `806dc69a` em quatro pares
alternados no mesmo emulador, com os demais desligados. Em cada rodada
retomamos o PHEV 34 com a foto da última posição, abrimos e fechamos cinco
painéis e medimos o diagrama Híbrido 4×4 ativo. Os painéis e o diagrama
tiveram janelas separadas de dez segundos. Os tempos, as taxas e o uso
de recursos são médias. Os prazos perdidos são totais.

| Métrica | Anterior | Atual |
|---|---:|---:|
| Foto da última posição | 227,75 ms | 241,25 ms |
| Modelo preparado | 517,75 ms | 483,75 ms |
| 3D ao vivo | 2.040,00 ms | 1.969,25 ms |
| CPU nos painéis | 11,96% | 10,73% |
| Memória PSS nos painéis | 145,64 MiB | 147,29 MiB |
| Primeiro quadro na abertura do painel | 30,94 ms | 33,49 ms |
| Prazos perdidos nos painéis | 55 / 738 | 55 / 665 |
| Diagrama híbrido ativo | 27,76 FPS | 26,93 FPS |
| CPU com o diagrama ativo | 9,00% | 9,60% |
| CPU por quadro da janela com o diagrama | 3,21 ms | 3,49 ms |
| Prazos perdidos com o diagrama | 29 / 1.122 | 51 / 1.100 |

Depois da última atualização da textura, a confirmação do quadro
restaurado levou em média 15,06 ms na prévia anterior e
2,65 ms na atual. Esse intervalo faz parte do tempo até o 3D
ao vivo.

O diagrama passou a reutilizar as cores dos pontos luminosos em cada quadro.
A taxa de apresentação caiu 3,0% e o uso de CPU do processo subiu
0,59 ponto percentual. O alvo do diagrama é 30 FPS. O histórico
de apresentação do Android cobriu os últimos 1,93 a 1,97 s por rodada.
O custo de CPU por quadro divide o tempo de CPU do processo pelo número de
quadros da janela nos dez segundos. A medição se limita ao emulador.

O 3D ao vivo apareceu em média 70,75 ms antes e a foto apareceu
13,50 ms depois. O diagrama perdeu mais prazos. A última das quatro
rodadas da prévia atual concentrou 27 das 51 ocorrências. Todas as
rodadas entraram nas médias.

A prévia nativa e a referência gravada do WebView atingiram as mesmas
posições iniciais e finais nas 48 animações de abertura e fechamento
dos quatro modelos. Para atingir 99% da abertura do vidro, as médias
foram 3.298,4 ms no nativo e 3.292,1 ms no WebView. Na rotação e na
inclinação da câmera, a diferença de ângulo entre quadros de mesmo índice
ficou em até 0,00002° até 99% do gesto. O segundo arrasto demorou em
média 983,97 ms no nativo e 910,48 ms no WebView. As capturas foram feitas
em momentos diferentes. Esses tempos medem a animação do modelo.

## Comandos da versão b4380a6b

No Android 9 simulado, repetimos os [nove percursos](#comandos-da-interface-no-android-9)
em uma cópia instrumentada. As funções de envio do WebView original
`8ddc460` rodaram em memória com escolhas equivalentes. Os 147 gestos
no nativo produziram as mesmas 153 mensagens, na ordem de cada
percurso. Os 81 pares distintos de comando e valor cobriram 39 rotas
da interface. O registrador recebeu também os 11 comandos exclusivos
da API. Cinco pedidos inválidos e sete toques em controles de vidro
bloqueados não produziram mensagens.

| Tempo das 153 mensagens | Mediana | P95 | Máximo |
|---|---:|---:|---:|
| Do fim do gesto ao registro | 13,13 ms | 322,46 ms | 326,61 ms |
| Do envio ao registro | 1,68 ms | 4,95 ms | 115,36 ms |

Os nove tempos acima de 250 ms correspondem à espera de 320 ms para
agrupar mudanças de ventilação e temperatura. A medição inclui carga de
outros emuladores e termina no registrador do Companion de teste.

Com o app aberto, mudamos os receptores disponíveis de ambos para
somente carroceria, nenhum, somente ajustes e ambos de novo. Tocamos no
vidro dianteiro esquerdo e no A/C em cada etapa. Chegaram os seis pedidos
permitidos. Os quatro bloqueados continuaram ausentes depois da reconexão.
Em separado, uma notificação simulada de mudança do receptor cancelou
uma alteração de ventilação pendente. Quatro partidas com combinações
fixas de receptores também preservaram a separação dos canais.

Em um emulador a 1920 × 720 e 160 dpi, conferimos os APKs assinados
`b4380a6b` e `b2166653` instalados, a compatibilidade das assinaturas e os
dois receptores habilitados. A abertura pelo ícone próprio carregou o carro
em DEMO. Resta conferir o Companion instalado na central e a execução
dos pedidos com retorno do veículo real.

### Retomada, painéis e fluxo de energia

Os 64 cenários Android passaram na primeira execução com a prévia
`806dc69a`. Comparamos essa prévia com `8b96e227` em quatro pares
alternados no mesmo emulador, com os demais desligados. Em cada rodada
retomamos o PHEV 34 com a foto da última posição, abrimos e fechamos cinco
painéis e medimos o diagrama Híbrido 4×4 ativo. Os painéis e o diagrama
tiveram janelas separadas de dez segundos. Os tempos, as taxas e o uso
de recursos são médias. Os prazos perdidos são totais.

| Métrica | Anterior | Atual |
|---|---:|---:|
| Foto da última posição | 216,25 ms | 228,25 ms |
| Modelo preparado | 520,50 ms | 472,00 ms |
| 3D ao vivo | 2.027,75 ms | 2.028,25 ms |
| CPU nos painéis | 10,63% | 12,20% |
| Memória PSS nos painéis | 146,41 MiB | 148,29 MiB |
| Primeiro quadro na abertura do painel | 30,89 ms | 36,98 ms |
| Prazos perdidos nos painéis | 48 / 709 | 46 / 742 |
| Quadros dos painéis acima de 16,7 ms | 142 / 709 | 195 / 742 |
| Diagrama híbrido ativo | 21,48 FPS | 27,65 FPS |
| CPU com o diagrama ativo | 6,87% | 8,89% |
| CPU por quadro da janela com o diagrama | 3,11 ms | 3,19 ms |
| Prazos perdidos com o diagrama | 6 / 884 | 26 / 1.119 |

Na primeira tentativa da prévia atual, o Android registrou menos de
dois horários de apresentação válidos para Condução em 350 ms. Repetimos
a rodada com os mesmos parâmetros. Só as rodadas completas entram nas
médias. A retomada do 3D ficou praticamente igual e o primeiro quadro
dos painéis chegou cerca de 6 ms mais tarde.

O diagrama desconta o tempo de desenho ao agendar a próxima atualização.
A taxa de apresentação subiu 28,7% e a CPU do processo aumentou
2,02 pontos percentuais. O alvo do diagrama é 30 FPS. O histórico
de apresentação do Android cobriu os últimos 1,95 a 1,98 s por rodada.
O custo de CPU por quadro divide o tempo de CPU do processo pelo número de
quadros da janela nos dez segundos. A medição se limita ao emulador.

## Entrega dos comandos da versão da5aa66d

Repetimos os [nove percursos](#comandos-da-interface-no-android-9) com
telemetria simulada e um registrador de teste. Os 147 gestos geraram as
mesmas 153 mensagens da versão `f0348084`, na mesma ordem em cada
percurso. Conferimos os valores das 81 combinações distintas que cobrem
os 39 comandos da tela. Chegaram também os 11 pedidos exclusivos da API.
Os cinco pedidos inválidos e sete toques em vidros temporariamente
bloqueados não geraram mensagens.

| Tempo das 153 mensagens | Mediana | P95 | Máximo |
|---|---:|---:|---:|
| Do fim do gesto ao receptor | 14,17 ms | 323,28 ms | 329,03 ms |
| Do envio ao receptor | 2,45 ms | 7,79 ms | 25,32 ms |

Os nove tempos acima de 250 ms correspondem ao agrupamento de pedidos
de temperatura e ventilação por 320 ms. Outros emuladores rodavam durante
a coleta. Esses tempos medem a entrega até o registrador. A carga do
computador variou entre as versões.

Em quatro ensaios separados, habilitamos os receptores do Companion
de teste de forma independente. Em cada ensaio tocamos no vidro
dianteiro esquerdo e no A/C. A tabela mostra os pedidos recebidos.

| Receptores ativos | Vidro | A/C |
|---|---:|---:|
| Nenhum | 0 | 0 |
| Carroceria | 1 | 0 |
| Ajustes | 0 | 1 |
| Ambos | 1 | 1 |

O [teste em memória](testing.md#native-coverage-and-limits) repetiu os 50
comandos com 14 combinações de disponibilidade e falhas dos receptores.
No emulador Android 9 a 1920 × 720 e 160 dpi, instalamos também os APKs
assinados `da5aa66d` e `b2166653`. A leitura por ADB confirmou os dois
arquivos, as assinaturas e os dois receptores. O launcher abriu pelo
ícone próprio e carregou o modelo em DEMO. Resta verificar a instalação,
a execução dos comandos e a telemetria de confirmação na central física.

### Animações e controles na prévia 8b96e227

Dos 64 cenários, 58 passaram na execução distribuída entre emuladores.
Seis passaram ao repetir em um único emulador com os mesmos APKs e
limites. Foram os testes de bateria, aberturas, porta-malas do GT,
trajetória da câmera, desfoque das rodas e troca de versão do carro.
Os resultados indicam sensibilidade à carga. A causa das falhas
simultâneas ainda não foi isolada.

| Carro | Abertura dos vidros no modelo | Quadros | Área iluminada a 15% de carga | A 100% |
|---|---:|---:|---:|---:|
| PHEV 34 | 3.330 ms | 141 | 71 px | 339 px |
| GT | 3.353 ms | 141 | 71 px | 329 px |
| HEV | 3.328 ms | 186 | 11 px | 59 px |
| PHEV 19 | 3.333 ms | 156 | 59 px | 227 px |

Na repetição isolada, o brilho da bateria ficou apagado com carga zero
nos quatro modelos. A área iluminada é medida no passe de brilho do
raio X. O tempo de abertura corresponde à animação 3D local e exclui
o envio de comandos.

## Retomada e painéis da versão da5aa66d

Comparamos a prévia `8b96e227` com a anterior `8a0b44f7`, no mesmo
emulador Android 9. Usamos a área Focus e o PHEV 34, a 1920 × 720 e
160 dpi, com os emuladores auxiliares desligados. Alternamos a ordem
das versões em quatro pares. O primeiro painel de cada par foi Clima,
Consumo, Condução e Potência, respectivamente. Cada rodada incluiu a
retomada com foto e dez segundos de [abertura e fechamento de painéis](testing.md#native-coverage-and-limits).

| Indicador | Anterior | Atual |
|---|---:|---:|
| Primeiro desenho da foto | 213,00 ms | 242,75 ms |
| Modelo preparado | 481,00 ms | 478,25 ms |
| Retomada do 3D ao vivo | 1932,00 ms | 1914,75 ms |
| CPU do processo durante os painéis | 10,77% | 10,87% |
| Memória PSS | 148,06 MiB | 148,22 MiB |
| Primeira apresentação da janela ao abrir | 34,42 ms | 32,01 ms |
| Primeira apresentação da janela ao fechar | 25,31 ms | 24,91 ms |
| Prazos perdidos pelo Android | 38/727 | 45/689 |
| Quadros acima de 16,67 ms na janela | 150/727 | 140/689 |
| Intervalos entre apresentações acima de 25 ms | 70/541 | 82/522 |

Os tempos e recursos são médias de quatro rodadas por versão. As três
últimas linhas somam as contagens. As duas primeiras contagens abrangem
a janela de dez segundos. Os intervalos de apresentação cobrem os 350 ms
iniciais de cada ação. O primeiro quadro pode incluir outras mudanças na
janela. Uma pausa no desenho também pode gerar um intervalo longo.

A retomada do 3D foi mais rápida em dois dos quatro pares. A média caiu
17,25 ms (0,9%). A foto apareceu 29,75 ms mais tarde em média. O primeiro
quadro ao abrir painéis chegou 2,41 ms antes, mas o Android registrou
45 prazos perdidos em 689 quadros, ante 38 em 727. CPU e memória médias
mudaram pouco. A amostra não demonstra ganho geral de velocidade.

Em duas janelas adicionais de dez segundos, mantivemos o diagrama de
potência da prévia atual em Híbrido 4x4 com `--steady-flow`. Os valores
abaixo medem a janela Android. O diagrama tem alvo de 30 quadros por
segundo. Os intervalos longos excedem 2,5 períodos nominais da tela.
A taxa de apresentação e os intervalos vêm dos últimos 1,95 s e 1,93 s
registrados pelo SurfaceFlinger. Em ambos os casos a taxa ficou abaixo
do alvo. A CPU e os prazos perdidos cobrem os dez segundos de cada rodada.

| Rodada | Quadros/s | CPU | Prazos perdidos | Intervalos longos |
|---|---:|---:|---:|---:|
| 1 | 17,95 | 5,87% | 3/185 | 33/35 |
| 2 | 19,14 | 9,18% | 7/217 | 32/37 |

As medições no emulador não estabelecem o desempenho da central física.

## Validação dos comandos da versão f0348084

Repetimos os [nove percursos de interface](#comandos-da-interface-no-android-9)
em um emulador separado com Android 9, 1920 × 720 e 160 dpi. A cópia
instrumentada usou o identificador da instalação paralela. O registrador
recebeu as mesmas 153 mensagens da rodada anterior, na mesma ordem dentro
de cada percurso, incluindo os valores. Os 147 gestos cobriram 39 comandos
e 81 combinações de comando e valor. Os 11 comandos exclusivos da API
também chegaram. Nenhum dos cinco pedidos inválidos chegou ao registrador.

| Tempo das 153 mensagens | Mediana | P95 | Máximo |
|---|---:|---:|---:|
| Fim do gesto até o receptor | 10,09 ms | 322,01 ms | 327,16 ms |
| Envio pelo app até o receptor | 1,64 ms | 3,89 ms | 10,91 ms |

Os nove tempos acima de 250 ms vieram do agrupamento de ajustes de
temperatura e ventilação. Os sete toques em controles de vidro bloqueados
não geraram pedidos. As quatro ações válidas de vidro no mesmo percurso
geraram quatro mensagens. Havia testes em outro emulador durante a coleta.
Esses tempos servem para diagnosticar a entrega. Para comparar a velocidade
entre versões, é preciso controlar a carga do computador.

Depois dos testes por toque, instalamos os APKs `f0348084` e `b2166653`
no emulador descartável. As assinaturas eram compatíveis. A
[verificação por ADB](testing.md#native-coverage-and-limits) confirmou os
dois arquivos instalados e a resolução dos dois receptores para o usuário
ativo. O Impulse Home Nativo abriu pela atividade do ícone próprio e carregou o carro
3D em modo DEMO. A atuação e a confirmação pelo carro continuam pendentes.

A prévia `8a0b44f7` passou nos 64 cenários da suíte Android 9, entre eles
os 12 de veículo. O teste de animação verificou portas, retrovisores,
vidros, teto, cortina e porta-malas nas versões PHEV 34, GT, HEV e PHEV 19.
Na primeira tentativa do teste `bodyframes`, a captura do GT terminou
sem obter um quadro completo. O teste passou nas duas repetições com
os mesmos APKs e limites de tempo.

Na comparação estrita adicional entre as duas repetições, os dez pares
de imagens do GT e PHEV 34 tiveram os mesmos limites e a mesma
transparência. A igualdade de pixels falhou. A cor variou em 698 de
3.513.886 pixels visíveis (0,02%), com diferença máxima de 154 em um
canal de 0 a 255. Essa comparação mede a repetibilidade da mesma versão.

## Retomada e painéis da versão f0348084

Comparamos duas prévias nativas no mesmo emulador Android 9, com o
PHEV 34 em Focus a 1920 × 720 e 160 dpi. Foram quatro pares nas ordens
anterior e atual, atual e anterior, atual e anterior, anterior e atual.
Começamos por Clima, Consumo, Condução e Potência, respectivamente.
Cada rodada mediu a retomada com foto salva e depois dez segundos
abrindo e fechando cinco painéis. Usamos [o teste dos painéis](testing.md#native-coverage-and-limits)
com `--resume`, `--window-stats` e `--presentation` nas duas versões.

| Indicador | Anterior `ecc40be2` | Atual `8a0b44f7` |
|---|---:|---:|
| Primeiro desenho da foto | 222,25 ms | 212,25 ms |
| Modelo preparado | 453,25 ms | 434,50 ms |
| Retomada do 3D ao vivo | 2.013,75 ms | 1.935,75 ms |
| CPU do processo durante os painéis | 9,44% | 9,92% |
| Memória PSS | 145,32 MiB | 144,11 MiB |
| Primeira apresentação da janela ao abrir | 32,23 ms | 30,99 ms |
| Primeira apresentação da janela ao fechar | 21,37 ms | 23,41 ms |
| Prazos perdidos pelo Android | 24/700 | 32/708 |
| Quadros acima de 16,67 ms na janela | 88/700 | 90/708 |
| Intervalos entre apresentações acima de 25 ms | 77/535 | 91/524 |

Os tempos, a CPU e a memória são médias. As últimas três linhas somam
as contagens. As duas primeiras contagens incluem toda a janela de dez
segundos. A última inclui apenas os 350 ms iniciais de cada ação.
O período nominal foi 16,67 ms e as leituras do DispSync variaram de
16,67 a 20,06 ms. Uma pausa entre apresentações pode ocorrer quando
o painel para de desenhar. O primeiro quadro da janela também pode
conter alterações de outras partes da interface.

O 3D ao vivo voltou antes nos quatro pares. O Android contou mais
prazos perdidos na versão atual em dois pares e o mesmo número nos
outros dois. Na abertura de Consumo, o total acima de 16,67 ms passou
de 17/59 para 32/58. Em Autonomia caiu de 47/65 para 17/67. A amostra
mostra uma retomada mais rápida e resultados mistos nas animações.
A fluidez na central física ainda precisa ser medida.

## Comandos da interface no Android 9

A versão com prioridade de primeiro plano passou por nove percursos.
O Android recebeu 147 gestos nas coordenadas dos controles. Os receptores
do Companion verificaram o remetente e repassaram as 153 mensagens a
um registrador local, na ordem e com os valores esperados. Foram 39 rotas
de interface e 81 combinações de comando e valor. A cópia instrumentada
usou telemetria simulada. O APK de instalação `41469670` não inclui
o registrador nem a configuração de teste.

| Percurso | Gestos de comando | Mensagens |
|---|---:|---:|
| Painéis principais | 37 | 39 |
| Opções e valores alternativos | 53 | 55 |
| Vidros com respostas atrasadas | 4 | 4 |
| Barra inferior e painel de clima | 5 | 5 |
| Status em cinco tamanhos | 9 | 9 |
| Aberturas nos Ajustes | 3 | 5 |
| Pontos no carro 3D | 7 | 7 |
| Clima em quatro tamanhos | 11 | 11 |
| Condução em seis tamanhos | 18 | 18 |

Os sete toques adicionais em controles de vidros desabilitados não
geraram mensagens. Em um ensaio separado, chegaram as 11 rotas
exclusivas da API e nenhum dos cinco pedidos inválidos.

No conjunto dos nove percursos, o tempo mediano do fim do gesto à
recepção foi de 11,42 ms. O P95 foi de 322,18 ms e o máximo de
326,43 ms. Os nove pedidos acima de 250 ms eram ajustes de temperatura
ou ventilação, que aguardam 320 ms para agrupar toques. Medido a
partir do envio, o tempo mediano foi de 1,23 ms, com P95 de 3,62 ms
e máximo de 7,52 ms. A carga da máquina variou durante a coleta.

## Comandos durante atualizações no Android 9

Na fila comum, uma atualização de aplicativo ocupou o receptor de
`MY_PACKAGE_REPLACED` por 6,247 s. O histórico de broadcasts do Android
registrou 5,740 s até despachar um pedido de climatização e mais 7 ms
para concluí-lo. Seis pedidos acabaram chegando em sequência.

Para reproduzir a espera, um receptor isolado ocupou a fila comum por
1,8 s antes de cada grupo de toques. O emulador usou Android 9 a
1920 × 720 e 160 dpi. Cada rodada enviou os pedidos de teto, cortina,
vidros, A/C e energia do ar a um registrador sem ligação com o carro.
Foram dois pares com a ordem invertida no segundo. Os dez pedidos de
cada condição chegaram na sequência e com os valores esperados.

| Tempo com a fila comum ocupada | Fila comum | Primeiro plano |
|---|---:|---:|
| Mediana do envio à recepção | 1.580,75 ms | 3,25 ms |
| Mediana do fim do toque à recepção | 1.600,82 ms | 27,28 ms |
| Máximo do fim do toque à recepção | 1.619,12 ms | 38,05 ms |

O ensaio mede a espera com a fila ocupada. Sem essa carga, as
[medições anteriores](#entrega-dos-comandos-no-android-9) mostraram
tempos próximos nas duas filas. Nenhum dos ensaios mede o tempo de
resposta física ou de confirmação do veículo.

## Painéis e trocas de área com os comandos atualizados

No emulador Android 9 de 1920 × 720 a 160 dpi, medimos a prévia
`4dc1e101` e a nova `ecc40be2` em quatro pares de reabertura e painéis.
Os dois primeiros pares também incluíram a troca de área. Alternamos a
ordem das versões e usamos dez segundos por cenário. Os APKs paralelos
`5f7b071e` e `41469670` têm os mesmos 251 recursos, incluindo 32 GLBs.

| Medida | Anterior | Nova |
|---|---:|---:|
| Primeiro desenho da foto salva (ms) | 182,0 | 189,5 |
| Modelo preparado (ms) | 358,5 | 399,0 |
| Modelo ao vivo (ms) | 1.552,75 | 1.547,75 |
| Trabalho síncrono para abrir o painel (ms) | 3,45 | 2,45 |
| Resposta até o segundo callback de quadro (ms) | 32,3 | 32,6 |
| CPU nos painéis (%) | 7,41 | 7,74 |
| Prazos perdidos nos painéis | 10/710 | 21/710 |
| Quadros acima do orçamento nos painéis | 18/710 | 53/710 |
| CPU nas trocas de área (%) | 26,51 | 28,79 |
| Prazos perdidos nas trocas de área | 19/528 | 5/595 |

O trabalho síncrono usa a mediana das 20 aberturas por versão. A
resposta inclui as 40 ações de abrir e fechar. Os tempos de partida
e a CPU são médias. O `gfxinfo` registrou mais prazos perdidos nos
painéis da nova versão. Separadamente, o `FrameMetrics` marcou 42 de
59 quadros acima do orçamento nos 350 ms após abrir Consumo, contra
zero de 56 na anterior. Esse atraso apareceu em três de quatro rodadas.
Nos piores quadros dessas três aberturas, a troca de buffers levou
entre 24,34 e 25,95 ms. A causa permanece em investigação.

## Abertura dos painéis e retomada em 13/12/2026

Comparamos as prévias nativas com o mesmo modelo, em DEMO, no emulador
Android 9 de 1920 × 720 a 160 dpi. Foram quatro pares de reaberturas
e painéis e dois pares de condução. A ordem foi invertida na segunda
metade. Cada cenário durou dez segundos. O launcher paralelo `5f7b071e`
tem os mesmos 251 recursos da prévia `4dc1e101`, incluindo os 32 GLBs.

| Medida | Anterior · 2d12595f | Atual · 4dc1e101 |
|---|---:|---:|
| Primeiro desenho da foto salva (ms) | 179,50 | 180,25 |
| Modelo preparado (ms) | 375,25 | 341,00 |
| Modelo ao vivo (ms) | 1500 | 1467 |
| Trabalho síncrono para abrir o painel (ms) | 3,35 | 2,35 |
| Resposta até o segundo callback de quadro (ms) | 32,1 | 34,2 |
| CPU nos painéis (%) | 7,13 | 6,77 |
| Prazos perdidos nos painéis | 9/715 | 4/716 |
| Envios 3D por segundo na condução | 46,1 | 52,0 |
| CPU na condução (%) | 60,2 | 68,5 |
| CPU por quadro enviado na condução (ms) | 13,06 | 13,17 |
| Prazos perdidos na condução | 3/923 | 0/1040 |

A leitura antecipada da imagem não adiantou seu primeiro desenho na
média. O tempo síncrono é a mediana de 20 aberturas e a resposta usa
as 40 ações, incluindo os fechamentos. Os prazos são somas do `gfxinfo`.
O diagnóstico separado de `FrameMetrics` não perdeu amostras. Na versão
atual, três quadros ultrapassaram o orçamento nos primeiros 350 ms da
abertura de Clima e um na abertura de Autonomia. A cadência do emulador
variou entre rodadas. A quantidade de pares e o custo de CPU por quadro
não sustentam uma conclusão de ganho na condução.

## Entrega dos comandos no Android 9

O teste de integração usou duas aplicações de teste em um emulador
Android 9 de 1920 × 720 a 160 dpi, com telemetria simulada. O Android
recebeu toques e arrastos nas coordenadas dos controles. Os receptores
do serviço verificaram o remetente e entregaram os pedidos a um
registrador local. Não houve conexão com atuadores.

Os 37 gestos do percurso principal produziram exatamente as 39
mensagens esperadas. Um segundo percurso de 53 gestos gerou 55
mensagens. Os dois percursos cobriram 81 combinações distintas de
comando e valor. Em separado, as 11 rotas exclusivas da API chegaram
ao destino e cinco solicitações inválidas foram descartadas. Com
respostas parciais ou atrasadas dos vidros, quatro toques válidos
geraram quatro pedidos e sete toques bloqueados não geraram nenhum.

Em uma execução inicial, três pedidos foram registrados depois do
encerramento da captura de logs. Para medir a entrega, o emissor e o
receptor gravaram o tempo monotônico de cada pedido. A coleta aguardou
mais quatro segundos após o teste. O percurso principal foi repetido
em dois pares, com a ordem invertida no segundo par. Cada configuração
entregou 78 mensagens na ordem e com os valores esperados.

| Tempo em ms | Fila original | Prioridade alta |
|---|---:|---:|
| Mediana do envio ao receptor | 1,94 | 2,02 |
| Mediana do fim do gesto ao receptor | 14,07 | 15,13 |
| P95 do fim do gesto ao receptor | 26,49 | 25,85 |
| Máximo do fim do gesto ao receptor | 36,43 | 37,50 |

O intervalo começa imediatamente antes da injeção do evento de soltar
ou da chamada de envio e termina na entrada do registrador. Inclui o
despacho do Android e a verificação da identidade. O atraso da captura
inicial não se repetiu nas rodadas cronometradas. Com a fila livre,
a prioridade alta não apresentou vantagem consistente. Os testes
não medem o tempo até a ação física nem o retorno da telemetria.

## Gestos e envio dos comandos em 13/12/2026

No emulador Android 9, 1920 × 720 a 160 dpi, as prévias otimizadas
foram medidas em quatro pares, invertendo a ordem nos dois últimos.
Em cada rodada, medimos uma reabertura e dez segundos por cenário.
A prévia atual `2d12595f` e o launcher paralelo `d77f3f82` usam os
mesmos 251 recursos. Os 20 cenários selecionados passaram com a
instrumentação `44eb1eb6`.

| Medida | Anterior · db083172 | Atual · 2d12595f |
|---|---:|---:|
| Imagem salva (ms) | 169,8 | 195,3 |
| Modelo ao vivo (ms) | 1560,8 | 1557,5 |
| Resposta dos painéis (ms) | 34,65 | 31,45 |
| Prazos perdidos nos painéis | 10 | 22 |
| Envios 3D na condução por segundo | 50,3 | 51,2 |
| CPU na condução (%) | 63,1 | 64,0 |
| CPU do processo por quadro 3D na condução (ms) | 12,55 | 12,50 |
| PSS na condução (MiB) | 133,0 | 133,9 |
| Prazos perdidos na condução | 1 | 2 |

A resposta dos painéis usa a mediana de 40 ações até o segundo callback
de quadro. Os prazos perdidos são somas. As demais medidas são médias.
Dividimos o tempo de CPU do processo na condução pelo total de quadros 3D
enviados no período. Os envios não medem a apresentação final da tela.
Quatro amostras por versão não bastam para atribuir diferenças à mudança
de código ou estimar o desempenho da central.

Em outro emulador, uma compilação de teste abriu os painéis e injetou
37 gestos nas coordenadas visíveis dos controles. Os receptores do serviço
com destino local receberam as 39 mensagens esperadas na ordem correta.
Dois gestos enviaram um comando de teto e um de cortina cada. Em um
segundo percurso, com ecos atrasados dos vidros, quatro toques válidos
enviaram quatro comandos e sete toques bloqueados não produziram envios.
O teste usou telemetria simulada e não acionou componentes físicos.

## Comandos do veículo e animações em 13/12/2026

A prévia `db083172` com instrumentação `bb2361d3` passou nos 22 cenários
selecionados, incluindo os 12 do grupo `vehicle`. O launcher paralelo
`005b42d8`, a prévia e a variante de distribuição têm os mesmos 251
recursos, incluindo 32 arquivos GLB. Os tempos são da prévia no emulador
Android 9 de 1920 × 720 a 160 dpi, com dados simulados.

O cenário `commands` capturou 39 rotas na interface Android. Um ensaio
separado entre processos reproduziu os valores e exercitou as 11 rotas
restantes da API com os receptores do serviço e um destino local.
Cada mensagem chegou uma vez. O ensaio não mede a latência dos atuadores
e não confirma o funcionamento na central. O [teste de contrato](testing.md)
permite reproduzir os valores capturados sem conectar o veículo.

Nas duas retomadas, a imagem salva apareceu em 172 e 174 ms. O modelo
ao vivo apareceu em 1.577 e 1.624 ms. Com o carro parado, o motor 3D
não enviou quadros nas duas janelas de 4,5 s do cenário `cadence`.
Durante o movimento desse teste, o Android forneceu 47,4 callbacks/s
e o motor enviou 47,3 quadros/s.

| Cenário | CPU média (%) | PSS médio (MiB) | Prazos perdidos | Quadros de interface |
|---|---:|---:|---:|---:|
| Painéis | 6,9 | 149,9 | 4 | 381 |
| Condução | 55,7 | 136,7 | 0 | 916 |

Cada cenário teve duas rodadas de dez segundos. A tabela soma os quadros
e os prazos perdidos das duas rodadas. Nas 20 ações de painéis, a mediana
até o segundo callback de quadro foi 31,35 ms. Na condução, o motor enviou
45,8 quadros/s. Essa taxa mede envios 3D, enquanto a comparação anterior
mede apresentações da janela. Não houve rodada Web pareada nesta medição.

O cenário `openingmotion` conferiu por imagem o deslocamento das peças
nos quatro modelos. A descida dos vidros levou de 3.327 a 3.350 ms.
O porta-malas levou de 5.934 a 5.999 ms somando as duas metades da
abertura. São tempos da animação 3D.

## Retomada, editor e luzes em 13/12/2026

A prévia `c3891641` desenhou o painel em **126 ms**, a foto em
**142 ms** e entregou o modelo ao vivo em **1.551 ms**. O preparo do 3D
levou 3.837 → 350 ms, **10,96× mais rápido nessa etapa**. O primeiro
envio ocorreu aos 356 ms. O Android informou a atualização da textura
1.176,10 ms depois do instante marcado no buffer.

Uma rodada em modo DEMO alternou WebView e nativo no mesmo emulador
Android 9, 1920 × 720 a 160 dpi, quatro núcleos, PHEV 34 em Focus e
rodas originais. Cada janela durou dez segundos. A CPU usa 100% por
núcleo e o PSS inclui a fração proporcional da memória compartilhada.
No WebView, os dois valores incluem o processo de renderização. Os FPS
contam apresentações distintas da janela nos dois segundos finais de
movimento contínuo.

| Cenário | FPS exibidos | CPU (%) | PSS (MiB) | Prazos perdidos |
|---|---:|---:|---:|---:|
| Repouso | — | 12,43 → 0,89 | 344,87 → 138,86 | 0 → 0 |
| Órbita | 55,97 → 53,95 | 126,43 → 56,75 | 351,71 → 136,27 | 23 → 0 |
| Condução | 56,97 → 55,46 | 123,03 → 62,19 | 354,38 → 136,67 | 31 → 0 |
| Raio X | 56,47 → 56,44 | 117,33 → 59,25 | 358,43 → 159,18 | 10 → 0 |
| Potência | — | 63,65 → 6,59 | 360,91 → 160,82 | 37 → 1 |
| Painéis | — | 33,98 → 5,95 | 367,00 → 166,71 | 8 → 0 |
| Trocas de área | — | 84,43 → 21,57 | 399,57 → 174,34 | 23 → 0 |

Na condução, a CPU caiu **49,4%** e o PSS caiu **61,4%**. A janela
exibiu 1,51 FPS a menos com o compositor operando a 57,73 → 56,58 Hz.
A mediana da resposta inicial nas quatro trocas de área caiu de 43,85
para 34,55 ms. Nas dez ações de painel subiu de 23,95 para 29,05 ms.
A abertura de Consumo levou 48,8 → 32,1 ms e a de Autonomia, 23,8 → 34,8 ms.
A medida vai até o segundo callback de quadro, antes do término das
animações. Uma rodada no emulador não estabelece o desempenho na central.

O segundo giro de 90° atingiu 99% do percurso na amostra 55 nos quatro
modelos, com diferença máxima por amostra de 0,00002° até esse ponto.
O movimento nativo levou de 80 a 312 ms a mais que os registros Web de
`nativeGestureParity`. Não houve envios ignorados ou adiados.

| Modelo | Tempo até 99%, Web → nativo (ms) | Vsync nativo (Hz) | Envios 3D (Hz) | Janela (Hz) |
|---|---:|---:|---:|---:|
| PHEV 34 | 910,54 → 1.049,51 | 50,92 | 50,89 | 50,32 |
| HEV | 909,64 → 989,82 | 54,44 | 54,36 | 54,83 |
| PHEV 19 | 906,54 → 1.210,34 | 44,11 | 44,01 | 43,94 |
| GT | 915,21 → 1.227,32 | 44,11 | 43,96 | 43,94 |

O APK paralelo `b072825f` ocupa 85.050.075 bytes e abriu no emulador ao
atualizar `8dc47ddc`. Após girar o carro, voltar à tela inicial, encerrar
o processo e reabrir, a captura entre 809 e 953 ms foi idêntica à saída
no recorte RGB de 1.320 × 450 em (580, 58). A similaridade estrutural da
imagem anterior ao giro foi 0,701162. A do 3D ao vivo foi 0,999999.
Os 251 recursos, incluindo 32 GLBs, têm os mesmos hashes nas três variantes
nativas. O único recurso acrescentado em relação à prévia anterior foi
o material de brilho das setas de energia.

A primeira passagem pelos 63 cenários Android teve **62 aprovações**.
O teste das rodas (`rimmotion`) mediu 69,56% do contraste parado a
8 km/h em uma roda da vista esquerda, abaixo do limite de 70%.
As duas repetições passaram com os mesmos APKs e o mesmo limite.
As quatro rodas ficaram entre 74,18% e 82,15% na primeira repetição e
entre 74,92% e 81,42% na segunda. Cada valor compara 16 quadros em
movimento com um parado. A causa da variação permanece em aberto.

Os **63 cenários** têm resultado final positivo. Entre eles estão a pausa
durante a troca de área, os pneus no widget 1×1 e o gerador na regeneração.
Passaram 710 testes JVM e 67 scripts Node. O lint registrou 143 avisos
e nenhum erro. Os testes com dados simulados não confirmam paridade visual
integral nem permitem validar os comandos restritos ao ID do launcher
original. O [arquivo de medições](performance-android-9-native.json)
guarda os dados em `nativeLayoutAndEnergy`.

## Fluxo de energia, controles e retomada em 13/12/2026

Na prévia `9110d5f7`, o painel apareceu em **135 ms**, a foto em
**211 ms** e o 3D ao vivo em **1.487 ms**. O preparo do PHEV 34 levou
3.816 ms no WebView e 382 ms no nativo. O fator de **9,99×** vale
apenas para essa etapa. O primeiro envio ocorreu aos 398 ms. O Android
informou a primeira atualização da textura 1.069,95 ms após o instante
marcado no buffer.

Uma rodada pareada comparou os dois apps na área Focus, em modo DEMO,
com rodas originais, no mesmo emulador Android 9 com quatro núcleos,
1920 × 720 e 160 dpi. A tabela mostra WebView → nativo em janelas de
dez segundos. A CPU usa 100% por núcleo. O PSS inclui a parcela proporcional
da memória compartilhada. No WebView, ambos incluem o renderizador.
Os FPS contam apresentações distintas da janela nos dois segundos finais
de cada movimento contínuo.

| Cenário | FPS exibidos | CPU (%) | PSS (MiB) | Prazos perdidos |
|---|---:|---:|---:|---:|
| Repouso | — | 12,40 → 0,75 | 351,15 → 140,85 | 0 → 0 |
| Órbita | 57,98 → 52,94 | 111,37 → 50,28 | 354,69 → 138,99 | 10 → 0 |
| Condução | 57,98 → 51,86 | 115,28 → 52,86 | 355,35 → 139,13 | 3 → 0 |
| Raio X | 58,47 → 51,36 | 109,53 → 55,90 | 359,83 → 161,36 | 10 → 0 |
| Potência | — | 62,59 → 6,49 | 353,77 → 162,87 | 11 → 0 |
| Painéis | — | 34,18 → 4,98 | 364,33 → 167,26 | 6 → 0 |
| Trocas de área | — | 79,78 → 21,18 | 396,09 → 175,05 | 8 → 1 |

Na condução, o nativo usou **54,1% menos CPU e 60,8% menos memória**.
A janela exibiu 6,12 FPS a menos. A frequência do compositor também
mudou de 59,27 para 53,21 Hz entre os dois testes. Uma rodada com
frequências diferentes não isola a causa da queda nem permite prever o
desempenho na central.

A mediana até o segundo callback de quadro nas dez ações de painel foi
31,7 → 30,2 ms. A abertura de Potência demorou mais, 20,4 → 43,3 ms.
Nas quatro trocas de área, a mediana foi 46,2 → 36,25 ms. A medição
registra a resposta inicial. As animações podem continuar depois dela.

### Movimento e retomada do carro

No ensaio separado do segundo giro de 90°, os motores chegaram a 99%
do percurso na amostra 55. Até esse ponto, a maior diferença angular
por amostra foi 0,00002°. O nativo levou de 71 a 225 ms a mais, sem
envios ignorados ou adiados. A referência Web usa os mesmos registros
de `nativeGestureParity`. A pinça manteve a razão de 2/3 nas quatro versões.

| Modelo | Tempo até 99%, Web → nativo (ms) | Vsync nativo (Hz) | Envios 3D (Hz) | Janela (Hz) |
|---|---:|---:|---:|---:|
| PHEV 34 | 910,54 → 1.135,15 | 47,42 | 47,48 | 46,57 |
| HEV | 909,64 → 980,60 | 54,92 | 54,83 | 54,83 |
| PHEV 19 | 906,54 → 1.108,55 | 48,73 | 48,73 | 48,92 |
| GT | 915,21 → 1.103,53 | 48,73 | 48,68 | 48,00 |

O APK paralelo `8dc47ddc` ocupa 85.047.396 bytes e abriu pela atividade de launcher
depois da atualização sobre `78e4cc9c` no emulador. Após girar o carro,
voltar à tela inicial, encerrar o processo e reabrir o app, a captura
entre 795 e 950 ms reproduziu os pixels RGB da saída no recorte de
1.320 × 450 em (580, 58). A similaridade estrutural com a saída foi
0,685845 antes do giro e 0,999987 no 3D ao vivo.

### Cobertura

A prévia passou nos **63 cenários** em quatro lotes de 10, 13, 1 e 39,
com os mesmos APKs de app e de teste, sem repetir nenhum cenário.
Os 250 recursos, incluindo 32 GLBs, coincidiram por nome e SHA-256
nos três APKs nativos. A inspeção dos DEX não encontrou tipos de WebView
e o inventário não encontrou arquivos HTML, JavaScript ou WebAssembly.
O teste local passou em 696 casos JVM e 67 scripts Node. O lint registrou
zero erros e 143 avisos. O pacote paralelo depende de autorização do Impulse
para comandos do veículo. Os testes com sinais simulados não comprovam
essa integração nem equivalência visual integral. O registro
`nativePowerAndControls` no [arquivo de medições](performance-android-9-native.json)
inclui os hashes dos pacotes e das sete capturas do fluxo de energia.

## Tempo dos painéis e cadência dos gestos em 13/12/2026

A prévia `25c31d0b` passou nos **63 cenários funcionais** do Android 9.
Os quatro lotes de 1, 12, 1 e 49 cenários usaram o mesmo par de APKs,
sem falhas ou repetições. Isso inclui os testes com sinais simulados.
Os comandos na central e a equivalência visual integral continuam sem
validação. No emulador
Android 9, a primeira tela apareceu em 143 ms, a foto aos 204 ms e o modelo
ao vivo aos 1.409 ms. O preparo do PHEV 34 em Focus levou 3.693 ms no WebView
e 330 ms no nativo. Os **11,19×** medem só o preparo.

Uma rodada em modo DEMO, 1920 × 720 a 160 dpi, com quatro núcleos e rodas
originais, percorreu sete cenários de dez segundos por app. Na condução, o
uso de CPU caiu de 95,39% de um núcleo para 53,45%, uma redução de 44%.
O PSS caiu de 357,37 para 137,83 MiB, 61,4% a menos. A janela apresentou
55,46 → 54,92 FPS nos dois segundos finais da condução e 55,46 → 55,90 FPS
no raio X. O compositor operou a 56,93 → 58,50 Hz. A fluidez observada
ficou próxima nessa rodada. O resultado na central ainda precisa de medição.

| Ações | WebView (ms) | Nativo (ms) |
|---|---:|---:|
| Abrir cinco painéis | 32,4 | 31,3 |
| Fechar os mesmos painéis | 35,0 | 38,1 |
| Dez ações em conjunto | 33,7 | 32,1 |
| Quatro trocas de área | 36,0 | 22,85 |

Os tempos são medianas até o segundo callback de quadro. Cada ação de
painel também conferiu a área e o destino aos 350 ms. Houve variação entre
painéis. A abertura de Climatização levou 39,9 → 47,5 ms e a de Potência,
32,4 → 25,8 ms. A medição não confirma a conclusão da animação.

### Giro de 90° após repetir o gesto

O ensaio de movimento reutilizou os registros Web da comparação anterior
e capturou a cadência da janela nativa durante o próprio gesto. Nos quatro
casos os motores alcançaram 99% do movimento na amostra 55. A diferença
angular por amostra até esse ponto ficou em até 0,00002°.

| Modelo | Tempo até 99%, Web → nativo (ms) | Vsync nativo (Hz) | Envios 3D (Hz) | Janela (Hz) |
|---|---:|---:|---:|---:|
| PHEV 34 | 910,54 → 1.008,04 | 53,59 | 53,62 | 53,90 |
| HEV | 909,64 → 1.002,38 | 53,59 | 53,73 | 53,90 |
| PHEV 19 | 906,54 → 1.082,19 | 49,48 | 49,29 | 48,75 |
| GT | 915,21 → 1.085,05 | 49,48 | 49,35 | 49,52 |

O renderizador acompanhou os pedidos de quadro, sem pular ou adiar envios
nos giros repetidos. A mediana de tempo para preparar e enviar cada quadro
ficou entre 0,184 e 0,267 ms. Esse tempo inclui trabalho da CPU e esperas.
A execução na GPU não foi isolada.

O APK paralelo `78e4cc9c` ocupa 85.047.393 bytes. Ele abriu no emulador
após a atualização sobre `4e41c245`. Em um teste separado, girei o carro,
voltei à tela inicial, encerrei o processo e reabri o APK. A captura entre
811 e 996 ms após a abertura reproduziu todos os pixels RGB da saída no
recorte de 1.320 × 450 em (580, 58). A similaridade estrutural com a saída
foi de 0,693981 antes do giro e 0,999998 no modelo ao vivo.

Os 250 recursos empacotados, incluindo
32 GLBs, têm os mesmos nomes, tamanhos e CRC32 na prévia, no APK paralelo
e no APK de produção compilado. A suíte local passou em 672 testes JVM e
66 scripts Node. O lint registrou zero erros e 153 avisos. Os resultados
por ação e os identificadores dos APKs estão em `nativePanelTiming` no
[arquivo de medições](performance-android-9-native.json).

## Gestos e desempenho das áreas em 13/12/2026

A prévia `a75d95e4` ocupou 85.063.057 bytes. Em uma rodada no emulador
Android 9, a foto do último ângulo apareceu em **155 ms** e o modelo ao vivo
em **1.375 ms**. O preparo do carro levou 3.711 ms no WebView e 311 ms no
nativo. O fator de **11,93×** compara só o preparo pelos marcadores de cada
motor. O primeiro quadro nativo foi enviado aos 324 ms. A primeira
atualização da textura ocorreu 1.029,69 ms após o timestamp do buffer.

O teste usou o PHEV 34 em modo DEMO, na área Focus, com rodas originais,
1920 × 720 e 160 dpi. A tabela mostra WebView → nativo em janelas de dez
segundos. A CPU usa 100% por núcleo. O PSS inclui a fração proporcional
de memória compartilhada. No WebView os valores incluem o processo de
renderização. Os FPS contam apresentações distintas da janela nos dois
segundos finais de cada movimento contínuo.

| Cenário | FPS exibidos | CPU (%) | PSS (MiB) | Prazos perdidos |
|---|---:|---:|---:|---:|
| Repouso | — | 11,66 → 0,85 | 344,02 → 138,59 | 1 → 0 |
| Órbita | 55,46 → 53,90 | 101,46 → 48,41 | 347,79 → 136,46 | 2 → 0 |
| Condução | 57,46 → 54,96 | 102,30 → 50,92 | 354,48 → 137,04 | 2 → 0 |
| Raio X | 56,44 → 55,46 | 97,44 → 48,57 | 354,74 → 160,15 | 28 → 0 |
| Potência | — | 60,32 → 6,63 | 361,68 → 161,71 | 31 → 0 |
| Painéis | — | 31,66 → 5,30 | 365,35 → 165,74 | 8 → 1 |
| Troca de área | — | 72,62 → 18,12 | 408,70 → 174,72 | 15 → 0 |

Na condução simulada, a CPU caiu 50,2% e o PSS caiu 61,3%. O nativo
exibiu 2,50 FPS a menos. O compositor indicou 58,09 Hz para o WebView e
56,88 Hz para o nativo. A mediana do tempo até o segundo callback de
tela foi de 31,1 → 40 ms nas dez ações de painéis e de 35,8 → 34,6 ms
nas quatro trocas de área. Uma rodada não estabelece a diferença típica
de fluidez ou resposta ao toque na central.

### Repetição dos gestos e recuperação do raio X

A comparação de movimento usou outra prévia, `8d4a1606`. Foram 28 registros
por motor no PHEV 34, HEV, PHEV 19 e GT, com 64 trajetórias e quatro pinças.
A pinça finalizou a dois terços da distância inicial nos dois motores.
Nas 48 trajetórias de abertura e fechamento, a diferença de tempo para
percorrer 99% do caminho ficou entre −11,25 e +7,22 ms.

Nos giros repetidos de 90°, o nativo levou de 115,86 a 137,21 ms a mais
para chegar a 99%. Os dois motores atingiram esse ponto na amostra 55.
Até ali, o desvio angular máximo entre amostras de mesmo índice foi
0,00002°. O intervalo mediano variou de 16,8 a 17,3 ms no WebView e
de 19,26 a 19,46 ms no nativo. A curva usa o mesmo amortecimento de 0,08
por atualização. A diferença de cadência continua visível no tempo total.

Com a carroceria translúcida indisponível, o raio X reutilizou e devolveu
os materiais de 132 peças no HEV e 82 no GT. A pintura voltou dentro da
tolerância em todos os 22.291 pixels avaliados no HEV e 20.738 no GT.
O resultado se repetiu em `a75d95e4`. Essa prévia passou nos dez cenários
Android selecionados, 646 testes JVM e 64 scripts Node. O lint registrou
zero erros e 153 avisos. Os 62 cenários da bateria anterior pertencem ao
APK `a945dc07`. O [arquivo de medições](performance-android-9-native.json)
separa os resultados por APK em `nativeGestureParity`.

## Troca para o GT e retomada em 13/12/2026

A prévia `70e5ee62` ocupa **85.046.671 bytes**. O teste em modo DEMO usou um emulador Android 9 com 1920 × 720 a 160 dpi. A rodada comparou o WebView com o nativo no PHEV 34, na área Focus. Cada cenário durou dez segundos. A foto apareceu em 216 ms e o 3D ao vivo em 1.408 ms.

O preparo caiu de 3.333 ms para 345 ms. O fator de 9,66× mede essa etapa pelos marcadores de cada motor. A abertura completa também inclui o primeiro desenho, a apresentação e, no WebView, a introdução.

Na condução, o uso de CPU foi 46,5% menor e o de memória foi 60,7% menor. A janela exibiu 55,97 FPS no nativo e 54,96 no WebView. O compositor indicou 56,03 Hz no fim da amostra nativa e 59,59 Hz na outra. No raio X, foram 53,95 FPS no nativo e 60 FPS no WebView. Nesse cenário, a frequência do compositor também diferiu, com 56,03 Hz e 59,59 Hz, respectivamente. Uma rodada não estabelece uma vantagem estável de fluidez nem prevê o resultado no carro.

| Cenário | FPS exibidos | CPU (%) | PSS (MiB) | Toque (ms) | Prazos perdidos |
|---|---:|---:|---:|---:|---:|
| Repouso | — | 19,92 → 1,96 | 341,48 → 140,5 | — | 7 → 2 |
| Órbita | 56,47 → 54,96 | 86,47 → 45,93 | 347,22 → 138,01 | — | 0 → 0 |
| Condução | 54,96 → 55,97 | 87,23 → 46,63 | 351,36 → 138,21 | — | 0 → 0 |
| Raio X | 60 → 53,95 | 87,71 → 51,53 | 355,97 → 160,23 | — | 1 → 0 |
| Potência | — | 49,9 → 10,93 | 361,05 → 161,85 | — | 7 → 2 |
| Painéis | — | 35,13 → 11,4 | 370,34 → 165,88 | 40,7 → 34,65 | 10 → 6 |
| Troca de área | — | 68,43 → 23,52 | 406,45 → 174,49 | 50,6 → 28,4 | 6 → 6 |

Os pares mostram WebView → nativo. Um núcleo equivale a 100% de CPU. O PSS inclui a parte proporcional da memória compartilhada. Os FPS medem as apresentações distintas nos dois segundos finais de movimento contínuo. A latência mede a resposta inicial ao toque.

A primeira atualização da textura chegou 1.041,22 ms após o timestamp do buffer. O app confirmou a exibição do quadro aos 1.408 ms desde o início da abertura e removeu a foto no mesmo milissegundo. No teste separado de retomada depois de girar o carro, o recorte RGB de 760 × 420 da foto reproduziu os pixels da saída. A similaridade estrutural do modelo ao vivo foi 0,999997 em uma escala até 1.

O GT aberto diretamente manteve os cinco grupos de pneus originais. A troca da carroceria compartilhada pelo HEV e pelos PHEV para o GT usou oito grupos do HEV. O índice adicional ocupa 12.960 bytes antes da compressão. A verificação dos dois eixos encontrou diferenças em todos os quadrantes dos pneus e 0 pixels com alteração de opacidade fora das rodas.

O teste interrompe a troca durante a carga do conjunto do HEV, da carroceria do GT e do aro. Uma interrupção durante o envio de textura travava a próxima carga. O renderizador agora conclui o envio já iniciado e descarta o resultado obsoleto antes de instalar o próximo. O mesmo teste reproduziu a falha no APK anterior e passou no atual.

A comparação de 60 movimentos de câmera com os percursos de referência do WebView mediu uma diferença de até 146,36 ms para alcançar 99% do percurso e um desvio máximo de 17,28 pontos percentuais no movimento normalizado. A escala final do gesto de pinça coincidiu nas quatro versões. No ensaio de cadência, o nativo gerou 227 quadros 3D em 4,5 segundos de condução e nenhum nos dois intervalos de repouso.

Os 62 cenários Android passaram neste APK, em dois lotes de 14 e 48 com as mesmas versões do app e dos testes. A suíte local passou em 619 testes JVM e 64 scripts Node. O lint registrou zero erros e 151 avisos. A validação no veículo e a paridade completa de animações continuam pendentes. Veja `nativeGtWheels` no [arquivo de medições](performance-android-9-native.json).

## Compactação das carrocerias em 13/12/2026

Este ensaio compara dois APKs nativos com o mesmo código. Só mudam
os GLBs do GT e do HEV. O APK passou de 86.015.918 bytes
(`79070053`) para **85.041.934 bytes**
(`6c70e3ee`). A economia foi de
973.984 bytes no APK e de
1.163.128 bytes nos arquivos antes de empacotar.

A comparação independente encontrou os mesmos nós, malhas, índices,
atributos, imagens e dados Draco em uso. Saíram 18 acessores sem referência
no GT e dois no HEV. A geração reaproveita blocos idênticos e elimina
intervalos sem uso. O teste preservou todos os triângulos.

As capturas de 1920 × 720 cobrem cinco ângulos por carro e mais nove
imagens por carro para os pneus. Cada coluna conta os pixels visíveis
com pelo menos um canal diferente após aplicar o alfa. As repetições
usam o mesmo APK para estimar a variação entre renderizações.

| Grupo | Pixels visíveis | Antes × depois | Original repetido | Compactado repetido |
|---|---:|---:|---:|---:|
| Carros | 3.513.884 | 918 | 693 | 940 |
| Pneus | 1.373.958 | 761 | 1.082 | 867 |

Na primeira comparação das carrocerias, 880 das 918 diferenças ficaram
em até oito níveis por canal. O maior desvio foi de 156 em 255 e também
apareceu nas repetições do mesmo APK. O alfa coincidiu em todas as imagens
do primeiro par. Não há evidência de perda de detalhe nas vistas testadas.
A imagem renderizada varia entre execuções.

O teste de condução intercalou quatro aberturas com o PHEV 34 em modo
DEMO no Android 9. Cada amostra durou dez segundos. A frequência estimada
pelo período do compositor variou entre rodadas. Os FPS contam apresentações
da janela nos dois segundos finais. Os tempos de preparo e retomada
estão em milissegundos.

| Versão | Preparo | Foto | Ao vivo | Hz | FPS | CPU | PSS em MiB | Prazos perdidos / quadros |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Compactada | 307 | 165 | 1.330 | 46,28 | 46,39 | 42,76% | 133,69 | 1 / 464 |
| Original | 315 | 159 | 1.324 | 55,87 | 53,95 | 48,18% | 133,83 | 0 / 560 |
| Original | 275 | 170 | 1.283 | 49,38 | 49,41 | 46,23% | 133,71 | 0 / 495 |
| Compactada | 283 | 156 | 1.289 | 48,46 | 47,39 | 44,92% | 133,05 | 0 / 486 |

A mediana de preparo foi de 295 ms nas duas versões. A retomada ao vivo
passou de 1.303,5 para 1.309,5 ms. Os FPS exibidos passaram de 51,68
para 46,89, com menor frequência disponível nas duas amostras compactadas.
As quatro medições não isolam um ganho ou uma perda de fluidez.
A redução de tamanho é o benefício confirmado.

No APK compacto, a primeira atualização da textura ocorreu em mediana
975,2 ms após o timestamp do buffer. O reconhecimento do quadro
completo levou 995,97 ms a partir do mesmo instante.
O app retirou a foto cerca de 0,5 ms depois desse reconhecimento.
A medição não separa o custo do driver, da GPU e do compositor.

As duas versões passaram nas verificações de pneus e carroceria. A
compactada passou ainda em mídia, painéis, marcadores, movimento,
miniaturas, órbita e luzes. A instrumentação de luzes precisou usar a
chave pública de telemetria porque o otimizador removeu o campo do enum.
A repetição usou o mesmo APK do app. Os dados ficam em
`nativeBodyCompaction` no [arquivo de medições](performance-android-9-native.json).
O comparativo completo com o WebView abaixo pertence à prévia `5438d91c`.

## Pneus de 19 a 22 polegadas e tempo de retomada em 13/12/2026

A prévia `5438d91c` ocupa **86.015.910 bytes**.
A foto da última posição apareceu em **166,5 ms** e o modelo ao vivo
em **1.317,5 ms**. A preparação do modelo levou 313 ms no nativo
e 3.359,5 ms no WebView. O fator de **10,73×** compara
os marcadores de preparação de cada motor. Ele não mede a abertura inteira.

Foram duas rodadas alternadas no Android 9 em modo DEMO, PHEV 34 em Focus,
1920 × 720 e 160 dpi. O processo foi reiniciado a cada execução. Cada
cenário durou dez segundos. A tabela traz medianas na ordem WebView → nativo
e soma os contadores de prazos nas duas rodadas. A CPU usa 100% por núcleo.
CPU e PSS do WebView incluem o processo de renderização. Os FPS exibidos
contam as apresentações distintas da janela nos dois segundos finais
dos três cenários com movimento contínuo.

| Cenário | FPS exibidos | CPU | PSS em MiB | Prazos perdidos / quadros |
|---|---:|---:|---:|---:|
| Repouso | — | 18,88% → 1,78% | 344,14 → 135,56 | 9 / 106 → 2 / 18 |
| Órbita | 54,42 → 55,17 | 78,92% → 45,26% | 347,39 → 135,63 | 0 / 1.146 → 0 / 1.161 |
| Condução | 55,45 → 55,97 | 82,21% → 45,78% | 353,50 → 136,38 | 0 / 1.146 → 0 / 1.162 |
| Raio X | 55,18 → 56,20 | 81,23% → 51,61% | 354,63 → 159,38 | 2 / 1.147 → 0 / 1.155 |
| Fluxo de potência | — | 48,08% → 11,49% | 362,06 → 161,29 | 106 / 1.135 → 1 / 401 |
| Painéis | — | 34,79% → 10,81% | 364,11 → 165,19 | 25 / 406 → 14 / 372 |
| Trocas de área | — | 65,39% → 21,79% | 395,79 → 173,99 | 57 / 817 → 16 / 592 |

Na condução, o nativo consumiu **44,3% menos CPU e 61,4% menos memória**.
A resposta mediana ao toque passou de 41,60 ms para 32,65 ms nos painéis
e de 44,25 ms para 34,15 ms nas trocas de área. O teste separado de
cadência contou 208 quadros 3D em 4,5 s de condução e nenhum nos dois
intervalos de repouso.

O raio X registrou 0 prazos perdidos em 1.155 quadros nativos,
contra 2 em 1.147 quadros no WebView. O Android conta os quadros
irregulares por outro critério. A tabela mostra os dados por rodada no
nativo e o percentil 90 das durações da janela em milissegundos.

| Rodada | Irregulares / quadros | Prazos perdidos | Janela (p90) | Troca de buffers (p90) | Amostras perdidas |
|---|---:|---:|---:|---:|---:|
| 1 | 0 / 568 | 0 | 8,26 | 1,89 | 0 |
| 2 | 0 / 587 | 0 | 8,22 | 1,80 | 0 |

### Verificação dos pneus e da câmera

As duas carrocerias mantêm a banda de rodagem. O gerador divide apenas a
região interna em cinco opções, a original e as de 19 a 22 polegadas.
O renderizador exibe uma delas por vez. Das 180.288
faces triangulares de pneus nas malhas únicas, 10.080
pertencem à região variável. A contagem por opção continua igual à do pneu
original. A prévia cresceu 1.309.660 bytes em relação à anterior.

A cada passo, o teste fixa a câmera, o aro e os freios. Conta os pixels dos
dois eixos que mudam mais de oito níveis em pelo menos um canal RGB. As
duas execuções produziram as mesmas contagens.

| Carro | 19 → 20 | 20 → 21 | 21 → 22 | 19 → 22 |
|---|---:|---:|---:|---:|
| PHEV 34 | 225 | 202 | 248 | 646 |
| GT | 250 | 4 | 228 | 479 |

De 19 para 22 não houve mudança fora das rodas. A volta para 19 reproduziu
a imagem inicial. O controle pelo seletor de tamanho coincidiu com a
seleção forçada da geometria em 19 e 22. Os quatro pixels do passo
intermediário do GT confirmam uma diferença pequena nessa vista.
A cobertura de outras câmeras e da troca entre modelos continua limitada.

Um teste de controle descartou uma implementação que mudava os pesos na
GPU sem alterar nenhum pixel nas rodas. Com malhas duplicadas, a mediana
da retomada subiu de 1.443 para 2.779,5 ms.
A alternativa com anéis pré-calculados, antes do ajuste final das normais,
passou de 1.456,5 para 1.444 ms. A CPU em
condução passou de 52,918% para 56,59% e os FPS
exibidos de 47,09 para 49,365. Cada comparação
intercalou duas aberturas de cada versão. É uma amostra pequena, com
variação entre execuções. A tabela principal mede o APK final contra o WebView.

No teste independente de retomada, o carro foi girado antes de sair pelo
botão Home e encerrar o processo. A foto e a saída têm o mesmo SHA-256
dos pixels RGB no recorte de 760 × 420 em (580, 60). O recorte foi capturado
entre 763 e 914 ms, antes da confirmação do modelo
aos 1.348 ms. O SSIM da posição original antes do gesto foi
0,612, o da foto foi 1 e o da cena ao vivo foi 0,999997.
Esses tempos usam o relógio do aparelho imediatamente antes do comando de
abertura. A medição pareada usa o início registrado pelo Android.

Os 60 cenários Android passaram em dois lotes de 46 e 14 com
os mesmos hashes do app e da instrumentação. Também passaram 613 testes
JVM e 63 scripts Node. O lint registrou zero erros e 151 avisos.
Os 60 percursos de movimento tiveram desvio máximo de
14,22 pontos percentuais e diferença de até
222,56 ms para completar 99% do trajeto.
Os quatro gestos de pinça foram avaliados pela razão dos raios.
Essas verificações não comprovam paridade total de animação, integração
com o veículo ou desempenho na central. Os dados completos estão em
`nativeTyreVariants` no [arquivo de medições](performance-android-9-native.json).

## Rodas importadas e resposta dos painéis em 13/12/2026

A prévia `15674e74` ocupa **84.706.250 bytes**.
A foto da última posição apareceu em **165,5 ms** e o modelo ao vivo
em **1.455,5 ms**. A preparação do modelo levou 335 ms no nativo
e 3.665,5 ms no WebView. O fator de **10,94×** compara
os marcadores de preparação de cada motor. Ele não mede a abertura inteira.

Foram duas rodadas alternadas no Android 9 em modo DEMO, PHEV 34 em Focus,
1920 × 720 e 160 dpi. O processo foi reiniciado a cada execução. Cada
cenário durou dez segundos. A tabela traz medianas na ordem WebView → nativo
e soma os contadores de prazos nas duas rodadas. A CPU usa 100% por núcleo.
CPU e PSS do WebView incluem o processo de renderização. Os FPS exibidos
contam as apresentações distintas da janela nos dois segundos finais
dos três cenários com movimento contínuo.

| Cenário | FPS exibidos | CPU | PSS em MiB | Prazos perdidos / quadros |
|---|---:|---:|---:|---:|
| Repouso | — | 12,64% → 0,76% | 335,67 → 138,77 | 2 / 114 → 0 / 18 |
| Órbita | 56,20 → 55,20 | 112,99% → 60,33% | 349,38 → 136,24 | 65 / 1.168 → 0 / 1.141 |
| Condução | 55,97 → 55,72 | 114,11% → 63,60% | 349,93 → 137,08 | 66 / 1.167 → 0 / 1.141 |
| Raio X | 55,46 → 55,45 | 109,70% → 61,85% | 351,88 → 159,88 | 65 / 1.167 → 0 / 1.139 |
| Fluxo de potência | — | 63,74% → 6,24% | 362,18 → 164,52 | 73 / 1.164 → 0 / 452 |
| Painéis | — | 34,52% → 5,96% | 364,26 → 165,23 | 23 / 433 → 3 / 355 |
| Trocas de área | — | 82,10% → 22,15% | 397,46 → 174,02 | 49 / 826 → 0 / 564 |

Na condução, o nativo consumiu **44,3% menos CPU e 60,8% menos memória**.
A resposta mediana ao toque passou de 30,60 ms para 31,50 ms nos painéis
e de 41,75 ms para 33,05 ms nas trocas de área. O teste separado de
cadência contou 184 quadros 3D em 4,5 s de condução e nenhum nos dois
intervalos de repouso.

O raio X registrou 0 prazos perdidos em 1.139 quadros nativos,
contra 65 em 1.167 quadros no WebView. O Android conta os quadros
irregulares por outro critério. A tabela mostra os dados por rodada no
nativo e o percentil 90 das durações da janela em milissegundos.

| Rodada | Irregulares / quadros | Prazos perdidos | Janela (p90) | Troca de buffers (p90) | Amostras perdidas |
|---|---:|---:|---:|---:|---:|
| 1 | 0 / 566 | 0 | 10,69 | 5,35 | 0 |
| 2 | 0 / 573 | 0 | 11,42 | 6,03 | 0 |

### Medição de rodas locais

O app mede os triângulos da roda no carregamento do arquivo e guarda até
16 resultados no cache privado. Em duas execuções no Android 9, cada
um dos 27 arquivos GLB passou pelo importador com o cache desativado.
A maior diferença absoluta em relação à tabela de 2.961 bytes foi
0 na matriz e 0 nas medidas de profundidade. A conferência da tabela
com o WebView na prévia anterior continua válida para o mesmo SHA-256.

| Medição da geometria | Mediana por arquivo | Maior tempo |
|---|---:|---:|
| Catálogo isolado | 9,98 ms | 43,25 ms |
| Suíte completa | 11,1 ms | 60,21 ms |

Os tempos excluem leitura do documento e instalação no renderizador.
Na roda Rotiform KPS de 21 polegadas, o catálogo, o GLB e o glTF com os
dados incorporados posicionaram o freio em -39,46433 mm.
Na comparação de 345.600 pixels, o glTF coincidiu com o catálogo.
O GLB diferiu do catálogo e do glTF em 1 pixel.
A troca da roda de fábrica pelo GLB mudou 866 pixels. O limite foi
oito níveis por canal RGB. Um glTF com dados externos ausentes foi recusado
e a roda anterior permaneceu visível.

Duas alterações deliberadas verificaram se o código lê a geometria.
Ao reduzir a escala de profundidade do modelo Draco de 1/4 para 1/8, o freio
moveu-se 4,63896 mm. Deslocar só o centro de uma roda sintética sem
compressão mudou o freio em 10,16 mm. Nas 26 opções do catálogo, o ajuste
variou de -125 a -6 mm. O controle manual tem prioridade.

O APK cresceu 1,44 MB. Inclui o decodificador para quatro arquiteturas,
com 399.464 bytes no ARM64 antes da compressão. A biblioteca só carrega
quando a medição exige Draco e o cache não contém o perfil. Para peças
renderizáveis que ultrapassam os limites de medição, o encaixe usa as
dimensões externas. Veja os [limites do importador](wheels.md#native-wheel-rendering).

### Tempo de resposta dos painéis

Alternei duas prévias nativas em oito execuções. A candidata `327ed426`
precedeu a ampliação dos testes do importador. Cada execução reiniciou o
processo e fez cinco ciclos de abertura e fechamento. A mediana de resposta
usa as 40 ações de cada versão e inclui duas chamadas do relógio de animação.
A tabela soma os contadores de quadros. O tempo da janela é a mediana dos
quatro percentis 90.

| Prévia | Resposta | Abrir | Fechar | Janela p90 | Irregulares | Prazos perdidos / quadros |
|---|---:|---:|---:|---:|---:|---:|
| `c93e39c1` | 34,05 ms | 33,5 ms | 34,2 ms | 11,06 ms | 4 | 4 / 721 |
| `327ed426` | 31,3 ms | 31,5 ms | 31,2 ms | 11,38 ms | 16 | 4 / 689 |

A mediana da resposta caiu 8,1%. A quinta execução concentrou
15 dos 16 quadros irregulares da candidata. A mediana da foto aumentou
de 171 para 214 ms e a do 3D ao vivo passou de 1.410,5 para 1.440 ms.
O ensaio inclui mudanças nos painéis e no importador. Ele não permite
atribuir o resultado a uma alteração isolada.

Na comparação principal, da prévia anterior para esta, a preparação
nativa passou de 363,5 para 335 ms e a CPU em condução
passou de 57,21% para 63,6% de um núcleo. São sessões distintas.
A preparação do mesmo WebView também variou, de 3.477,5 para 3.665,5 ms.

### Retomada e movimento

Em uma verificação separada, girei o carro, voltei à tela inicial e encerrei
o processo. Ao reabrir o app, capturei a foto entre 849 e 980 ms,
antes da entrada do modelo aos 1.464 ms. Os pixels RGB no recorte central
de 760 × 420 coincidiram com os da saída. A similaridade estrutural do 3D
restaurado foi 0,999994 na escala em que 1 é a igualdade.

Nos giros de 90° dos quatro modelos, a maior diferença entre quadros de
mesmo índice foi 0,021509°. A diferença máxima de tempo até 99% do giro
foi 284,83 ms. A câmera percorre 8% da distância restante a cada atualização.
Na inclinação do HEV, a trajetória chegou a 99% em 928,96 ms no WebView e
1.232,2 ms no nativo. O zoom terminou com dois terços do raio inicial nos quatro
modelos.

Passaram 59 cenários Android, 609 testes JVM e 56 testes Node.
O lint registrou 151 avisos e nenhum erro. A malha do pneu ainda fica fixa.
O nativo mantém os pneus e freios do GT mesmo ao trocar do HEV para o GT.
O WebView reaproveita os do HEV nesse caminho. Falta validar integrações
do veículo, áudio, Android Auto, CarPlay e desempenho na central física.
Os resultados estão em `nativeRimImport` no [arquivo de medições](performance-android-9-native.json).

## Raio X, rodas e galeria de widgets em 13/12/2026

A prévia `c93e39c1` ocupa **83.269.518 bytes**.
A foto da última posição apareceu em **161,5 ms** e o modelo ao vivo
em **1.409,5 ms**. A preparação do modelo levou 363,5 ms no nativo
e 3.477,5 ms no WebView. O fator de **9,57×** compara
os marcadores de preparação de cada motor. Ele não mede a abertura inteira.

Foram duas rodadas alternadas no Android 9 em modo DEMO, PHEV 34 em Focus,
1920 × 720 e 160 dpi. O processo foi reiniciado a cada execução. Cada
cenário durou dez segundos. A tabela traz medianas na ordem WebView → nativo
e soma os contadores de prazos nas duas rodadas. A CPU usa 100% por núcleo.
CPU e PSS do WebView incluem o processo de renderização. Os FPS exibidos
contam as apresentações distintas da janela nos dois segundos finais
dos três cenários com movimento contínuo.

| Cenário | FPS exibidos | CPU | PSS em MiB | Prazos perdidos / quadros |
|---|---:|---:|---:|---:|
| Repouso | — | 11,92% → 0,69% | 339,56 → 137,49 | 2 / 118 → 0 / 18 |
| Órbita | 54,20 → 55,97 | 106,10% → 54,89% | 346,41 → 135,21 | 17 / 1.192 → 1 / 1.142 |
| Condução | 56,20 → 54,70 | 108,85% → 57,21% | 352,52 → 135,67 | 10 / 1.190 → 0 / 1.143 |
| Raio X | 56,47 → 55,95 | 102,52% → 57,49% | 352,80 → 159,25 | 32 / 1.191 → 0 / 1.141 |
| Fluxo de potência | — | 56,14% → 6,22% | 359,36 → 160,61 | 37 / 1.191 → 0 / 445 |
| Painéis | — | 30,57% → 5,98% | 362,75 → 164,94 | 12 / 426 → 1 / 373 |
| Trocas de área | — | 73,80% → 20,68% | 399,07 → 173,20 | 28 / 831 → 6 / 572 |

Na condução, o nativo consumiu **47,4% menos CPU e 61,5% menos memória**.
A resposta mediana ao toque passou de 27,75 ms para 31,85 ms nos painéis
e de 42,30 ms para 35,45 ms nas trocas de área. O teste separado de
cadência contou 242 quadros 3D em 4,5 s de condução e nenhum nos dois
intervalos de repouso.

O raio X registrou 0 prazos perdidos em 1.141 quadros nativos,
contra 32 em 1.191 quadros no WebView. O Android conta os quadros
irregulares por outro critério. A tabela mostra os dados por rodada no
nativo e o percentil 90 das durações da janela em milissegundos.

| Rodada | Irregulares / quadros | Prazos perdidos | Janela (p90) | Troca de buffers (p90) | Amostras perdidas |
|---|---:|---:|---:|---:|---:|
| 1 | 0 / 575 | 0 | 10,91 | 5,07 | 0 |
| 2 | 0 / 566 | 0 | 10,46 | 5,23 | 0 |

Para verificar se a fila de exibição prejudicava o raio X, usei duas
compilações de diagnóstico diferentes da prévia acima. Em cada uma, alternei
seis execuções com o ajuste e seis sem ele. A primeira começou a observar
a janela no início da coleta e perdeu 14 prazos sem o ajuste e
2 com ele. A segunda observou a janela desde a ativação da órbita.
Essa versão pode esperar um ciclo depois de cinco quadros seguidos acima
do orçamento quando a troca de buffers ocupa mais de meio ciclo. O próximo
desenho usa o tempo decorrido. Gestos, voos de câmera e abertura de peças
têm prioridade sobre a espera.

| Segundo ensaio de raio X | Sem ajuste | Com ajuste |
|---|---:|---:|
| Esperas antes da coleta | 0 | 8 |
| Esperas durante a coleta | 0 | 0 |
| Prazos perdidos / quadros | 303 / 3.097 | 0 / 3.042 |
| Quadros irregulares | 1.315 | 0 |
| Mediana de FPS exibidos | 51,175 | 50,17 |
| Mediana da frequência final | 51,285 Hz | 50,348 Hz |
| Maior p90 da troca de buffers | 20,851 ms | 3,786 ms |
| Mediana de CPU por quadro 3D enviado | 10,517 ms | 10,22 ms |

As 8 intervenções desse ensaio ocorreram no aquecimento, antes da coleta.
A frequência do emulador também variou entre os grupos. Os resultados
indicam que a espera pode aliviar o atraso persistente, mas não estabelecem
um ganho fixo de FPS. Na prévia entregue, houve duas esperas antes
de cada coleta de raio X e nenhuma durante a coleta. O contador de esperas
é separado dos descartes do Filament.

Em comparação com a prévia anterior `df451a05`, a preparação nativa
passou de 298,5 para 363,5 ms e a troca da foto pelo 3D passou de 1.363
para 1.409,5 ms. Na condução, a CPU nativa passou de 49,97% para 57,21%
de um núcleo. O raio X passou de 31 prazos perdidos para zero. São sessões
distintas do emulador, com duas rodadas por versão. Até a preparação do
mesmo WebView oscilou de 3.333 para 3.477,5 ms. Esses dados não isolam o
custo de uma alteração específica.

A tabela de geometria ocupa 2.961 bytes no APK. Para os 27 arquivos de
roda, a maior diferença absoluta nos parâmetros de orientação e profundidade
em relação à rotina do WebView foi 0,0000001681.
Na prévia e no APK de distribuição sem assinatura, o teste local conferiu
216 combinações por pacote (dois modelos 3D, quatro diâmetros e 27 arquivos).
No emulador, as 26 opções do catálogo mudaram a imagem. As profundidades
calculadas para o freio variaram de −125 a −6 mm. O teste também preservou
o ajuste manual ao mudar o diâmetro.

Comparei a mesma roda importada como GLB e como glTF com recursos
incorporados. A contagem de pixels que diferiram em mais de oito níveis
em algum canal RGB foi 1 em 345.600. Na comparação com a roda
original, a contagem foi 707. O app rejeitou um arquivo com referência
externa ausente sem substituir a roda anterior. Os arquivos importados
ainda usam os limites da peça para o encaixe. A malha do pneu permanece
fixa. O GT usa os próprios pneus e freios no nativo.

A comparação dos giros de 90° dos quatro veículos encontrou no máximo
0,021509° de diferença entre quadros de mesmo índice. A diferença máxima de
tempo até 99% do giro foi 172,07 ms. A câmera percorre 8% do
restante por atualização. A frequência de apresentação influencia a duração
do gesto. Na retomada após encerrar o processo, a foto teve pixels idênticos
aos da saída no recorte central de 760 × 420. O SSIM do 3D ao vivo foi
0,999999 contra 0,608406 antes de girar o veículo.

Dois pacotes anteriores apresentaram falhas de compatibilidade de métodos
de Map na inicialização e nos gráficos de telemetria. Corrigi ambos e
excluí esses pacotes da comparação. Em outra prévia, o teste de vento
rejeitou a orientação −270° ao esperar 90°. A comparação passou a medir a
distância angular com a mesma tolerância de 0,02°. A suíte mantém as
verificações de elevação, zoom, projeção e pixels dos rastros.

Passaram 59 cenários no emulador, 575 testes JVM e 56 testes Node.
O lint registrou 157 avisos e nenhum erro. Entre os cenários estão a
galeria de widgets, os indicadores de consumo, o histórico e a comparação
mensal. O modo DEMO não comprova o comportamento na central física,
a projeção real do telefone ou a integração com o veículo. Os dados estão
em `nativeXrayPacing` no [arquivo de medições](performance-android-9-native.json).

## Câmera, placa e fluxo de potência em 13/12/2026

A prévia `df451a05` ocupa **83.267.873 bytes**.
A foto da última posição apareceu em **159,5 ms** e o modelo ao vivo
em **1.363 ms**. A preparação do modelo levou 298,5 ms no nativo
e 3.333 ms no WebView. O fator de **11,17×** compara
os marcadores de preparação de cada motor. Ele não mede a abertura inteira.

Foram duas rodadas alternadas no Android 9 em modo DEMO, PHEV 34 em Focus,
1920 × 720 e 160 dpi. O processo foi reiniciado a cada execução. Cada
cenário durou dez segundos. A tabela traz medianas na ordem WebView → nativo
e soma os contadores de prazos nas duas rodadas. A CPU usa 100% por núcleo.
CPU e PSS do WebView incluem o processo de renderização. Os FPS exibidos
contam as apresentações distintas da janela nos dois segundos finais
dos três cenários com movimento contínuo.

| Cenário | FPS exibidos | CPU | PSS em MiB | Prazos perdidos / quadros |
|---|---:|---:|---:|---:|
| Repouso | — | 20,60% → 1,93% | 341,35 → 137,49 | 12 / 96 → 1 / 18 |
| Órbita | 55,44 → 56,47 | 86,25% → 49,37% | 346,56 → 135,05 | 1 / 1.161 → 0 / 1.144 |
| Condução | 54,68 → 54,45 | 89,11% → 49,97% | 351,38 → 135,55 | 0 / 1.159 → 0 / 1.144 |
| Raio X | 55,19 → 54,71 | 86,01% → 56,13% | 354,83 → 158,36 | 15 / 1.159 → 31 / 1.142 |
| Fluxo de potência | — | 51,73% → 13,37% | 361,13 → 162,95 | 87 / 1.137 → 0 / 437 |
| Painéis | — | 37,81% → 11,30% | 365,07 → 166,20 | 21 / 427 → 13 / 352 |
| Trocas de área | — | 68,41% → 23,71% | 390,27 → 172,12 | 48 / 813 → 5 / 602 |

Na condução, o nativo consumiu **43,9% menos CPU e 61,4% menos memória**.
A resposta mediana ao toque passou de 40,15 ms para 32,85 ms nos painéis
e de 46,45 ms para 32,80 ms nas trocas de área. O teste separado de
cadência contou 246 quadros 3D em 4,5 s de condução e nenhum nos dois
intervalos de repouso.

O raio X registrou 31 prazos perdidos em 1.142 quadros nativos,
contra 15 em 1.159 quadros no WebView. O Android conta os quadros
irregulares por outro critério. A tabela mostra os dados por rodada no
nativo e o percentil 90 das durações da janela em milissegundos.

| Rodada | Irregulares / quadros | Prazos perdidos | Janela (p90) | Troca de buffers (p90) | Amostras perdidas |
|---|---:|---:|---:|---:|---:|
| 1 | 560 / 583 | 31 | 24,11 | 19,57 | 0 |
| 2 | 0 / 559 | 0 | 9,77 | 3,26 | 0 |

Em um ensaio com outro APK, testei deixar o Android esvaziar a fila de
imagens por um ciclo durante a órbita automática no raio X. O teste detectava
cinco quadros seguidos acima do orçamento com a troca de buffers ocupando
mais da metade do ciclo. A intervenção ocorreu em apenas uma de quatro
medições com o ajuste habilitado. Houve três prazos perdidos nessas quatro
medições e 136 nas quatro de controle. A frequência da tela também variou.
Quatro coletas sem histórico suficiente da camada foram refeitas. O resultado
é insuficiente para atribuir a diferença ao ajuste. O APK da tabela conserva
o agendamento original.

### Deslocamento e duração da câmera

A câmera agora percorre 8% do ângulo restante a cada movimento do dedo e
a cada atualização da animação, como no OrbitControls. Comparei a rotação
de 90° e a inclinação de 36° com as trajetórias salvas do WebView. A maior
diferença entre amostras de mesmo índice caiu de **4,2844° para 0,02155°**
no conjunto dos oito gestos. Até o quadro em que as duas versões alcançaram
99% do percurso, ela ficou abaixo de 0,00002°. A etapa final ainda difere
porque o nativo consome o último resíduo de movimento e para de renderizar.

A duração depende do intervalo entre quadros. A tabela indica o tempo
para chegar a 99% do giro e o maior desvio entre os tempos de abertura
e fechamento das peças. As trajetórias registram o envio ao renderizador.
O teste de FPS usa a apresentação da janela pelo Android.

| Modelo | Giro WebView | Giro nativo | Maior diferença nas peças |
|---|---:|---:|---:|
| PHEV 34 | 1.191,52 ms | 982,26 ms | 17,94 ms |
| HEV | 984,20 ms | 955,56 ms | 10,30 ms |
| PHEV 19 | 931,31 ms | 1.222,90 ms | 9,27 ms |
| GT | 935,39 ms | 1.205,23 ms | 16,15 ms |

Nos quatro modelos, o zoom por pinça terminou em dois terços do raio
inicial. Em uma verificação independente, girei o carro e voltei à tela
inicial do Android. Encerrei o processo e reabri a prévia. A foto apareceu
em 171 ms e o modelo ao vivo em 1.333 ms pelo relógio do dispositivo. Os
pixels RGB do recorte central de 760 × 420 foram idênticos na saída e na
captura da foto entre 829 e 962 ms. No 3D restaurado, o índice de similaridade
estrutural (SSIM) foi 0,999999.

### Verificações de interface

- O painel de potência usa dez módulos, brilho parcial de acordo com a
  carga, rótulo na bateria dos PHEV e plaqueta acima da bateria do HEV. Nove
  capturas isoladas verificaram leitura ausente, 62,5% e 100%. Oito pares
  com as imagens dos chassis verificaram movimento e repouso com 230 ms
  entre capturas. A tela de autonomia volta a mostrar a referência de
  consumo do veículo ou modelo enquanto falta histórico.
- O teste de mídia verifica o destino dos toques na capa, no título,
  nos três botões de reprodução e no controle de letras.
- Em quatro instalações limpas de uma prévia separada, o campo de placa
  exibiu os sete caracteres. Concluir e Voltar restauraram os controles.
  Retirei o modelo GT dessa compilação para testar a recuperação de falhas.
  O app preservou a seleção salva e aceitou o último modelo escolhido
  com um toque após a falha.

Passaram os 59 cenários no emulador, os 550 testes JVM e os 54 testes Node.
O lint apontou 157 avisos e nenhum erro. O APK tem 32 arquivos GLB.
O ensaio cobre sinais simulados. Falta validar o teclado e a comunicação
com a central física, a projeção real do telefone e a equivalência visual
das demais combinações de luz e movimento. Os dados e os hashes estão
em `orbitValidation` no [arquivo de medições](performance-android-9-native.json).

## Configuração, mídia e viagens em 13/12/2026

A prévia `40e19342` ocupa **83.267.877 bytes**.
A foto da última posição apareceu em **161 ms** e o modelo ao vivo
em **1.317 ms**. A preparação do modelo levou 291,5 ms no nativo
e 3.426,5 ms no WebView. O fator de **11,75×** compara
os marcadores de preparação de cada motor. Ele não mede a abertura inteira.

Foram duas rodadas alternadas no Android 9 em modo DEMO, PHEV 34 em Focus,
1920 × 720 e 160 dpi. O processo foi reiniciado a cada execução. Cada
cenário durou dez segundos. A tabela traz medianas na ordem WebView → nativo
e soma os contadores de prazos nas duas rodadas. A CPU usa 100% por núcleo.
CPU e PSS do WebView incluem o processo de renderização. Os FPS exibidos
contam as apresentações distintas da janela nos dois segundos finais
dos três cenários com movimento contínuo.

| Cenário | FPS exibidos | CPU | PSS em MiB | Prazos perdidos / quadros |
|---|---:|---:|---:|---:|
| Repouso | — | 20,09% → 1,79% | 343,65 → 138,88 | 12 / 107 → 1 / 19 |
| Órbita | 55,72 → 56,69 | 80,42% → 48,39% | 345,55 → 136,67 | 1 / 1.154 → 0 / 1.188 |
| Condução | 55,72 → 56,47 | 83,13% → 48,89% | 350,67 → 137,24 | 30 / 1.152 → 0 / 1.186 |
| Raio X | 55,95 → 56,47 | 81,10% → 55,14% | 355,11 → 159,77 | 0 / 1.154 → 13 / 1.186 |
| Fluxo de potência | — | 49,49% → 12,41% | 357,53 → 161,09 | 98 / 1.155 → 2 / 408 |
| Painéis | — | 34,47% → 10,91% | 365,12 → 167,50 | 22 / 402 → 13 / 373 |
| Trocas de área | — | 64,56% → 21,56% | 397,38 → 172,94 | 47 / 820 → 4 / 562 |

Na condução, o nativo consumiu **41,2% menos CPU e 60,9% menos memória**.
A resposta mediana ao toque passou de 38,15 ms para 33,90 ms nos painéis
e de 41,10 ms para 30,25 ms nas trocas de área. O teste separado de
cadência contou 251 quadros 3D em 4,5 s de condução e nenhum nos dois
intervalos de repouso.

O raio X registrou 13 prazos perdidos em 1.186 quadros nativos,
contra 0 em 1.154 quadros no WebView. O Android conta os quadros
irregulares por outro critério. A tabela mostra os dados por rodada no
nativo e o percentil 90 das durações da janela em milissegundos.

| Rodada | Irregulares / quadros | Prazos perdidos | Janela (p90) | Troca de buffers (p90) | Amostras perdidas |
|---|---:|---:|---:|---:|---:|
| 1 | 433 / 590 | 13 | 23,73 | 18,78 | 0 |
| 2 | 0 / 596 | 0 | 8,78 | 2,26 | 0 |

### Restauração da câmera e movimentos

Saí do app após girar o veículo, encerrei o processo e abri o app novamente.
Comparei os canais RGB de um recorte de 760 × 420 em torno do carro. Com os
controles de toque já recolhidos, a foto entre 788 e 917 ms após o comando de
abertura teve o mesmo SHA-256 do recorte antes de sair. A similaridade
estrutural do carro ao vivo foi de 0,999990. Antes de girar, era de 0,702927.

Uma captura anterior, entre 625 e 803 ms, pegou a janela do Android ainda
mudando de tamanho. Os botões sobre o carro apareciam na imagem de saída.
Nessa comparação, a similaridade foi de 0,954972 para a foto e 0,992187
para o 3D. As duas verificações visuais ficaram separadas das medições de tempo.

Comparei os registros de movimento do WebView com o APK atual. Em 48 trajetórias
de portas, vidros, teto, cortina, retrovisores e porta-malas, a maior diferença
até 99% do curso foi de **16,28 ms**, na abertura do porta-malas do PHEV 19.
Os quatro modelos terminaram a pinça em dois terços do raio inicial. O giro
manual de 90° do PHEV 34 atingiu 99% em 897,81 ms no nativo e em 1.191,52 ms
no WebView. A desaceleração nativa depende do tempo transcorrido. A original
depende de quantos quadros o navegador conseguiu desenhar.

### Brilho da bateria no raio X

Testei uma versão que restringia o filtro e a composição do brilho à região
da bateria. O APK entregue mantém o efeito de tela inteira. O ensaio usou
duas prévias nativas anteriores com a mesma instrumentação. Foram doze janelas
de dez segundos, em seis pares com a ordem alternada.

| Variante | FPS exibidos | CPU | PSS em MiB | Prazos perdidos / quadros | Pior p90 de troca de buffers |
|---|---:|---:|---:|---:|---:|
| Tela inteira | 47,65 | 57,26% | 156,09 | 7 / 2.969 | 5,62 ms |
| Recorte | 51,65 | 60,39% | 156,12 | 322 / 3.133 | 20,62 ms |

O recorte teve mediana maior de FPS e três rodadas com muitos atrasos.
O tempo de troca de buffers inclui espera pela janela do Android. A frequência
do emulador também variou. Os resultados desaconselham ativar o recorte e
deixam em aberto a causa dos atrasos.

As 24 imagens em 1920 × 720 cobriram carga de 15% e 100%, duas posições
laterais, zoom ortográfico e enquadramento na borda para cada modelo.
Quatorze pares foram idênticos. No total, mudaram 64 dos 33.177.600 pixels.
Entre duas coletas da própria referência, mudaram 99. O teste do APK
entregue confirmou, nos quatro modelos, brilho crescente com a carga,
ausência de emissão a 0% e animação durante a regeneração.

### Cobertura e ocorrências durante os testes

Passaram **59 cenários** na mesma execução, além de 541 testes JVM e 54
testes Node. Cinco dos testes Node foram executados com os assets externos.
O lint apontou zero erros e 157 avisos. O APK de prévia tem assinatura de
desenvolvimento e contém os 32 GLBs. A produção também foi compilada e
verificada, sem vídeo de abertura ou visualizador Web.

Os cenários incluem a troca de viagem e a persistência da seleção, o mapa
e os gráficos compactos, a recusa de arquivos GLB e HDR inválidos, o catálogo
de rodas, a placa, a alternância rápida dos painéis de apps e a reconexão
com serviços locais que simulam a mídia do veículo. O aviso de permissões
bloqueou o toque no controle de teste atrás dele e retornou após dez segundos.

Uma execução anterior do mesmo APK foi interrompida ao iniciar o widget de
mídia. A pilha do Android mostrou a thread da janela aguardando o renderizador
do sistema em `eglChooseConfig`, no canal gráfico do emulador. Reiniciei o
emulador preservando os dados e verifiquei os hashes antes de executar a série
completa. Os testes que não iniciaram por falta de conexão ficaram fora da contagem.

Em uma instalação de desenvolvimento separada, omiti o GLB do GT para
testar a primeira configuração durante uma falha. A seleção inválida
foi rejeitada. Em uma tentativa inicial de recuperação, o teste excedeu a
espera de 16 segundos, sem causa confirmada. Em seis instalações limpas
seguidas com o código atualizado, a sequência HEV → GT → PHEV 19 e
um único toque em Confirmar abriram o último modelo e salvaram essa escolha.

Os resultados estão em `nativeInterfaceValidation` no
[arquivo de medições](performance-android-9-native.json).
Para conferir os pares salvos, use `node scripts/compare-android9.mjs --verify --runs 2 --presentation --window-stats`
no [ambiente descrito para o Android 9](../architecture/android-shell.md#paired-android-9-measurements).
A cobertura em DEMO deixa pendente a validação dos sinais e comandos do
veículo, das conexões reais de projeção e da fluidez na central física.

## Restauração das preferências e desempenho em 13/12/2026

A prévia `e30c346b` tem **83.246.113 bytes**. O painel apareceu em
145 ms, a foto da última posição em **176,5 ms** e o 3D ao vivo em
**1.417,5 ms**. A preparação do modelo levou 346 ms no Android nativo e
3.552,5 ms no WebView, uma razão de **10,27×** entre os marcadores
dos dois motores. O fator se aplica apenas à preparação do modelo.
A abertura original inclui vídeo e animação.

O teste alternou WebView e nativo por duas rodadas no emulador Android 9,
1920 × 720 a 160 dpi, PHEV 34 em Focus, modo DEMO. Cada processo foi
reiniciado e cada cenário durou dez segundos. A tabela usa as medianas,
com CPU a 100% por núcleo. Os valores de CPU e PSS do WebView incluem
o processo de renderização. Os FPS correspondem às apresentações
distintas da janela nos dois segundos finais de cada cenário contínuo.

| Cenário | FPS exibidos, Web → nativo | CPU, Web → nativo | PSS em MiB, Web → nativo |
|---|---:|---:|---:|
| Repouso | — | 20,57% → 1,75% | 340,00 → 135,15 |
| Órbita | 54,69 → 55,21 | 91,91% → 62,27% | 346,05 → 132,88 |
| Condução | 55,70 → 55,46 | 94,15% → 60,70% | 353,42 → 133,51 |
| Raio X | 55,72 → 56,22 | 91,37% → 61,17% | 353,91 → 156,35 |
| Fluxo de potência | — | 51,03% → 11,22% | 358,16 → 157,39 |
| Painéis | — | 39,32% → 11,71% | 361,45 → 165,76 |
| Trocas de área | — | 70,70% → 26,89% | 403,42 → 170,08 |

Em condução, o nativo usou **35,5% menos CPU e 62,2% menos memória**.
Os dois aplicativos registraram zero prazos perdidos na interface.
A resposta inicial mediana dos painéis passou de 37,65 para 34,25 ms
e a das trocas de área de 49,40 para 23,20 ms.

O raio X ainda apresenta atrasos. Na primeira rodada, o `gfxinfo`
classificou 560 de 571 quadros nativos como irregulares e registrou
48 prazos perdidos. Na segunda, ambos os contadores ficaram em zero
nos 576 quadros. O WebView perdeu dois prazos em 1.174 quadros
somando as duas rodadas. Os contadores têm critérios distintos.
A mediana de FPS sozinha não mostra essa variação.

Após um arraste, saí pela tela inicial, encerrei o processo e reabri
o app. Na captura entre 1.014 e 1.159 ms após o comando de abertura,
os canais RGB do recorte de 760 × 420 pixels ao redor do carro eram
idênticos aos da saída. A similaridade estrutural do 3D ao vivo em
relação à saída foi de 0,999999. Antes do arraste, era de 0,702318.
Essa captura é independente dos testes de velocidade.

Os **59 cenários passaram na primeira execução** sobre o mesmo APK de
prévia. Os quatro modelos atingiram dois terços do raio original na
pinça. O maior desvio de tempo até 99% do curso foi de 19,27 ms nas
48 trajetórias de abertura e fechamento em relação aos registros Web.
No giro do PHEV 34, o avanço até 99% levou 890,46 ms no nativo e
1.191,52 ms no WebView. O ângulo final foi o mesmo. O nativo calcula
a desaceleração pelo tempo decorrido, e o WebView, por quadro.

O teste de cadência separado registrou 251 quadros enviados em 4,5 s
de condução e zero nos dois trechos parados. Passaram 516 testes JVM
e 54 testes Node, cinco deles com os assets externos. O lint registrou
zero erros e 158 avisos. A compilação de produção inclui 32 arquivos GLB
e dispensa o carregamento do visualizador Web.

### Permissão de armazenamento após a configuração

O ensaio usou uma instalação de desenvolvimento isolada com dados
fictícios, sem acesso à localização. Concedi o armazenamento pela
caixa de diálogo do Android depois da criação do banco de viagens.
Com apenas preferências para importar, a versão anterior encerrava
o processo. Na nova, a atividade foi recriada e o processo sobreviveu.

| Caso | Primeiro desenho do painel após a confirmação | Resultado |
|---|---:|---|
| Apenas preferências | 131 ms | HEV, pintura, área ativa, unidades e visibilidade da placa recuperados |
| Preferências parciais e banco já restaurado | 96 ms | GT e unidades recuperados, período semanal do gráfico preservado |
| Viagem somente em `trips.db.bak` | Reinício do processo | 8,75 km na viagem e no total diário, integridade do SQLite confirmada |

Cada caso rodou uma vez. O arquivo de preferências compartilhado
permaneceu intacto. As medições começam no tratamento da resposta da
permissão. A restauração por meio dos ajustes do sistema e a operação
na central física ainda precisam de confirmação.

Os dados ficam em `storageGrantValidation` no
[arquivo de medições](performance-android-9-native.json). Consulte a
[cobertura e os limites dos testes](testing.md#native-coverage-and-limits)
e a [comparação com dois APKs](../architecture/android-shell.md#paired-android-9-measurements).

## Cadência da tela, câmera e widgets em 13/12/2026

A prévia `44c981bc` tem **83.246.105 bytes**. A foto da última posição
apareceu em **166 ms** e o modelo ao vivo em **1,36 s** na mediana.
Os marcadores de preparação do modelo foram **302 ms** no nativo e
**3.387,5 ms** no WebView, uma razão de **11,22×**. Cada motor indica
essa etapa de forma própria. O tempo total da abertura original inclui
um vídeo e uma animação.

Foram duas rodadas alternadas, WebView seguido de Android nativo, com
processos reiniciados. O mesmo emulador Android 9 usou 1920 × 720 a
160 dpi, PHEV 34 em Focus, modo DEMO e dez segundos por cenário.
A tabela apresenta as medianas. A CPU usa 100% por núcleo. A PSS e o
tempo de CPU do WebView incluem o processo de renderização.

| Cenário | FPS exibidos, Web → nativo | CPU, Web → nativo | PSS em MiB, Web → nativo |
|---|---:|---:|---:|
| Repouso | — | 20,97% → 2,03% | 341,54 → 136,84 |
| Órbita | 55,70 → 54,45 | 86,35% → 57,95% | 345,14 → 134,49 |
| Condução | 55,95 → 54,70 | 88,49% → 57,18% | 353,86 → 135,10 |
| Raio X | 56,45 → 54,42 | 85,71% → 58,36% | 355,85 → 157,59 |
| Fluxo de potência | — | 50,78% → 11,84% | 362,32 → 158,74 |
| Painéis | — | 35,43% → 11,47% | 364,98 → 165,85 |
| Trocas de área | — | 65,86% → 25,09% | 402,17 → 171,48 |

Na condução, o nativo usou **35,4% menos CPU e 61,8% menos memória**.
A taxa exibida ficou **1,25 FPS abaixo** do WebView. O SurfaceFlinger
contou apresentações distintas da janela nos dois segundos finais. Os
dois aplicativos registraram zero prazos perdidos em condução pelo
`gfxinfo`. No raio X, o nativo perdeu 9 de 1.128 prazos, todos na
primeira rodada, e o WebView perdeu 0 de 1.178.

| Condução | DispSync Web | FPS exibidos Web | DispSync nativo | FPS exibidos nativo |
|---|---:|---:|---:|---:|
| Rodada 1 | 58,84 Hz | 57,46 | 58,23 Hz | 55,46 |
| Rodada 2 | 57,80 Hz | 54,45 | 54,82 Hz | 53,95 |

O período nominal da tela foi de 16,67 ms. Em cada trecho, o DispSync
informou o mesmo período no início e no fim. As leituras variaram entre
trechos. Dois pontos por janela são insuficientes para atribuir toda a
diferença de FPS ao emulador. Em um teste nativo separado de 4,5 s,
o Android chamou a interface a 54,04 Hz e o Filament recebeu 243
quadros, ou 53,99 FPS, sem recusar nenhum. Os dois intervalos de
repouso produziram zero quadros 3D.

A resposta inicial mediana caiu de 47,45 para 34,70 ms nos painéis e de
48,65 para 33,15 ms nas trocas de área. Nessas trocas, o nativo perdeu
34 de 543 prazos da interface e o WebView perdeu 33 de 827. Ainda é
preciso medir na central física. Os dados das duas rodadas ficam em
`displayCadence` no [arquivo de medições](performance-android-9-native.json).
Para conferir os pares salvos, use `node scripts/compare-android9.mjs --verify --runs 2 --presentation`
com os [arquivos das duas versões](../architecture/android-shell.md#paired-android-9-measurements).

### Retomada da câmera e trajetórias

Em duas reaberturas separadas, o processo foi encerrado após sair pela
tela inicial. A comparação usou os canais RGB da região de 760 × 420
pixels em torno do carro. O índice de similaridade estrutural (SSIM)
entre o ângulo de partida e o escolhido por arraste foi de 0,677.
Na primeira reabertura, a captura da foto entre 629 e 818 ms ainda
mostrava a janela em transição. O SSIM em relação à saída foi de
0,963728 na foto e 0,999991 no 3D. Na segunda, entre 915 e 1.061 ms,
a região da foto tinha o mesmo SHA-256 dos pixels antes de sair.
O modelo ao vivo atingiu SSIM de **0,999995**. O relógio e os dados
simulados ficam fora do recorte.

Dos 59 cenários no emulador, 58 passaram de primeira. No GT, o teste
de pinça só registrou a posição inicial. O teste agora mede o instante
após o envio do quadro. O horário de sincronização usado antes pode
anteceder o gesto aplicado no mesmo quadro. Na repetição, com o mesmo
APK do app, os quatro carros chegaram em um quadro a dois terços do
raio inicial, como no WebView. O resultado da primeira tentativa está
preservado em `displayCadence.coverage.validation`.

Nas 48 trajetórias de abertura e fechamento, a maior diferença de
tempo até 99% do curso foi de 13,05 ms em relação aos registros do
WebView. O PHEV 34 girou 90° nos dois aplicativos. Chegou a 99% em
1.191,52 ms no WebView e 904,53 ms no nativo. O maior intervalo
entre amostras até esse ponto foi de 114,4 e 23,3 ms respectivamente.
O WebView completou 99% no quadro 55 em todos os carros. A inércia
nativa usa o tempo decorrido e chegou ao mesmo ponto entre os quadros
47 e 53. Os registros medem a trajetória enviada à renderização.

## Revisão nativa de 83,25 MB e WebView original em 13/12/2026

A preparação do modelo levou **276 ms no Android nativo e 3.582 ms
no WebView**, uma razão de **12,98×** entre os marcadores dos motores.
Na prévia nativa, o painel apareceu em 124 ms, a foto em 167 ms e
o carro ao vivo em **1.342 ms**. Os 21.746 ms até o fim da abertura
original incluem vídeo e animação. O fator de 12,98× vale apenas para
a preparação do modelo.

O ensaio executou o WebView de referência e depois a prévia nativa,
uma vez cada, com processos reiniciados no mesmo emulador Android 9,
PHEV 34, área Focus, modo DEMO, 1920 × 720 e 160 dpi. Cada cenário
durou dez segundos. A CPU é expressa em frações de um núcleo e a
memória é PSS. O total da Web inclui o processo de renderização.

| Cenário | FPS exibidos, Web → nativo | CPU, Web → nativo | PSS em MiB, Web → nativo |
|---|---:|---:|---:|
| Repouso | — | 19,29% → 1,83% | 337,72 → 138,00 |
| Órbita | 55,46 → 46,39 | 80,76% → 54,88% | 344,80 → 135,53 |
| Condução | 55,93 → 46,39 | 83,95% → 51,10% | 347,84 → 136,34 |
| Raio X | 55,97 → 46,89 | 83,33% → 52,66% | 332,02 → 158,98 |
| Fluxo de potência | — | 49,47% → 14,56% | 358,16 → 159,42 |
| Painéis | — | 36,64% → 9,51% | 360,93 → 164,59 |
| Trocas de área | — | 65,12% → 26,53% | 397,81 → 172,75 |

Na condução, o Android nativo usou **39,1% menos CPU** e **60,8% menos
memória**. Exibiu **9,54 FPS a menos** no histórico dos dois segundos
finais do SurfaceFlinger. A cena nativa produziu 472 quadros em dez
segundos, sem recusa de quadro pelo Filament, com intervalo mediano
de 21,20 ms e mediana de 0,43 ms para submissão. Essa última medida
termina no retorno do renderizador e exclui a espera pela exibição.

A resposta mediana foi de 43,50 ms para 32,35 ms nos painéis e de
47,80 ms para 35,65 ms nas trocas de área. Os prazos perdidos pela
interface nas trocas de área aumentaram de 13 em 413 para 24 em 302.
A variação de cadência entre rodadas e a falta de medições na central
limitam a generalização desses resultados.

## Tamanho da prévia anterior de 82,30 MB

O APK universal que passou nos 59 cenários tem **82.297.231 bytes**
(82,30 MB ou 78,48 MiB). Os 32 modelos em GLB ocupam 37,83 MB do
arquivo e as bibliotecas nativas para quatro arquiteturas ocupam
29,23 MB. Os valores usam o tamanho de cada entrada dentro do APK.

Em Armazenamento, o emulador Android 9 indicou **84,09 MB** para o
aplicativo e 105 MB no total após os testes. O total inclui 19,82 MB
de dados e 897 kB de cache. Esses dois valores variam com o uso.
Os dados da prévia ficam em `deferredGround.previewStorage` no
[arquivo de medições](performance-android-9-native.json).

## Editor, câmera e movimentos em 13/12/2026

**Os 59 cenários passaram no mesmo APK de 83.245.859 bytes**, com
o mesmo pacote de testes. A revisão manteve o identificador e a chave
da prévia e acrescentou 948.628 bytes ao arquivo. Os resultados em
modo DEMO abrangem mídia, áreas de trabalho, energia e viagens,
controles do carro, cena 3D e o percurso integrado.

A tela de armazenamento do Android 9 indicou **85,04 MB para o app**
e 107 MB no total após os testes, incluindo 20,86 MB de dados e
897 kB de cache. Os dados acumulados variam conforme o uso.

Seis testes dirigidos e outros 39 passaram antes de uma interrupção do
emulador. Na verificação da órbita, a posição inicial da câmera ficou
indisponível. As chamadas seguintes de instrumentação falharam e o
serviço de pacotes do Android parou de responder. Após reiniciar o
emulador, conferi os dois hashes SHA-256 e repeti os 14 cenários
afetados. Todos passaram. O ensaio não identifica a causa da interrupção.

Na compilação de desenvolvimento, os 510 testes unitários e as 54
verificações Node passaram. Cinco delas foram executadas separadamente
com os arquivos dos veículos. O Android Lint registrou 158 avisos e
nenhum erro.

A ação **Abrir** do menu de um widget mostra o painel sem mudar o
destino configurado para um toque comum. Cancelar a adição ou o
movimento de um widget encerra a edição e preserva a área. Ao trocar
de painel durante o fechamento, o novo painel parte da posição,
da escala e da opacidade que estavam na tela.

O teste do editor agora aguarda o processamento do toque pelo Android.
Na primeira execução, uma troca de área não recuperou a vista traseira
esperada. O teste passou na repetição com o mesmo aplicativo. A coleta
do GT também falhou ao solicitar uma captura antes de o quadro estar
pronto. A verificação agora exige que a imagem exibida corresponda ao
ângulo solicitado e que o quadro esteja estável antes da leitura.

A primeira tentativa com as novas sombras registrou apenas três quadros
antes de uma pausa no início do movimento. A revisão seguinte solicita
a compilação do material após a exibição do primeiro quadro completo.
As texturas das peças móveis continuam sendo lidas sob demanda.

### Abertura independente das portas

As capturas comparam as portas de um lado a 100% e do outro a 50%,
depois invertem os lados. O cálculo considera apenas pontos visíveis do
chão em todas as posições com mudança de opacidade de pelo menos seis
níveis quando as quatro portas passam de 50% a 100%.

| Modelo | Pontos do chão | Variação média com as quatro portas | Variação média ao inverter os lados |
|---|---:|---:|---:|
| PHEV 34, PHEV 19 e HEV, por modelo | 7.590 | 7,52 | 8,91 |
| GT | 11.960 | 7,59 | 5,41 |

Os valores medem a variação absoluta de opacidade de 0 a 255. Eles
confirmam que o lado aberto afeta a sombra. As oito imagens com posições
desiguais não têm referência Web. Nas 56 vistas com referência, as
médias globais de cor e sombra permaneceram iguais às da revisão sob
demanda na precisão apresentada. O erro médio de sombra foi de 1,51
nas 16 comparações de peças abertas.

A média do intervalo de rotação das rodas agora inclui o quadro atual e
ignora os quadros com o carro parado. O intervalo do obturador tem o
mesmo limite de 100 ms da Web. A 10 km/h, o contraste médio dos aros
foi 46,66 na revisão e 58,14 na Web.

### Cadência e posição da câmera

Nos quatro modelos, o gesto horizontal de teste girou a câmera 90° e
o vertical mudou a elevação em 36°. O gesto de pinça reduziu a distância
a dois terços do valor inicial. O movimento até a vista selecionada levou
de 1.035 a 1.050 ms.

Com o modelo parado e a órbita desligada, o renderizador não produziu
quadros em duas janelas de 4,5 s. Na janela de condução entre elas,
produziu 236 quadros em 4,5 s, ou 52,44 FPS. O teste de aberturas
produziu 1.447 quadros em 30,646 s nos mesmos 20 trechos medidos na
revisão sob demanda, que produziu 1.658 em 30,541 s. As coletas de
aberturas ocorreram em momentos diferentes antes do reinício do
emulador. Não há medição pareada para esse movimento específico.

### Comparação entre as duas prévias nativas

Depois de reiniciar o emulador, comparei a revisão de 83,25 MB com a
prévia de 82,30 MB. A ordem foi revisão, prévia, prévia e revisão, com
duas reaberturas por instalação. As medianas de abertura e de resposta
são calculadas sobre as observações individuais. Os FPS usam os últimos
dois segundos de cada janela de dez segundos no SurfaceFlinger.

| Medida | Prévia de 82,30 MB | Revisão de 83,25 MB |
|---|---:|---:|
| Primeira imagem do painel | 134,5 ms | 125,5 ms |
| Foto da última posição | 166 ms | 154,5 ms |
| Modelo preparado | 328,5 ms | 287 ms |
| Modelo 3D ao vivo | 1.335 ms | 1.333,5 ms |
| Órbita | 53,66 FPS | 54,70 FPS |
| Condução | 53,91 FPS | 55,47 FPS |
| Raio X | 52,94 FPS | 54,70 FPS |
| CPU em condução, em frações de um núcleo | 53,69% | 55,11% |
| Memória PSS em condução | 151,36 MiB | 150,03 MiB |
| Troca de área | 30,9 ms | 32,2 ms |
| Resposta dos painéis | 26,60 ms | 35,25 ms |

O modelo ao vivo apareceu praticamente no mesmo tempo. As duas versões
variaram entre rodadas, inclusive na cadência do emulador. A resposta
mediana dos painéis aumentou 8,65 ms. A proporção de quadros da interface
fora do prazo caiu de 2,11% para 1,88% nos painéis e de 4,54% para 2,32%
nas trocas de área. No raio X a revisão registrou 43 atrasos em 576
quadros na primeira janela e nenhum em 553 na segunda. A prévia não
registrou atrasos de interface no raio X. Essas medições não isolam a
causa da variação.

Para verificar a diferença de 8,65 ms nos painéis, repeti apenas esse
cenário na ordem prévia, revisão, revisão e prévia. Cada instalação
passou por duas janelas de dez segundos. A mediana das 40 ações por
versão ficou em **33,60 ms na prévia e 33,65 ms na revisão**. Aberturas
passaram de 37,65 para 35,40 ms e fechamentos de 30,95 para 32 ms.
Houve 29 prazos perdidos em 764 quadros na prévia e 18 em 763 na revisão.
A diferença da série com sete cenários não se repetiu no ensaio isolado.

Os resultados completos estão em `widgetMenuAndMotion` no
[arquivo de medições](performance-android-9-native.json). A central
física, a telemetria real e a projeção com telefone conectado continuam
sem validação.

## Carregamento das sombras sob demanda em 13/12/2026

Com o carro fechado, o Android lê o cabeçalho e 160 KiB do perfil de
sombras. A primeira abertura solicita as demais camadas e o material
de animação. A [descrição do renderizador](rendering-and-boot.md#native-lighting-and-ground-contact)
detalha como a troca de modelo afeta esse carregamento.

Comparei a revisão que lia o perfil completo ao iniciar com a que o
carrega sob demanda. A ordem foi sob demanda, completo, completo e
sob demanda, no emulador Android 9 em modo DEMO. Usei duas reaberturas
por versão e dez segundos por cenário a cada vez.

| Medida | Perfil completo | Sob demanda |
|---|---:|---:|
| Foto da posição anterior | 293 ms | 274 ms |
| Modelo 3D ao vivo | 2.640,5 ms | 2.013,5 ms |
| Resposta dos painéis | 31,10 ms | 33,25 ms |
| Quadros da interface atrasados nos painéis | 7,52% | 5,74% |
| Resposta da troca de área | 35,20 ms | 32 ms |
| Quadros da interface atrasados na troca de área | 9,00% | 9,78% |
| Condução | 46,07 FPS | 46,83 FPS |
| CPU na condução, em frações de um núcleo | 106,07% | 106,73% |
| Memória PSS na condução | 150,01 MiB | 148,37 MiB |

O tempo mediano até o modelo ao vivo caiu **627 ms** (23,7%) em relação
ao carregamento completo. Este ganho recupera a maior parte da perda
de desempenho observada com a introdução das sombras móveis. O tempo
de resposta dos painéis aumentou 2,15 ms. Os FPS usam os dois segundos
finais do histórico do SurfaceFlinger, com poucas amostras por versão.

Repeti o teste de abertura contra o APK da prévia validada em 59 cenários.
Foram quatro reaberturas por versão, duas por instalação, com a prévia
no começo e no fim da série. A foto apareceu em 321 ms na prévia e
286,5 ms sob demanda. O 3D apareceu em 2.058 ms e 2.088,5 ms,
respectivamente. Os intervalos se sobrepõem. Esses dados não demonstram
aceleração do 3D em relação ao APK da prévia.

O carregamento sob demanda manteve o erro médio de sombra em 1,51
nas 16 comparações com a Web, frente a 7,55 na prévia. O primeiro
movimento das portas até a metade durou de 412 a 432 ms, com 20 a
24 quadros produzidos. A contagem do renderizador não mede quantos
chegaram à tela. O contraste dos aros a 10 km/h foi 46,82, frente a
47,13 na prévia e 58,14 na Web.

Essa revisão passou em seis verificações dirigidas de pop-ups,
porta-malas do GT, rodas, movimento das peças, iluminação e navegação
geral. Os dados e os identificadores dos pacotes estão em
`deferredGround` no [arquivo de medições](performance-android-9-native.json).

## Sombras das peças abertas em 13/12/2026

A prévia validada nos 59 cenários serve de referência para esta revisão
em teste. O arquivo de instalação dessa prévia permanece o mesmo.
A nova versão passou em seis cenários no Android 9 DEMO, incluindo
Consumo, reabertura de suas abas, controles de abertura, movimento das
peças nas quatro versões do carro, iluminação e o percurso pelos painéis.
A bateria completa de 59 cenários ainda precisa ser repetida nesta revisão.

### Diferenças em relação à Web

A [projeção das peças](rendering-and-boot.md#native-lighting-and-ground-contact)
agora usa o modelo com a peça fechada, a meio curso e totalmente aberta.
A comparação usa a variação do canal verde no chão desde a posição
fechada. O erro médio absoluto, ponderado pelos pixels comuns, diminuiu
nas 16 comparações. Os valores abaixo usam a escala de 0 a 255.

| Movimento | Prévia validada | Revisão em teste |
|---|---:|---:|
| Quatro portas juntas | 7,52 | 1,34 |
| Porta-malas | 7,61 | 1,77 |
| Conjunto | **7,55** | **1,51** |

O erro caiu **80%** nesse recorte de 809.239 amostras de pixels. No
conjunto de 56 capturas, incluindo as posições fechadas, o erro médio
na região de sombra caiu de 2,51 para 1,68. A máscara comum depende
do par de APKs. Por isso a medida da versão de referência muda entre
as tabelas. Posições intermediárias, portas em ângulos diferentes e
movimentos simultâneos do porta-malas ainda usam aproximações.

Nos 20 trechos medidos de portas e porta-malas, o renderizador produziu
1.663 quadros em 30,445 s na prévia anterior e 1.681 em 30,392 s na nova.
As sequências foram gravadas separadamente e esses totais incluem o tempo
de animação. A cadência apresentada na tela é medida em outro ensaio.

### Desempenho no emulador

O painel de Consumo adia a primeira atualização para a pintura inicial e
reaproveita a lista de viagens ao receber os mesmos dados. A troca de
aba atualiza os controles imediatamente, inclusive em uma tela medida
antes de ser anexada à janela.

Comparei as versões na ordem nova, anterior, anterior e nova. Cada
janela de troca de área, painéis e condução durou dez segundos. As
medianas usam duas reaberturas por versão e as respostas de cada
ação. Os atrasos usam a soma dos quadros de interface nas duas
janelas. Os FPS correspondem aos dois segundos finais da condução
no histórico de apresentação do SurfaceFlinger.

| Medida | Prévia validada | Revisão em teste |
|---|---:|---:|
| Foto da última posição | 263,5 ms | 299 ms |
| Modelo 3D ao vivo | 2.005 ms | 2.541 ms |
| Resposta dos painéis | 35,15 ms | 28 ms |
| Atraso nos painéis | 7,40% | 6,31% |
| Resposta da troca de área | 29,4 ms | 36,6 ms |
| Atraso na troca de área | 11,09% | 18,10% |
| Condução | 47,74 FPS | 47,26 FPS |
| CPU na condução, em frações de um núcleo | 103,33% | 106,67% |
| Memória PSS na condução | 150,01 MiB | 153 MiB |

O modelo ao vivo demorou mais nas duas reaberturas. Houve 75 atrasos
na primeira troca de áreas da revisão nova e 28 na segunda. Os painéis
responderam mais rápido na mediana. A amostra é pequena e a diferença
de abertura ainda exige investigação. O APK aumentou 948.578 bytes.

A tentativa de capturar os aros em 256 × 256 foi descartada. A 10 km/h,
o contraste médio medido nas duas rodas de cada lado ficou em 47,04,
muito perto dos 47,13 anteriores e abaixo dos 58,14 da Web. A 30 km/h
a diferença aumentou. A captura permanece em 128 × 128.

As medições, os cenários e os identificadores dos APKs estão na seção
`openingShadows` do [arquivo de dados](performance-android-9-native.json).
A central física e o telefone conectado continuam sem verificação.

## Iluminação, reflexos e rodas em 13/12/2026

**Os 59 cenários passaram no mesmo APK nativo de prévia** em modo DEMO.
Eles incluem 5 de mídia, 12 de áreas e painéis, 11 de energia e viagens,
11 de controles do veículo, 19 de cena 3D e um percurso pelo aplicativo.
A revisão ajusta o acesso à mídia pelo widget, a reabertura de Consumo,
os atalhos de abertura e o primeiro estado do climatizador. Os novos
testes de iluminação medem os halos das lanternas e das luzes de freio
nas quatro versões do carro.

A primeira prévia passou em 58 de 59. A captura da trajetória do GT
chegou antes do primeiro quadro completo. Na prévia final, a coleta do
brilho da bateria a 15% também falhou no GT com uma espera fixa. Os dois
testes agora aguardam a imagem na posição solicitada. As repetições
incluem ajustes no pacote de testes para Android 9 e R8. O relatório
distingue o APK do app dos APKs de instrumentação.

### Diferenças de cor na cena

Comparei 14 vistas por modelo com o mesmo enquadramento da Web no
emulador Android 9 a 1920 × 720 e 160 dpi. Cada célula mostra o erro médio
absoluto por canal de cor, de 0 a 255, no Android anterior e no Android
com a nova iluminação. Quanto menor o erro, mais próximas são as cores.

| Modelo | Áreas opacas | Sombra estimada no chão | Recorte completo |
|---|---:|---:|---:|
| PHEV 34 | 18,95 → 13,54 | 22,96 → 2,46 | 6,71 → 2,53 |
| HEV | 18,39 → 13,05 | 22,97 → 2,45 | 6,63 → 2,46 |
| PHEV 19 | 18,88 → 13,53 | 23,00 → 2,48 | 6,71 → 2,53 |
| GT | 20,62 → 15,48 | 21,12 → 1,98 | 6,62 → 2,76 |
| Todos, ponderados por pixels | **19,21 → 13,90** | **22,52 → 2,35** | **6,67 → 2,57** |

O erro caiu nas 56 vistas em ambas as máscaras. A estimativa de sombra
ainda chega a 8,47 no PHEV 34 com o porta-malas aberto. A projeção de
peças móveis é aproximada. O recorte completo inclui o fundo cinza e
os vidros. Os [critérios de comparação](testing.md#native-coverage-and-limits)
explicam quais pixels entram em cada média.

### Mudança da sombra ao abrir uma peça

Comparei o chão com a peça fechada e depois com 50% e 100% do curso.
Isso separa a variação da sombra do erro já presente com o carro fechado.
Nas 16 comparações, a diferença em relação à Web caiu em nove e aumentou
em sete. No PHEV 34 com as quatro portas abertas, a intensidade
do verde no chão variou em média 9,50 níveis na Web e 1,05 no nativo.
Com o porta-malas aberto, a variação foi de 8,43 na Web, 2,67 no nativo
anterior e 1,37 no atual. A Web recalcula a projeção do conjunto quando
a peça para. O Android usa a sombra do carro fechado e uma projeção
separada para cada peça.

Nas quatro versões do carro, fechar as quatro portas levou de 822 a 839 ms.
Depois do fechamento nenhum pixel excedeu o limite de diferença em
relação à imagem nativa inicial. Esse teste avalia o retorno à posição
original, independentemente da comparação com a Web.

### Contraste das rodas

A retirada do FXAA na imagem principal recuperou detalhes dos raios
das rodas em baixa velocidade. Comparei a variação do canal verde dentro
do mesmo anel de cada roda nas duas vistas laterais do PHEV 34. A 20 km/h,
restaram **68,4% a 70,0%** do contraste a 10 km/h no nativo, frente a
**56,3% a 57,3%** na Web. O Android ainda preserva mais detalhe durante
essa transição. Sem o filtro, também podem aparecer mais serrilhados nas
bordas. Durante o movimento, cada medida reúne 16 imagens. A fase da roda
e a cadência de leitura diferem entre WebGL e TextureView.

### Desempenho entre as duas revisões nativas

No mesmo emulador, rodei a versão atual, duas vezes a anterior e de novo
a atual. Depois inverti a ordem para repetir a abertura do aplicativo,
as trocas de área e os painéis. Foram dez segundos por cenário. A tabela
mostra as medianas de quatro reaberturas por versão e de todas as ações
de cada tipo. O atraso é a proporção de quadros que perderam o prazo
de apresentação segundo o `gfxinfo` nas janelas completas. A taxa em
FPS é a mediana de duas leituras por versão dos dois segundos finais do
histórico de apresentação do SurfaceFlinger.

| Medida | Anterior | Atual |
|---|---:|---:|
| Primeiro desenho do painel | 190,5 ms | 191,5 ms |
| Foto da última posição | 290,5 ms | 238,5 ms |
| Modelo 3D ao vivo | 2.033,5 ms | 2.006 ms |
| Resposta da troca de área | 32 ms | 33,65 ms |
| Resposta dos painéis | 30,45 ms | 32,05 ms |
| Atraso nas trocas de área | 23,40% | 9,72% |
| Atraso nos painéis | 4,87% | 7,23% |
| Raio X em órbita | 46,59 FPS | 47,08 FPS |
| Atraso no raio X | 7,70% | 7,18% |
| Condução | 46,52 FPS | 46,78 FPS |
| Atraso na condução | 9,41% | 6,65% |

A foto apareceu 52 ms antes e a cena ao vivo entrou 27,5 ms antes.
A taxa de atraso nos painéis piorou nas duas ordens, de 4,22% para
7,58% na primeira série e de 5,50% para 6,86% na segunda. São 40 de
821 quadros atrasados na revisão anterior e 60 de 830 na atual. A
resposta mediana dos painéis ficou 1,6 ms mais lenta. A causa
da regressão ainda precisa ser isolada.

A taxa de atraso das trocas de área caiu de 35,85% para 9,89% na
primeira série e de 10,63% para 9,56% na segunda. Uma única janela
da versão anterior concentrou 148 atrasos em 265 quadros. Essa
variação limita a interpretação da média agregada.

A mediana de memória PSS foi de 173,12 para 173,28 MiB no raio X e de
171,88 para 171,66 MiB na condução. No raio X, o consumo de CPU passou
de 98,87% para 102,35% de um núcleo. Na condução passou de 102,59% para
102,67%. Duas amostras por versão são insuficientes para confirmar um
ganho de fluidez ou descartar uma regressão.

### Limites

As capturas e os testes de interação cobrem o emulador em modo DEMO.
Continuam pendentes os comandos e retornos reais do veículo, os serviços
multimídia do firmware, a projeção com telefone conectado e a fluidez na
central física. Os valores de cor e de contraste medem aspectos diferentes.
Nenhum deles fornece uma porcentagem de paridade do aplicativo.

Os resultados por cenário, as identificações dos APKs e as amostras
estão em `lightingValidation` no [arquivo de medições](performance-android-9-native.json).

## Gestos e trajetórias em 13/12/2026

**Os 58 cenários funcionais passaram no mesmo APK nativo** no emulador
Android 9, a 1920 × 720 e 160 dpi, com quatro CPUs virtuais em modo DEMO.
A primeira execução passou em 56. Repeti dois cenários após corrigir a
instrumentação. A soma cobre 5 testes de mídia, 12 de áreas e painéis,
11 de energia e viagens, 11 de controles do veículo, 18 de cena 3D e o
percurso completo. O resultado inclui os 13 painéis, 7 seções de ajustes
e 4 versões do carro. Ele mede a cobertura exercitada no emulador.

- A pinça simétrica terminou em um único quadro. A verificação agora aceita
  essa atualização instantânea e exige que o ângulo e o centro se mantenham.
  O teste continua exigindo quadros intermediários nas animações contínuas.
- Em uma roda da vista esquerda, o contraste a 20 km/h ficou em 82,4% do
  valor a 10 km/h, acima do limite de 80%. A repetição mediu 78,6% nessa
  roda. Foram 16 amostras por velocidade em intervalos variados, em lugar
  das cinco amostras em intervalos fixos. As quatro rodas passaram com
  os limites originais. O resultado perto do limite merece acompanhamento.

### Comparação com a versão Web

Gravei uma sequência por modelo em cada implementação. São quatro
movimentos de câmera e doze trajetórias de peças por modelo. Os dois
visualizadores receberam eventos de toque sintéticos. Para as aberturas,
o teste alterou os alvos diretamente. A leitura ocorre na renderização,
antes da apresentação na tela. Os números indicam a trajetória do modelo
e da câmera. A latência do toque físico e a aparência final da imagem
precisam de verificações próprias.

| Modelo | Giro até 90% no Web | Giro até 90% no Android | Vista de três quartos no Web | Vista de três quartos no Android | Maior diferença no fim de uma abertura ou fechamento |
|---|---:|---:|---:|---:|---:|
| PHEV 34 | 707 ms | 432 ms | 1.033 ms | 1.048 ms | 22,76 ms |
| HEV | 505 ms | 428 ms | 1.046 ms | 1.043 ms | 9,87 ms |
| PHEV 19 | 460 ms | 443 ms | 1.031 ms | 1.040 ms | 16,24 ms |
| GT | 439 ms | 431 ms | 1.037 ms | 1.037 ms | 23,45 ms |

Um arraste de 180 px para a esquerda girou o carro em 90°. Um arraste de
72 px para baixo elevou a câmera em 36°. A diferença máxima no deslocamento
angular final foi de 0,0021°. O raio permaneceu constante durante os dois
gestos. O Web chegou a 90% do giro no 27º quadro nos quatro carros, em
tempos bem diferentes. O Android calcula a inércia pelo tempo decorrido.
No PHEV 34, a diferença instantânea no avanço chegou a 23,14 pontos
percentuais. O nativo preserva a velocidade da animação quando o Web
atrasa. Ao segurar o dedo a órbita automática pausa. Ao levantar, ela
volta a girar enquanto o arraste perde velocidade.

A pinça de 120 a 180 px reduziu o raio para dois terços nas duas versões.
O Web recebeu dois eventos separados e terminou com um deslocamento de
4,5 px em X. O Android recebeu as duas coordenadas no mesmo evento e
manteve o centro. Na verificação ortográfica adicional do PHEV 34, uma
ampliação de 12× manteve a posição física da câmera fora do capô.

As 48 trajetórias das peças incluem porta e vidro dianteiros esquerdos,
porta-malas, espelhos, teto e cortina, abrindo e fechando. A maior diferença
no tempo até 90% foi de 12,03 ms. Comparei a posição a cada 10 ms até
os dois movimentos alcançarem 99%. A maior diferença média por trajetória
foi de 1,35 ponto percentual e o maior pico foi de 2,26 pontos.
O teste visual separado verificou 56 posições nos quatro modelos.

O climatizador aceita arrastes iniciados sobre os controles de temperatura
e ventilação. Os interruptores da coluna de ajustes mantêm o estado de
acessibilidade e seguem a transição de 150 ms. A troca de área considera
o ponto médio dos dois dedos e foi testada também durante o desaparecimento
do carro. A reversão do gesto voltou a exibir o modelo.

### Desempenho e reabertura

Comparei a revisão de aberturas com esta revisão no mesmo emulador.
Na primeira série, rodei a versão atual, duas vezes a anterior e mais uma
vez a atual. Cada rodada percorreu áreas, painéis, raio X e condução, dez
segundos por cenário. Repeti apenas raio X e condução na ordem inversa.
A coluna de FPS usa a mediana de quatro leituras por versão dos dois segundos
finais do histórico de apresentação do SurfaceFlinger. As porcentagens de
atraso usam o total de quadros de interface do `gfxinfo` nas janelas
completas. A reabertura usa outra série de oito medições por versão.

| Medida | Anterior | Atual |
|---|---:|---:|
| Primeiro desenho do painel | 171 ms | 168 ms |
| Foto da última posição | 249 ms | 220 ms |
| Modelo 3D ao vivo | 1.639 ms | 1.647,5 ms |
| Resposta da troca de área | 35,9 ms | 28,5 ms |
| Resposta dos painéis | 37,75 ms | 30,1 ms |
| Taxa de atraso nas áreas | 4,66% | 3,66% |
| Taxa de atraso nos painéis | 5,30% | 3,13% |
| Raio X em órbita | 51,86 FPS | 53,20 FPS |
| Taxa de atraso no raio X | 6,04% | 12,06% |
| Condução | 52,39 FPS | 54,66 FPS |
| Taxa de atraso na condução | 11,43% | 9,97% |

Os dois ensaios de fluidez deram resultados em direções opostas. Na
primeira série, o raio X passou de 55,95 para 54,45 FPS e a condução
de 56,47 para 55,19 FPS. Na ordem inversa, o raio X passou de 46,84
para 49,09 FPS e a condução de 47,28 para 50,15 FPS. A taxa de atraso
do raio X na versão atual foi de 0,98% na primeira série e 24,41% na
segunda. A variação entre séries é grande. Ainda é preciso investigar
os atrasos do raio X sob carga e repetir na central.

Para testar a retomada, arrastei o carro para um ângulo personalizado,
saí do app, encerrei o processo e reabri a prévia. A região central de
695 × 407 pixels contém o carro inteiro. Entre a cena antes de sair e
a cena ao vivo depois da primeira reabertura, nenhum dos 282.865 pixels
ultrapassou 20 níveis de diferença média absoluta entre os três canais RGB.
Na segunda reabertura a janela do Android ainda estava crescendo aos 600 ms.
Na terceira, capturei a foto com a janela já expandida aos 950 ms e o
modelo ao vivo 1,25 s depois. Apenas 6 pixels ultrapassaram o limite entre
a foto e o modelo. Essas capturas adicionais ficaram fora da série de tempos.

### Limites desta rodada

Ainda há diferenças nos reflexos, nos vidros e nas sombras. Faltam
comparações visuais contínuas das trocas de área, da iluminação, do ar
e do brilho do raio X. A confirmação dos comandos pelo Impulse, a
permissão tardia de armazenamento, a captura de áudio e a reconexão de
Android Auto, USB e CarPlay exigem a central e os dispositivos reais.

Os resultados, os hashes e as duas tentativas estão em `motionPathValidation`
no [arquivo de medições](performance-android-9-native.json). Consulte as
[instruções de reprodução](testing.md#native-coverage-and-limits).
Passaram 496 testes JVM e 51 testes Node, incluindo cinco com os assets
externos. O lint registrou zero erros e 158 avisos. A versão de produção
inclui 32 arquivos GLB. O R8 removeu a leitura de diagnóstico por quadro.

## Aberturas, iluminação e câmera em 13/12/2026

A prévia nativa passou nos **57 cenários funcionais** do emulador Android 9.
A execução usou o mesmo par de APKs do começo ao fim, em modo DEMO,
a 1920 × 720 e 160 dpi. Cada cenário abriu um processo novo. As 14 posições
por modelo totalizam 56 capturas nativas e 56 do original. Os resultados
cobrem os casos testados. Ainda faltam verificações visuais e no veículo.

| Grupo | Aprovados |
|---|---:|
| Mídia e projeção | 5/5 |
| Áreas e painéis | 12/12 |
| Energia e viagens | 11/11 |
| Controles do carro | 11/11 |
| Modelo 3D e luzes | 17/17 |
| Percurso completo | 1/1 |

### Movimento real na cena

O primeiro teste do GT registrou **zero pixels alterados** tanto na metade
da abertura das portas como no final. O renderizador tinha produzido 25
quadros em cada trecho. O comando chegou, mas as portas ficaram paradas.
Os nomes das quatro peças no GLB usam letras maiúsculas, e a busca do
Filament diferencia maiúsculas de minúsculas. A correção usa os identificadores
originais também para a lanterna central do porta-malas. Um teste lê os
arquivos 3D e verifica a correspondência das peças em cada carroceria.

A tabela conta pixels da cena nativa que mudaram em relação à posição
inicial de cada vista. O teste considera uma diferença maior que 20 níveis
na opacidade ou no verde pré-multiplicado. Para a inclinação e abertura do
teto, a referência é o teto fechado com a cortina recolhida.

| Modelo | Portas a 50% | Portas a 100% | Espelhos | Tampa a 100% | Vidros | Cortina | Teto inclinado | Teto aberto |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| PHEV 34 | 14.921 | 19.029 | 559 | 12.512 | 3.493 | 11.888 | 115 | 3.598 |
| GT | 14.684 | 18.386 | 75 | 14.927 | 3.352 | 6.731 | 67 | 5.073 |
| HEV | 14.923 | 19.052 | 561 | 12.513 | 3.493 | 11.888 | 115 | 3.599 |
| PHEV 19 | 14.897 | 19.059 | 561 | 12.513 | 3.493 | 11.888 | 115 | 3.599 |

A contagem caiu para zero nos quatro modelos quando as portas voltaram
à posição inicial. As vistas comparadas foram `frontTopSide`, `rearSide`,
`side` e `topSide`, de dia, a 30°. A referência WebView foi capturada
diretamente do canvas depois de cada comando. A versão nativa foi lida
da textura exibida. As cenas têm relógios independentes. As posições
intermediárias foram solicitadas nos controles. A comparação mostra
a geometria nessas posições e ainda deixa em aberto a sincronização
das animações de ponta a ponta.

Também comparei as regiões que se moveram em cada versão. Dividi a área
comum pela união das duas regiões, na grade de 1920 × 720. A cortina teve
entre 96,4% e 98,7% de sobreposição e os vidros entre 77,8% e 90,4%.
A inclinação do teto do GT teve 19,5%. Essa mudança é pequena e sensível
a bordas e reflexos, com 37 pixels na referência e 67 na prévia. A medida
inclui os efeitos de iluminação e do fundo. Ela não representa uma taxa
de paridade do aplicativo.

### Câmera e controles

A câmera automática passou a usar o enquadramento das vistas do menu.
O teste compara altura, posição horizontal, ângulos e distância do alvo
com a cortina, a tampa e as portas abertas em sequência. Confere ainda
a órbita, a espera de dois segundos e a volta à vista anterior. A troca
entre 25° e 50° de campo de visão preservou a escala do alvo dentro
da tolerância de 1% na vista frontal e depois de girar o carro.

O atalho de câmera acompanha os pontos do carro. Um novo toque durante
os 350 ms de desaparecimento cancela a ocultação. O teste parte do
porta-malas fechado para evitar que o ciclo de demonstração inverta o
comando esperado. A leitura usa a posição vinculada ao quadro exibido,
inclusive quando o Android informa a troca da textura antes de exibi-la.

O arraste entre áreas, a troca de papel de parede e a indicação de posição
do teto durante o movimento também foram verificados. Os testes Java cobrem
a regra do farol alto na cena e o contraste automático enquanto a imagem
do papel de parede carrega.

### Brilho da bateria

No PHEV 34, comparei a bateria em repouso a 88% na vista `frontTopSide`.
A amostra cobre x de 691 a 1239 e y de 217 a 516. Conta o verde que supera
o vermelho em mais de 20 níveis e o azul em mais de 18.

| Versão | Pixels verdes | Mediana RGB |
|---|---:|---:|
| WebView | 1.831 | 97, 232, 144 |
| Nativa anterior | 1.698 | 147, 220, 146 |
| Nativa atual | 1.812 | 99, 229, 143 |

O filtro guarda no canal verde a luz em torno das células e no canal
alfa o peso da correção de cor no centro. A leitura de diagnóstico agora
preserva o verde mesmo onde esse peso é zero. Essa leitura só ocorre
durante o teste. Os quatro modelos passaram nas verificações de carga
baixa, carga cheia, zero e regeneração.

### Desempenho entre revisões nativas

Comparei a revisão de mídia e a revisão atual no mesmo emulador.
A ordem foi atual, anterior, anterior e atual.
Além dos dois ensaios gerais por revisão, repeti a abertura em quatro
blocos de quatro, na mesma ordem.
A tabela usa a mediana das oito reaberturas de cada revisão.
Para os demais cenários usei duas execuções de dez segundos por versão.
Os tempos e FPS são medianas. A taxa de quadros atrasados soma as duas
amostras por versão. A CPU usa 100% por núcleo.

| Medida | Revisão anterior | Revisão atual |
|---|---:|---:|
| Foto salva | 226,5 ms | 218,5 ms |
| Modelo 3D ao vivo | 1.615,5 ms | 1.590 ms |
| Troca de área · resposta | 38,7 ms | 31,1 ms |
| Troca de área · quadros atrasados | 16,01% | 3,67% |
| Troca de área · CPU | 40,14% | 37,26% |
| Troca de área · memória PSS | 141,38 MiB | 143,81 MiB |
| Painéis · resposta | 35,95 ms | 32 ms |
| Painéis · quadros atrasados | 2,08% | 1,45% |
| Painéis · CPU | 7,14% | 8,23% |
| Painéis · memória PSS | 153,95 MiB | 157 MiB |
| Raio X em órbita · apresentação | 52,15 FPS | 55,44 FPS |
| Raio X em órbita · quadros atrasados | 0,29% | 0,62% |
| Raio X em órbita · CPU | 89,4% | 94,72% |
| Raio X em órbita · memória PSS | 170,6 MiB | 173,68 MiB |
| Condução · apresentação | 52,41 FPS | 55,66 FPS |
| Condução · quadros atrasados | 0,76% | 0,18% |
| Condução · CPU | 88,63% | 97,64% |
| Condução · memória PSS | 169,76 MiB | 172,58 MiB |

Nos dois ensaios gerais por revisão, as medianas da foto e do modelo
ao vivo aumentaram de 200,5 para 241 ms e de 1.585 para 1.649 ms.
As 16 reaberturas adicionais inverteram essa diferença. Os intervalos
se sobrepõem. Na revisão atual, a foto apareceu entre 199 e 272 ms
e o carro ao vivo entre 1.523 e 1.737 ms. Os dados não sustentam
uma conclusão firme sobre a velocidade de abertura.

Em uma verificação separada, girei o carro, aguardei os marcadores
desaparecerem e reabri a prévia depois de encerrar o processo. A foto
salva apareceu em 255 ms e a retomada terminou em 1.668 ms. Comparei
o modelo ao vivo antes de sair e após a retomada, na região de 695 × 407
pixels iniciada em (608, 85). Em 32 dos 282.865 pixels, a média das
diferenças absolutas nos três canais RGB ultrapassou 20 níveis de 255.

Nesta rodada, a troca de área levou 7,6 ms a menos e a condução apresentou
mais 3,25 FPS. O custo de CPU em condução subiu 9,01 pontos percentuais
e o de memória PSS subiu 2,82 MiB. No raio X houve sete quadros de interface
fora do prazo em 1.137, ante três em 1.047 na revisão anterior.
As amostras curtas descrevem este emulador.

### Limites da verificação

- Os reflexos, os vidros e as sombras ainda têm diferenças visíveis.
  Falta comparar sequências contínuas de luzes, câmeras e trocas de área
  nas quatro versões do carro.
- A confirmação de comandos pelo Impulse e a recuperação de preferências
  após a liberação tardia do armazenamento exigem a central real.
- Acesso a sessões de outros apps, captura de áudio e reconexão de Android
  Auto, USB e CarPlay dependem de dispositivos conectados.

A compilação de produção contém 32 GLBs. A inspeção não encontrou HTML,
JavaScript, WebAssembly nem o vídeo de abertura entre os recursos do APK.
Passaram os 486 testes JVM e os 50 testes Node, cinco deles com o pacote
externo de recursos. O lint terminou sem erros e com 156 avisos.

O campo `openingValidation` do [arquivo de medições](performance-android-9-native.json)
contém os identificadores dos APKs, os resultados de cada cenário, os tempos,
a contagem de quadros, as assinaturas das imagens e as medições individuais.
O [roteiro de testes](testing.md#native-coverage-and-limits) descreve a reprodução.

## Cobertura funcional e mídia em 13/12/2026

A prévia nativa passou nos **56 cenários funcionais** no Android 9 em modo
DEMO, a 1920 × 720 e 160 dpi. O resultado mede os cenários disponíveis
no emulador. Ainda há diferenças de imagem e verificações que dependem
do carro e de telefones conectados.

| Área | Cenários aprovados |
|---|---:|
| Mídia e projeção | 5/5 |
| Áreas e painéis | 12/12 |
| Energia e viagens | 11/11 |
| Controles do carro | 10/10 |
| Modelo 3D e luzes | 17/17 |
| Percurso completo | 1/1 |

O [roteiro de testes](testing.md#native-coverage-and-limits) roda em um
processo novo por cenário, com as preferências da prévia. A primeira rodada
aprovou 54 de 56 cenários. A segunda repetiu todos com a correção do toque
e as medições de imagem atualizadas. Cada rodada verificou os hashes dos
dois APKs no início e no fim. O percurso completo abriu
13 painéis, sete seções de ajustes e quatro modelos. A comparação dos
catálogos cobre os 11 tipos de widget, as 54 combinações de tipo e tamanho
e as 12 ações primárias da barra inferior.

A compilação de produção contém 32 arquivos GLB. A inspeção do APK não
encontrou HTML, JavaScript, WebAssembly ou vídeo de abertura. Os 474 testes
JVM passaram. Os 49 testes Node também passaram, 45 na árvore de trabalho
e quatro com os recursos externos do projeto. O lint terminou sem erros
e com 156 avisos.

### Reprodução e troca de fonte

Duas sessões privadas do Android forneceram os dados ao cartão de mídia.
Mover a reprodução pausada de 3 para 42 segundos preservou a capa e o
título. O teste confirmou reproduzir, pausar, avançar e voltar. Os dois
eventos do botão combinado chegaram à segunda sessão. Atualizações da
sessão antiga foram ignoradas. Durante a medição, o avanço da música
não gerou nenhum quadro adicional do carro estacionado.

O teste de projeção usou faixas simuladas de Android Auto, USB e CarPlay.
Uma atualização vazia do CarPlay manteve a música até quatro segundos
desde a última faixa válida. Outra atualização vazia não prorrogou o prazo.
Uma nova música substituiu a anterior. Desconectar removeu a faixa de
imediato.

### Rodas e seleção de neblina

Os dois testes que falharam na primeira rodada usavam coordenadas da
câmera antiga. A vista lateral centralizada do PHEV 34 em 1920 × 720 mostra
as rodas em (843, 412) e (1076, 412). A medição de contraste passou a
considerar os raios dos aros entre 4 e 16 pixels do centro. Os mesmos
limites de detalhe e desfoque valem para os dois lados do carro a 0, 6,
8, 10, 20 e 30 km/h e após a parada.

No PHEV 34, a lente traseira central ocupa uma linha na imagem. O cálculo
anterior dividia a coordenada pela altura da tela em ponto flutuante e
depois multiplicava pela altura do buffer. O toque em y = 426 virava
425,99997 e selecionava a linha 425. A correção multiplica antes de
dividir e preserva o pixel 426. O teste toca o vidro como controle negativo,
desmarca e restaura o emissor dianteiro de fábrica e seleciona uma face
traseira tanto no PHEV 34 quanto no GT.

### Bateria e luzes

As três primeiras colunas numéricas contam pixels no filtro de brilho da
bateria. A última conta quadros até detectar a mudança de imagem durante a
regeneração dianteira a 60% de carga. A janela varia com a leitura da
imagem. A contagem serve para confirmar movimento.

| Modelo | Carga a 15% | Carga a 100% | Regeneração a 0% | Quadros a 60% |
|---|---:|---:|---:|---:|
| PHEV 34 | 65 | 319 | 0 | 10 |
| PHEV 19 | 51 | 218 | 0 | 10 |
| HEV | 5 | 53 | 0 | 12 |
| GT | 66 | 312 | 0 | 12 |

Nos quatro modelos passaram as 12 verificações da faixa dos faróis baixos
à noite e das luzes de ré de dia e à noite. O cálculo agora usa a largura
da tela para espaçar as amostras. O alcance permanece em 224 pixels de
cada lado mesmo quando o renderizador reduz a resolução durante o movimento.

No PHEV 34, a bateria em repouso ficou mais próxima do preenchimento da
referência. A medição usa a câmera `frontTopSide`, carga de 88% e o retângulo
x = 691 a 1239 e y = 217 a 516. Um pixel conta quando o verde supera o
vermelho em mais de 20 níveis e o azul em mais de 18.

| Versão | Pixels verdes | Mediana RGB |
|---|---:|---|
| WebView | 1.831 | 97, 232, 144 |
| Nativa anterior | 1.598 | 159, 223, 141 |
| Nativa atual | 1.698 | 147, 220, 146 |

O teto começou na linha 251 na referência e na 252 na prévia. As imagens
têm instantes e fases de animação independentes. O brilho, a saturação,
as sombras e os reflexos ainda diferem.

### Desempenho da revisão de mídia

Comparei as duas versões nativas com R8 no mesmo emulador, com quatro
vCPUs e GPU do computador. A ordem foi atual, anterior, anterior, atual.
Cada execução mediu a retomada após encerrar o processo e quatro cenários
de dez segundos. As tabelas usam medianas, exceto os prazos perdidos, que
somam as duas execuções. A CPU usa 100% por núcleo.

| Cenário | Medida | Anterior | Atual |
|---|---|---:|---:|
| Retomada | Painel | 176 ms | 170,5 ms |
| Retomada | Foto salva | 225 ms | 214 ms |
| Retomada | Modelo ao vivo | 1.556,5 ms | 1.620 ms |
| Troca de área | Resposta | 32,15 ms | 30,9 ms |
| Troca de área | CPU | 37,08% | 34,06% |
| Troca de área | Memória PSS | 141,53 MiB | 142,42 MiB |
| Troca de área | Prazos perdidos | 51/643 | 24/626 |
| Abrir e fechar painéis | Resposta | 30,2 ms | 29,45 ms |
| Abrir e fechar painéis | CPU | 8,1% | 9,2% |
| Abrir e fechar painéis | Memória PSS | 155,49 MiB | 155,6 MiB |
| Abrir e fechar painéis | Prazos perdidos | 3/413 | 11/423 |
| Raio X em órbita | FPS exibidos | 54,93 | 55,97 |
| Raio X em órbita | CPU | 84,21% | 88,89% |
| Raio X em órbita | Memória PSS | 171,93 MiB | 171,96 MiB |
| Raio X em órbita | Prazos perdidos | 7/1.123 | 44/1.141 |
| Condução | FPS exibidos | 55,21 | 54,2 |
| Condução | CPU | 84,87% | 91,34% |
| Condução | Memória PSS | 170,65 MiB | 170,82 MiB |
| Condução | Prazos perdidos | 2/1.124 | 13/1.138 |

A foto apareceu 11 ms antes e o modelo ao vivo demorou 63,5 ms a mais.
Na troca de área, a parcela de quadros que perderam o prazo caiu de 7,93%
para 3,83%. Nos painéis, subiu de 0,73% para 2,60%. O raio X teve FPS
maiores, mas perdeu mais prazos. Os 44 atrasos da versão atual ocorreram
na última execução. Em condução, a taxa caiu cerca de um quadro por
segundo e o uso de CPU subiu. Os dados ainda não permitem afirmar que
a revisão preservou a fluidez em todos os cenários.

O tempo de resposta vai do comando à segunda chamada do `Choreographer`.
São oito trocas de área e vinte ações de painel por versão. Os FPS vêm da
janela final de apresentação do `SurfaceFlinger`. O `gfxinfo` cobre os dez
segundos completos. Duas amostras por versão limitam as conclusões sobre
mudanças pequenas. Os tempos da central física ainda precisam de medição.

### O que falta validar

- Comparar o movimento das câmeras, aberturas, iluminação e transições de
  área nas quatro versões do carro com a referência original.
- Na central, confirmar os retornos do Impulse e a recuperação das
  preferências quando o usuário libera o armazenamento depois da abertura.
- Verificar a descoberta das sessões de outros apps, a captura de áudio e
  a reconexão de Android Auto, USB e CarPlay com dispositivos reais.

O campo `mediaSessionValidation` do [arquivo de medições](performance-android-9-native.json)
reúne os cenários, hashes, contagens e amostras individuais.

## Raio X, fluxo de ar e troca de área em 13/12/2026

O teste geral abriu 13 painéis, sete seções de ajustes e quatro modelos.
O catálogo continua com 11 tipos de widget, 54 combinações de tipo e
tamanho e 12 cartões. Essa contagem mede a disponibilidade dos itens.
Ainda faltam comparações das animações nos quatro modelos e testes com a
central física, o Impulse e dispositivos de mídia e projeção conectados.

### Comparação visual no PHEV 34

Capturei a carroceria e seis estados do raio X em modo de demonstração.
Usei o Android 9 a 1920 × 720 e 160 dpi, a câmera `frontTopSide` e 88% de
carga no raio X. Os seis estados foram repouso, tração elétrica nos dois
eixos, fluxo misto, regeneração traseira, carga externa e motor acionando
o gerador. As fases das animações não estavam sincronizadas. O relógio,
o roteiro e a fonte de autonomia variaram entre as capturas.

A câmera de fábrica passou a centralizar o carro na altura da tela.
O teto começava na linha 149 do Android e na 251 do WebView. Com o
ajuste, começou na linha 252 do Android. A região de busca vai de
x = 691 a 1239 e y = 48 a 516, a partir do topo esquerdo. O primeiro pixel cuja média
RGB arredondada ficou abaixo de 124 marca o início do teto nesse fundo.
A medição vale para essa vista. Ainda há diferenças de cor na bateria,
no brilho dos motores, na sombra e nos reflexos.

Nas duas regiões sobre as rodas visíveis, a tração elétrica acrescentou
azul em 280 pixels na frente e 578 atrás. A regeneração traseira ativou
620 pixels verdes atrás e manteve a frente sem tração. O gerador em
repouso manteve ambas as regiões sem setas. As contagens comparam o
quadro ativo com o quadro em repouso. Não representam uma nota visual.

O cenário `wind` detectou os três rastros a 68 km/h no HEV e no GT.
Em repouso e a 39 km/h não havia rastros. O controle com a versão anterior
excedeu a tolerância de 10 níveis de alfa fora do veículo. A nova versão
preserva a transparência dentro dessa tolerância. `desktopswipe` verificou
o cancelamento e a reversão do arraste. `powerwidgets` cobriu os seis
tamanhos, o histórico e os caminhos do gerador. `rangewidget` distinguiu
a ausência de leitura de combustível do valor zero.

As 12 verificações de iluminação passaram no PHEV 34, GT, HEV e PHEV 19.
O teste `streaktrims` alternou o filtro nos faróis baixos à noite e nas
luzes de ré de dia e à noite. No GT, a faixa frontal ocupou uma linha
na máscara. A redução do quadro para 960 pixels de largura perdia o
ganho de azul. A comparação em resolução integral detectou esse ganho
em 172 dos 286 pixels avaliados. O teste também considera o intervalo
de oito pixels entre amostras do filtro e exige que a faixa desapareça
quando a carroceria encobre a luz.

### Medições entre versões nativas

Comparei a prévia anterior dos seletores com a revisão de animações.
Usei R8, quatro vCPUs, GPU do computador e as mesmas preferências. A ordem
foi nova, anterior, anterior, nova. Em cada instalação, encerrei o processo,
medi a retomada com a foto salva e rodei quatro cenários de dez segundos
na ordem da tabela. Cada versão tem duas amostras por cenário.

| Cenário | Medida | Anterior | Nova |
|---|---|---:|---:|
| Retomada | Primeiro desenho da foto | 146,5 ms | 182,5 ms |
| Retomada | Modelo ao vivo | 1.460 ms | 1.494 ms |
| Troca de área | Resposta mediana | 31,6 ms | 29,4 ms |
| Troca de área | Prazos perdidos | 17/635 | 20/636 |
| Painel de energia | CPU | 17,51% | 7,54% |
| Painel de energia | Quadros da interface | 742 | 461 |
| Raio X em órbita | FPS exibidos | 51,42 | 53,19 |
| Raio X em órbita | CPU | 74,22% | 78,22% |
| Raio X em órbita | Prazos perdidos | 2/1.050 | 93/1.082 |
| Condução | FPS exibidos | 51,93 | 53,20 |
| Condução | CPU | 71,19% | 78,91% |
| Condução | Memória PSS | 169,30 MiB | 168,35 MiB |
| Condução | Prazos perdidos | 0/1.049 | 95/1.081 |

A resposta usa oito trocas por versão, do comando à segunda chamada do
`Choreographer`. Os FPS são a média das janelas finais de apresentação
medidas pelo `SurfaceFlinger`. A CPU usa 100% por núcleo. O `gfxinfo`
conta os prazos perdidos ao longo dos dez segundos. Todos os atrasos de
raio X e condução da nova versão ocorreram na primeira execução. O custo
de CPU aumentou nos dois cenários. A queda de CPU em Energia coincidiu
com menos desenhos da interface e estados de demonstração diferentes.
A variação entre execuções impede concluir que a fluidez foi preservada.

### Repetição com a cor final das rodas

Depois de ajustar a mistura das cores do pneu, repeti os quatro cenários
uma vez na versão anterior e uma vez na final. A foto apareceu antes do
modelo ao vivo nas seis retomadas das duas séries. Nesta última dupla,
o Android exibiu a foto em 231 ms e 182 ms, respectivamente.
O modelo ao vivo apareceu em 1.496 ms e 1.535 ms.

| Medida | Anterior | Final |
|---|---:|---:|
| Troca de área, resposta mediana | 26,60 ms | 31,45 ms |
| Troca de área, prazos perdidos | 19/318 | 37/314 |
| Energia, CPU | 6,01% | 6,43% |
| Raio X, FPS exibidos | 52,88 | 52,94 |
| Raio X, CPU | 88,66% | 71,73% |
| Raio X, prazos perdidos | 75/549 | 0/537 |
| Condução, FPS exibidos | 54,41 | 53,45 |
| Condução, CPU | 85,23% | 73,94% |
| Condução, memória PSS | 169,74 MiB | 168,72 MiB |
| Condução, prazos perdidos | 75/548 | 1/537 |

Nesta dupla, a própria versão anterior registrou 75 atrasos na condução,
ante zero nos dois intervalos anteriores. Não há amostras suficientes para
atribuir a diferença de fluidez à mudança de cor ou prever o resultado
na central física. Os dados, os hashes dos APKs e as verificações visuais
estão em `airflowValidation` no [arquivo de medições](performance-android-9-native.json).

## Seletores de apps, galeria, gráficos e aberturas em 12/12/2026

Comparei duas prévias nativas com R8, no mesmo emulador Android 9 com
1920 × 720, 160 dpi, quatro vCPUs e GPU do computador. A referência é o
APK da revisão dos widgets descrita abaixo. A nova versão inclui os
seletores de aplicativos, a galeria de papéis de parede, o editor
de gráficos e as correções de movimento das aberturas.

Nas doze retomadas, a foto salva apareceu antes do modelo ao vivo.
A versão nova levou **177 ms até a foto** e **1.475 ms até a troca pelo
3D**. A tabela usa a mediana das seis retomadas de cada versão.

| Marco desde a abertura | Anterior | Nova |
|---|---:|---:|
| Primeiro desenho do painel | 145 ms | 143,5 ms |
| Primeiro desenho da foto salva | 173,5 ms | 177 ms |
| Modelo pronto | 350,5 ms | 353 ms |
| Primeiro quadro enviado | 363 ms | 363,5 ms |
| Modelo ao vivo no lugar da foto | 1.468,5 ms | 1.475 ms |

O tempo até o modelo ao vivo variou de 1.409 a 1.491 ms na versão anterior
e de 1.428 a 1.527 ms na nova. A diferença de 6,5 ms entre as medianas é
pequena diante dessa variação. O teste de retomada verifica a ordem de
exibição da foto e do modelo. A comparação da posição do carro por imagem
está na seção sobre a revisão dos widgets, com os APKs usados naquela medição.

### Desempenho durante o uso

Na troca de área, a proporção de quadros que perderam o prazo caiu de
**9,9% para 2,8%**. A resposta mediana aumentou 1,50 ms nessa transição
e 0,50 ms nos painéis. Na condução, a versão nova exibiu **3,1% menos
quadros por segundo** na média das quatro janelas de cada APK.

| Cenário | Medida | Anterior | Nova |
|---|---|---:|---:|
| Troca de área | Resposta mediana | 33,85 ms | 35,35 ms |
| Troca de área | Prazos perdidos | 121/1.226 | 35/1.259 |
| Troca de área | CPU | 29,01% | 28,82% |
| Troca de área | Memória PSS | 141,10 MiB | 143,04 MiB |
| Painéis | Resposta mediana | 31,00 ms | 31,50 ms |
| Painéis | Prazos perdidos | 2/891 | 2/823 |
| Painéis | CPU | 7,61% | 7,63% |
| Painéis | Memória PSS | 154,34 MiB | 156,51 MiB |
| Condução | FPS exibidos | 55,45 | 53,70 |
| Condução | Prazos perdidos | 0/2.245 | 0/2.193 |
| Condução | CPU | 69,90% | 70,04% |
| Condução | Memória PSS | 148,57 MiB | 150,72 MiB |

Na primeira série, a média da condução passou de 56,22 para 52,69 FPS.
Com a ordem invertida, passou de 54,68 para 54,71 FPS. O Android registrou
zero prazos perdidos na condução das duas versões. Esse contador se refere
aos quadros que a interface produziu. Ele pode ficar em zero mesmo quando
o sistema exibe menos de 60 quadros por segundo.

O custo de CPU por quadro 3D enviado passou de 12,45 para 12,78 ms. O
tempo médio na tarefa de preparação e envio do quadro passou de 0,65 para
0,61 ms. A primeira medida inclui todas as threads do processo. A segunda
cobre o trecho do renderizador até o retorno de `endFrame`. A diferença
entre as séries impede atribuir a queda de FPS a um componente específico.
Essa medição não permite garantir desempenho idêntico ao da versão anterior.

Em uma verificação separada de 4,5 s por estado, contei as chamadas do
`Choreographer` na interface e os quadros enviados pelo renderizador. Na
condução, a versão anterior enviou 49,33 FPS com 49,39 chamadas por segundo
e a nova enviou 49,08 FPS com 49,16 chamadas por segundo. Ambas enviaram
zero quadros 3D em repouso, antes e depois da condução. Essa verificação
indica que o renderizador acompanhou o ritmo do Android nesses intervalos.
Ela não mede a apresentação dos quadros na tela.

### Como medi

Usei o PHEV 34 em modo de demonstração, com o mesmo pacote de prévia e
preferências preservadas. Cada instalação passou por uma retomada com
encerramento do processo na primeira série e duas na segunda. Em seguida
medi dez segundos de troca de área, dez de painéis e dez de condução.
Na primeira série a ordem foi nova, anterior, anterior, nova. Na segunda
inverti a ordem. Cada versão teve seis retomadas e quatro janelas de
medição por cenário.

A resposta vai do comando à segunda chamada do `Choreographer`. Agrupei
16 trocas de área e 40 ações de painel por versão. Os FPS exibidos vêm do
`SurfaceFlinger` nos dois segundos finais de cada janela de condução.
Os prazos perdidos vêm do `dumpsys gfxinfo`. CPU, memória e FPS são
médias de quatro execuções por versão, com 100% de CPU por núcleo.
Os testes de desempenho dos painéis alternam Clima, Consumo, Condução,
Autonomia e Energia.
Os testes funcionais dos seletores e do editor são separados. Os tempos
da tabela não medem a abertura individual de cada editor.

### Verificações de paridade

O teste `defaultapps` falhou na implementação antiga por falta da grade
de oito colunas no Focus. A versão nova passou nas verificações de
escolha, destaque, fechamento e limpeza independente de mídia e navegação.
O teste geral verificou ícones de 52 dp e nomes de até duas linhas nos
dois lados das divisões 1:1, 2:1 e 1:2.

O cenário `editorgallery` usou 40 favoritos locais e uma grade de widgets
cheia. O cenário `graphs` verificou a troca de eixos, as réguas, o estilo
de pontos, a prévia do visualizador, o arraste do editor e a cor da barra
de regeneração com potência simulada de −24 kW no primeiro eixo.

O cenário `openingtiming` usou um gravador de comandos com respostas
simuladas. Cada vidro pode confirmar sua posição separadamente. Os prazos
de espera são de 3,6 s para os vidros e 6,4 s para o porta-malas. O teste
também inverteu o teto e a cortina durante a abertura. A duração desses
prazos inclui a tolerância para a resposta do veículo.

O teste `gthatch` manteve a câmera fixa numa vista traseira do GT.
A borda superior da traseira saiu da linha 183, chegou à linha 167
após 3 s de abertura, atingiu a linha 99 aos 6,55 s e voltou à linha
183 após o fechamento. O ponto mais alto da carroceria passou pelas
linhas 169, 167, 99 e 169. A diferença entre os dois contornos mostra
por que observar apenas o teto deixaria escapar o início do movimento.

### O que falta para confirmar paridade

O catálogo nativo tem os 11 tipos de widget, as 54 combinações de tipo
e tamanho e os 12 cartões do original. Abriram os 13 painéis e as sete
seções de ajustes do teste geral. Os quatro modelos carregaram. A contagem
mede a disponibilidade desses itens. O total de interações e animações
possíveis em cada item ainda não foi contabilizado.

| Frente | Evidência disponível | Pendente |
|---|---|---|
| Interface e animação | Comparação de 11 telas em repouso, amostras das transições de seis painéis e percurso da tampa do GT | Comparar os movimentos lado a lado nos quatro modelos, incluindo transições de área, reflexos, fluxo de ar e brilho do raio X. Corrigir as diferenças visuais restantes. |
| Central e veículo | Comandos gravados em teste, confirmações e respostas atrasadas simuladas | Validar a conexão com o Impulse, os retornos reais do veículo e a restauração das preferências após permissão tardia de armazenamento. |
| Mídia e projeção | Escolha de aplicativo e estados simulados de reprodução | Conferir permissões, controles de reprodução e conexão, desconexão e retomada com Android Auto e CarPlay reais. |

As amostras e os hashes dos APKs ficam em `editorValidation` no
[arquivo de medições](performance-android-9-native.json). A
[cobertura dos testes](testing.md#native-coverage-and-limits) descreve o
que depende da central física, inclusive confirmação de comandos,
projeção do telefone e controle real de mídia.

## Painéis, widgets e retomada do modelo em 12/12/2026

A prévia nativa com os widgets revisados mostrou o **painel em 164 ms**,
a **foto salva em 193 ms** e o **carro ao vivo em 1.445 ms**. São medianas
de três retornos à área Focus com o PHEV 34. Em cada tentativa, o teste
voltou à tela inicial do Android, encerrou o processo e abriu a prévia.
O modelo ficou pronto em 359 ms e o primeiro quadro foi enviado em 362 ms.
A foto permaneceu na tela até a confirmação do desenho do carro.

Em uma verificação separada, girei a câmera para uma vista frontal elevada
e comparei a região do veículo de 760 × 420 pixels com origem em (580, 60).
Na primeira saída, os marcadores estavam visíveis. A captura da foto pegou
a animação de entrada da janela do Android e a similaridade estrutural RGB
com a saída foi 0,807207. Com o modelo ao vivo foi 0,993417. Repeti a saída
no mesmo ângulo, sem os marcadores. Com a janela no lugar, o SSIM foi
**0,999852 para a foto** e **1,000000 para o modelo ao vivo**, com seis
casas decimais. O registro do app confirma que a segunda captura da foto
ocorreu entre 725 e 833 ms após o primeiro desenho, antes da troca pelo 3D.
Esses valores descrevem apenas a região e o enquadramento testados.

### Aparência e tempo de abertura

O vidro e os aros agora usam os programas glTF já carregados pelo Filament.
A refletância dos vidros e o acabamento dos aros aproximam os reflexos do
original. Ainda há diferenças no brilho do teto, nas laterais e nas rodas.
Para avaliar o custo, medi três retomadas por configuração, na ordem da
tabela, no emulador Android 9 com 1920 × 720, 160 dpi, quatro vCPUs e GPU
do computador. A coluna mostra a mediana até a retirada da foto salva.

| Configuração nativa | Carro ao vivo |
|---|---:|
| Focus antes da revisão dos widgets | 1.354 ms |
| Programas adicionais para vidro e aros | 2.157 ms |
| Mesma versão sem os dois programas adicionais | 1.442 ms |
| Apenas o programa de vidro | 2.040 ms |
| Apenas o programa dos aros | 2.051 ms |
| Versão atual com os programas glTF existentes | 1.445 ms |

A versão atual ficou 712 ms abaixo do protótipo com os dois programas e
91 ms acima da primeira versão Focus. A comparação com o Focus inicial
inclui outras mudanças de interface. A ordem fixa e as três repetições por
configuração limitam a precisão dessas diferenças.

### Fluidez antes e depois da revisão dos widgets

Comparei duas prévias nativas com R8 no mesmo emulador. A versão anterior
já tinha os painéis Focus. A atual inclui as revisões dos widgets, do
histórico de demonstração e dos materiais. Cada execução mediu dez segundos
por cenário, na ordem troca de área, painéis e condução. O tempo de resposta
vai do comando até a segunda chamada do `Choreographer`. Os FPS exibidos
vêm das apresentações do `SurfaceFlinger` nos dois segundos finais da
condução. A CPU considera o processo do app, com 100% por núcleo.

Na primeira rodada, a condução passou de 53,39 para 53,95 FPS e de 58,14%
para 69,74% de CPU. O Android registrou zero prazos perdidos na condução
das duas versões. Na troca de área, foram 26 de 310 antes e 3 de 316 depois.
Nos painéis, foram 0 de 204 antes e 3 de 217 depois.

Para conferir a variação de CPU, repeti o teste na ordem atual, anterior,
anterior, atual. Cada execução reinstalou a prévia preservando as preferências
e mediu uma retomada antes dos três cenários. A tabela usa a média das duas
execuções para CPU, memória PSS e FPS. Os tempos de resposta são as medianas
das oito trocas de área e das vinte ações de painel por versão. Os prazos
perdidos vêm do `dumpsys gfxinfo` e somam as duas execuções.

| Cenário | Medida | Anterior | Atual |
|---|---|---:|---:|
| Troca de área | Resposta | 31,95 ms | 33,20 ms |
| Troca de área | Prazos perdidos | 2/642 | 20/652 |
| Troca de área | CPU | 26,49% | 28,37% |
| Troca de área | PSS | 141,30 MiB | 142,23 MiB |
| Painéis | Resposta | 32,30 ms | 32,20 ms |
| Painéis | Prazos perdidos | 1/452 | 0/429 |
| Painéis | CPU | 7,98% | 7,06% |
| Painéis | PSS | 155,03 MiB | 155,62 MiB |
| Condução | FPS exibidos | 53,45 | 55,97 |
| Condução | Prazos perdidos | 0/1.112 | 0/1.157 |
| Condução | CPU | 65,36% | 69,41% |
| Condução | PSS | 148,78 MiB | 150,07 MiB |

A condução exibiu 4,7% mais quadros por segundo com 4,05 pontos percentuais
a mais de CPU. A média até o modelo ao vivo foi de 1.449 ms antes e
1.439 ms depois. A troca de área demorou 1,25 ms a mais na mediana e
concentrou 18 dos 20 prazos perdidos na primeira execução da versão atual.
As rodadas divergiram quanto à fluidez da troca de área. Os dados apontam
essa transição e o uso de CPU na condução como pontos a revisar.

Para repetir as janelas com os [APKs de prévia](../architecture/android-shell.md#desktop-and-card-smoke-test)
instalados e a área Focus aberta, execute os comandos abaixo em cada versão.

```sh
node scripts/native-perf.mjs --only-boot --runs 1 --resume --output retorno.json
adb shell am instrument -w -r -e scenarios pages,panels,drive -e runs 1 -e ms 10000 -e presentation true com.havalh6.viewer.nativepreview.test/com.havalh6.viewer.NativeBenchmark
```

### Controles de estabilidade e cobertura

O teste `trimswap` reproduziu uma falha nativa em `libfilament-jni.so`
na versão anterior. Depois de trocar os índices armazenados pelos IDs das
entidades e consultar os índices ao aplicar os materiais, a prévia concluiu
seis ciclos de GT, HEV, PHEV 19 e PHEV 34, com movimento da porta e do teto
a cada ciclo. O teste geral também abriu 13 painéis, sete seções de ajustes
e os quatro modelos.

O [catálogo](testing.md#native-coverage-and-limits) cobre os 11 tipos de
widget, 54 combinações de tipo e tamanho e 12 cartões da barra. O teste
`popupframes` verifica a posição, o toque e quadros intermediários de abertura
e fechamento em seis painéis. A versão atual passou nesse teste e nas
verificações de fluxo 3D, fachos dos faróis, seleção de neblina, reflexos
animados, rodas em movimento e restauração da aparência.
Ainda falta comparar as animações em todas as
condições de uso e validar telemetria, comandos, mídia e projeção na central.
As amostras, os controles e os hashes dos APKs estão em `widgetValidation`
no [arquivo de medições](performance-android-9-native.json).

## Validação dos painéis e da câmera Focus

Em 12/12/2026, o modelo ficou pronto em **307 ms** na prévia nativa e
**3.970 ms** no WebView de `8ddc460`. A razão de **12,9×** vale para os
marcadores de preparação de cada motor. A inicialização original também
inclui o vídeo e a animação de entrada. Na prévia, o painel apareceu em
140 ms, a imagem salva em 178 ms e o carro ao vivo em 1.309 ms.

O teste alternou os dois APKs uma vez, no mesmo emulador Android 9,
1920 × 720, 160 dpi, quatro vCPUs, PHEV 34, Focus e modo de demonstração.
Cada cenário durou dez segundos. Os FPS abaixo medem as apresentações
registradas pelo SurfaceFlinger no fim de cada cenário. CPU e PSS do
original incluem o renderizador.

| Cenário | FPS exibidos, Web → nativo | CPU (%), Web → nativo | PSS (MiB), Web → nativo |
|---|---:|---:|---:|
| Órbita | 55,42 → 55,93 | 105,71 → 61,18 | 349,69 → 122,45 |
| Condução | 56,97 → 54,96 | 105,49 → 63,41 | 351,41 → 122,87 |
| Raio X | 55,46 → 55,46 | 100,45 → 63,32 | 348,88 → 145,84 |

Na condução, o uso de CPU caiu 39,9% e a memória caiu 65,0%. A taxa
de apresentação ficou 2,01 FPS abaixo da referência nessa execução.
Nos painéis, a mediana entre o comando e a segunda chamada de quadro
passou de 32,60 para 30,15 ms. Ao trocar de área, passou de 37,45 para
27,85 ms. A duração da animação completa é uma medida separada.

O Android registrou 1 prazo perdido em 187 quadros dos painéis nativos e
17 em 330 quadros das trocas de área. O WebView perdeu, respectivamente,
6 em 221 e 24 em 415. Em quatro repetições isoladas de trocas de área
alternando duas versões nativas, a mesma versão com a câmera animada
perdeu 0 e 61 prazos. Essa variação impede garantir fluidez constante.

O par acima antecede as revisões seguintes dos materiais, do histórico e
dos widgets. Os dados, identificadores dos APKs e controles estão em
`focusValidation` no [arquivo de medições](performance-android-9-native.json).
Para conferir o par salvo, use `node scripts/compare-android9.mjs --verify --runs 1 --presentation`
com os [arquivos das duas versões](../architecture/android-shell.md#paired-android-9-measurements).

## Versão com iluminação seletiva e desfoque das rodas

No emulador Android 9, **o modelo ficou pronto 10,8× mais rápido** na
comparação de 12/12/2026. O WebView sinalizou o modelo em 3.661 ms e a
prévia nativa em 339 ms. Cada motor tem seu próprio marcador. O nativo
desenhou o painel em **174 ms**, a imagem salva em **217 ms** e mostrou
o modelo ao vivo em **1.366 ms**. O tempo de abertura do original inclui
um vídeo e a animação inicial, por isso a razão acima se aplica apenas à etapa
de preparação do modelo.

O teste usou um par de execuções de `8ddc460` e da prévia otimizada, com
processos reiniciados, os mesmos modelos, PHEV 34, área Focus e modo DEMO.
O emulador tinha 1920 × 720, 160 dpi e quatro vCPUs. Em cada cenário de
dez segundos, a tabela mostra WebView → nativo. CPU e PSS da referência
incluem o processo de renderização. O Android mede os prazos da janela
pelo `gfxinfo`.

| Cenário | FPS 3D | CPU (%) | PSS (MiB) | Prazos perdidos |
|---|---:|---:|---:|---:|
| Parado | 2,30 → 0,00 | 11,09 → 0,55 | 341,10 → 134,84 | 0 → 0 |
| Órbita | 57,10 → 55,80 | 98,92 → 53,95 | 350,57 → 122,82 | 41 → 0 |
| Condução | 57,07 → 55,80 | 100,85 → 56,21 | 351,87 → 123,20 | 2 → 0 |
| Raio X | 57,09 → 55,79 | 95,10 → 58,31 | 353,18 → 145,45 | 41 → 0 |
| Fluxo de energia | 2,10 → 0,00 | 56,78 → 3,07 | 360,30 → 153,34 | 40 → 0 |
| Abrir e fechar cartões | 5,20 → 0,00 | 36,01 → 4,77 | 373,03 → 149,19 | 13 → 1 |
| Trocar de área | 27,90 → 9,40 | 74,61 → 18,11 | 409,30 → 156,38 | 27 → 0 |

Em condução, o nativo consumiu **44,3% menos CPU** e **65,0% menos memória PSS**.
O tempo mediano até a segunda chamada de quadro após o comando subiu de 31,60 para 33,55 ms
nos cartões e caiu de 42,65 para 34,15 ms nas trocas de área. Essa medida
indica o início da resposta. A animação continua depois dela.

O SurfaceFlinger registra a janela completa. Nos dois segundos finais
de cada movimento, a taxa de apresentações distintas foi a seguinte.

| Cenário | FPS exibidos no WebView | FPS exibidos no nativo | Maior intervalo (ms) |
|---|---:|---:|---:|
| Órbita | 55,97 | 54,41 | 33,33 → 33,33 |
| Condução | 54,92 | 55,46 | 33,33 → 33,33 |
| Raio X | 54,96 | 54,92 | 33,33 → 33,33 |

Em três reinícios adicionais, as medianas foram 129 ms para o painel,
172 ms para a foto, 338 ms para a preparação do modelo e 1.295 ms para o
3D ao vivo. Na saída, os marcadores das portas estavam visíveis. A prévia
salva somente a camada do carro. Com esse efeito na comparação, a
similaridade estrutural RGB na região de 760 × 420 a partir de (580, 60)
foi 0,990781 para a foto e 0,990888 para o modelo ao vivo.
Após o terceiro reinício foi 0,990888. Esses valores medem a imagem
do carro no enquadramento escolhido.

Veja `glowValidation` no [arquivo de medições](performance-android-9-native.json),
[o procedimento](../architecture/android-shell.md#paired-android-9-measurements)
e [a cobertura dos testes](testing.md#native-coverage-and-limits). O desempenho
e as integrações com o carro ainda precisam de validação na central.

## Série anterior com os ajustes do painel e da vinheta

No emulador Android 9, a versão nativa preparou o modelo em **292 ms**,
contra **3.634 ms** no WebView. O ganho de **12,4×** vale para essa etapa
de uma abertura pareada. Cada motor sinaliza quando seu modelo fica pronto.
Na prévia nativa, o painel apareceu em 124 ms, a foto em 137 ms e o 3D ao
vivo em **1.280 ms**. Os 21.711 ms até o fim da abertura original incluem
o vídeo e a animação inicial. O nativo já abre no painel.

Foram comparados `8ddc460` e a prévia otimizada em 12/12/2026, com o PHEV 34
na área Focus, modo DEMO, processos reiniciados, 1920 × 720, 160 dpi e quatro
vCPUs. Cada cenário durou dez segundos. A tabela mostra WebView → Android
nativo. O lado WebView inclui o processo de renderização em CPU e PSS. Os
prazos perdidos são os registrados pelo `gfxinfo` da interface Android.

| Cenário | FPS 3D | CPU (%) | PSS (MiB) | Prazos perdidos |
|---|---:|---:|---:|---:|
| Parado | 2,40 → 0,00 | 11,70 → 0,51 | 354,02 → 129,93 | 0 → 0 |
| Órbita | 55,89 → 58,60 | 92,98 → 55,48 | 347,36 → 123,89 | 33 → 0 |
| Condução | 55,90 → 58,50 | 96,96 → 56,16 | 349,37 → 124,14 | 0 → 0 |
| Raio X | 55,85 → 58,60 | 92,12 → 58,80 | 355,57 → 145,90 | 1 → 0 |
| Fluxo de energia | 2,10 → 0,00 | 55,92 → 8,04 | 361,21 → 154,66 | 64 → 0 |
| Abrir e fechar cartões | 5,10 → 0,00 | 29,81 → 4,67 | 366,64 → 154,28 | 8 → 0 |
| Trocar de área | 27,90 → 9,00 | 70,74 → 14,35 | 386,08 → 157,56 | 34 → 0 |

A mediana para a segunda chamada de quadro após um comando caiu de
32,35 para 24,30 ms nos cartões (**24,9%**) e de 38,35 para 33,95 ms nas
trocas de área (**11,5%**). Essa medida cobre o início da resposta.
A animação prossegue depois dessa chamada.

Em condução, o nativo usou **42,1% menos CPU e 64,5% menos memória PSS**.
A cena entregou 58,50 FPS ao renderizador, 4,65% acima dos 55,90 FPS da
referência. A cena em repouso interrompeu os envios, mantendo a interface ativa.

Nos dois segundos finais de cada movimento contínuo, o SurfaceFlinger
registrou as apresentações distintas da janela principal, incluindo a
interface. Na condução, a exibição ficou **1,8% abaixo** da referência
mesmo com a taxa maior do renderizador. Em ambas as versões, o maior
intervalo entre apresentações foi de 33,33 ms nos três movimentos.

| Cenário | FPS exibidos no WebView | FPS exibidos no nativo | Intervalos acima de 25 ms |
|---|---:|---:|---:|
| Órbita | 54,45 | 55,46 | 11 → 9 |
| Condução | 55,97 | 54,96 | 8 → 10 |
| Raio X | 55,46 | 54,96 | 9 → 10 |

Em três reinícios adicionais da prévia, as medianas foram **165 ms**
para o painel, **221 ms** para a foto, **401 ms** para o modelo e **1.485 ms**
para o 3D ao vivo. A preparação do modelo variou entre 385 e 408 ms nesses
reinícios. Os tempos variam entre execuções, inclusive com o mesmo APK.

Na região do carro de 760 × 420 pixels a partir de (580, 60), a similaridade
estrutural em RGB com a saída foi 0,999993 após os três reinícios. Em outra
retomada foi 0,999747 para a foto e 0,999994 para o modelo ao vivo.

Veja os dados brutos em `dashboardValidation` no [JSON](performance-android-9-native.json),
[o procedimento de medição](../architecture/android-shell.md#paired-android-9-measurements)
e [a cobertura dos testes](testing.md#native-coverage-and-limits). O resultado
em DEMO ainda precisa de validação na central do carro.

## Custo da faixa horizontal dos faróis

No PHEV 34 em órbita à noite, o farol baixo permaneceu aceso durante quatro
pares de cinco segundos. O teste `streakperf` alternou a ordem dos pares
e mudou apenas a faixa horizontal. Antes de cada medição, a câmera voltou
à vista frontal e entrou em órbita por 3,2 segundos. O teste conferiu o
estado da textura fora da janela de medição. No mesmo emulador Android 9
em modo DEMO, as medianas foram as seguintes.

| Medida | Sem a faixa | Com a faixa |
|---|---:|---:|
| FPS do renderizador | 55,40 | 55,40 |
| FPS exibidos nos dois segundos finais | 54,16 | 54,46 |
| CPU do processo | 56,51% | 58,83% |
| Memória PSS | 123,51 MiB | 123,74 MiB |
| P99 do envio de quadros | 2,20 ms | 2,47 ms |

O custo mediano foi de **2,32 pontos percentuais de CPU** e 0,22 MiB
de PSS. O `gfxinfo` registrou zero prazos perdidos nas oito janelas.
Os FPS exibidos variaram de 53,45 a 55,46. A diferença entre medianas
ficou dentro dessa variação. O teste isola o efeito na prévia nativa
e não mede a carga da GPU da central. Veja `lampValidation` no
[arquivo de medições](performance-android-9-native.json).

## Série anterior de abertura, uso de recursos e fluidez

Na comparação de 12/12/2026, o modelo do PHEV 34 ficou pronto em **335 ms**
no Android nativo e **3.366 ms** no WebView, cerca de **10× mais rápido**
nessa etapa. Cada versão tem seu próprio marcador de modelo pronto. Na
prévia, o primeiro desenho do painel levou **116 ms** e a foto salva
apareceu em **165 ms**. O 3D ao vivo substituiu a foto em **1.322 ms**.
A referência terminou a abertura em 21.562 ms, incluindo o vídeo e a
animação inicial. O nativo abre direto no painel e restaura a última vista.
A diferença entre essas aberturas inclui a remoção do vídeo.

O teste comparou um par de execuções de `8ddc460` e da prévia otimizada
com o processo reiniciado em cada abertura. O emulador Android 9 usou
1920 × 720, 160 dpi, quatro vCPUs, área Focus e modo DEMO. As células
mostram WebView → Android nativo. Cada cenário durou dez segundos.
O WebView inclui o processo de renderização nas medidas de CPU e memória.

| Cenário | FPS 3D | CPU (%) | PSS (MiB) | Prazos perdidos |
|---|---:|---:|---:|---:|
| Parado | 2,40 → 0,00 | 21,01 → 0,52 | 342,47 → 134,87 | 7 → 0 |
| Órbita | 59,09 → 57,68 | 98,23 → 49,50 | 347,63 → 122,79 | 0 → 0 |
| Condução | 59,08 → 57,70 | 97,65 → 51,58 | 352,92 → 122,98 | 7 → 0 |
| Raio X | 59,08 → 57,69 | 94,73 → 53,83 | 357,37 → 149,78 | 0 → 0 |
| Fluxo de energia | 2,10 → 0,00 | 52,88 → 8,58 | 346,41 → 153,96 | 16 → 0 |
| Abrir e fechar cartões | 4,90 → 0,00 | 36,61 → 6,42 | 363,06 → 152,64 | 9 → 2 |
| Trocar de área | 27,89 → 9,00 | 71,16 → 15,15 | 411,55 → 155,95 | 13 → 0 |

O tempo mediano entre o comando e a segunda chamada de quadro caiu de
42,95 para 32,55 ms nos cartões e de 42,60 para 33,85 ms nas trocas
de área. A animação continua após essa resposta inicial.

Em condução, o nativo usou **47,2% menos CPU** e **65,2% menos memória
PSS**. A cena 3D ficou em repouso quando nada no carro se movia. Nesses
casos a interface continuou respondendo, mesmo com zero FPS 3D.

### Quadros exibidos pelo Android

O SurfaceFlinger registrou os instantes de apresentação da janela principal
nos últimos dois segundos de cada movimento contínuo. Cada instante distinto
conta uma vez e pode incluir mudanças na interface. As taxas de 3D da tabela
anterior medem o trabalho do motor gráfico durante dez segundos.

| Cenário | FPS exibidos no WebView | FPS exibidos no nativo |
|---|---:|---:|
| Órbita | 55,97 | 54,96 |
| Condução | 56,95 | 54,45 |
| Raio X | 57,48 | 54,45 |

Na condução, a taxa de exibição ficou **4,4% abaixo** da referência. Houve
6 → 11 intervalos acima de 25 ms, com máximo de 33,33 ms em ambas as versões.
O contador de prazos perdidos da interface no `gfxinfo` mede outra etapa
e pode permanecer em zero mesmo com variação na apresentação.

### Retomada depois de girar o carro

Três reinícios separados deram medianas de 131 ms para o painel, 160 ms
para a foto, 310 ms para a preparação do modelo e 1.306 ms para a troca
ao vivo. Na região de 760 × 420 pixels a partir de (580, 60), a similaridade
estrutural em RGB com a imagem de saída foi 0,999993 no terceiro retorno.
Em outra retomada foi 0,999552 na foto e 0,999999 no 3D ao vivo.
Esse teste cobre a posição do carro em um ângulo estático.

Veja as amostras em `presentationValidation` nos [dados de desempenho](performance-android-9-native.json)
e [como repetir com `--presentation`](../architecture/android-shell.md#paired-android-9-measurements).
Os resultados do emulador em modo DEMO não garantem a mesma fluidez na
central física nem validam as integrações com o veículo. As demais séries
abaixo pertencem a outras compilações.

## Carregamento do modelo em paralelo

Em três pares alternados de duas compilações nativas com R8, o modelo ficou
pronto mais cedo nas três rodadas. A versão nova começou a preparar o GLB
enquanto montava o painel e lia a foto. Com uma foto válida, também passou
a esperar o carro completo antes de enviar o primeiro quadro à GPU.

| Mediana após reiniciar o processo | Anterior | Nova |
|---|---:|---:|
| Painel desenhado | 121 ms | 138 ms |
| Foto desenhada | 143 ms | 157 ms |
| Modelo pronto | 380 ms | 316 ms |
| 3D ao vivo exibido | 1.271 ms | 1.280 ms |

A mediana de preparação caiu 16,8%. A foto apareceu 14 ms depois, e o
tempo até a exibição do 3D ficou praticamente estável. O marcador `frameMs`
antes podia registrar um quadro incompleto atrás da foto. Para a troca
visível, usamos `doneMs`. As compilações também incorporam mudanças de
funcionalidade. A comparação mede o conjunto das alterações.

Cada rodada reinstalou a prévia preservando os dados, abriu o app por
3,7 s, voltou à tela inicial do Android e reiniciou o processo. Veja
os tempos e os hashes em `startupOverlap` nos [dados de desempenho](performance-android-9-native.json).

## Prévia com câmera amortecida e trilhas de vento

O modelo PHEV 34 ficou pronto em **335 ms** no nativo e **3.329 ms** no
WebView, **9,9×** mais rápido nessa etapa. O nativo desenhou o painel em
**114 ms**, a foto salva em **140 ms** e mostrou o carro ao vivo em
**1.279 ms**. A abertura completa da referência durou 21.564 ms com o vídeo
e a animação inicial. A prévia abre direto no painel e restaura uma vista
salva. Por isso, a diferença no tempo total inclui a mudança na abertura.

Em 12/12/2026, um par de execuções com o processo encerrado antes de cada
abertura comparou `8ddc460` e a prévia otimizada. O emulador Android 9 usou
1920 × 720, 160 dpi, quatro vCPUs, área Focus e modo DEMO. Cada janela durou
dez segundos. As células mostram WebView → Android nativo. Os FPS contam
quadros da cena 3D. Os prazos perdidos vêm da interface Android.

| Cenário | FPS 3D | CPU (%) | PSS (MiB) | Prazos perdidos |
|---|---:|---:|---:|---:|
| Parado | 2,40 → 0,00 | 20,25 → 1,38 | 342,18 → 133,42 | 8 → 1 |
| Órbita | 59,38 → 51,19 | 90,68 → 47,62 | 347,23 → 121,28 | 1 → 0 |
| Condução | 59,29 → 51,19 | 93,70 → 47,66 | 351,94 → 121,78 | 1 → 0 |
| Raio X | 59,37 → 51,19 | 89,32 → 51,57 | 341,82 → 142,81 | 0 → 0 |
| Fluxo de energia | 2,10 → 0,00 | 52,11 → 10,09 | 360,08 → 152,18 | 11 → 0 |
| Abrir e fechar cartões | 5,00 → 0,00 | 37,22 → 9,26 | 363,10 → 147,23 | 12 → 1 |
| Trocar de área | 27,89 → 9,90 | 70,45 → 20,03 | 404,36 → 153,84 | 11 → 4 |

Nos cartões, o tempo mediano entre o comando e a segunda chamada de quadro
caiu de 41,60 para 28,15 ms. Na troca de área, caiu de 47,45 para 30,55 ms.
Esse indicador mede a resposta inicial. A animação continua depois dela.

Na condução, o nativo usou **49,1% menos CPU** e **65,4% menos memória PSS**.
A taxa de quadros caiu **13,7%**. O intervalo mediano entre quadros foi de
19,53 ms, com 19,55 ms no percentil 99. O envio ao Filament levou 0,27 ms
na mediana e 2,28 ms no percentil 99. O tempo de envio exclui a conclusão
do trabalho na GPU.

Em um teste isolado de 4,5 s em movimento, o Android entregou 55,73 chamadas
de quadro por segundo e a cena desenhou 55,55 FPS. O Filament aceitou os 250
quadros. Nas janelas de repouso antes e depois, a cena desenhou zero quadros.
A interface continuou ativa.

Após girar o carro, três reinícios separados deram medianas de **115 ms**
para o painel, **165 ms** para a foto, **355 ms** para o modelo pronto e
**1.246 ms** para a troca ao vivo. Na região de 760 × 420 pixels com origem
em (580, 60), a similaridade estrutural em RGB entre a saída e o terceiro
retorno foi 0,999996. Em outra retomada, foi 0,999715 para a foto e 0,999996
para o 3D. A comparação cobre o enquadramento do veículo nesse ângulo.

Veja [como repetir a comparação](../architecture/android-shell.md#paired-android-9-measurements)
e as amostras em `motionValidation` nos [dados de desempenho](performance-android-9-native.json).
Cada versão sinaliza a preparação do modelo com um marcador próprio. As
medições anteriores abaixo usam outras compilações. O resultado no emulador
não comprova a fluidez nem a paridade de funções na central física.

## Validação das texturas do PHEV 34

Em 12/12/2026, um novo par completo no Android 9 mediu **3.417 → 325 ms**
até o modelo pronto (**10,5×**). O nativo desenhou a foto em **144 ms** e
mostrou o 3D restaurado em **1.257 ms**. A referência com WebView inclui o
vídeo de abertura. Cada plataforma registra o preparo do modelo com um marcador
próprio. O tempo até o carro ao vivo depende também da apresentação dos quadros.

A revisão anterior podia descartar texturas mesmo com os GLB corretos no APK.
No Android, o JSON regravado pelo ajuste de materiais escapava a barra em
`image/ktx2`. O teste `textures` reproduziu a falha de leitura no Filament e
passou após [a correção do formato](rendering-and-boot.md#native-android-startup).
Por isso as séries anteriores ficam separadas.

Cada janela durou 10 s no emulador a 1920 × 720 e 160 dpi, com quatro vCPUs,
PHEV 34, área Focus e modo DEMO. As células mostram WebView → Android nativo.

| Cenário | FPS 3D | CPU (%) | PSS (MiB) | Prazos perdidos |
|---|---:|---:|---:|---:|
| Parado | 2,10 → 0,00 | 18,96 → 1,49 | 344,00 → 131,56 | 2 → 2 |
| Órbita | 58,89 → 55,19 | 87,31 → 46,99 | 347,54 → 120,26 | 0 → 0 |
| Condução | 58,90 → 55,18 | 88,99 → 48,48 | 354,40 → 120,79 | 0 → 1 |
| Raio X | 58,89 → 55,19 | 85,14 → 52,19 | 358,14 → 141,81 | 16 → 0 |
| Fluxo de energia | 2,00 → 0,00 | 50,04 → 20,49 | 364,80 → 151,16 | 16 → 1 |
| Abrir e fechar cartões | 5,30 → 0,00 | 38,92 → 8,68 | 369,09 → 152,05 | 7 → 0 |
| Trocar de área | 27,89 → 8,90 | 72,06 → 18,77 | 408,51 → 153,39 | 9 → 15 |

Na condução, o uso de CPU caiu **45,5%** e a memória proporcional caiu **65,9%**.
O nativo desenhou **6,3% menos quadros por segundo** nessa janela. Duas repetições
nativas separadas marcaram 52,20 e 52,30 FPS. Nas três janelas, a cena registrou
zero recusas de quadro pelo Filament. A troca de área ainda perdeu mais prazos.
O tempo mediano até o segundo callback de quadro caiu de 51,4 para 31,8 ms
na troca de área e de 34,8 para 28,8 ms nos cartões.

As amostras e os hashes estão em `textureValidation` nos
[dados de desempenho](performance-android-9-native.json). A série precede as
novas trilhas de vento, a seleção de lentes e as últimas alterações do editor.
As medições de FPS contam o renderizador 3D. A interface continua a responder
com a cena em repouso. A central física ainda precisa de medição própria.

## Série anterior de três pares completos com o PHEV 34

O modelo ficou pronto em **286 ms** no nativo e **3.391 ms** na referência com
WebView, uma aceleração de **11,9×** nessa etapa. A imagem salva apareceu em
**160 ms** e o 3D ao vivo assumiu a mesma posição em **1.165 ms**.
Na condução simulada, o nativo usou **46,4% menos CPU** e **66,4% menos memória
proporcional**. A taxa mediana de quadros foi **2,1% maior**. As três amostras de
FPS foram 57,49 / 57,79 / 56,90 na referência e 58,68 / 58,69 / 58,78 na versão nativa.
A razão de carregamento não se aplica aos FPS.

### Partidas com processo encerrado

Os tempos abaixo estão em milissegundos desde a abertura da Activity, com veículo já
selecionado, área Focus e foto disponível no nativo. As quatro últimas colunas são nativas.

| Par | Modelo web | Modelo nativo | Painel | Desenho da foto | Envio 3D | Troca para 3D |
|---|---:|---:|---:|---:|---:|---:|
| 1 | 3458 | 286 | 101 | 160 | 287 | 1158 |
| 2 | 3391 | 289 | 98 | 157 | 281 | 1165 |
| 3 | 3366 | 282 | 120 | 169 | 281 | 1212 |

O painel usa `onPreDraw`, a foto usa `onDraw` e a troca aguarda a confirmação do quadro
restaurado na `TextureView`. O primeiro envio pode anteceder o fim do carregamento das
rodas. A referência web registrou uma mediana de 15.892 ms até a primeira amostra
com mais de 10 mil triângulos e de 21.313 ms até o fim da animação. A referência
inclui o vídeo de abertura. O nativo mostra o painel de imediato e, na ausência da
foto, mantém o movimento inicial da câmera. Os marcadores de software não medem o
instante em que o pixel se acende no painel físico.

### Sete cenários em cada versão

Cada célula segue a ordem **web → nativo**. As três primeiras colunas numéricas mostram
medianas das três janelas de 10 s por cenário. A CPU usa 100% por núcleo. As duas últimas
somam os contadores do Android nas três janelas. Os FPS contam a cena 3D. Cartões e fluxo
de energia usam a interface nativa e continuam a animar quando a cena 3D fica parada.

| Cenário | FPS 3D | CPU (%) | PSS (MiB) | Quadros atrasados / total | Prazos perdidos |
|---|---:|---:|---:|---:|---:|
| Parado | 2,10 → 0,00 | 19,4 → 0,9 | 346,4 → 125,9 | 34/150 → 1/10 | 10 → 1 |
| Órbita | 57,79 → 58,70 | 83,6 → 46,5 | 348,9 → 118,3 | 0/1739 → 0/1764 | 1 → 0 |
| Condução | 57,49 → 58,69 | 86,2 → 46,1 | 353,1 → 118,6 | 562/1732 → 0/1766 | 39 → 0 |
| Raio X | 57,79 → 58,70 | 83,8 → 51,7 | 356,2 → 140,1 | 559/1739 → 0/1764 | 33 → 0 |
| Fluxo de energia | 2,10 → 0,00 | 49,7 → 26,5 | 359,1 → 143,3 | 1561/1654 → 2/1605 | 106 → 2 |
| Abrir e fechar cartões | 5,30 → 0,00 | 38,5 → 8,3 | 365,8 → 148,8 | 356/732 → 6/482 | 37 → 2 |
| Trocar de área | 27,90 → 9,60 | 68,7 → 16,6 | 404,4 → 152,1 | 1110/1240 → 79/676 | 72 → 12 |

O tempo mediano entre a ação e o segundo callback de quadro foi de **39,5 → 29,1 ms**
para os cartões (30 ações por versão) e **39,8 → 33,6 ms** para a troca de área
(12 ações por versão). Esse marcador antecede o fim da animação. Na troca de área,
`FrameMetrics` registrou 0 amostras descartadas no nativo. A mediana dos percentis 90
por janela foi de 15,69 ms no quadro inteiro, 0,09 ms na medição de layout, 0,69 ms no
desenho e 3,96 ms na troca de buffers. Ainda há atrasos durante a navegação.

### Como interpretar e repetir

Em 12/12/2026, alternamos a referência de `8ddc460` e a prévia Android otimizada em
três pares no mesmo emulador Android 9, 1920 × 720, 160 dpi, quatro vCPUs e modo DEMO.
Cada par começou pela referência. Os hashes dos 32 GLB, 7 HDR, 40 JPG, 38 WebP e 91 PNG
coincidiram nos dois APKs. A versão exata do pacote de recursos privado usado na cópia
local não foi confirmada. O ensaio inclui os menus do carro, o ajuste de gestos dos
controles e os indicadores de direção do GT. Alterações posteriores continuam fora
desta amostra. Os resultados no emulador não comprovam a cadência na central física.

Os [dados de cada janela e hashes dos APKs](performance-android-9-native.json) estão em
`sevenScenarioComparison`. Veja [como repetir a coleta](../architecture/android-shell.md#paired-android-9-measurements).
O WebView usa CDP, `__diag(10000)` em DPR 1 e soma a CPU e a PSS do app e do
renderizador. O Android nativo mede CPU do processo em `Process.getElapsedCpuTime()`.
A PSS é obtida por `dumpsys meminfo` e os atrasos por `dumpsys gfxinfo` em ambos.
Cada implementação sinaliza o fim da preparação do modelo em seu próprio código.

### Verificação com uma compilação posterior

Repetimos os sete cenários com `scripts/compare-android9.mjs` depois dos ajustes
de mídia, rodas, reflexos HDR e edição de widgets. O modelo ficou pronto em
3.378 → 280 ms (**12,1×**). A foto foi desenhada em 169 ms e o 3D assumiu em
1.193 ms. Em condução, a CPU caiu de 85,88% para 47,92% e a PSS de 350,52 para
118,06 MiB. Os FPS caíram de 58,69 para 56,88. Nenhuma das duas versões perdeu
prazos nessa janela. Na troca de área houve 12 prazos perdidos na referência
e 3 no nativo.

Esse par isolado está em `verificationPair` e fica fora das medianas acima.
A variação entre as séries impede afirmar um ganho constante de FPS.

### Retomar o último ângulo naquela compilação

Nesta compilação, o teste reiniciou o processo três vezes com vista frontal e
três vezes após um arrasto sobre o carro. A tabela mostra as medianas em ms.

| Vista | Desenho do painel | Desenho da foto | Modelo pronto | Troca para o 3D |
|---|---:|---:|---:|---:|
| Frontal | 141 | 166 | 320 | 1.218 |
| Após girar | 114 | 150 | 279 | 1.206 |

Em outra abertura após girar, comparamos a região do veículo de 760 × 420 pixels
a partir de (580, 60). A captura intermediária foi feita após a animação de
entrada da janela do Android e antes da troca para o 3D. O índice de similaridade
estrutural (SSIM em RGB) em relação à saída foi **0,999584** na foto e **0,999990**
na cena ao vivo. O painel de telemetria continuou recebendo dados durante a retomada.
As amostras e o hash da prévia estão em `resumeValidation` no [JSON](performance-android-9-native.json).

## Animação na troca de área

Em um ensaio separado, alternamos três vezes a composição padrão do Android e uma
variante que aplicava transparência diretamente à cena quando os marcadores estavam
ocultos. Cada janela de 10 s repetiu quatro trocas de área com a mesma animação.

| Composição | CPU mediana | Resposta mediana | P90 de quadro¹ | Quadros atrasados | Prazos perdidos |
|---|---:|---:|---:|---:|---:|
| Padrão do Android | 14,4% | 35,3 ms | 11,45 ms | 53/638 | 16 |
| Transparência direta | 17,2% | 32,5 ms | 19,33 ms | 50/680 | 10 |

¹ Mediana do percentil 90 de duração do quadro por janela. O Android entregou todas
as amostras de `FrameMetrics`. A resposta usa as 12 ações de cada variante.

A aplicação direta respondeu um pouco antes e perdeu menos prazos no total.
A CPU e o P90 de quadro aumentaram e os atrasos variaram bastante entre rodadas.
Mantivemos a composição padrão. Os dados estão em `desktopOverlapAB` no
[arquivo de medições](performance-android-9-native.json).

## Série anterior com uma rodada completa

Em três pares de partidas com o processo encerrado, o tempo mediano até o sinal de
modelo carregado caiu de **3.309 para 267 ms**, uma aceleração de **12,4×**
nessa etapa. Na retomada, o painel entrou em desenho em **116 ms**, a foto em **168 ms**
e o primeiro quadro 3D na posição salva substituiu a foto em **1.178 ms**.
O tempo até a troca inclui o processamento gráfico que continua após o envio do quadro.

| Medida na condução simulada | Web · mediana | Nativo · mediana | Variação |
|---|---:|---:|---:|
| CPU, em % de um núcleo | 85,7 | 45,3 | −47,1% |
| Memória proporcional (PSS), MiB | 347,4 | 115,2 | −66,8% |
| FPS 3D | 58,46 | 55,40 | −5,2% |

A taxa de quadros em condução ficou abaixo da referência. Os resultados individuais
foram 58,46, 59,48 e 58,18 FPS na versão web e 57,90, 48,49 e 55,40 no nativo.
Na segunda janela nativa o intervalo mediano entre envios foi de 20,61 ms. O Android
registrou zero prazos perdidos nas seis janelas de condução. Três amostras no
emulador são insuficientes para prever a cadência na central do veículo.

### Primeira rodada completa

Cada célula apresenta **web → nativo** em uma janela de dez segundos. Os FPS contam
somente a cena 3D. O painel nativo pode animar o fluxo de energia e abrir cartões
com a cena parada. As duas últimas colunas vêm do `dumpsys gfxinfo` do aplicativo.

| Cenário | FPS 3D | CPU (%) | PSS (MiB) | Quadros atrasados / total | Prazos perdidos |
|---|---:|---:|---:|---:|---:|
| Parado | 2,4 → 0 | 21,7 → 0,8 | 337,3 → 124,2 | 6/53 → 0/3 | 4 → 0 |
| Órbita | 58,5 → 57,9 | 82,5 → 46,0 | 343,3 → 114,7 | 0/588 → 0/579 | 0 → 0 |
| Condução | 58,5 → 57,9 | 85,0 → 45,3 | 349,8 → 115,2 | 0/589 → 0/579 | 0 → 0 |
| Raio X | 58,5 → 57,9 | 82,7 → 53,4 | 351,9 → 136,4 | 531/589 → 0/580 | 20 → 0 |
| Fluxo de energia | 2,1 → 0 | 47,8 → 27,0 | 359,3 → 139,6 | 585/591 → 0/562 | 21 → 0 |
| Abrir e fechar cartões | 5,1 → 0 | 38,8 → 7,9 | 362,5 → 145,7 | 104/197 → 0/157 | 12 → 0 |
| Trocar de área | 27,6 → 9,9 | 68,5 → 17,3 | 397,0 → 148,4 | 348/383 → 68/228 | 25 → 11 |

### Método e limites desta série

Em 12/12/2026, cada par começou pelo código web de `8ddc460` e terminou com a
prévia nativa otimizada. Ambas as compilações locais usaram pacotes de teste
separados, o mesmo emulador Android 9 de 1920 × 720 a 160 dpi, PHEV 34, área Focus
e modo DEMO. Conferimos por SHA-256 os 32 GLB, 7 HDR, 40 JPG, 38 WebP e 91 PNG.
Os recursos vieram de uma cópia local. A versão exata do pacote privado não foi
confirmada. As rodadas 2 e 3 repetiram a partida e a condução. Os
[dados por rodada e hashes dos APKs](performance-android-9-native.json) estão em
`sameAssetsComparison`. A coleta antecedeu os ajustes nas miniaturas de câmera,
nos faróis, na direção, na transição entre áreas e na preparação gráfica.

O relógio parte do lançamento da Activity. O WebView indica a presença de `__app.model`
via CDP. O nativo registra o modelo pronto no log do renderizador. Cada sinal depende da
implementação. Na versão web, a primeira amostra com mais de 10 mil triângulos e o fim
da animação ocorreram em 15.857 e 21.301 ms, respectivamente. A abertura em vídeo
e o movimento de entrada da versão web tornam essas etapas diferentes da retomada
por foto. Os tempos medem eventos de software, sem captura do primeiro pixel físico.

O WebView usou `__diag(10000)` em DPR 1 fixo. Somamos os tempos de CPU do app e do
renderizador web em `/proc`, com quatro núcleos, e a PSS de ambos em `dumpsys meminfo`.
No nativo, `scripts/native-perf.mjs` e `NativeBenchmark` mediram CPU por
`Process.getElapsedCpuTime()` e a PSS de um processo. As mudanças de área ainda
apresentam atrasos. A seguir estão as medições anteriores, com outras compilações.

## Painel nativo sem vídeo de abertura

No PHEV 34, a prévia otimizada desenhou a última imagem do carro em **193 ms**
e trocou a foto pelo modelo interativo em **1331 ms**. São medianas de três reinícios
do processo no mesmo emulador em modo DEMO, após escolher o veículo. Sem imagem salva,
a primeira passagem de desenho do painel começou em **139 ms**. O carro faz
o movimento inicial da câmera enquanto o painel já está disponível.

O sinal de modelo pronto chegou em **320 ms sem foto** e **345 ms com foto**.
Na série anterior, a mediana do APK oficial 1.0.2 foi de **3546 ms**. Dividir
as medianas indica uma aceleração de **11,1× e 10,3×**, respectivamente, nessa etapa.
Esses ensaios ocorreram em momentos diferentes. Na comparação alternada anterior,
a prévia de depuração marcou 597 ms, uma aceleração de 5,9×. As razões medem o
carregamento do modelo. Os FPS da condução aparecem separados abaixo.

| Inicialização | Rodada | Painel | Desenho da foto | Primeiro envio 3D | Modelo pronto | Troca para 3D ou fim da animação |
|---|---:|---:|---:|---:|---:|---:|
| Sem foto | 1 | 175 | — | 350 | 360 | 2830 |
| Sem foto | 2 | 139 | — | 275 | 320 | 2789 |
| Sem foto | 3 | 124 | — | 258 | 261 | 2737 |
| Com foto | 1 | 133 | 193 | 383 | 374 | 1340 |
| Com foto | 2 | 158 | 222 | 342 | 345 | 1331 |
| Com foto | 3 | 137 | 153 | 298 | 302 | 1188 |

Tempos em ms a partir do lançamento registrado pelo Android. O painel usa `onPreDraw`,
a foto usa `onDraw` e a troca ocorre após reconhecer o quadro restaurado na `TextureView`.
Esses registros não medem o primeiro pixel físico da tela. O envio 3D pode ocorrer antes
de terminar a preparação das rodas. Sem foto, a última coluna inclui a animação da câmera.
Com foto, a câmera começa na posição salva e omite esse movimento.

A prévia otimizada usou a configuração de release, com sufixo de pacote separado e assinatura
local de teste. O primeiro ensaio começou sem o registro da cena. Para o segundo, giramos o
carro, acionamos Home, aguardamos 1,4 s para a gravação e encerramos o processo a cada rodada.
Veja [como executar a medição](../architecture/android-shell.md#desktop-and-card-smoke-test).
O sistema pode descartar a imagem do cache e o encerramento abrupto pode impedir a captura.

Na verificação visual, um arrasto levou a câmera para cima do carro na área Focus.
Comparamos a região de 1040 × 448 pixels a partir de (810, 65) em capturas antes de sair,
durante o carregamento e depois da retomada. O índice SSIM em YUV 4:4:4 foi de 0,998955
entre a saída e a foto e de 0,999998 entre a saída e o quadro ao vivo. Esse teste de
depuração cobre um ângulo estático. Velocidade, luzes e outros sinais podem mudar na volta.

### Verificação dos sete cenários após as mudanças

Uma janela de dez segundos por cenário na prévia de depuração anterior ao ajuste da
área de toque para girar o carro. CPU em porcentagem de um
núcleo e PSS em MiB. Os FPS contam somente o 3D, que para de renderizar com a câmera em repouso.
O tempo de envio é a mediana em ms dos quadros 3D. A última coluna usa `gfxinfo`.

| Cenário | FPS 3D | CPU | PSS | Envio p50 | Atrasos / total | Prazos perdidos |
|---|---:|---:|---:|---:|---:|---:|
| Parado | 0,00 | 0,3 | 145,4 | — | 0/1 | 0 |
| Órbita | 57,00 | 51,9 | 143,3 | 0,22 | 0/569 | 0 |
| Condução | 57,00 | 52,1 | 143,2 | 0,22 | 0/570 | 0 |
| Raio X | 57,00 | 55,2 | 165,7 | 0,28 | 0/570 | 0 |
| Fluxo de energia | 0,00 | 18,8 | 167,4 | — | 0/354 | 0 |
| Abrir e fechar cartões | 0,00 | 8,5 | 174,9 | — | 0/151 | 0 |
| Trocar de área | 6,70 | 14,9 | 171,6 | 0,26 | 44/183 | 8 |

Em um teste separado de troca de área, alternamos duas prévias nativas três vezes antes
da medição final. Com as mudanças no cache das páginas e nas transições, a mediana de CPU
foi de 15,6% para 14,4% e a resposta ao segundo callback de quadro foi de 32,6 para 32,2 ms.
O Android marcou 141/572 e 87/535 quadros com atraso, respectivamente. Os prazos perdidos
aumentaram de 15 para 26. A fluidez da navegação ainda precisa de verificação na central.

Os [dados por rodada](performance-android-9-native.json) separam a versão atual, o teste de
troca de área e a [comparação alternada](#comparação-alternada-com-o-android-nativo) anterior
à remoção do vídeo. A prévia utilizou recursos de outra cópia local do projeto, sem confirmação
da versão exata do pacote privado. A versão oficial abaixo usa o APK publicado.

## Referência oficial 1.0.2

**12 de dezembro de 2026 · Haval H6 PHEV · 1920 × 720 · modo DEMO**

O modelo 3D ficou pronto em **3,44 s**. O contador registrou a primeira cena 3D em **16,01 s**
e a animação de entrada terminou em **21,45 s**.
Entre o modelo pronto e o primeiro desenho do carro passaram cerca de 12,6 s,
enquanto o vídeo de abertura continuava em execução.

Na condução simulada, a mediana foi de **57,29 FPS**. Em órbita, foram **57,38 FPS**
com a carroceria e **57,30 FPS** com o raio X. O cenário com maior uso mediano de CPU foi **raio X em órbita**.
O maior consumo de memória observado no fim de uma janela foi **421,1 MiB** de PSS,
somando o processo do app e o renderizador do WebView.

**O fluxo de energia e a troca de painéis tiveram atrasos nas três rodadas.**
Com o fluxo de energia aberto, o Android registrou 125 quadros fora do prazo em 1.608 (7,8%).
Na troca de painéis foram 82 em 1.258 (6,5%). Vale repetir essas duas medições na central do carro.

## Ambiente e escopo

| Item | Configuração medida |
|---|---|
| App | [APK oficial 1.0.2](https://github.com/netseek/impulse-home/releases/tag/v1.0.2), código 10002, tag `v1.0.2` (`0d77968`), 54.933.866 bytes |
| Dispositivo virtual | `ImpulseHome_Android9`, Android 9 (API 28), Google Play ARM64, 4 vCPUs, 4.096 MiB de RAM |
| Tela | Paisagem, 1920 × 720 físicos, 160 dpi, 60 Hz. WebView e canvas com 1920 × 720, DPR 1 |
| Gráficos | Android Emulator 37.2.12, GPU do host Apple M5 Pro, OpenGL ES 3.0 via emulador |
| WebView | [Android System WebView 91.0.4472.164](https://gitlab.opengapps.org/opengapps/arm64/-/commit/43d385362c409050098b4d44afd9d9c6eda019a9), multiprocesso |
| Cena | PHEV 34, carroceria compartilhada `haval-h6-hev-lite.glb`, rodas `HavalPHEV34-wheel.glb`, tema claro |
| Dados | DEMO, sem conexão com o carro, sem permissões de localização ou armazenamento |

O APK inclui os modelos privados, ausentes no checkout da branch `impulse-home-native` (`8ddc460`).
Os números se aplicam à **versão publicada no emulador**. A central SA8155/Adreno 640, o tráfego real
do veículo, o GPS e os aplicativos externos precisam de medições próprias.

O WebView 66 original falhou em `String.matchAll`. A atualização para a versão 91 manteve o mesmo
certificado do provedor da imagem Google Play. A assinatura do app foi verificada para a API 28
e o SHA-256 conferido com o manifesto da versão
(`70ca62e24ddf1409a19ec0aac6f210a1b73fdbe9dd24978dbd1a3bea4ac14a4b`).

## Partida a frio

Três lançamentos consecutivos após concluir a configuração inicial. A cada rodada, o processo foi
encerrado com `am force-stop` e iniciado por `am start -W`, preservando o armazenamento e os caches
do sistema. A abertura seguiu até o fim, sem acionar **Pular**. Os tempos abaixo estão em
milissegundos, contados a partir do lançamento.

| Rodada | Activity | Fim da leitura do GLB | Modelo pronto | Cena 3D | Início da órbita | Fim da intro |
|---|---:|---:|---:|---:|---:|---:|
| 1 | 283 | 1764 | 3628 | 16607 | 20669 | 22016 |
| 2 | 292 | 1631 | 3359 | 15914 | 19981 | 21338 |
| 3 | 311 | 1666 | 3441 | 16007 | 20077 | 21451 |
| **Mediana** | 292 | 1666 | 3441 | 16007 | 20077 | 21451 |

A primeira coluna de tempo usa a duração da Activity em `am_activity_launch_time`. Os demais
marcos usam o relógio do emulador e `performance.timeOrigin`. A leitura vem de Resource Timing.
A primeira observação de `__app.model` coincidiu com `_viewerReady` e o fim de `loading`.
A cena corresponde ao primeiro registro de mais de 10 mil triângulos no passe principal.
O início da órbita e o fim da introdução vêm dos estados da câmera. São amostras por quadro,
sujeitas à espera pelo próximo `requestAnimationFrame` (rAF).

Na abertura, o WebView registrou 9, 8 e 7 tarefas longas por rodada, respectivamente.
A maior durou 1439 ms. Durante a introdução, da pose inicial ao fim da órbita,
o maior intervalo entre callbacks rAF foi de 58,6 ms.

## Cena 3D e interface

Cada linha mostra a mediana de três janelas de 10 s. A coluna de FPS conta os quadros que o app
desenhou em 3D. O rAF mede as oportunidades de atualizar a página. Com a câmera parada, o app
desenha sob demanda. Por isso o painel pode responder normalmente mesmo com poucos quadros 3D.

| Cenário | FPS 3D | rAF/s | Intervalo rAF p50 / p90 (ms) | Envio 3D p50 / p90 (ms) | Chamadas | Triângulos |
|---|---:|---:|---:|---:|---:|---:|
| Painel parado | 2,10 | 57,3 | 17,4 / 21,5 | 4,1 / 7,1 | 181 | 344722 |
| Órbita | 57,38 | 57,4 | 17,4 / 20,7 | 3,2 / 4,2 | 181 | 344722 |
| Condução | 57,29 | 57,3 | 17,4 / 20,8 | 3,2 / 4,2 | 180 | 325662 |
| Raio X em órbita | 57,30 | 57,3 | 17,5 / 20,6 | 4,4 / 5,5 | 128 | 271826 |
| Fluxo de energia | 2,10 | 57,3 | 17,3 / 21,9 | 3,5 / 6,0 | 181 | 344722 |
| Abrir e fechar cartões | 5,40 | 57,1 | 17,4 / 22,3 | 4,1 / 6,4 | 181 | 344722 |
| Trocar de painel | 28,19 | 56,8 | 17,4 / 21,4 | 3,2 / 4,1 | 181 | 344722 |

O envio 3D mede o tempo que a aplicação gastou para submeter o quadro. O cálculo usa amostras
de `__perf().submitMs` quando o contador de quadros avança. As chamadas e os triângulos são os
do passe principal ao fim de cada janela. O tempo de execução na GPU não foi isolado.

## CPU e memória

O uso de CPU soma o tempo de usuário e de sistema de cada processo. A escala é de 100% por
núcleo e 400% para todo o emulador. A memória PSS divide as páginas
compartilhadas proporcionalmente entre os processos. Cada amostra foi coletada no fim da janela.
Calculamos a mediana do total por rodada. Ela pode diferir da soma das medianas de cada processo.

| Cenário | CPU app | CPU WebView | CPU total | PSS app (MiB) | PSS WebView (MiB) | PSS total (MiB) |
|---|---:|---:|---:|---:|---:|---:|
| Painel parado | 6,2% | 12,6% | 20,2% | 149,2 | 244,5 | 396,2 |
| Órbita | 55,0% | 28,8% | 83,8% | 149,0 | 244,8 | 393,9 |
| Condução | 52,3% | 31,8% | 83,8% | 150,9 | 248,4 | 400,2 |
| Raio X em órbita | 53,6% | 36,3% | 89,9% | 150,0 | 246,4 | 396,4 |
| Fluxo de energia | 38,7% | 13,9% | 52,1% | 151,9 | 250,0 | 402,1 |
| Abrir e fechar cartões | 20,6% | 17,0% | 38,3% | 151,9 | 248,4 | 400,3 |
| Trocar de painel | 47,7% | 22,9% | 69,3% | 156,0 | 263,3 | 419,8 |

Ao fim de cada janela em repouso, o PSS combinado foi de 346,5 / 396,5 / 396,2 MiB,
em ordem de execução. As rodadas reutilizaram o processo e as telas já abertas. Essas amostras
não permitem distinguir crescimento de cache de um vazamento de memória.

## Quadros do Android e trabalho do WebView

`dumpsys gfxinfo` mede a janela Android, que também inclui os cartões nativos. A tabela soma
os quadros das três rodadas. O p95 representa a mediana dos três percentis por janela.
A coluna de atrasos usa o contador `Janky frames` do Android 9. O contador
`Frame deadline missed` usa um critério distinto. Não se devem somar as duas colunas
nem interpretar cada atraso como um quadro 3D perdido.

| Cenário | Quadros Android | Com atraso | % com atraso | Fora do prazo | p95 (ms) | Thread de UI lenta |
|---|---:|---:|---:|---:|---:|---:|
| Painel parado | 138 | 16 | 11,6% | 11 | 19 | 3 |
| Órbita | 1729 | 548 | 31,7% | 45 | 12 | 0 |
| Condução | 1729 | 561 | 32,4% | 39 | 11 | 0 |
| Raio X em órbita | 1725 | 170 | 9,9% | 14 | 11 | 0 |
| Fluxo de energia | 1608 | 1525 | 94,8% | 125 | 23 | 2 |
| Abrir e fechar cartões | 657 | 261 | 39,7% | 42 | 23 | 1 |
| Trocar de painel | 1258 | 1072 | 85,2% | 82 | 25 | 4 |

A variação entre rodadas foi grande. Em órbita o Android marcou
95,3% / 0,2% / 0,0% dos quadros com atraso, enquanto a cena registrou
56,89 / 57,38 / 57,38 FPS. Esse contador isolado é insuficiente para estimar a fluidez no veículo.

Para o WebView, o temporizador mede o atraso de `setTimeout(0)`. Os commits medem as
atualizações da raiz React. As duas últimas colunas consideram todas as tarefas longas
observadas nas três janelas pelo `PerformanceObserver`.

| Cenário | Temporizador p50 / p90 (ms) | Commits/s | Commit p50 (ms) | Tempo em commits | Tarefas ≥ 50 ms | Maior (ms) |
|---|---:|---:|---:|---:|---:|---:|
| Painel parado | 5,5 / 6,3 | 0,7 | 18,0 | 1,1% | 0 | — |
| Órbita | 6,0 / 7,8 | 0,8 | 6,8 | 0,5% | 0 | — |
| Condução | 6,0 / 7,9 | 1,4 | 6,0 | 0,9% | 0 | — |
| Raio X em órbita | 6,1 / 8,6 | 0,7 | 5,9 | 0,4% | 0 | — |
| Fluxo de energia | 5,2 / 6,2 | 2,4 | 9,6 | 2,5% | 0 | — |
| Abrir e fechar cartões | 5,6 / 6,3 | 1,9 | 18,4 | 3,2% | 0 | — |
| Trocar de painel | 5,6 / 7,0 | 1,1 | 8,5 | 1,4% | 2 | 69 |

Na condução simulada, a mediana foi de 21,8 atualizações de valores ao vivo por segundo
e 0,0 commits/s por essa via. Com o raio X, o app refez os efeitos de pós-processamento
57,3 vezes/s, ante 0,0 vezes/s na órbita com a carroceria.

Em uma verificação adicional de 12 s com o painel em repouso, o teste
`npm run car:perf:assert` passou. O React ocupou 1,2% do tempo, abaixo do limite de 12%,
e nenhuma chave de estado passou de uma atualização por segundo. A página permaneceu visível,
com 57,3 callbacks rAF/s e 2,25 FPS de renderização 3D sob demanda.

## Resposta a comandos

O teste acionou os mesmos métodos usados pela interface e observou o estado da página pelo
Chrome DevTools Protocol. Para os cartões, a medida vai da chamada ao segundo callback rAF, com o estado de
destino conferido. Ela não inclui o transporte de um toque físico nem garante o fim da animação.
As três amostras de abertura de cada cartão aparecem na ordem de execução.

| Abrir cartão | 1 (ms) | 2 (ms) | 3 (ms) | Mediana (ms) |
|---|---:|---:|---:|---:|
| Climatização | 48,8 | 38,7 | 43,1 | 43,1 |
| Consumo | 64,2 | 60,5 | 60,6 | 60,6 |
| Condução | 45,0 | 34,8 | 40,0 | 40,0 |
| Autonomia | 45,8 | 54,3 | 33,3 | 45,8 |
| Fluxo de energia | 44,1 | 36,7 | 49,2 | 44,1 |

Nos 15 fechamentos de cartões, a mediana foi de 36,0 ms e o maior tempo foi de 43,1 ms.

A mudança para o painel sem o carro exige uma verificação mais longa. O app reserva 320 ms
para ocultar o modelo antes da troca. Uma segunda coleta repetiu o percurso três vezes com
intervalos de 2,4 s. O cronômetro terminou no primeiro rAF em que os índices do painel e do
estado React correspondiam ao destino. A numeração abaixo começa em 1.

| Painéis | Carro no destino | 1 (ms) | 2 (ms) | 3 (ms) | Mediana (ms) |
|---|---:|---:|---:|---:|---:|
| 2 → 3 | Não | 350,5 | 354,4 | 348,8 | 350,5 |
| 3 → 2 | Sim | 19,9 | 2,2 | 19,2 | 19,2 |
| 2 → 1 | Sim | 42,6 | 40,2 | 43,0 | 42,6 |
| 1 → 2 | Sim | 50,9 | 36,2 | 59,7 | 50,9 |

## Método de coleta da versão original

O procedimento abaixo descreve a versão WebView de `8ddc460`. Para uma nova coleta
no aplicativo nativo, consulte o [guia de medição](measuring-and-performance.md).

1. Abra o AVD com `emulator -avd ImpulseHome_Android9`. Com o app instalado, execute
   `adb shell am start -n com.havalh6.viewer/.MainActivity` e aguarde o fim da entrada.
2. A coleta original usou `__diag(10000)` no WebView via CDP. Foram conferidos
   `visibility`, `rafAlive`, o contexto WebGL, as dimensões do canvas e a contagem de triângulos.
3. Repita a sequência da tabela três vezes, esperando 3,2 s para estabilização em cada cenário
   e 4,8 s no raio X. Mantenha a resolução em DPR 1. Durante a coleta, `_maybeAdaptDPR` ficou
   temporariamente desativado. O teste restaurou o método ao fim das medições.
4. Use o painel central com a câmera parada, depois a órbita automática. Com a órbita desligada,
   injete velocidade e direção em `_applyCarSpeed` e `_applyCarSteering` a cada 50 ms.
   Para o passo `i` a partir de 1, use `60 + 5 × sen(i/10)` km/h e `8 × sen(i/7)` graus.
   Zere os sinais e ative a órbita com o raio X. Desligue ambos e deixe o fluxo de energia aberto.
5. Acione `_openFocusedCard` e `_closeFocusedCard` na ordem dos cartões acima, alternando as
   ações a cada 970 ms. Na última janela use `_switchDesktop` para percorrer 2 → 3 → 2 → 1 → 2
   a cada 2,4 s. Os FPS dessa janela incluem o tempo em que o carro fica oculto.
6. Antes de cada janela, zere os contadores com `dumpsys gfxinfo com.havalh6.viewer reset`. Leia os tempos de
   CPU em `/proc/<pid>/stat` e `/proc/stat` antes e depois. Ao terminar, leia `dumpsys gfxinfo`
   e `dumpsys meminfo <pid>` para o app e seu renderizador isolado. O diagnóstico mantém
   callbacks e temporizadores ativos, inclusive em repouso. O consumo inclui essa instrumentação.

## Amostras por rodada

Os valores individuais permitem conferir a dispersão. CPU e PSS somam os dois processos.
A última coluna mostra os quadros que o Android classificou com atraso sobre o total da janela.

| Cenário | Rodada | FPS 3D | CPU | PSS (MiB) | rAF p90 (ms) | Android p95 (ms) | Atrasos / total |
|---|---:|---:|---:|---:|---:|---:|---:|
| Painel parado | 1 | 2,40 | 16,3% | 346,5 | 20,5 | 19 | 5 / 42 |
| Órbita | 1 | 56,89 | 84,3% | 342,5 | 21,1 | 22 | 547 / 574 |
| Condução | 1 | 56,98 | 83,8% | 348,2 | 21,0 | 11 | 0 / 574 |
| Raio X em órbita | 1 | 56,49 | 88,3% | 351,4 | 20,8 | 24 | 170 / 571 |
| Fluxo de energia | 1 | 2,40 | 52,1% | 359,1 | 21,9 | 28 | 535 / 573 |
| Abrir e fechar cartões | 1 | 5,40 | 41,5% | 362,4 | 22,6 | 36 | 100 / 218 |
| Trocar de painel | 1 | 28,80 | 73,8% | 406,7 | 21,4 | 25 | 333 / 411 |
| Painel parado | 2 | 2,10 | 22,4% | 396,5 | 21,5 | 22 | 9 / 31 |
| Órbita | 2 | 57,38 | 83,6% | 393,9 | 20,7 | 12 | 1 / 578 |
| Condução | 2 | 57,29 | 82,8% | 412,4 | 20,8 | 22 | 561 / 578 |
| Raio X em órbita | 2 | 57,30 | 92,3% | 396,4 | 20,2 | 10 | 0 / 577 |
| Fluxo de energia | 2 | 2,10 | 52,7% | 402,1 | 22,0 | 23 | 562 / 577 |
| Abrir e fechar cartões | 2 | 5,40 | 36,6% | 400,3 | 22,3 | 23 | 72 / 216 |
| Trocar de painel | 2 | 28,19 | 68,9% | 421,1 | 21,5 | 26 | 372 / 428 |
| Painel parado | 3 | 2,10 | 20,2% | 396,2 | 22,4 | 13 | 2 / 65 |
| Órbita | 3 | 57,38 | 83,8% | 395,4 | 20,7 | 12 | 0 / 577 |
| Condução | 3 | 57,30 | 87,3% | 400,2 | 20,6 | 11 | 0 / 577 |
| Raio X em órbita | 3 | 57,35 | 89,9% | 400,5 | 20,6 | 11 | 0 / 577 |
| Fluxo de energia | 3 | 2,10 | 46,2% | 409,8 | 21,7 | 23 | 428 / 458 |
| Abrir e fechar cartões | 3 | 5,40 | 38,3% | 406,4 | 22,3 | 22 | 89 / 223 |
| Trocar de painel | 3 | 28,10 | 69,3% | 419,8 | 20,9 | 24 | 367 / 419 |

## Comparação alternada com o Android nativo

Esta comparação usa a prévia anterior à retirada do vídeo de abertura.
Em três pares de medições no mesmo emulador, a mediana até o modelo PHEV 34 ficar pronto
caiu de **3546 ms para 597 ms** (83,2% menos).
Na condução simulada, a versão nativa usou **41,7% menos CPU** e
**61,5% menos memória PSS**. A abertura completa com o vídeo e o movimento
de câmera durou 21,12 s na prévia e 21,73 s no original.

### Abertura em milissegundos

| Rodada | Modelo oficial | Modelo nativo | Primeiro envio nativo | Primeira cena oficial | Início da revelação nativa | Fim oficial | Fim nativo |
|---|---:|---:|---:|---:|---:|---:|---:|
| 1 | 3772 | 599 | 578 | 16596 | 15680 | 22014 | 21134 |
| 2 | 3537 | 555 | 547 | 16047 | 15624 | 21443 | 21089 |
| 3 | 3546 | 597 | 588 | 16300 | 15671 | 21731 | 21124 |

O primeiro envio do Filament ocorre atrás do vídeo e pode anteceder a conclusão das rodas.
A revelação marca o início do desaparecimento do vídeo. A cena do WebView usa o primeiro
passe com mais de 10 mil triângulos. Nenhum desses marcadores mede o primeiro pixel no painel.
O marco de modelo pronto usa o sinal interno de cada implementação.

### Medianas em janelas de dez segundos

Em cada par de colunas a versão oficial vem primeiro. CPU em porcentagem de um núcleo.
PSS em MiB ao fim da janela. No WebView, a soma inclui o processo de renderização.

| Cenário | FPS 3D oficial | FPS 3D nativo | CPU oficial | CPU nativa | PSS oficial | PSS nativa |
|---|---:|---:|---:|---:|---:|---:|
| Parado | 2,40 | 0,00 | 18,2 | 0,3 | 340,8 | 135,5 |
| Órbita | 55,30 | 57,79 | 83,1 | 51,2 | 345,7 | 135,4 |
| Condução | 55,40 | 57,79 | 87,3 | 50,9 | 352,0 | 135,6 |
| Raio X | 55,39 | 57,80 | 89,7 | 55,1 | 353,5 | 156,8 |
| Fluxo de energia | 2,40 | 0,00 | 51,9 | 28,2 | 363,4 | 158,8 |
| Abrir e fechar cartões | 5,00 | 0,00 | 39,5 | 9,1 | 365,6 | 165,6 |
| Trocar de área | 28,50 | 10,20 | 71,1 | 18,1 | 400,4 | 169,2 |

A câmera estática deixa de pedir quadros. O painel pode continuar animando o fluxo
de energia mesmo com zero novos quadros 3D. A contagem de FPS de uma troca de área
depende de quantos quadros a troca exige da cena. A tabela seguinte mede a janela Android.

### Fluidez da interface

Soma das três rodadas. Cada célula mostra quadros com atraso / total e, depois do ponto
central, o contador de prazos perdidos. O travessão indica ausência de quadros na janela.

| Cenário | Oficial | Nativo |
|---|---:|---:|
| Parado | 11/155 · 6 | — |
| Órbita | 755/1703 · 76 | 0/1743 · 0 |
| Condução | 242/1705 · 29 | 0/1743 · 0 |
| Raio X | 519/1703 · 76 | 0/1743 · 0 |
| Fluxo de energia | 1633/1711 · 183 | 289/1744 · 15 |
| Abrir e fechar cartões | 372/729 · 53 | 0/443 · 0 |
| Trocar de área | 1105/1239 · 118 | 190/643 · 23 |

A resposta mede o tempo da chamada até o segundo callback de quadro. Abrir e fechar
cartões gerou 30 ações, e as trocas de área geraram 12. Os valores abaixo são mediana e
máximo em milissegundos. O teste usa chamadas de interface e exclui o transporte de toques.

| Cenário | Oficial | Nativo |
|---|---:|---:|
| Abrir e fechar cartões | 35,9 / 58,2 | 31,0 / 48,8 |
| Trocar de área | 39,8 / 68,3 | 31,3 / 43,9 |

Na primeira troca de cada rodada, a versão oficial ainda indicava a área 1 no segundo
callback, embora o destino solicitado fosse 2. A posição final do ciclo foi 1 em todas as
rodadas. A prévia também conferiu o destino 350 ms após cada ação. Os tempos de resposta
não comprovam o fim da transição nem a equivalência visual dos dois caminhos.

### Método e limites

Cada rodada iniciou o APK oficial 1.0.2, mediu a abertura e os sete cenários e repetiu a
sequência na prévia Android de depuração. O processo foi encerrado entre lançamentos.
Os cenários repetiram a ordem e os estímulos do ensaio anterior, incluindo a condução a
20 Hz, as cinco aberturas e fechamentos e as quatro mudanças de área. O WebView usou
DPR 1. O nativo usou a resolução padrão. O emulador estava em DEMO, sem veículos ou telefones
conectados. A instrumentação difere entre os dois aplicativos. O WebView usa CDP e tempo de
CPU em `/proc`. A versão nativa usa `Process.getElapsedCpuTime`, contadores do Filament e
`dumpsys`. A carga do host varia durante a sessão.

O APK de referência é anterior ao código desta branch. A prévia usou modelos disponíveis
em outra cópia local do mesmo projeto, sem confirmação do pacote fixado em `assets.lock.json`.
As últimas mudanças no desfoque das rodas, cores e cache das áreas foram posteriores a essa
comparação. A reprodução da parte nativa está em
[compilação e teste](../architecture/android-shell.md#desktop-and-card-smoke-test).
Os [dados das três rodadas](performance-android-9-native.json) incluem o hash do APK medido.
São medidas no emulador. A fluidez, a aparência e a integração com a central ainda precisam
de validação no hardware de destino.
