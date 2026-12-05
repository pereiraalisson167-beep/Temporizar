#!/usr/bin/env python3
"""Percorre o Temporizar no emulador, salvando uma imagem de cada tela.

Usado pelo workflow "Conferir telas". Uso:

    run.py <apk novo> [apk publicado]

Com o APK publicado, o roteiro começa nele (registra uma sessão com nota), instala a versão nova
por cima e confere que o histórico continua lá. Depois usa as funções da versão nova:
regressiva de 1 minuto até o fim (com o app em segundo plano, pela notificação), cronômetro com
pausa, processo morto no meio da sessão, duas sessões ao mesmo tempo (+ Novo na pílula), histórico com filtro, correção de duração e exclusão com
Desfazer. O tempo usa elapsedRealtime, então mudar a data do emulador não acelera nada: o roteiro
espera de verdade.
"""
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

OUT = "ui-out"
PKG = "br.com.temporizar.app"
# Cabeçalho de uma sessão desde a 1.2.0: data e hora de início ("05/12/2026 22:30").
DATE_LABEL = r"\d\d/\d\d/\d{4} \d\d:\d\d"
os.makedirs(OUT, exist_ok=True)
steps = open(os.path.join(OUT, "steps.txt"), "w")
failures = []
MAX_FAILURES = 8


class Abort(Exception):
    """Falhas demais: o roteiro se perdeu e não adianta continuar."""


def fail(description):
    failures.append(description)
    if len(failures) >= MAX_FAILURES:
        raise Abort()


def adb(*args, timeout=90):
    try:
        return subprocess.run(("adb",) + args, capture_output=True, timeout=timeout)
    except subprocess.TimeoutExpired:
        return subprocess.CompletedProcess(args, 1, b"", b"timeout")


def note(msg):
    print(msg, flush=True)
    steps.write(msg + "\n")
    steps.flush()


def nodes():
    for _ in range(6):
        adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
        raw = adb("exec-out", "cat", "/sdcard/ui.xml").stdout.decode("utf-8", "ignore")
        try:
            return list(ET.fromstring(raw).iter("node"))
        except ET.ParseError:
            time.sleep(1)
    return []


def bounds(node):
    return tuple(map(int, re.findall(r"\d+", node.get("bounds", "[0,0][0,0]"))))


def center(node):
    x1, y1, x2, y2 = bounds(node)
    return (x1 + x2) // 2, (y1 + y2) // 2


def label_of(node):
    return (node.get("text") or "") or (node.get("content-desc") or "")


def matches(node, text=None, regex=None):
    for value in (node.get("text") or "", node.get("content-desc") or ""):
        if not value:
            continue
        if (regex and re.fullmatch(regex, value, re.S)) or (text is not None and value == text):
            return True
    return False


def find(text=None, regex=None):
    return [n for n in nodes() if matches(n, text, regex)]


def screen_size():
    out = adb("shell", "wm", "size").stdout.decode()
    m = re.search(r"(\d+)x(\d+)", out)
    return (int(m.group(1)), int(m.group(2))) if m else (1080, 2400)


