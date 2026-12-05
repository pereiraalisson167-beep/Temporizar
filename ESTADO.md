# ESTADO — Temporizar

Primeira leitura ao retomar. A especificação viva está em `CLAUDE.md`.

## Onde estamos
- **Fase 1 (0.1.0)**: publicada em 28/11/2026 (v0.1.0-3). Testada pelo dono no Moto G35 no mesmo dia:
  regressiva de 15 min continuou depois de reiniciar o app, notificação acompanhou o tempo,
  "Tempo encerrado" chegou, nota e histórico certos.
- **Fase 2 (0.2.0)**: publicada em 28/11/2026 (v0.2.0-4). Testada pelo dono no Moto G35 no mesmo dia:
  reinício do celular no meio de uma regressiva (aviso "Sessão retomada depois do reinício" e
  duração editável), girar a tela, pílula sobre outros apps (inclusive em tela dividida), pausar
  e retomar, cronômetro com a tela apagada, excluir com Desfazer. Dono respondeu "ok, próxima fase".
- **Fase 3 (1.0.0)**: publicada em 29/11/2026 (v1.0.0-5). CI verde no emulador (API 34), com teste de
  atualização real 0.2.0 → 1.0.0 (histórico mantido).
- **1.0.0 aprovada pelo dono** em 30/11/2026: testada no Moto G35, "tudo ok".
- **Fase 4 (1.1.0)**: pedida pelo dono em 30/11/2026 e publicada no mesmo dia (v1.1.0-6). CI verde no
  emulador (API 34) na primeira rodada, com atualização real 1.0.0 → 1.1.0 (banco 1 → 2,
  histórico mantido). Testada pelo dono no Moto G35 (04/12/2026): funcionando.
- **1.2.0** (pedida pelo dono em 05/12/2026): sem nome da atividade (o cabeçalho é a data e a hora
  de início) e várias sessões ao mesmo tempo, com "+ Novo" na pílula. Em PR para `main`, no ramo
  `claude/project-thread-h88aex` (PR 2), também enviada a `dev` com a autorização do dono.
  "Conferir telas" verde em `dev` (commit 5fa4901): testes, APK e roteiro do emulador sem falhas,
  com atualização real 1.1.0 → 1.2.0 e duas sessões ao mesmo tempo. Não publicada (sai no merge em `main`).
- Segredo da chave: `TEMPORIZAR_KEY` (nome corrigido pelo dono). A chave está em
  `keystore/temporizar-release.p12`; perder ou trocar a senha impede atualizar sem desinstalar.
- Execuções cujo commit muda arquivo de workflow ficam retidas ("action_required") até o dono
  aprovar no GitHub (proteção de repositórios públicos). Evitar mexer em `.github/workflows`. O "Conferir telas" só roda sozinho em `main` e `dev`.

## Versões publicadas
| Versão | Tag | Data | Observação |
|---|---|---|---|
| 0.1.0 | v0.1.0-3 | 28/11/2026 | Fase 1. versionCode 3, 1,29 MB. Certificado SHA-256 323D0CB0A8A31B023A6D3498C3C3899449CB483891ED6CA51783F4C26A674860 |
| 0.2.0 | v0.2.0-4 | 28/11/2026 | Fase 2. versionCode 4, 1,32 MB. Mesmo pacote e mesmo certificado da 0.1.0 (conferido com androguard) |
| 1.0.0 | v1.0.0-5 | 29/11/2026 | Fase 3. versionCode 5, 1,32 MB. Mesmo pacote e mesmo certificado (conferido com androguard) |
| 1.1.0 | v1.1.0-6 | 30/11/2026 | Fase 4. versionCode 6, 1,45 MB. Banco versão 2. Mesmo pacote e mesmo certificado (conferido com androguard) |

## Decisões e valores padrão (o que a especificação não fixou)
- Segredo do repositório: `TEMPORIZAR_KEY` (nome dado pelo dono). O workflow o entrega aos scripts
  como `KEYSTORE_PASSWORD`. Mínimo de 12 caracteres; a chave é criada no primeiro build em `main`
  e gravada em `keystore/temporizar-release.p12` (alias `temporizar`).
- Desde a 1.2.0 o app não pede nome: veja "Decisões da 1.2.0".
- Campo HH:MM aceita "00:25", "1:30", "130" (= 1 h 30) e "45" (= 45 min). Máximo de 24 h na regressiva.
  Valor inicial do campo: 00:25.
- Notificação da sessão: título = nome; texto "00:25 restantes", "00:12 decorridos" ou
  "Pausado · …". Ações: Pausar/Retomar e Finalizar (Finalizar abre o app na tela de nota).
- Canais: "Sessão em andamento" (silencioso), "Fim do tempo" (som de notificação padrão + vibração
  0-500-250-500-250-800 ms; ajustável no Android), "Avisos" (reinício do celular).
