#!/usr/bin/env python3
"""Percorre o Temporizar no emulador, salvando uma imagem de cada tela.

Usado pelo workflow "Conferir telas". Uso:

    run.py <apk novo> [apk publicado]

Com o APK publicado, o roteiro começa nele (registra uma sessão com nota), instala a versão nova
por cima e confere que o histórico continua lá. Depois usa as funções da versão nova:
regressiva de 1 minuto até o fim (com o app em segundo plano, pela notificação), cronômetro com
pausa, processo morto no meio da sessão, histórico com filtro, correção de duração e exclusão com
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
    if visible("Continuar"):
        check("tela de permissoes na primeira abertura", visible("Bateria sem restrições"))
        shot(prefix + "permissoes-primeira-abertura")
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


def start_session(name, mode, minutes_text=None):
    """Preenche o Início e toca em Iniciar. minutes_text é o que se digita no campo HH:MM."""
    set_name(name)
    if mode == "Cronômetro":
        tap("Cronômetro")
    elif minutes_text is not None:
        tap("00:25")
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
# Roteiro
# ---------------------------------------------------------------------------------------------

def old_version_flow():
    """Na versão publicada: um cronômetro curto com nota, para conferir depois da atualização."""
    open_app()
    first_run_permissions("00-")
    shot("00-versao-publicada")
    start_session("Leitura antiga", "Cronômetro")
    tap("Finalizar")
    time.sleep(2)
    conclude_note("Antes da atualizacao", prefix="00-")


def countdown_flow():
    """Regressiva de 1 minuto até o fim, com o app fora da tela: o fim vem pela notificação."""
    start_session("Estudar", "Regressiva", minutes_text="1")
    check("regressiva em andamento", visible("Contagem regressiva") and visible("00:01"))
    shot("03-regressiva-em-andamento")
    check("notificacao fixa da sessao", wait_for("notificacao", has_ongoing, 10))
    expand_notifications()
    shot("04-notificacao-em-andamento")
    collapse_notifications()

    adb("shell", "input", "keyevent", "3")  # tela inicial do Android
    note("esperando a regressiva de 1 minuto terminar com o app em segundo plano")
    ended = wait_for("fim", lambda: "Tempo encerrado" in notifications(), 110, step=5)
    check("notificacao 'Tempo encerrado' no fim da regressiva", ended)
    check("notificacao fixa some no fim", not has_ongoing())
    expand_notifications()
    shot("05-notificacao-fim-do-tempo")
    if not tap("Tempo encerrado — toque para anotar", wait=6, optional=True, scrolls=0):
        note("aviso: notificacao do fim nao encontrada na tela; abrindo o app")
        collapse_notifications()
        open_app()
    time.sleep(2)
    conclude_note("Revisei capitulo 3", prefix="06-")
    check("sem notificacao fantasma depois de concluir", not has_ongoing() and "Tempo encerrado" not in notifications())


def stopwatch_flow():
    """Cronômetro: 40 s rodando, 60 s pausado, 25 s rodando. A duração certa é 00:01 (65 s);
    se a pausa contasse, seria 00:02."""
    start_session("Leitura", "Cronômetro")
    check("cronometro em andamento", visible("Cronômetro") and visible("00:00"))
    time.sleep(38)
    tap("Pausar")
    check("cronometro pausado", visible("Retomar") and visible("Pausado"))
    shot("07-cronometro-pausado")
    check("notificacao mostra pausado", "Pausado" in notifications())
    time.sleep(60)
    tap("Retomar")
    check("cronometro retomado", visible("Pausar"))
    time.sleep(24)
    tap("Finalizar")
    time.sleep(2)
    check("duracao coerente com a pausa (00:01)", visible("00:01"))
    shot("08-cronometro-finalizado")
    conclude_note(None, prefix="08-")


def kill_flow():
    """Processo morto no meio de um cronômetro: o tempo continua certo, vindo do banco."""
    start_session("Projeto", "Cronômetro")
    time.sleep(8)
    adb("shell", "input", "keyevent", "3")
    time.sleep(2)
    before = app_pid()
    adb("root")
    time.sleep(3)
    adb("wait-for-device")
    adb("shell", "kill", "-9", before)
    time.sleep(3)
    note(f"processo {before} encerrado; agora: '{app_pid()}'")
    time.sleep(62)
    note(f"depois de 1 minuto: processo '{app_pid()}', notificacao fixa: {has_ongoing()}")
    open_app()
    time.sleep(2)
    check("tempo preservado depois de o processo morrer", visible("Projeto") and visible(regex=r"00:0[1-9]"))
    shot("09-depois-do-processo-morto")
    check("notificacao fixa de volta", wait_for("notificacao", has_ongoing, 10))

    # Finalizar pelo botão da notificação.
    adb("shell", "input", "keyevent", "3")
    time.sleep(1.5)
    expand_notifications()
    # A notificação silenciosa aparece recolhida: arrastar para baixo sobre ela mostra os botões.
    rows = find("Projeto")
    if rows:
        x, y = center(rows[0])
        adb("shell", "input", "swipe", str(x), str(y), str(x), str(y + 350), "400")
        time.sleep(1.5)
    shot("10-notificacao-com-acoes")
    check("notificacao com Pausar e Finalizar", visible(regex=r"(?i)pausar") and visible(regex=r"(?i)finalizar"))
    if not tap(regex=r"(?i)finalizar", wait=6, optional=True, scrolls=0):
        note("aviso: botao Finalizar da notificacao nao encontrado; finalizando pelo app")
        collapse_notifications()
        open_app()
        tap("Finalizar")
    time.sleep(3)
    conclude_note("Apos kill", prefix="10-")


def history_flow(had_old):
    go_history()
    shot("11-historico")
    for text in ("Estudar", "Revisei capitulo 3", "Leitura", "sem anotação", "Projeto", "Apos kill"):
        check(f"historico mostra '{text}'", visible(text))
    check("total do dia com plural", visible(regex=r"\d+ sessões · \d\d:\d\d"))
    if had_old:
        check("historico da versao anterior mantido", visible("Leitura antiga") and visible("Antes da atualizacao"))

    # Filtro por atividade com soma.
    tap("Estudar")
    check("filtro por atividade (1 sessao)", visible("1 sessão") and not visible("Apos kill"))
    shot("12-historico-filtrado")
    tap("Todas")

    # Corrigir a duração e editar a nota.
    tap("Leitura", last=True)
    check("sessao aberta pelo historico", visible("Duração (HH:MM)"))
    shot("13-sessao-do-historico")
    tap_field("Duração (HH:MM)", 0)
    adb("shell", "input", "keyevent", "123")
    erase(8)
    type_text("45")
    time.sleep(1.5)
    hide_keyboard()
    tap_field("O que foi feito", 1)
    type_text("Corrigido")
    time.sleep(1.5)
    hide_keyboard()
    check("duracao corrigida na sessao", visible("00:45"))
    back()
    check("historico com a duracao corrigida e a nota", visible("00:45") and visible("Corrigido"))

    # Excluir com Desfazer.
    tap("Leitura", last=True)
    tap("Excluir sessão")
    check("aviso de sessao excluida com Desfazer", visible("Sessão excluída") and visible("Desfazer"))
    shot("14-sessao-excluida")
    tap("Desfazer")
    time.sleep(1.5)
    check("Desfazer devolve a sessao", visible("Corrigido"))
    back()


def extras_flow():
    tap("Permissões")
    check("tela de permissoes pelo Inicio", visible("Bateria sem restrições"))
    shot("15-permissoes")
    back()
    # Tema escuro, seguindo o sistema.
    adb("shell", "cmd", "uimode", "night", "yes")
    time.sleep(3)
    shot("16-inicio-escuro")
    go_history()
    shot("17-historico-escuro")
    back()
    adb("shell", "cmd", "uimode", "night", "no")
    time.sleep(2)


def walk(apk, old_apk):
    if old_apk:
        install(old_apk, "versao publicada")
        old_version_flow()
        install(apk, "versao nova por cima")
        open_app()
    else:
        install(apk, "versao nova")
        open_app()
        first_run_permissions("01-")
    shot("02-inicio")
    countdown_flow()
    stopwatch_flow()
    kill_flow()
    history_flow(bool(old_apk))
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
