# Projeto Temporizar — app Android

## 0. Como trabalhar comigo
- Faço tudo pelo celular (Moto G35 5G), sem computador. Fale em português, direto, e me entregue sempre link ou texto pronto.
- Repositório: `pereiraalisson167-beep/temporizar` (já criado, com README). Se não estiver anexado à sessão, anexe com permissão de escrita. O segredo TEMPORIZAR_KEY já está cadastrado (nome corrigido pelo dono em 28/11/2026).
- Se a skill `app-android-pelo-celular` estiver disponível, carregue e siga o processo dela; o que ela manda pedir no começo já está respondido aqui. Se não estiver, siga a seção 9.
- Não me pergunte de novo o que está decidido. O que faltar vira valor padrão explícito, anotado no ESTADO.md e na mensagem de entrega. Pergunte só o que realmente bloquear.
- Primeiro passo: salve este documento como `CLAUDE.md` na raiz (especificação viva) e crie `ESTADO.md` (decisões, versões publicadas, pendências). Mantenha os dois atualizados: são a primeira leitura ao retomar.

## 1. O produto
Contagem regressiva ou cronômetro que flutua sobre qualquer app e, ao terminar, já guarda data e hora de início e tempo e abre "O que foi feito nesse período?". O diferencial é o registro depois do tempo (controle de horas + micro-diário), não a personalização visual.
1. Início: modo (Contagem regressiva com tempo definido ou Cronômetro livre) e Iniciar.
2. O app sai da frente e fica uma pílula flutuante: uma linha por sessão com ponto de estado (verde rodando, amarelo pausado), data e hora de início curtas, HH:MM e botão Pausar/Retomar.
3. Toque na pílula: abre o card da sessão sem pausar (anotação em andamento, Colar, Finalizar, Minimizar).
4. Fim (zerou ou Finalizar): a sessão é registrada na hora e abre o card "O que foi feito nesse período?" com nome e tempo preenchidos.
5. Histórico: linha do tempo por dia, filtro por atividade com soma de horas, leitura e edição das notas.

## 2. Decisões tomadas
- Nome: Temporizar. Pacote (namespace e applicationId): `br.com.temporizar.app`. Textos em pt-BR, tema claro/escuro seguindo o sistema, ícone vetorial adaptativo com camada monocromática.
- Visor só HH:MM, sem segundos, em todo lugar. Regressiva arredonda para cima, ceil(restanteMs / 60000): restando de 25 min a 24 min 01 s mostra 00:25; de 1 min a 1 s mostra 00:01; no zero mostra 00:00 e dispara o fim. Cronômetro arredonda para baixo. O banco guarda milissegundos exatos.
- Tempos rápidos 15, 25, 45 e 60 min, mais campo HH:MM (mínimo 1 min). Várias sessões ao mesmo tempo (desde a 1.2.0): "+ Novo" na pílula abre o Início para começar mais uma.
- Finalizar fica no card, não na pílula (evita encerrar sem querer ao arrastar).
- Fim da regressiva: vibração e som num canal de notificação próprio, "Fim do tempo" (ajustável no Android). A notificação da sessão em andamento é silenciosa.
- Sessão que passa da meia-noite conta no dia em que começou. Fuso: ZoneId.systemDefault().
- Dados só no celular (Room), com allowBackup ligado. Backup em arquivo fica para a Fase 4.
- Entrega: APK nos Releases do GitHub, nome fixo `temporizar.apk`. versionName: 0.1.0 na Fase 1, 0.2.0 na Fase 2, 1.0.0 na Fase 3.
- Aparelho: Moto G35 5G (MyUX), Android 14 ou 15 (trate os dois), 4 GB de RAM (a MyUX encerra processos em segundo plano com facilidade), tela 1080×2400 a 120 Hz, câmera em furo no centro do topo. minSdk 26; compileSdk e targetSdk 35.