- Sair da tela de nota (Concluir ou Voltar) conclui a nota: a sessão fica no histórico, editável.
- Na tela da sessão em andamento (Início) já existe o campo "Anotação (opcional)", gravado enquanto
  se digita — o mesmo campo `note` que a tela de nota e o card da Fase 2/3 usam.
- Duração corrigida no histórico vira minutos inteiros; o fim passa a ser início + duração.
- Excluir sessão: snackbar "Sessão excluída" com "Desfazer" (devolve a mesma sessão, mesmo id).
- Primeira abertura mostra Permissões com "Continuar"; depois, botão Permissões no topo do Início.
- Tema: paleta azul-petróleo própria, claro/escuro conforme o sistema.
- Ícone: cronômetro vetorial adaptativo com camada monocromática.
- Após atualização do app (MY_PACKAGE_REPLACED) e no boot: recupera a sessão e religa o serviço.

## Decisões da Fase 2 (janela flutuante)
- Pílula some enquanto o próprio app está na tela e volta quando ele sai da frente.
- Posição padrão da pílula: borda direita, a 28% da altura; ao soltar encosta na borda mais
  próxima e o lado e a altura ficam lembrados (também depois de girar a tela).
- Card: largura de até 360 dp (tela − 16 dp), no topo central abaixo da barra de status e do furo.
- Toque na pílula abre o card já com o teclado; Voltar minimiza (no card de fim, Voltar conclui).
- Fim do tempo: o card "O que foi feito nesse período?" abre sozinho com o teclado; se o card já
  estava aberto, o texto fica e "Minimizar" vira "Concluir e salvar nota" (colisão da seção 6).
- O aviso "Tempo encerrado" (som e vibração) aparece por cima do topo do card por alguns segundos.
- Sem permissão de sobreposição, ou se ela for revogada no meio, o app segue pela notificação.
- Ponto: verde rodando, amarelo pausado, azul-petróleo concluído.

## Decisões da Fase 3 (anotar durante a contagem)
- "+ Colar: 'começo do trecho…'" aparece no card quando há texto copiado; o começo tem até 24
  letras e é cortado no fim de uma palavra. Também aparece na tela da sessão do app e na tela de
  nota do fim (modo reserva, sem a janela flutuante).
- O Android só entrega a área de transferência com a janela em foco e, do Android 12 em diante,
  avisa quando um app a lê. O app só lê o conteúdo quando ele muda (a hora da cópia vem na
  descrição, que não gera aviso) e nunca lê texto marcado como sensível (senhas).
- Um trecho já colado não é oferecido de novo até que outro texto seja copiado.
- "Anotar no Temporizar" (texto selecionado) e Compartilhar texto anexam à sessão em andamento ou,
  se ela acabou de terminar e a nota ainda não foi concluída, a essa sessão. Sem sessão: aviso
  "Nenhuma sessão em andamento" com "Abrir o Temporizar" e "Fechar".
- Trecho longo é cortado em 20.000 caracteres. Compartilhar usa o texto; sem texto, o assunto.
- Se a nota mudar por fora com o card na tela, o card mostra a versão do banco (o banco manda).

## Decisões da Fase 4 (projetos, resumo, planilha e backup) — valores padrão
- Versão 1.1.0 (a especificação não fixou o número da Fase 4).
- **Projetos** fazem o papel de categoria: um nível só, opcional, um por sessão. Escolha no Início
  (chips "Nenhum", projetos e "Novo projeto"); ao repetir uma atividade, o projeto da última vez já
  vem marcado. Na sessão aberta pelo histórico dá para trocar o projeto. Menu ⋮ > Projetos lista
  horas e sessões de cada um; tocar renomeia ou exclui (as sessões continuam, sem projeto).
- Banco versão 2: tabela `projects` e coluna `sessions.projectId` (nula), por AutoMigration 1 → 2.
- **Histórico**: filtro por projeto (com "Sem projeto") além do filtro por atividade; o projeto
  aparece em cada sessão; o resumo segue os filtros aplicados.
- **Resumo do dia**: ícone de copiar em cada dia do histórico; texto com total, sessões (com notas),
  soma por atividade e por projeto. O próprio resumo não é oferecido no "+ Colar".
- **Planilha (CSV)**: padrão brasileiro — separador ";", vírgula decimal, UTF-8 com marca no começo,
  datas dd/MM/aaaa. Colunas: Data, Início, Fim, Atividade, Projeto, Duração (HH:MM), Horas
  (decimal), Anotação, Interrompida. Todas as sessões concluídas, da mais antiga para a mais nova.
- **Backup** (como no Acalmar): arquivo .json com projetos e sessões concluídas (a sessão em
  andamento entra no backup seguinte). Restaurar substitui as sessões do histórico e os projetos
  pelos do arquivo; com sessão em andamento, recusa. Backup automático numa pasta escolhida,
  3 arquivos em rodízio, quando o app abre ou sai da tela, se algo mudou e passou 1 hora.
  O cartão de situação fica em destaque sem backup em arquivo ou com o último há mais de 30 dias.
