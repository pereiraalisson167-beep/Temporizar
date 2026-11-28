# ESTADO — Temporizar

Primeira leitura ao retomar. A especificação viva está em `CLAUDE.md`.

## Onde estamos
- **Fase 1 (0.1.0)**: código escrito; aguardando o primeiro CI.
- **Bloqueio atual**: envio ao GitHub recusado (403). O app do Claude no GitHub não tem permissão de
  escrita no repositório `pereiraalisson167-beep/Temporizar`. Resolver em
  https://github.com/apps/claude/installations/select_target (incluir o repositório) e, se pedir,
  reconectar em claude.ai/connect-github. Até lá, o trabalho fica só no contêiner da sessão.

## Versões publicadas
| Versão | Tag | Data | Observação |
|---|---|---|---|
| — | — | — | nenhuma ainda |

## Decisões e valores padrão (o que a especificação não fixou)
- Segredo do repositório: `TEMPORIZADOR_KEY` (nome dado pelo dono). O workflow o entrega aos scripts
  como `KEYSTORE_PASSWORD`. Mínimo de 12 caracteres; a chave é criada no primeiro build em `main`
  e gravada em `keystore/temporizar-release.p12` (alias `temporizar`).
- Nome da atividade é obrigatório para iniciar ("Digite o nome da atividade").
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

## Como o tempo funciona (resumo técnico)
- `domain/TimeEngine.kt`: funções puras, testadas em `TimeEngineTest` e `FormatsTest` (29 testes,
  rodam também fora do Android).
- `SessionController`: Mutex + UPDATEs condicionados (`WHERE status IN ('RODANDO','PAUSADA')`);
  estado derivado do banco (sessão ativa) + "aguardando nota".
- `SessionService`: serviço em primeiro plano `specialUse`, START_STICKY; atualiza a notificação na
  virada do minuto e ao ligar a tela.
- `EndAlarm`: `setExactAndAllowWhileIdle(ELAPSED_REALTIME_WAKEUP)`; sem permissão de exato, usa o
  aproximado.

## Verificação de desenvolvedor do Google (Brasil)
- Conferido em 28/11/2026: a exigência está em vigor no Brasil desde 30/09/2026 para apps
  instalados por lojas participantes em aparelhos certificados. A instalação direta de APK ainda
  funciona; algumas reportagens citam aviso de risco extra para desenvolvedor não verificado.
  Expansão global prevista para 2027. Reconferir antes de cada release.

## Pendências
- Liberar a escrita do app do Claude no repositório (ver Bloqueio atual).
- Fase 1: primeiro CI, revisão das telas, release 0.1.0.
- Fase 2: janela flutuante (seção 5 do CLAUDE.md).
- Só o celular real confirma: comportamento da MyUX com bateria restrita, som/vibração do canal
  "Fim do tempo", reinício real do aparelho.