## 3. Regra de ouro: a verdade está no banco, não no processo
O Android vai matar o processo em algum momento; o tempo não pode depender do app estar vivo.
- A sessão nasce no banco ao tocar em Iniciar. Serviço, pílula e notificação só exibem o que está gravado; se tudo morrer, o tempo é recalculado do banco.
- Tabela `sessions` (Room versão 1, `exportSchema = true`, schemas no repositório desde já), no mínimo: id, uuid único, taskName, taskKey (nome em minúsculas e sem espaços sobrando, para agrupar e somar), mode, plannedMs (nulo no cronômetro), status (RODANDO, PAUSADA, CONCLUIDA), startedAtWall, runStartElapsed e runStartWall (início do trecho atual; nulos se pausada), accumulatedMs, bootCount, endedAtWall, durationMs, note (padrão ""), interrupted, updatedAt.
- Motor de tempo em funções puras (pacote `domain/`, relógio injetável) com testes JUnit: decorrido = accumulatedMs + (SystemClock.elapsedRealtime() − runStartElapsed). Pausar soma o trecho em accumulatedMs e zera o início; retomar grava novo início. Proibido segundos++ ou laço de delay(1000).
- Reinício do celular: elapsedRealtime zera no boot. Guarde Settings.Global.BOOT_COUNT; se mudou, recalcule o trecho pelo relógio de parede (runStartWall) e marque interrupted. No BOOT_COMPLETED: regressiva vencida → concluir com o tempo planejado; regressiva em curso → reagendar o alarme; cronômetro → seguir contando. Avise por notificação e, ao finalizar sessão interrompida, deixe a duração editável.
- Finalizar é idempotente no próprio banco: `UPDATE ... WHERE id = ? AND status IN ('RODANDO','PAUSADA')`; se mudar 0 linhas, ignore. Somado a uma máquina de estados em StateFlow com Mutex (Ocioso → Rodando ⇄ Pausado → AguardandoNota → Ocioso), isso impede registro duplicado quando o toque em Finalizar coincide com o 00:00.
- A nota é gravada enquanto digito (meio segundo depois da última tecla) e cada trecho colado vai para o banco na hora, nunca só para uma variável. Fechar o card não perde nada: a sessão fica no histórico como "sem anotação", editável depois.

## 4. Serviço, alarme e visor
- Manifesto: SYSTEM_ALERT_WINDOW, FOREGROUND_SERVICE, FOREGROUND_SERVICE_SPECIAL_USE, POST_NOTIFICATIONS, USE_EXACT_ALARM, SCHEDULE_EXACT_ALARM (maxSdkVersion 32), RECEIVE_BOOT_COMPLETED, VIBRATE, REQUEST_IGNORE_BATTERY_OPTIMIZATIONS.
- Foreground service com `android:foregroundServiceType="specialUse"` e a propriedade `android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE` descrevendo o uso. Sem isso o Android 14 fecha o app.
- Iniciar o serviço a partir da tela aberta. Notificação fixa com nome, HH:MM e ações Pausar/Retomar e Finalizar; tocar abre o app.
- START_STICKY. Ao ser recriado pelo sistema: ler a sessão do banco, mostrar a pílula primeiro e só então chamar startForeground, dentro de try/catch (no Android 15, app com sobreposição só inicia serviço em primeiro plano estando em segundo plano se a janela flutuante estiver visível). Se falhar: notificação comum "Sessão em andamento — toque para continuar"; o tempo segue certo porque vem do banco.
- Fim da regressiva por AlarmManager.setExactAndAllowWhileIdle (ELAPSED_REALTIME_WAKEUP) no instante exato, para disparar com a tela apagada (o Handler para no sono profundo). USE_EXACT_ALARM é concedida na instalação (app pessoal, instalado por APK). Confira canScheduleExactAlarms() antes; se negado, use setAndAllowWhileIdle sem quebrar. Pausar cancela o alarme; retomar e recuperar reagendam.
- No fim: UPDATE idempotente → vibração e som → card de nota na tela (Fase 2) ou, sem sobreposição, notificação "Tempo encerrado — toque para anotar" que abre a tela de nota.
- Visor atualizado só na virada do minuto (agendar para o próximo limite de minuto, nunca a cada segundo) e redesenhado na hora ao ligar a tela (ACTION_SCREEN_ON e ACTION_USER_PRESENT); sem isso a pílula mostra hora velha depois do sono profundo.