- Menu ⋮ do Início: Projetos, Backup e planilha, Permissões.

## Decisões da 1.2.0 (sem nome; várias sessões ao mesmo tempo) — valores padrão
- O Início não tem mais o campo "Nome da atividade" nem as sugestões e chips das recentes. O
  cabeçalho de cada sessão é a data e a hora de início ("05/12/2026 22:30"), gravado no lugar do
  nome (`taskName`), então aparece igual no card, na notificação, no histórico, no resumo, na
  planilha e no backup. Na pílula, curto: "05/12 22:30". Sem mudança no banco (continua versão 2).
- Sessões antigas mantêm o nome. O filtro e a soma "por atividade" só consideram as que têm nome;
  sem nenhuma, o filtro não aparece no histórico e o resumo do dia não traz "Por atividade".
- Como não há mais nome, o projeto não vem marcado sozinho: escolhe-se no Início a cada sessão.
- Várias sessões podem correr ao mesmo tempo, sem limite. Cada regressiva tem o seu alarme do fim.
- Pílula: uma linha por sessão (ponto, data e hora curtas, HH:MM e Pausar/Retomar) e, embaixo,
  "+ Novo". Tocar numa linha abre o card daquela sessão; arrastar qualquer parte move a pílula.
- "+ Novo" abre o app no Início, que mostra as sessões em andamento em cima e o formulário
  ("Novo temporizador ou cronômetro") embaixo, para escolher modo e tempo. Iniciar devolve à pílula.
- Notificação fixa: com uma sessão, igual à de antes (com Pausar/Retomar e Finalizar); com várias,
  "N sessões em andamento" e uma linha por sessão, sem botões (pausar e finalizar pela pílula ou
  pelo app). Cada fim de regressiva tem a sua notificação "Tempo encerrado".
- Quando uma sessão termina com outras rodando, abre o card "O que foi feito nesse período?" dela;
  ao concluir, a pílula volta com as outras. Se várias terminarem juntas, os cards abrem um de cada
  vez. "Anotar no Temporizar" e Compartilhar anexam à sessão em andamento mais recente.

## Como o tempo funciona (resumo técnico)
- `domain/TimeEngine.kt`: funções puras, testadas em `TimeEngineTest` e `FormatsTest` (29 testes,
  rodam também fora do Android).
- `SessionController`: Mutex + UPDATEs condicionados (`WHERE status IN ('RODANDO','PAUSADA')`);
  estado derivado do banco (sessões ativas) + fila "aguardando nota" (`Engine`).
- `SessionService`: serviço em primeiro plano `specialUse`, START_STICKY; atualiza a notificação na
  virada do minuto e ao ligar a tela.
- `EndAlarm`: `setExactAndAllowWhileIdle(ELAPSED_REALTIME_WAKEUP)`; sem permissão de exato, usa o
  aproximado.

## Verificação de desenvolvedor do Google (Brasil)
- Conferido em 28/11/2026: a exigência está em vigor no Brasil desde 30/09/2026 para apps
  instalados por lojas participantes em aparelhos certificados. A instalação direta de APK ainda
  funciona; algumas reportagens citam aviso de risco extra para desenvolvedor não verificado.
  Expansão global prevista para 2027. Reconferido em 29/11/2026, antes da 1.0.0: sem mudança.
  O dono instalou 0.1.0 e 0.2.0 por APK no Moto G35 sem problema.

## Pendências
- Só o celular real confirma: pílula e card sobre outros apps na MyUX, "configuração restrita"
  na permissão de sobreposição (APK instalado por arquivo), MyUX encerrando o app em segundo plano
  com a pílula na tela, som/vibração do canal "Fim do tempo", reinício real do aparelho, girar a
  tela com a pílula, teclado da Motorola no card.
- Ponto de atenção visto no emulador: o aviso "Tempo encerrado" cobre o topo do card por alguns
  segundos no fim do tempo.
- Só o celular real confirma na Fase 3: "Anotar no Temporizar" no menu de texto do Chrome/WhatsApp
  (alguns apps escondem esse menu), o aviso do Android ao ler a área de transferência e o
  teclado da Motorola com o card.
- 1.2.0: merge do PR 2 em `main` (publica a versão), a cargo do dono.
- Só o celular real confirma na 1.2.0: a pílula mais alta com duas ou três sessões na MyUX, abrir o
  app pelo "+ Novo" com a pílula na tela e dois sons de fim seguidos.
- Só o celular real confirma na Fase 4: salvar o backup no Google Drive pela tela "Salvar" do
  Android, abrir a planilha no Excel/Google Planilhas do celular, o backup automático continuar
  gravando na pasta depois de dias (a MyUX pode limitar) e a restauração num celular novo.