def scroll(up=True):
    """Rola o conteúdo da tela (up=True mostra o que está mais abaixo)."""
    w, h = screen_size()
    y1, y2 = (int(h * 0.68), int(h * 0.32)) if up else (int(h * 0.32), int(h * 0.68))
    adb("shell", "input", "swipe", str(w // 2), str(y1), str(w // 2), str(y2), "450")
    time.sleep(1.0)


def to_top():
    for _ in range(4):
        scroll(up=False)


def press_wait_dialog():
    """Aviso do sistema ("... isn't responding") por cima do app: manda esperar."""
    waiting = find("Wait")
    if waiting:
        x, y = center(waiting[0])
        adb("shell", "input", "tap", str(x), str(y))
        time.sleep(2)
        return True
    return False


def tap(text=None, regex=None, last=False, nth=None, wait=12, optional=False, scrolls=4):
    """Toca no elemento com o texto (ou descrição) indicado. Se não estiver à vista, rola a tela."""
    label = text or regex
    deadline = time.time() + wait
    scrolled = 0
    while True:
        found = find(text, regex)
        if found and (nth is None or nth < len(found)):
            node = found[nth] if nth is not None else (found[-1] if last else found[0])
            x, y = center(node)
            adb("shell", "input", "tap", str(x), str(y))
            note(f"toque: {label} ({x},{y})")
            time.sleep(1.5)
            return True
        if press_wait_dialog():
            continue
        if time.time() > deadline:
            if scrolled < scrolls:
                scroll(up=True)
                scrolled += 1
                continue
            note(f"NAO ENCONTRADO: {label}")
            if not optional:
                note("   na tela: " + " | ".join(t for t in (label_of(n) for n in nodes()) if t)[:900])
                fail(label)
            return False
        time.sleep(1)


def visible(text=None, regex=None):
    return bool(find(text, regex))


def check(description, condition):
    if condition:
        note("ok: " + description)
    else:
        note("FALHOU: " + description)
        fail(description)


def shot(name):
    time.sleep(1.0)
    data = adb("exec-out", "screencap", "-p").stdout
    with open(os.path.join(OUT, name + ".png"), "wb") as f:
        f.write(data)
    note(f"imagem: {name}")


def type_text(value, exact=True):
    """Digita no campo em foco.

    Logo depois de tocar em um campo o teclado ainda está abrindo e as primeiras letras podem se
    perder. Por isso espera um instante e, com `exact`, confere que o texto entrou inteiro; se não
    entrou, apaga e digita de novo. Use exact=False em campos que formatam o que é digitado
    (telefone, valores em reais).
    """
    time.sleep(0.7)
    for attempt in range(3):
        adb("shell", "input", "text", value.replace(" ", "%s"))
        time.sleep(0.8)
        if not exact or any((n.get("text") or "") == value for n in nodes()):
            return
        note(f"digitacao incompleta de '{value}' (tentativa {attempt + 1}); apagando e digitando de novo")
        adb("shell", "input", "keyevent", "123")
        erase(len(value) + 2)
    fail("digitar " + value)


def back():
    adb("shell", "input", "keyevent", "4")
    time.sleep(1.2)


def hide_keyboard():
    out = adb("shell", "dumpsys", "input_method").stdout.decode("utf-8", "ignore")
    if "mInputShown=true" in out:
        back()


def go_tab(name):
    for _ in range(5):
        if tap(name, wait=3, optional=True, scrolls=0):
            return True
        back()
    fail("aba " + name)
    return False


def tap_field(label, index):
    """Toca em um campo de texto pelo rótulo ou, se não achar, pela posição na tela."""
    if tap(label, wait=3, optional=True, scrolls=0):
        return
    fields = [n for n in nodes() if n.get("class") == "android.widget.EditText"]
    if index < len(fields):
        x, y = center(fields[index])
        adb("shell", "input", "tap", str(x), str(y))
        note(f"toque: campo {index} ({x},{y})")
        time.sleep(1.5)
    else:
        note(f"NAO ENCONTRADO: campo {label}")
        fail(label)



def erase(count):
    """Apaga `count` caracteres do campo em que o cursor está."""
    for _ in range(count):
        adb("shell", "input", "keyevent", "67")
    time.sleep(0.5)


# ---------------------------------------------------------------------------------------------
# Utilidades do Temporizar
# ---------------------------------------------------------------------------------------------

def grant_permissions():
    """Concede por adb o que o usuário concederia na tela de Permissões."""
    adb("shell", "pm", "grant", PKG, "android.permission.POST_NOTIFICATIONS")
    adb("shell", "appops", "set", PKG, "SYSTEM_ALERT_WINDOW", "allow")
    adb("shell", "dumpsys", "deviceidle", "whitelist", "+" + PKG)


def install(apk, label):
    note(f"instalando {label}: {apk}")
    result = adb("install", "-r", apk, timeout=300)
    out = (result.stdout + result.stderr).decode("utf-8", "ignore").strip()
    note(out[-300:])
    check(f"instalacao de {label}", "Success" in out)
    grant_permissions()


def open_app():
    adb("shell", "am", "start", "-n", PKG + "/.MainActivity")
    time.sleep(5)
    for _ in range(20):
        if visible("Temporizar") or visible("Permissões") or visible("O que foi feito nesse período?"):
            return
        press_wait_dialog()
        time.sleep(1)


def first_run_permissions(prefix):
    """Na primeira abertura aparece a tela de Permissões."""
    # Um aviso do sistema ("Pixel Launcher isn't responding") pode cobrir a tela logo depois de
    # instalar: manda esperar antes de conferir.
    for _ in range(3):
        if not press_wait_dialog():
            break
    if visible("Continuar"):
        check("tela de permissoes na primeira abertura", visible("Bateria sem restrições"))
        shot(prefix + "permissoes-primeira-abertura")
        tap("Continuar")
        check("Continuar leva ao Inicio com um toque", not visible("Continuar"))
        for _ in range(2):
            if not visible("Continuar"):
                break
            tap("Continuar")
    else:
        note("aviso: a tela de permissoes nao apareceu na primeira abertura")


def notifications():
    return adb("shell", "dumpsys", "notification", "--noredact").stdout.decode("utf-8", "ignore")


def has_ongoing():
    """A notificação fixa da sessão (id 1) está publicada."""
    return re.search(r"pkg=" + re.escape(PKG) + r" user=\S+ id=1 ", notifications()) is not None


def wait_for(description, predicate, timeout, step=3):
    deadline = time.time() + timeout
    while time.time() < deadline:
        if predicate():
            return True
        time.sleep(step)
    return predicate()


def expand_notifications():
    adb("shell", "cmd", "statusbar", "expand-notifications")
    time.sleep(2.5)


def collapse_notifications():
    adb("shell", "cmd", "statusbar", "collapse")
    time.sleep(1.5)


def app_pid():
    return adb("shell", "pidof", PKG).stdout.decode().strip()


def set_name(value):
    tap_field("Nome da atividade", 0)
    type_text(value)
    hide_keyboard()


def start_session(mode, minutes_text=None, name=None):
    """Preenche o Início e toca em Iniciar. minutes_text é o que se digita no campo HH:MM.

    Desde a 1.2.0 o app não pede nome (o cabeçalho é a data e a hora de início); name só serve para
    a versão publicada anterior, que ainda tinha o campo "Nome da atividade". Com uma sessão em
    andamento, o Início mostra o card dela em cima do formulário: por isso o modo é tocado pelo
    último texto igual na tela.
    """
    if name is not None:
        set_name(name)
    if mode == "Cronômetro":
        tap("Cronômetro", last=True)
    else:
        tap("Regressiva", last=True)
        if minutes_text is not None:
            tap_field("Tempo (HH:MM)", 0)
            adb("shell", "input", "keyevent", "123")  # fim do campo
            erase(8)
            type_text(minutes_text)
            hide_keyboard()
    tap("Iniciar")
    time.sleep(2)


def conclude_note(text=None, prefix=""):
    check("tela 'O que foi feito nesse periodo?'", visible("O que foi feito nesse período?"))
    shot(prefix + "nota")
    if text:
        tap_field("Anotação", 0)
        type_text(text)
        time.sleep(1.5)  # a nota é gravada meio segundo depois da última tecla
        hide_keyboard()
        shot(prefix + "nota-preenchida")
    tap("Concluir")
    time.sleep(1.5)
    check("volta ao Inicio depois de concluir a nota", visible("Iniciar"))


def go_history():
    tap("Histórico")
    time.sleep(1.5)


# ---------------------------------------------------------------------------------------------
# Janela flutuante (o uiautomator pode não enxergá-la: confere por dumpsys window e screencap)
# ---------------------------------------------------------------------------------------------

def overlay_frame(title):
    """Retângulo [x1, y1, x2, y2] da janela flutuante com esse título, ou None se não estiver na tela."""
    out = adb("shell", "dumpsys", "window", "windows").stdout.decode("utf-8", "ignore")
    idx = out.find(" " + title + "}")
    if idx < 0:
        return None
    block = out[idx: idx + 6000]
    nxt = block.find("Window #")
    if nxt > 0:
        block = block[:nxt]
    m = re.search(r"\bframe=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", block) or \
        re.search(r"mFrame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", block)
    return tuple(map(int, m.groups())) if m else None


def pill():
    return overlay_frame("TemporizarPilula")


def card():
    return overlay_frame("TemporizarCard")


def density():
    out = adb("shell", "wm", "density").stdout.decode()
    m = re.findall(r"(\d+)", out)
    return (int(m[-1]) / 160.0) if m else 2.625


# Medidas da pílula (layout/overlay_pill.xml e overlay_pill_row.xml), em dp: margem de 6 em volta,
# uma linha de 44 por sessão com 6 de espaço embaixo e, por último, "+ Novo" com 36.
PILL_PAD, ROW_H, ROW_GAP, NEW_H = 6, 44, 6, 36


def pill_row_y(f, index):
    return f[1] + int((PILL_PAD + index * (ROW_H + ROW_GAP) + ROW_H / 2) * density())


def tap_pill_body(index=0):
    """Toca numa linha da pílula longe do botão Pausar/Retomar (abre o card daquela sessão)."""
    f = pill()
    if not f:
        fail("pilula para tocar")
        return False
    x, y = f[0] + int(40 * density()), pill_row_y(f, index)
    adb("shell", "input", "tap", str(x), str(y))
    note(f"toque na linha {index} da pilula ({x},{y})")
    time.sleep(2)
    return True


def tap_pill_toggle(index=0):
    """Toca no botão Pausar/Retomar de uma linha da pílula (à direita)."""
    f = pill()
    if not f:
        fail("botao da pilula")
        return False
    x, y = f[2] - int(30 * density()), pill_row_y(f, index)
    adb("shell", "input", "tap", str(x), str(y))
    note(f"toque em Pausar/Retomar da linha {index} da pilula ({x},{y})")
    time.sleep(2)
    return True


def tap_pill_new():
    """Toca em "+ Novo", embaixo da pílula."""
    f = pill()
    if not f:
        fail("+ Novo da pilula")
        return False
    x, y = (f[0] + f[2]) // 2, f[3] - int((PILL_PAD + NEW_H / 2) * density())
    adb("shell", "input", "tap", str(x), str(y))
    note(f"toque em + Novo da pilula ({x},{y})")
    time.sleep(3)
    return True


def pill_height():
    f = pill()
    return (f[3] - f[1]) if f else 0


def card_button(label):
    """Botão do card: pelo uiautomator, se ele enxergar o card; senão devolve False."""
    return tap(label, wait=4, optional=True, scrolls=0)


def type_in_card(text):
    time.sleep(1)
    adb("shell", "input", "text", text.replace(" ", "%s"))
    time.sleep(1.5)  # gravação meio segundo depois da última tecla


def minimize_card():
    if not card_button("Minimizar"):
        back()  # primeiro Voltar pode só fechar o teclado
        if card():
            back()
    time.sleep(1.5)


# ---------------------------------------------------------------------------------------------
# Fase 3: anotar durante a contagem
# ---------------------------------------------------------------------------------------------

def open_project_name_field():
    """Abre a janela "Novo projeto" do Início e toca no campo do nome (um campo de texto livre)."""
    to_top()
    tap("Novo projeto")
    tap_field("Nome do projeto", 0)


def cancel_project_dialog():
    if not tap("Cancelar", wait=3, optional=True, scrolls=0):
        hide_keyboard()
        tap("Cancelar", wait=3, optional=True, scrolls=0)
    hide_keyboard()


def copy_to_clipboard(text):
    """Copia um texto para a área de transferência do Android pelo campo de nome da janela
    "Novo projeto" (Ctrl+A, Ctrl+C) e cancela a janela sem criar nada."""
    open_project_name_field()
    type_text(text)
    adb("shell", "input", "keycombination", "113", "29")  # Ctrl+A
    time.sleep(0.7)
    adb("shell", "input", "keycombination", "113", "31")  # Ctrl+C
    time.sleep(1.5)
    cancel_project_dialog()
    note(f"copiado para a area de transferencia: {text}")


def annotate_from_outside(action, text):
    """Simula "Anotar no Temporizar" (texto selecionado) ou Compartilhar texto vindo de outro app."""
    extra = "android.intent.extra.PROCESS_TEXT" if action.endswith("PROCESS_TEXT") else "android.intent.extra.TEXT"
    out = adb("shell", "am", "start", "-n", PKG + "/.share.AnnotateActivity", "-a", action,
              "-t", "text/plain", "--es", extra, "'" + text + "'").stdout.decode("utf-8", "ignore")
    note(f"{action.split('.')[-1]}: {text} -> {out.strip()[-120:]}")
    time.sleep(2.5)


def scroll_to(text=None, regex=None, tries=4):
    """Rola a tela para baixo até o elemento aparecer. Devolve se ele ficou à vista."""
    for _ in range(tries):
        if visible(text, regex):
            return True
        scroll(up=True)
    return visible(text, regex)


def annotate_flow():
    """Colar no card, "Anotar no Temporizar" no texto selecionado e Compartilhar texto."""
    # Sem sessão em andamento: avisa e oferece abrir o app.
    annotate_from_outside("android.intent.action.SEND", "Sem sessao")
    check("sem sessao: aviso e oferta de abrir o app",
          visible("Nenhuma sessão em andamento") and visible("Abrir o Temporizar"))
    shot("25-anotar-sem-sessao")
    tap("Fechar")
    for action in ("android.intent.action.PROCESS_TEXT", "android.intent.action.SEND"):
        listed = adb("shell", "cmd", "package", "query-activities", "--brief", "-a", action,
                     "-t", "text/plain").stdout.decode("utf-8", "ignore")
        check(f"'Anotar no Temporizar' oferecido pelo Android ({action.split('.')[-1]})",
              "AnnotateActivity" in listed)

    open_app()
    copy_to_clipboard("Trecho copiado")
    start_session("Cronômetro")
    time.sleep(2)
    tap_pill_body()
    check("card aberto para colar", card() is not None)
    offered = visible("+ Colar: 'Trecho copiado'")
    check("card oferece '+ Colar' com o começo do trecho", offered)
    shot("26-card-com-colar")
    if offered:
        tap("+ Colar: 'Trecho copiado'")
        time.sleep(1.5)
        check("trecho colado como '• trecho' em linha nova", visible(regex=r"(?s)• Trecho copiado"))
    minimize_card()
    check("card minimizado depois de colar", card() is None and pill() is not None)

    # Trechos vindos de fora (sem depender de foco), com a pílula na tela.
    annotate_from_outside("android.intent.action.PROCESS_TEXT", "Trecho selecionado")
    annotate_from_outside("android.intent.action.SEND", "Trecho compartilhado")
    tap_pill_body()
    check("card mostra os trechos anotados por fora",
          visible(regex=r"(?s).*Trecho copiado.*Trecho selecionado.*Trecho compartilhado.*"))
    shot("27-card-com-trechos")
    if not card_button("Finalizar"):
        fail("botao Finalizar do card")
    time.sleep(2)
    if not card_button("Concluir e salvar nota"):
        back()
        if card():
            back()
    time.sleep(2)
    check("card concluido depois de anotar", card() is None)


# ---------------------------------------------------------------------------------------------
# Várias sessões ao mesmo tempo (1.2.0)
# ---------------------------------------------------------------------------------------------

def conclude_card():
    if not card_button("Concluir e salvar nota"):
        back()
        if card():
            back()
    time.sleep(2)


def multi_flow():
    """Um cronômetro rodando e, pelo "+ Novo" da pílula, uma regressiva de 1 minuto ao mesmo tempo.
    A regressiva termina e abre o card de nota com o cronômetro ainda rodando; depois de concluir,
    a pílula volta só com o cronômetro."""
    open_app()
    start_session("Cronômetro")
    time.sleep(2)
    one = pill_height()
    check("pilula com uma sessao", one > 0)
    shot("38-pilula-com-mais-um")
    if not tap_pill_new():
        return
    check("+ Novo abre o app com a sessao em andamento e o formulario",
          wait_for("formulario", lambda: visible("Iniciar"), 10) and pill() is None)
    shot("39-novo-com-sessao-em-andamento")
    check("formulario do proximo abaixo da sessao em andamento", visible("Novo temporizador ou cronômetro"))
    start_session("Regressiva", minutes_text="1")
    time.sleep(2)
    two = pill_height()
    note(f"altura da pilula: uma sessao {one}, duas sessoes {two}")
    check("pilula com duas sessoes", two > one + int(30 * density()))
    shot("40-pilula-com-duas-sessoes")
    check("notificacao com as duas sessoes",
          wait_for("2 sessoes", lambda: "2 sessões em andamento" in notifications(), 10))
    expand_notifications()
    shot("41-notificacao-duas-sessoes")
    collapse_notifications()

    # Anota na regressiva (segunda linha) e minimiza.
    tap_pill_body(1)
    check("card da segunda sessao", card() is not None)
    type_in_card("Sessao B")
    minimize_card()
    check("card minimizado com as duas sessoes", card() is None and pill() is not None)

    note("esperando a regressiva de 1 minuto terminar com o cronometro rodando")
    ended = wait_for("fim", lambda: "Tempo encerrado" in notifications(), 110, step=5)
    check("fim da regressiva com outra sessao rodando", ended)
    time.sleep(2)
    check("card de nota abre no fim da regressiva", card() is not None)
    shot("42-fim-de-uma-das-sessoes")
    conclude_card()
    check("depois de concluir, a pilula volta com o cronometro", card() is None and pill() is not None)
    check("pilula com uma sessao de novo", 0 < pill_height() <= one + 5)
    check("cronometro continua na notificacao", has_ongoing())

    tap_pill_body(0)
    check("card do cronometro", card() is not None)
    type_in_card("Sessao A")
    if not card_button("Finalizar"):
        fail("botao Finalizar do card")
    time.sleep(2)
    conclude_card()
    check("sem sessoes, a pilula sai", card() is None and pill() is None)


# ---------------------------------------------------------------------------------------------
# Roteiro
# ---------------------------------------------------------------------------------------------

def old_version_flow():
    """Na versão publicada (0.1.0): um cronômetro curto com nota, para conferir depois da atualização."""
    adb("shell", "appops", "set", PKG, "SYSTEM_ALERT_WINDOW", "deny")
    open_app()
    first_run_permissions("00-")
    shot("00-versao-publicada")
    start_session("Cronômetro", name="Leitura antiga")
    tap("Finalizar")
    time.sleep(2)
    conclude_note("Antes da atualizacao", prefix="00-")


def countdown_flow():
    """Regressiva de 1 minuto: o app sai da frente e fica a pílula. O card é aberto durante a
    contagem e fica aberto até o fim: o campo não é recriado e "Minimizar" vira "Concluir e salvar nota"."""
    start_session("Regressiva", minutes_text="1")
    time.sleep(2)
    check("app saiu da frente e ficou a pilula", pill() is not None and not visible("Iniciar"))
    check("Inicio nao pede mais o nome da atividade", not visible("Nome da atividade"))
    shot("03-pilula-sobre-a-tela-inicial")
    check("notificacao fixa da sessao", wait_for("notificacao", has_ongoing, 10))
    expand_notifications()
    shot("04-notificacao-em-andamento")
    collapse_notifications()

    tap_pill_body()
    check("toque na pilula abre o card", card() is not None)
    type_in_card("Durante a contagem")
    shot("05-card-durante-a-contagem")
    note("esperando a regressiva de 1 minuto terminar com o card aberto")
    ended = wait_for("fim", lambda: "Tempo encerrado" in notifications(), 110, step=5)
    check("fim da regressiva registrado (notificacao com som)", ended)
    time.sleep(2)
    check("card continua aberto no fim", card() is not None)
    shot("06-card-fim-do-tempo")
    if visible("Concluir e salvar nota"):
        check("card mostra 'O que foi feito nesse periodo?'", visible("O que foi feito nesse período?"))
        check("campo nao foi recriado (texto mantido)", visible(regex=r"Durante a contagem.*"))
    else:
        note("aviso: o uiautomator nao enxerga o card; conferindo pelo historico")
    type_in_card(" e terminei")
    if not card_button("Concluir e salvar nota"):
        back()
        if card():
            back()
    time.sleep(2)
    check("card sai da tela ao concluir", card() is None and pill() is None)
    check("sem notificacao fantasma depois de concluir",
          wait_for("sem notificacao", lambda: not has_ongoing() and "Tempo encerrado" not in notifications(), 8))


def stopwatch_flow():
    """Cronômetro pela pílula: arrastar, pausar e retomar no botão da pílula, Finalizar no card.
    Rodando ~40 s + ~35 s, pausado 60 s: a duração certa é 00:01; se a pausa contasse, 00:02."""
    open_app()
    start_session("Cronômetro")
    started = time.time()
    time.sleep(2)
    f = pill()
    check("pilula do cronometro", f is not None)
    if f:
        x1, y1, x2, y2 = f
        sx, sy = x1 + int(24 * density()), (y1 + y2) // 2
        adb("shell", "input", "swipe", str(sx), str(sy), "150", str(sy + 400), "700")
        time.sleep(2)
        g = pill()
        note(f"pilula antes {f}, depois do arraste {g}")
        check("pilula arrastada encosta na borda esquerda", g is not None and g[0] <= 5 and g[1] > y1 + 200)
        shot("07-pilula-arrastada")
    time.sleep(max(0, 40 - (time.time() - started)))
    tap_pill_toggle()
    check("pausar pela pilula", wait_for("pausado", lambda: "Pausado" in notifications(), 8))
    shot("08-pilula-pausada")
    time.sleep(60)
    tap_pill_toggle()
    check("retomar pela pilula", wait_for("retomado", lambda: "Pausado" not in notifications(), 8))
    time.sleep(30)
    tap_pill_body()
    check("card aberto pela pilula", card() is not None)
    type_in_card("Leitura")
    shot("09-card-com-acoes")
    if not card_button("Finalizar"):
        fail("botao Finalizar do card")
    time.sleep(2)
    shot("10-card-depois-de-finalizar")
    if not card_button("Concluir e salvar nota"):
        back()
        if card():
            back()
    time.sleep(2)
    check("card de nota concluido", card() is None)


def kill_flow():
    """Processo morto no meio de um cronômetro: o serviço volta, a pílula reaparece e o tempo
    continua certo, vindo do banco."""
    open_app()
    start_session("Cronômetro")
    time.sleep(6)
    check("pilula antes de matar o processo", pill() is not None)
    before = app_pid()
    adb("root")
    time.sleep(3)
    adb("wait-for-device")
    adb("shell", "kill", "-9", before)
    time.sleep(3)
    note(f"processo {before} encerrado; agora: '{app_pid()}'")
    back_alive = wait_for("pilula de volta", lambda: pill() is not None, 60, step=4)
    note(f"processo depois: '{app_pid()}', notificacao fixa: {has_ongoing()}")
    check("pilula volta depois de o processo morrer", back_alive)
    shot("11-pilula-depois-do-processo-morto")
    time.sleep(max(0, 70 - 6))
    # Tela apagada e ligada: o visor é redesenhado na hora.
    adb("shell", "input", "keyevent", "223")
    time.sleep(4)
    adb("shell", "input", "keyevent", "224")
    time.sleep(2)
    adb("shell", "wm", "dismiss-keyguard")
    time.sleep(2)
    check("pilula na tela depois de ligar a tela", pill() is not None)
    shot("12-pilula-apos-ligar-a-tela")

    # Card: anotar e minimizar com Voltar.
    tap_pill_body()
    check("card aberto", card() is not None)
    type_in_card("Apos kill")
    minimize_card()
    check("Voltar minimiza o card", card() is None and pill() is not None)

    open_app()
    time.sleep(2)
    check("com o app na tela, a pilula some", pill() is None)
    check("cabecalho com a data e a hora de inicio", visible(regex=DATE_LABEL))
    check("tempo preservado depois de o processo morrer", visible(regex=r"00:0[1-9]"))
    check("anotacao do card aparece no app", visible("Apos kill"))
    shot("13-app-com-sessao-ativa")
    tap("Finalizar")
    time.sleep(2)
    conclude_note(None, prefix="13-")


def no_overlay_flow():
    """Sem a permissão de sobreposição o app segue no modo notificação, sem quebrar; e se ela for
    revogada no meio, a pílula some e a sessão continua."""
    adb("shell", "appops", "set", PKG, "SYSTEM_ALERT_WINDOW", "deny")
    time.sleep(1)
    open_app()
    copy_to_clipboard("Outro trecho")
    start_session("Cronômetro")
    check("sem sobreposicao o app fica na frente", visible("Cronômetro") and pill() is None)
    offered = scroll_to("+ Colar: 'Outro trecho'")
    check("tela da sessao oferece '+ Colar' sem a janela flutuante", offered)
    if offered:
        tap("+ Colar: 'Outro trecho'")
        time.sleep(1.5)
        check("trecho colado na anotacao do app", visible(regex=r"(?s)• Outro trecho"))
    shot("14-sem-sobreposicao")
    to_top()
    tap("Finalizar")
    time.sleep(2)
    conclude_note(None, prefix="14-")

    adb("shell", "appops", "set", PKG, "SYSTEM_ALERT_WINDOW", "allow")
    time.sleep(1)
    start_session("Cronômetro")
    time.sleep(2)
    check("pilula com a permissao de volta", pill() is not None)
    adb("shell", "appops", "set", PKG, "SYSTEM_ALERT_WINDOW", "deny")
    time.sleep(1)
    adb("shell", "input", "keyevent", "223")
    time.sleep(3)
    adb("shell", "input", "keyevent", "224")
    time.sleep(2)
    adb("shell", "wm", "dismiss-keyguard")
    time.sleep(3)
    check("permissao revogada no meio: app vivo e sessao na notificacao", app_pid() != "" and has_ongoing())
    open_app()
    check("sessao continua depois de revogar", visible("Finalizar"))
    tap("Finalizar")
    time.sleep(2)
    conclude_note(None, prefix="15-")
    adb("shell", "appops", "set", PKG, "SYSTEM_ALERT_WINDOW", "allow")


def history_flow(had_old):
    go_history()
    shot("16-historico")
    check("historico mostra a data e a hora de inicio no lugar do nome", visible(regex=DATE_LABEL))
    for text in ("Durante a contagem e terminei", "Leitura", "sem anotação", "Apos kill", "Sessao A", "Sessao B"):
        check(f"historico mostra '{text}'", scroll_to(text))
        to_top()
    check("historico mostra os trechos anotados",
          scroll_to(regex=r"• Trecho copiado • Trecho selecionado • Trecho compartilhado"))
    to_top()
    check("historico mostra o trecho colado sem a janela", scroll_to(regex=r"• Outro trecho"))
    to_top()
    check("total do dia com plural", visible(regex=r"\d+ sessões · \d\d:\d\d"))
    if had_old:
        # A sessão da versão publicada é a mais antiga: fica no fim da lista.
        kept = scroll_to("Leitura antiga") and scroll_to("Antes da atualizacao")
        check("historico da versao anterior mantido", kept)
        to_top()

    # Filtro por atividade: só as sessões antigas, com nome, entram nele; sem elas, ele nem aparece.
    if had_old:
        tap("Leitura antiga")
        check("filtro por atividade (1 sessao)", visible("1 sessão") and not visible("Apos kill"))
        shot("17-historico-filtrado")
        tap("Todas")
    else:
        check("sem sessoes com nome, o filtro por atividade nao aparece", not visible("Todas"))

    # Duração do cronômetro com pausa, depois correção da duração e da nota.
    tap("Leitura", last=True)
    check("sessao aberta pelo historico", visible("Duração (HH:MM)"))
    check("duracao coerente com a pausa (00:01)", visible("00:01"))
    shot("18-sessao-do-historico")
    tap_field("Duração (HH:MM)", 0)
    adb("shell", "input", "keyevent", "123")
    erase(8)
    type_text("45")
    time.sleep(1.5)
    hide_keyboard()
    tap_field("O que foi feito", 1)
    adb("shell", "input", "keycombination", "113", "29")  # Ctrl+A: troca a nota "Leitura"
    time.sleep(0.5)
    type_text("Corrigido")
    time.sleep(1.5)
    hide_keyboard()
    check("duracao corrigida na sessao", visible("00:45"))
    back()
    check("historico com a duracao corrigida e a nota", visible("00:45") and visible("Corrigido"))

    # Excluir com Desfazer.
    tap("Corrigido", last=True)
    tap("Excluir sessão")
    check("aviso de sessao excluida com Desfazer", visible("Sessão excluída") and visible("Desfazer"))
    shot("19-sessao-excluida")
    tap("Desfazer")
    time.sleep(1.5)
    check("Desfazer devolve a sessao", visible("Corrigido"))
    back()


def tree():
    for _ in range(6):
        adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
        raw = adb("exec-out", "cat", "/sdcard/ui.xml").stdout.decode("utf-8", "ignore")
        try:
            return ET.fromstring(raw)
        except ET.ParseError:
            time.sleep(1)
    return None


def is_selected(text):
    """O chip com esse texto está marcado (o texto fica num nó filho do chip)."""
    root = tree()
    if root is None:
        return False
    parent = {c: p for p in root.iter() for c in p}
    for n in root.iter("node"):
        if label_of(n) == text:
            cur = n
            for _ in range(4):
                if cur is None:
                    break
                if cur.get("selected") == "true" or cur.get("checked") == "true":
                    return True
                cur = parent.get(cur)
    return False


def soon(description, regex, timeout=6):
    """Aviso que some sozinho (snackbar): confere logo, várias vezes."""
    check(description, wait_for(description, lambda: visible(regex=regex), timeout, step=0.3))


def open_menu(item):
    """Abre um item do menu ⋮ ("Mais opções") do Início."""
    tap("Mais opções")
    tap(item)
    time.sleep(1.5)


def save_in_picker():
    """Confirma o nome sugerido na tela "Salvar" do Android."""
    time.sleep(3)
    dump_screen("salvar arquivo")
    if not tap(regex=r"(?i)save|salvar", wait=8, optional=True, scrolls=0):
        fail("botao Salvar do seletor de arquivos")


def device_file(prefix):
    """Caminho do arquivo mais recente cujo nome começa com prefix, em qualquer pasta do armazenamento."""
    out = adb("shell", "find", "/sdcard/", "-name", "'" + prefix + "*'", "-type", "f").stdout.decode("utf-8", "ignore")
    paths = [p.strip() for p in out.splitlines() if p.strip()]
    note(f"arquivos {prefix}*: {paths}")
    return sorted(paths)[-1] if paths else None


def read_device_file(path):
    return adb("exec-out", "cat", path).stdout.decode("utf-8-sig", "ignore")


def dump_screen(title):
    """Registra os elementos da tela atual (útil para telas do sistema, como o seletor de arquivos)."""
    parts = []
    for n in nodes():
        rid = (n.get("resource-id") or "").split("/")[-1]
        lab = label_of(n)
        if rid or lab:
            parts.append(f"{lab or '-'}[{rid}]@{n.get('bounds')}")
    note(f"   tela {title}: " + " | ".join(parts)[:1500])


def pick_folder():
    """Escolhe a pasta Documents no seletor de pastas do Android."""
    time.sleep(4)
    dump_screen("seletor de pastas")
    use = r"(?i)use this folder"
    if not visible(regex=use) or not tap(regex=r"Documents", wait=2, optional=True, scrolls=0):
        tap(regex=r"(?i)show roots", wait=3, optional=True, scrolls=0)
        time.sleep(2)
        dump_screen("locais")
        tap(regex=r"(?i)(sdk_gphone.*|android sdk built.*|internal storage|phone)", wait=3, optional=True, scrolls=0)
        time.sleep(2)
        tap(regex=r"Documents", wait=3, optional=True, scrolls=1)
    time.sleep(2)
    dump_screen("pasta escolhida")
    tap(regex=use, wait=5, optional=True, scrolls=0)
    time.sleep(2)
    tap(regex=r"(?i)allow", wait=5, optional=True, scrolls=0)
    time.sleep(6)


def phase4_flow():
    """Projetos, filtro por projeto, resumo do dia, planilha, backup, restauração e backup automático."""
    # ---- Projetos
    open_menu("Projetos")
    shot("28-projetos-vazio")
    tap("Novo projeto")
    type_text("Cliente A")
    tap("Criar")
    time.sleep(1.5)
    check("projeto criado na lista", visible("Cliente A"))
    shot("29-projetos")
    back()

    # ---- Sessão com projeto (sem a janela flutuante, para ficar no app)
    adb("shell", "appops", "set", PKG, "SYSTEM_ALERT_WINDOW", "deny")
    time.sleep(1)
    open_app()
    tap("Cliente A")
    shot("30-inicio-com-projeto")
    tap("Cronômetro", last=True)
    tap("Iniciar")
    time.sleep(2)
    check("sessao em andamento mostra o projeto", visible(regex=DATE_LABEL) and visible("Cliente A"))
    shot("31-sessao-com-projeto")
    tap("Finalizar")
    time.sleep(2)
    conclude_note("Primeira versao", prefix="31-")
    adb("shell", "appops", "set", PKG, "SYSTEM_ALERT_WINDOW", "allow")

    # ---- Histórico: filtro por projeto e resumo do dia
    go_history()
    tap("Cliente A")
    time.sleep(1)
    check("filtro por projeto com soma", visible("1 sessão") and visible("Primeira versao") and not visible("Apos kill"))
    shot("32-historico-por-projeto")
    tap("Copiar resumo do dia")
    soon("aviso de resumo copiado", r"Resumo do dia copiado")
    shot("33-resumo-copiado")
    tap("Todos os projetos")
    back()
    # Confere o resumo colando no campo de nome da janela "Novo projeto" (Ctrl+V; o campo guarda só
    # o começo do texto) e cancela a janela.
    open_project_name_field()
    adb("shell", "input", "keycombination", "113", "50")
    time.sleep(1.5)
    check("resumo do dia copiado como texto", visible(regex=r"(?s)Resumo de .*"))
    cancel_project_dialog()

    # ---- Planilha
    open_menu("Backup e planilha")
    shot("34-backup-e-planilha")
    tap("Exportar planilha (CSV)")
    save_in_picker()
    soon("aviso de planilha salva", r"Planilha salva: \d+ sess(ão|ões)")
    csv_path = device_file("temporizar-sessoes-")
    csv = read_device_file(csv_path) if csv_path else ""
    note("planilha: " + csv[:400].replace("\r\n", " | "))
    check("planilha com cabecalho", csv.startswith("Data;Início;Fim;Atividade;Projeto;Duração;Horas;Anotação;Interrompida"))
    check("planilha com a sessao do projeto", re.search(r";" + DATE_LABEL + r";Cliente A;", csv) is not None and "Primeira versao" in csv)

    # ---- Backup em arquivo
    tap("Fazer backup agora")
    save_in_picker()
    soon("aviso de backup salvo", r"Backup salvo: .*")
    backup_path = device_file("temporizar-backup-2")
    backup = read_device_file(backup_path) if backup_path else ""
    check("arquivo de backup do Temporizar", '"app":"temporizar"' in backup and "Primeira versao" in backup and "Cliente A" in backup)
    check("ultimo backup mostrado", visible(regex=r"Último backup: hoje às .*"))
    shot("35-backup-feito")
    back()

    # ---- Restauração: exclui uma sessão e traz de volta pelo backup
    go_history()
    tap("Primeira versao", last=True)
    tap("Excluir sessão")
    time.sleep(11)  # o aviso com Desfazer some sozinho
    check("sessao excluida antes de restaurar", not visible("Primeira versao"))
    back()
    open_menu("Backup e planilha")
    tap("Restaurar um backup")
    time.sleep(4)
    dump_screen("abrir arquivo")
    if not tap(regex=r"temporizar-backup-2.*", wait=8, optional=True, scrolls=1):
        fail("arquivo de backup no seletor")
    time.sleep(3)
    check("confirmacao antes de restaurar", visible("Restaurar o backup?"))
    shot("36-confirmar-restauracao")
    tap("Restaurar", last=True)
    soon("aviso de backup restaurado", r"Backup restaurado: .*")
    back()
    go_history()
    check("sessao de volta depois de restaurar", scroll_to("Primeira versao"))
    to_top()
    back()

    # ---- Backup automático
    open_menu("Backup e planilha")
    tap("Escolher pasta")
    pick_folder()
    shot("37-backup-automatico")
    check("backup automatico ligado", visible("Ligado"))
    check("primeira copia automatica gravada", visible(regex=r"Última cópia automática: hoje às .*"))
    auto_path = device_file("temporizar-backup-automatico-")
    check("arquivo do backup automatico existe", auto_path is not None and '"app":"temporizar"' in read_device_file(auto_path))
    back()


def extras_flow():
    open_menu("Permissões")
    check("tela de permissoes pelo Inicio", visible("Sobreposição") and visible("Bateria sem restrições"))
    shot("20-permissoes")
    back()
    # Tema escuro, seguindo o sistema, com a pílula escura.
    adb("shell", "cmd", "uimode", "night", "yes")
    time.sleep(3)
    shot("21-inicio-escuro")
    go_history()
    shot("22-historico-escuro")
    back()
    start_session("Cronômetro")
    time.sleep(3)
    shot("23-pilula-escura")
    tap_pill_body()
    shot("24-card-escuro")
    if not card_button("Finalizar"):
        open_app()
        tap("Finalizar")
    time.sleep(2)
    if card():
        if not card_button("Concluir e salvar nota"):
            back()
            if card():
                back()
    else:
        conclude_note(None, prefix="24-")
    adb("shell", "cmd", "uimode", "night", "no")
    time.sleep(2)


def walk(apk, old_apk):
    if old_apk:
        install(old_apk, "versao publicada")
        old_version_flow()
        # Avisos da versão publicada ficam à parte: a rodada avalia só a versão nova.
        old_warnings = adb("logcat", "-d", "-s", "Temporizar:W").stdout.decode("utf-8", "ignore")
        with open(os.path.join(OUT, "avisos-da-versao-publicada.txt"), "w") as f:
            f.write(old_warnings)
        install(apk, "versao nova por cima")
        adb("logcat", "-c")
        open_app()
        check("atualizacao nao repete a tela de permissoes", not visible("Continuar"))
        check("atualizacao abre no Inicio", visible("Iniciar"))
    else:
        install(apk, "versao nova")
        open_app()
        first_run_permissions("01-")
    shot("02-inicio")
    countdown_flow()
    stopwatch_flow()
    kill_flow()
    multi_flow()
    annotate_flow()
    no_overlay_flow()
    open_app()
    history_flow(bool(old_apk))
    phase4_flow()
    extras_flow()


def main():
    apk = sys.argv[1]
    old_apk = sys.argv[2] if len(sys.argv) > 2 else None
    adb("logcat", "-c")
    try:
        walk(apk, old_apk)
    except Abort:
        note(f"roteiro interrompido depois de {len(failures)} falhas")
        shot("99-onde-parou")
    return report()


def report():
    crashes = adb("logcat", "-d", "-s", "AndroidRuntime:E").stdout.decode("utf-8", "ignore")
    with open(os.path.join(OUT, "crashes.txt"), "w") as f:
        f.write(crashes)
    warnings = adb("logcat", "-d", "-s", "Temporizar:W").stdout.decode("utf-8", "ignore")
    with open(os.path.join(OUT, "avisos-do-app.txt"), "w") as f:
        f.write(warnings)
    with open(os.path.join(OUT, "notificacoes.txt"), "w") as f:
        f.write(notifications())
    if "Falha" in warnings:
        note("avisos do app: " + warnings[-1500:])
        failures.append("avisos de falha no log do app")
    running = app_pid()
    crashed = "FATAL EXCEPTION" in crashes
    note(f"app em execucao: {bool(running)}; erro fatal: {crashed}; falhas: {failures}")
    return 1 if (crashed or failures or not running) else 0


if __name__ == "__main__":
    sys.exit(main())