## 5. Janela flutuante (Fase 2)
- No overlay, Views clássicas (XML), não Compose: ComposeView fora de Activity exige LifecycleOwner e SavedStateRegistryOwner manuais; faltando um, o app cai. Compose fica nas telas normais.
- TYPE_APPLICATION_OVERLAY, tamanho WRAP_CONTENT (nunca tela cheia, para não bloquear os apps de baixo).
- Ao tocar em Iniciar com sobreposição permitida, o app sai da frente (moveTaskToBack) e fica só a pílula.
- Rodando ou pausado: FLAG_NOT_FOCUSABLE, para os apps de baixo continuarem recebendo toque e teclado.
- Pílula: diferenciar toque de arraste pelo touchSlop do sistema. Arrastar move; toque simples abre o card; ao soltar, encosta na borda mais próxima; a posição fica lembrada. Sempre limitar X e Y à área visível atual (WindowMetrics) antes de redimensionar, ao girar a tela e na troca pílula ↔ card.
- Card de nota: tirar FLAG_NOT_FOCUSABLE, manter FLAG_NOT_TOUCH_MODAL (toque fora continua indo para o app de baixo), updateViewLayout, levar o card para o topo central abaixo da barra de status e do furo da câmera (insets statusBars + displayCutout), focar o campo e só chamar showSoftInput depois que a janela ganhar foco (onWindowFocusChanged). Ao salvar ou minimizar, devolver FLAG_NOT_FOCUSABLE na hora.
- Com o card focável, o Android entrega o botão Voltar ao overlay: trate KEYCODE_BACK para minimizar o card, senão o Voltar não faz nada.
- Confira Settings.canDrawOverlays antes de cada addView, com try/catch. Sem permissão, ou se ela for revogada no meio, o app segue no modo notificação sem quebrar.
- Ao concluir a nota: remover o overlay e encerrar o serviço (stopForeground + stopSelf), sem notificação fantasma.

## 6. Anotar durante a contagem (Fase 3)
- O card aberto pelo toque na pílula mostra a nota da sessão (o mesmo campo note) e, se houver texto copiado, o botão "+ Colar: 'começo do trecho…'". Cada colagem entra como "• trecho" em linha nova e é gravada na hora. Depois Minimizar e seguir usando os outros apps, com o tempo correndo.
- Área de transferência: o Android só deixa ler com a janela em foco. Ao abrir o card, tirar FLAG_NOT_FOCUSABLE, pedir foco e ler o ClipboardManager só depois de onWindowFocusChanged(true).
- Implementar também os caminhos oficiais, que não dependem de foco: "Anotar no Temporizar" no menu de seleção de texto de qualquer app (ACTION_PROCESS_TEXT, Activity transparente que anexa o trecho à sessão ativa, mostra aviso curto e fecha) e alvo do Compartilhar texto (ACTION_SEND text/plain), com o mesmo efeito. Sem sessão ativa: avisar e oferecer abrir o app.
- Colisão: se o tempo zerar com o card aberto, não apagar nem recriar o campo; registrar o fim (UPDATE idempotente) e trocar "Minimizar" por "Concluir e salvar nota".

## 7. Telas
- Início: Regressiva/Cronômetro; tempos rápidos; Iniciar. Sem nome da atividade (desde a 1.2.0): o cabeçalho de cada sessão é a data e a hora em que ela começou, gravados no lugar do nome. Com sessões ativas, mostra-as em cima e o formulário do próximo embaixo.
- Permissões (na primeira abertura e acessível depois): lista com o status de cada item, atualizado ao voltar para a tela: Notificações (Android 13+); Sobreposição, a partir da Fase 2 (ACTION_MANAGE_OVERLAY_PERMISSION com o pacote); Bateria sem restrições (ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS); Alarmes exatos, só se canScheduleExactAlarms() vier falso. Se a Sobreposição aparecer bloqueada como "configuração restrita" (APK instalado por arquivo), mostrar o caminho: Configurações > Apps > Temporizar > ⋮ > Permitir configurações restritas.
- Nota (tela normal): mesma função do card; é o modo reserva sem sobreposição.
- Histórico: dias do mais recente ao mais antigo, com total do dia; cada item com início–fim, nome, duração HH:MM e o começo da nota. Filtro por atividade (pelo taskKey) com soma de horas. Abrir a sessão para ler e editar a nota e corrigir a duração (esquecer o cronômetro ligado acontece). Excluir com Desfazer.
- Padrões do Acalmar: aviso (snackbar) no topo, contentDescription em todo botão só com ícone, singular e plural ("1 sessão", "2 sessões"), falhas de runCatching registradas com Log.w("Temporizar", …).

## 8. Fases — pare ao fim de cada duas
Ao fim de cada duas fase: testes verdes, release publicado, telas do emulador revisadas e ESTADO.md atualizado. Então me mande o link https://github.com/pereiraalisson167-beep/temporizar/releases/latest, o que mudou, o que foi testado no emulador e o que só o celular real confirma, um checklist curto de teste no Moto G35 e 4 ou 5 imagens das telas. Depois PARE e espere eu responder "ok, próxima fase" ou mandar os problemas.
- Fase 1 — Fundação (0.1.0): pipeline, assinatura, banco v1, motor de tempo com testes, Início, Permissões, serviço com notificação e ações, alarme do fim, tela de Nota e Histórico. Já dá para usar só pela notificação.
- Fase 2 — Janela flutuante (0.2.0): seção 5, recuperação após o sistema matar o processo e atualização ao ligar a tela.
- Fase 3 — Anotar durante a contagem (1.0.0): seção 6.
- Fase 4 — só quando eu pedir: categorias/projetos, copiar resumo do dia em texto, exportar CSV, backup e restauração em arquivo (como no Acalmar).

## 9. Processo (resumo da skill)
- Não há SDK Android local: tudo compila e testa no GitHub Actions. GitHub pela API REST (`gh api`). Espere o CI em laços de até ~9 min; erro de compilação aparece como comentário no commit.
- Copie do repositório público `pereiraalisson167-beep/acalmar-app`: `.github/workflows/build.yml` e `ui-check.yml`, `ci/prepare-signing.sh`, `ci/publish-release.sh`, `ci/report-failure.sh`, os utilitários de `ci/ui/run.py`, `gradle/`, `gradlew*`, `settings.gradle.kts` e `gradle/libs.versions.toml` (Gradle 8.11.1, AGP 8.7.3, Kotlin 2.0.21, KSP 2.0.21-1.0.28, Compose BOM 2024.12.01, Room 2.6.1, Navigation 2.8.5; não troque versões sem necessidade). Troque pacote, chave (`keystore/temporizar-release.p12`, alias `temporizar`), dname, nome do APK, textos do release e o PKG do run.py.
- Ramos: `dev` para iterar, `main` só depois de uma rodada sem falha (`git merge --ff-only`). Commit e push em `dev` ao fim de cada etapa.
- Primeira versão: ainda não existe release anterior. O ui-check precisa pular o teste de atualização quando o APK publicado não existir, em vez de falhar.
- Banco: mudou tabela = nova versão + AutoMigration (coluna nova NOT NULL com defaultValue). Proibido fallbackToDestructiveMigration: apagaria meu histórico numa atualização.
- Roteiro do emulador (run.py) para este app: conceder permissões por adb (`appops set <pacote> SYSTEM_ALERT_WINDOW allow` e `pm grant <pacote> android.permission.POST_NOTIFICATIONS`). O timer usa elapsedRealtime, então mudar a data do emulador não acelera nada: use regressiva de 1 minuto e espere. Conferir: regressiva até o fim → nota salva aparece no Histórico; cronômetro com pausa → Finalizar → duração coerente; processo morto no meio (`adb root` e `kill -9`) → tempo preservado; versão nova instalada por cima → histórico mantido. O uiautomator pode não enxergar a janela flutuante: confirme por `dumpsys window` e screencap, sem travar o roteiro procurando por ela.
- Antes de cada release: conferir tag, título e tamanho; comparar pacote, certificado SHA-256 e versionCode com o release anterior (androguard).
- Antes do primeiro release, confira a regra atual do Google de verificação de desenvolvedor no Brasil e me avise se algo mudou para instalar APK direto.
