#!/usr/bin/env python3
import argparse
import json
import os
import random
import re
import socket
import subprocess
import sys
import threading
import time
import xml.etree.ElementTree as ET
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PKG = "dev.marionette.debug"
FILES = f"/sdcard/Android/data/{PKG}/files"
BASE = {"id": "mock", "object": "chat.completion.chunk", "model": "mock"}
HUGE = "\n\n".join([
    "# Informe largo",
    "Texto con **negrita**, *cursiva*, `código` y un enlace https://example.com/" + "a" * 180,
    "```kotlin\nfun main() {\n    println(\"" + "x" * 300 + "\")\n}\n```",
    "Palabra" * 120,
    "| A | B | C | D | E | F | G |\n|---|---|---|---|---|---|---|\n" + "\n".join(f"| {i} | {'b' * 30} | c | d | e | f | g |" for i in range(30)),
    "العربية من اليمين إلى اليسار مع أرقام 123 و English mixed.",
    "Emoji: " + "🧪🔥👍🏽👨‍👩‍👧‍👦🇪🇸" * 60,
    "Z̵̢̛a̴̛l̶͚g̷o̸ t̴e̵x̷t̸ y zero​width‍join⁠ers",
    "- lista\n  - anidada\n    - más\n      - y más\n1. uno\n2. dos\n> cita\n> > doble",
    "<b>html</b> <script>alert(1)</script> &amp; &lt;",
    "```\nbloque sin cerrar\n" + "línea\n" * 40,
])
MODES = {}
COUNTS = {}
LOG = []
LOCK = threading.Lock()


def mode(name):
    def wrap(fn):
        MODES[name] = fn
        return fn
    return wrap


def chunk(delta=None, finish=None):
    return {**BASE, "choices": [{"index": 0, "delta": delta or {}, "finish_reason": finish}]}


def start_sse(h):
    h.send_response(200)
    h.send_header("Content-Type", "text/event-stream")
    h.send_header("Cache-Control", "no-cache")
    h.end_headers()
    h.close_connection = True


def emit(h, obj, pause=0.0):
    h.wfile.write(b"data: " + (obj if isinstance(obj, bytes) else json.dumps(obj, ensure_ascii=False).encode()) + b"\n\n")
    h.wfile.flush()
    if pause:
        time.sleep(pause)


def done(h):
    emit(h, chunk(finish="stop"))
    emit(h, {**BASE, "choices": [], "usage": {"prompt_tokens": 100, "completion_tokens": 10, "total_tokens": 110}})
    h.wfile.write(b"data: [DONE]\n\n")
    h.wfile.flush()


def text_stream(h, text, size=3, pause=0.01):
    for i in range(0, len(text), size):
        emit(h, chunk({"content": text[i:i + size]}), pause)


def tool_stream(h, calls, text=None, split=0):
    start_sse(h)
    if text:
        text_stream(h, text, 4, 0.01)
    for index, (name, args) in enumerate(calls):
        call_id = f"call_{int(time.time() * 1000)}_{index}"
        raw = args if isinstance(args, str) else json.dumps(args, ensure_ascii=False)
        emit(h, chunk({"tool_calls": [{"index": index, "id": call_id, "type": "function", "function": {"name": name, "arguments": ""}}]}))
        step = split or len(raw) or 1
        for i in range(0, len(raw), step):
            emit(h, chunk({"tool_calls": [{"index": index, "function": {"arguments": raw[i:i + step]}}]}), 0.005 if split else 0)
    emit(h, chunk(finish="tool_calls"))
    h.wfile.write(b"data: [DONE]\n\n")
    h.wfile.flush()


def plain(h, text, size=6, pause=0.02):
    start_sse(h)
    text_stream(h, text, size, pause)
    done(h)


@mode("ok")
def m_ok(h, req, after):
    plain(h, "Vale, todo correcto.")


@mode("stall")
def m_stall(h, req, after):
    start_sse(h)
    text_stream(h, "Lo compruebo rápido.", 3, 0.004)
    time.sleep(7)
    text_stream(h, " Ya está: la respuesta completa llega ahora.", 5, 0.02)
    done(h)


@mode("cut")
def m_cut(h, req, after):
    start_sse(h)
    text_stream(h, "Esta respuesta se corta a mitad de la fra", 4, 0.03)
    h.wfile.flush()
    h.connection.shutdown(socket.SHUT_RDWR)


@mode("reset")
def m_reset(h, req, after):
    h.connection.setsockopt(socket.SOL_SOCKET, socket.SO_LINGER, b"\x01\x00\x00\x00\x00\x00\x00\x00")
    h.connection.close()


def status(code, headers=None):
    def fn(h, req, after):
        body = json.dumps({"error": {"message": f"mock error {code}", "type": "server_error"}}).encode()
        h.send_response(code)
        for k, v in (headers or {}).items():
            h.send_header(k, v)
        h.send_header("Content-Type", "application/json")
        h.send_header("Content-Length", str(len(body)))
        h.end_headers()
        h.wfile.write(body)
    return fn


MODES["e500"] = status(500)
MODES["e503"] = status(503)
MODES["e429"] = status(429, {"Retry-After": "2"})
MODES["e401"] = status(401)
MODES["e400"] = status(400)


@mode("flaky")
def m_flaky(h, req, after):
    with LOCK:
        COUNTS["flaky"] = COUNTS.get("flaky", 0) + 1
        n = COUNTS["flaky"]
    if n % 3:
        return status(503)(h, req, after)
    plain(h, f"Respuesta tras {n} intentos del servidor.")


@mode("html")
def m_html(h, req, after):
    body = b"<html><body>502 Bad Gateway</body></html>"
    h.send_response(200)
    h.send_header("Content-Type", "text/html")
    h.send_header("Content-Length", str(len(body)))
    h.end_headers()
    h.wfile.write(body)


@mode("garbage")
def m_garbage(h, req, after):
    start_sse(h)
    text_stream(h, "Primera parte. ", 4, 0.01)
    emit(h, b"{this is not json")
    h.wfile.write(b": comment line\n\nevent: ping\ndata: \n\n")
    text_stream(h, "Segunda parte tras basura.", 4, 0.01)
    done(h)


@mode("empty")
def m_empty(h, req, after):
    start_sse(h)
    done(h)


@mode("nullish")
def m_nullish(h, req, after):
    start_sse(h)
    emit(h, {**BASE, "choices": []})
    emit(h, chunk({"role": "assistant", "content": None}))
    emit(h, chunk({"content": ""}))
    emit(h, chunk({"reasoning_content": "pensando " * 50}))
    emit(h, {**BASE})
    text_stream(h, "Respuesta tras deltas vacíos.", 5, 0.01)
    done(h)


@mode("huge")
def m_huge(h, req, after):
    plain(h, HUGE, 40, 0.002)


@mode("longword")
def m_longword(h, req, after):
    plain(h, "Supercalifragilístico" * 40 + " https://example.com/" + "/".join(["segmento"] * 60), 30, 0.005)


@mode("badargs")
def m_badargs(h, req, after):
    if after:
        return plain(h, "Hecho tras argumentos rotos.")
    tool_stream(h, [("set_timer", '{"seconds": 30,,, "label": ')])


@mode("unknowntool")
def m_unknown(h, req, after):
    if after:
        return plain(h, "Hecho tras herramienta desconocida.")
    tool_stream(h, [("teleport_user", {"where": "Marte"})])


@mode("loop")
def m_loop(h, req, after):
    if req.get("tool_choice") == "none" or not req.get("tools"):
        return plain(h, "Me rindo tras muchas rondas.")
    tool_stream(h, [("next_alarm", {})], text="Miro otra vez.")


@mode("split")
def m_split(h, req, after):
    if after:
        return plain(h, "Dos herramientas a la vez, hecho.")
    tool_stream(h, [("next_alarm", {}), ("list_calendars", {}), ("list_apps", {"query": "reloj"})], split=1)


@mode("textthentool")
def m_textthentool(h, req, after):
    if after:
        return plain(h, "Y aquí sigue la respuesta final completa.")
    tool_stream(h, [("next_alarm", {})], text="Voy a mir")


@mode("hang")
def m_hang(h, req, after):
    time.sleep(240)
    plain(h, "Respuesta tardísima.")


@mode("stallbody")
def m_stallbody(h, req, after):
    start_sse(h)
    text_stream(h, "Empiezo a responder y me qu", 3, 0.02)
    time.sleep(400)


@mode("slowfirst")
def m_slowfirst(h, req, after):
    time.sleep(25)
    plain(h, "Respuesta lenta que no debería aparecer en otro turno.")


@mode("trickle")
def m_trickle(h, req, after):
    start_sse(h)
    for word in "Esta respuesta llega palabra a palabra muy despacio para ver si la interfaz aguanta bien.".split():
        emit(h, chunk({"content": word + " "}), 1.2)
    done(h)


@mode("dupfinish")
def m_dupfinish(h, req, after):
    start_sse(h)
    text_stream(h, "Hola. ", 3, 0.01)
    emit(h, chunk(finish="stop"))
    text_stream(h, "Texto tras finish.", 3, 0.01)
    done(h)
    h.wfile.write(b"data: [DONE]\n\n")


@mode("ask")
def m_ask(h, req, after):
    if after:
        return plain(h, "Perfecto, anotado.")
    tool_stream(h, [("ask_choice", {"question": "¿Cuál prefieres de estas opciones tan largas? " * 3, "options": ["Opción " + "muy larga " * 8, "B", "C", "D", "E", "F", "G", "H"], "other": True})])


@mode("suggest")
def m_suggest(h, req, after):
    if after:
        return plain(h, "Sugerencias listas.")
    tool_stream(h, [("suggest_replies", {"replies": ["Una respuesta sugerida muy muy larga que no cabe " * 2, "", "🙂", "x" * 80]})], text="Te dejo opciones.")


@mode("cardsbad")
def m_cardsbad(h, req, after):
    if after:
        return plain(h, "Tarjeta con datos raros.")
    tool_stream(h, [("show_recipe", {"title": "", "servings": -3, "ingredients": [{"name": None, "amount": "mucho"}, {}], "steps": [{"text": "", "timer_seconds": -5}, {"timer_seconds": 99999999}]})])


@mode("long")
def m_long(h, req, after):
    plain(h, " ".join(["Esta es una respuesta larga para hablar un buen rato mientras pasan cosas en el teléfono."] * 8), 20, 0.005)


@mode("sms")
def m_sms(h, req, after):
    if after:
        return plain(h, "Vale.")
    tool_stream(h, [("send_sms", {"to": "Lucía Martínez", "text": "Prueba del caos"})])


@mode("random")
def m_random(h, req, after):
    names = [n for n in MODES if n not in ("random", "hang", "slowfirst", "stallbody")]
    MODES[random.choice(names)](h, req, after)


def chosen_mode(messages):
    users = [m for m in messages if m.get("role") == "user"]
    text = users[-1].get("content", "") if users else ""
    if isinstance(text, list):
        text = " ".join(p.get("text", "") for p in text if isinstance(p, dict))
    found = re.findall(r"caos[: ]+([a-z0-9]+)", text.lower())
    return found[-1] if found and found[-1] in MODES else "ok"


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    transcripts = []

    def log_message(self, *args):
        pass

    def send_json(self, body, code=200):
        data = json.dumps(body, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        if self.path.rstrip("/").endswith("/models"):
            return self.send_json({"object": "list", "data": [{"id": "mock", "object": "model"}]})
        self.send_json({"error": "not found"}, 404)

    def do_POST(self):
        body = self.rfile.read(int(self.headers.get("Content-Length") or 0))
        if self.path.endswith("/audio/transcriptions"):
            text = Handler.transcripts.pop(0) if Handler.transcripts else "caos ok"
            LOG.append((time.time(), "stt", text))
            return self.send_json({"text": text})
        if not self.path.endswith("/chat/completions"):
            return self.send_json({"error": "not found"}, 404)
        req = json.loads(body or b"{}")
        messages = req.get("messages", [])
        name = chosen_mode(messages)
        after = bool(messages) and messages[-1].get("role") == "tool"
        LOG.append((time.time(), "llm", f"{name}{' after' if after else ''}"))
        try:
            MODES[name](self, req, after)
        except (BrokenPipeError, ConnectionResetError, OSError):
            LOG.append((time.time(), "llm", f"{name} client gone"))


def adb(*args, timeout=30):
    try:
        return subprocess.run(["adb", *args], capture_output=True, text=True, timeout=timeout).stdout
    except subprocess.TimeoutExpired:
        return ""


def shell(cmd, timeout=30):
    return adb("shell", cmd, timeout=timeout)


def broadcast(action, *extras):
    adb("shell", "am", "broadcast", "-p", PKG, "-a", f"dev.marionette.{action}", *extras)


class Logcat:
    PATTERNS = re.compile(r"FATAL EXCEPTION|ANR in|E/AndroidRuntime|DEBUG_REPLY|UXE |[EW]/Marionette|StrictMode|Choreographer.*Skipped")

    def __init__(self, path):
        self.path = path
        self.lines = []
        self.lock = threading.Lock()

    def start(self):
        adb("logcat", "-c")
        self.proc = subprocess.Popen(["adb", "logcat", "-v", "time"], stdout=subprocess.PIPE, text=True, errors="replace")
        threading.Thread(target=self.read, daemon=True).start()

    def read(self):
        with open(self.path, "w") as f:
            for line in self.proc.stdout:
                if self.PATTERNS.search(line) and "TRACE {" not in line:
                    line = line[:600] + ("\n" if len(line) > 600 else "")
                    f.write(line)
                    f.flush()
                    with self.lock:
                        self.lines.append((time.time(), line.rstrip()))

    def since(self, t):
        with self.lock:
            return [l for ts, l in self.lines if ts >= t]

    def stop(self):
        self.proc.terminate()


def ui_texts():
    out = shell("uiautomator dump /sdcard/chaos-ui.xml >/dev/null 2>&1 && cat /sdcard/chaos-ui.xml", timeout=20)
    if "<hierarchy" not in out:
        return None
    try:
        root = ET.fromstring(out[out.index("<?xml") if "<?xml" in out else out.index("<hierarchy"):])
    except ET.ParseError:
        return None
    return [n.get("text") or n.get("content-desc") for n in root.iter("node") if (n.get("text") or n.get("content-desc"))]


def screencap(path):
    with open(path, "wb") as f:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=f, timeout=20)


class Run:
    def __init__(self, out, logcat, port):
        self.out = out
        self.logcat = logcat
        self.port = port
        self.findings = []
        self.n = 0

    def note(self, kind, text):
        line = f"{time.strftime('%H:%M:%S')} {kind} {text}"
        print(line, flush=True)
        self.findings.append(line)

    def shot(self, label):
        self.n += 1
        path = os.path.join(self.out, f"{self.n:03d}-{label}.png")
        screencap(path)
        return path

    def configure(self):
        url = f"http://10.0.2.2:{self.port}/v1"
        broadcast("DEBUG_BACKEND", "--es", "provider", "CUSTOM", "--es", "url", url, "--es", "model", "mock", "--es", "key", "mock",
                  "--ez", "onboarded", "true", "--es", "stt_engine", "CLOUD", "--es", "stt_cloud", "OPENAI", "--es", "stt_model", "mock",
                  "--es", "stt_url", url, "--es", "tts_engine", "SYSTEM", "--ei", "follow_up", "4", "--ez", "overlay", "true")
        broadcast("DEBUG_KEY", "--es", "credential", "OPENAI", "--es", "key", "mock")

    def foreground(self):
        shell(f"am start -n {PKG}/dev.marionette.ui.MainActivity")

    def typed(self, text):
        broadcast("DEBUG_COMMAND", "--es", "text", text, "--ez", "typed", "true")

    def ui_type(self, text):
        self.foreground()
        time.sleep(1)
        texts = ui_texts() or []
        shell("input keyevent KEYCODE_ESCAPE")
        out = shell("uiautomator dump /sdcard/chaos-ui.xml >/dev/null 2>&1 && cat /sdcard/chaos-ui.xml")
        m = re.search(r'class="android.widget.EditText"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', out)
        if not m:
            self.note("WARN", "no text field found for ui_type")
            return False
        x1, y1, x2, y2 = map(int, m.groups())
        shell(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}")
        time.sleep(0.4)
        shell("input text " + text.replace(" ", "%s"))
        time.sleep(0.3)
        shell("input keyevent KEYCODE_ENTER")
        return True

    def wait_reply(self, since, timeout):
        end = time.time() + timeout
        while time.time() < end:
            for line in self.logcat.since(since):
                if "DEBUG_REPLY" in line:
                    return line.split("DEBUG_REPLY", 1)[1].strip()
            time.sleep(0.5)
        return None

    def crashes(self, since):
        return [l for l in self.logcat.since(since) if re.search(r"FATAL EXCEPTION|ANR in|AndroidRuntime: (Process|java|kotlin|Caused)", l)]

    def scenario(self, name, fn):
        t0 = time.time()
        print(f"== {name}", flush=True)
        try:
            fn(self, t0)
        except Exception as e:
            self.note("ERROR", f"{name}: harness {e!r}")
        time.sleep(1.5)
        for c in self.crashes(t0):
            self.note("CRASH", f"{name}: {c}")
        self.shot(f"{name}-end")


def reply_scenario(mode, wait=60, check=None, extra=""):
    def fn(run, t0):
        run.foreground()
        run.typed(f"caos:{mode} {extra}".strip())
        reply = run.wait_reply(t0, wait)
        run.note("INFO", f"{mode}: reply={reply!r}"[:400])
        if reply is None:
            run.note("BUG?", f"{mode}: no DEBUG_REPLY in {wait}s")
            broadcast("DEBUG_CANCEL")
        if check:
            check(run, reply)
    return fn


def s_stall(run, t0):
    run.foreground()
    run.typed("caos:stall")
    time.sleep(2.5)
    texts = ui_texts()
    run.shot("stall-mid")
    if texts is None:
        run.note("WARN", "stall: ui dump failed")
    elif not any("Lo compruebo rápido." in t for t in texts):
        run.note("BUG", f"stall: partial text on screen during stall: {[t for t in texts if 'Lo' in t]}")
    run.wait_reply(t0, 30)


def s_cancel_then_new(run, t0):
    run.foreground()
    run.typed("caos:slowfirst")
    time.sleep(3)
    broadcast("DEBUG_CANCEL")
    time.sleep(1)
    t1 = time.time()
    run.typed("caos:ok segunda")
    run.wait_reply(t1, 30)
    time.sleep(28)
    texts = ui_texts() or []
    if any("no debería aparecer" in t for t in texts):
        run.note("BUG", "cancelled slow reply landed in the chat")
    run.shot("cancel-then-new")


def s_double(run, t0):
    run.foreground()
    run.typed("caos:trickle uno")
    time.sleep(0.15)
    run.typed("caos:ok dos")
    time.sleep(20)
    run.note("INFO", "double submit replies: " + " | ".join(l.split("DEBUG_REPLY", 1)[1] for l in run.logcat.since(t0) if "DEBUG_REPLY" in l))


def s_offline(run, t0):
    run.foreground()
    shell("svc wifi disable; svc data disable")
    time.sleep(2)
    run.typed("caos:ok sin red")
    time.sleep(8)
    run.shot("offline-during")
    shell("svc wifi enable; svc data enable")
    reply = run.wait_reply(t0, 45)
    run.note("INFO", f"offline: reply={reply!r}")
    time.sleep(10)
    run.shot("offline-after")


def s_rotate(run, t0):
    run.foreground()
    shell("settings put system accelerometer_rotation 0")
    run.typed("caos:trickle")
    for r in (1, 0, 1, 0):
        time.sleep(1.5)
        shell(f"settings put system user_rotation {r}")
    run.shot("rotate")
    run.wait_reply(t0, 40)
    shell("settings put system user_rotation 0")


def s_background(run, t0):
    run.foreground()
    run.typed("caos:trickle")
    time.sleep(2)
    shell("input keyevent KEYCODE_HOME")
    time.sleep(4)
    run.foreground()
    time.sleep(1)
    run.shot("back-from-home")
    run.wait_reply(t0, 40)
    time.sleep(1)
    run.shot("back-from-home-done")


def s_kill(run, t0):
    run.foreground()
    run.typed("caos:trickle")
    time.sleep(3)
    shell(f"am force-stop {PKG}")
    time.sleep(2)
    run.foreground()
    time.sleep(4)
    run.shot("after-kill")
    texts = ui_texts() or []
    run.note("INFO", f"after kill texts: {texts[:20]}")
    run.configure()


def s_monkey(run, t0):
    run.foreground()
    seed = random.randint(1, 10 ** 6)
    out = adb("shell", f"monkey -p {PKG} -s {seed} --throttle 60 --pct-syskeys 0 --pct-appswitch 5 --pct-anyevent 0 -v 600", timeout=180)
    if "CRASH" in out or "NOT RESPONDING" in out:
        run.note("CRASH", f"monkey seed {seed}: " + out[out.find("// CRASH"):][:800] if "// CRASH" in out else out[-800:])
    run.configure()


def s_voice(mode):
    def fn(run, t0):
        Handler.transcripts[:] = [f"caos {mode}"]
        run.foreground()
        broadcast("DEBUG_TALK", "--es", "source", "BUTTON")
        time.sleep(1.2)
        broadcast("DEBUG_AUDIO", "--es", "path", "ux_speech.wav")
        time.sleep(6)
        run.shot(f"voice-{mode}-mid")
        time.sleep(14)
        run.shot(f"voice-{mode}-late")
        broadcast("DEBUG_CANCEL")
    return fn


def s_font(run, t0):
    shell("settings put system font_scale 1.6")
    run.foreground()
    run.typed("caos:huge")
    run.wait_reply(t0, 60)
    run.shot("font-huge")
    shell("cmd uimode night yes")
    time.sleep(2)
    run.shot("font-huge-dark")
    shell("settings put system font_scale 1.0")
    shell("cmd uimode night no")


def tap_desc(desc):
    out = shell("uiautomator dump /sdcard/chaos-ui.xml >/dev/null 2>&1 && cat /sdcard/chaos-ui.xml", timeout=20)
    m = re.search(r'content-desc="' + re.escape(desc) + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', out)
    if not m:
        return False
    x1, y1, x2, y2 = map(int, m.groups())
    shell(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}")
    return True


def check_stopped(run, t0, name):
    failed = [l for l in run.logcat.since(t0) if "Turn failed" in l or "DEBUG_REPLY [FAILED]" in l]
    texts = ui_texts() or []
    if failed or "Stopped" not in texts:
        run.note("BUG", f"{name}: failed={failed[:2]} stopped_label={'Stopped' in texts}")


def s_cancel_mid(run, t0):
    run.foreground()
    run.typed("caos:trickle cancelar")
    time.sleep(4)
    broadcast("DEBUG_CANCEL")
    time.sleep(3)
    check_stopped(run, t0, "cancel_mid")


def s_stop_button(run, t0):
    run.foreground()
    run.typed("caos:trickle boton")
    time.sleep(4)
    if not tap_desc("Stop"):
        run.note("WARN", "stop_button: no Stop button found")
    time.sleep(3)
    check_stopped(run, t0, "stop_button")
    run.shot("stop-button")


def s_stop_voice_from_chat(run, t0):
    Handler.transcripts[:] = ["caos trickle"]
    run.foreground()
    broadcast("DEBUG_TALK", "--es", "source", "BUTTON")
    time.sleep(1.2)
    broadcast("DEBUG_AUDIO", "--es", "path", "ux_speech.wav")
    time.sleep(9)
    shell("input keyevent KEYCODE_BACK")
    run.foreground()
    time.sleep(1.5)
    run.shot("voice-before-stop")
    tapped = tap_desc("Stop")
    time.sleep(3)
    run.shot("voice-after-stop")
    texts = ui_texts() or []
    run.note("INFO", f"stop voice from chat tapped={tapped} texts={texts[-8:]}")
    broadcast("DEBUG_CANCEL")


def ux_since(run, t0):
    out = []
    for line in run.logcat.since(t0):
        if "UXE " in line:
            parts = line.split("UXE ", 1)[1].split(" ", 2)
            if len(parts) >= 2:
                out.append((parts[1], parts[2] if len(parts) > 2 else ""))
    return out


def voice_turn(transcript):
    Handler.transcripts[:] = [transcript]
    broadcast("DEBUG_TALK", "--es", "source", "BUTTON")
    time.sleep(1.2)
    broadcast("DEBUG_AUDIO", "--es", "path", "ux_speech.wav")


def s_call_mid_reply(run, t0):
    run.foreground()
    voice_turn("caos long")
    end = time.time() + 30
    while time.time() < end and not any(e == "speak_start" for e, _ in ux_since(run, t0)):
        time.sleep(0.3)
    adb("emu", "gsm", "call", "5551234")
    t1 = time.time()
    time.sleep(12)
    run.shot("call-ringing")
    events = ux_since(run, t1)
    adb("emu", "gsm", "cancel", "5551234")
    time.sleep(8)
    run.note("INFO", f"call events: {events[:30]}")
    if any(e == "earcon" for e, _ in events):
        run.note("BUG", f"earcon during call: {[x for x in events if x[0] == 'earcon']}")
    phases = [d for e, d in events if e == "phase"]
    if phases and phases[-1] == "LISTENING":
        run.note("BUG", f"phase LISTENING during call: {phases}")
    after = [d for e, d in ux_since(run, t1 + 12) if e == "phase"]
    run.note("INFO", f"phases after call: {after}")


def s_confirm_tap(run, t0):
    run.foreground()
    voice_turn("caos sms")
    end = time.time() + 30
    while time.time() < end and not any(e == "speak_start" for e, _ in ux_since(run, t0)):
        time.sleep(0.3)
    time.sleep(1.5)
    t1 = time.time()
    broadcast("DEBUG_CONFIRM", "--ez", "yes", "false")
    time.sleep(2)
    phases = [d for e, d in ux_since(run, t1) if e == "phase"]
    run.note("INFO", f"confirm tap phases: {phases}")
    if not phases or phases[0] != "THINKING":
        run.note("BUG", f"phase not back to THINKING after tap confirm: {phases}")
    time.sleep(6)
    broadcast("DEBUG_CANCEL")


def s_trigger_storm(run, t0):
    run.foreground()
    for i in range(12):
        t1 = time.time()
        broadcast("DEBUG_TALK", "--es", "source", "WAKE_WORD")
        time.sleep(0.005)
        broadcast("DEBUG_TALK", "--es", "source", "BUTTON")
        time.sleep(random.uniform(0, 3))
        tc = time.time()
        broadcast("DEBUG_CANCEL")
        time.sleep(1.5)
        ev = ux_since(run, t1)
        cancel_idx = max((k for k, (e, _) in enumerate(ev) if e == "cancel"), default=None)
        if cancel_idx is not None:
            late = [x for x in ev[cancel_idx + 1:] if x[0] == "earcon" and x[1] != "ERROR"]
            if late:
                run.note("BUG", f"storm {i}: earcon after cancel {late}")
        phases = [d for e, d in ev if e == "phase"]
        if phases and phases[-1] not in ("WAITING", "OFF", "PAUSED"):
            run.note("BUG", f"storm {i}: phase {phases[-1]} 1.5 s after cancel ({phases})")
    wl = "\n".join(l for l in shell("dumpsys power").split("Wake Locks: size", 1)[-1].split("\n\n", 1)[0].splitlines() if "marionette" in l.lower())
    if wl.strip():
        run.note("BUG", f"wake lock held after storm: {wl.strip()[:300]}")


def s_no_tts(run, t0):
    shell("pm disable-user --user 0 com.google.android.tts")
    try:
        run.foreground()
        voice_turn("caos ok")
        time.sleep(25)
        ev = ux_since(run, t0)
        phases = [d for e, d in ev if e == "phase"]
        run.note("INFO", f"no_tts phases: {phases} earcons: {[d for e, d in ev if e == 'earcon']}")
        if not phases or phases[-1] not in ("WAITING", "OFF", "PAUSED"):
            run.note("BUG", f"no_tts: phase {phases[-1] if phases else None} 25 s after the turn")
        run.shot("no-tts")
    finally:
        shell("pm enable --user 0 com.google.android.tts")
        broadcast("DEBUG_CANCEL")


SCENARIOS = [
    ("stall", s_stall),
    ("cut", reply_scenario("cut")),
    ("reset", reply_scenario("reset")),
    ("e500", reply_scenario("e500", 90)),
    ("e503", reply_scenario("e503", 90)),
    ("e429", reply_scenario("e429", 90)),
    ("e401", reply_scenario("e401")),
    ("e400", reply_scenario("e400")),
    ("flaky", reply_scenario("flaky", 90)),
    ("html", reply_scenario("html")),
    ("garbage", reply_scenario("garbage")),
    ("empty", reply_scenario("empty")),
    ("nullish", reply_scenario("nullish")),
    ("huge", reply_scenario("huge")),
    ("longword", reply_scenario("longword")),
    ("badargs", reply_scenario("badargs")),
    ("unknowntool", reply_scenario("unknowntool")),
    ("loop", reply_scenario("loop", 120)),
    ("split", reply_scenario("split")),
    ("textthentool", reply_scenario("textthentool")),
    ("dupfinish", reply_scenario("dupfinish")),
    ("ask", reply_scenario("ask")),
    ("suggest", reply_scenario("suggest")),
    ("cardsbad", reply_scenario("cardsbad")),
    ("hang", reply_scenario("hang", 150)),
    ("stallbody", reply_scenario("stallbody", 200)),
    ("cancel_then_new", s_cancel_then_new),
    ("cancel_mid", s_cancel_mid),
    ("stop_button", s_stop_button),
    ("stop_voice_from_chat", s_stop_voice_from_chat),
    ("double", s_double),
    ("offline", s_offline),
    ("rotate", s_rotate),
    ("background", s_background),
    ("kill", s_kill),
    ("call_mid_reply", s_call_mid_reply),
    ("confirm_tap", s_confirm_tap),
    ("trigger_storm", s_trigger_storm),
    ("no_tts", s_no_tts),
    ("voice_stall", s_voice("stall")),
    ("voice_cut", s_voice("cut")),
    ("voice_e500", s_voice("e500")),
    ("font", s_font),
    ("monkey", s_monkey),
]


def chaos_loop(run, minutes):
    end = time.time() + minutes * 60
    actions = [
        lambda: run.typed(f"caos:{random.choice(list(MODES))} {random.randint(0, 999)}"),
        lambda: run.typed(f"caos:random {random.randint(0, 999)}"),
        lambda: broadcast("DEBUG_CANCEL"),
        lambda: shell("input keyevent KEYCODE_BACK"),
        lambda: shell("input keyevent KEYCODE_HOME"),
        run.foreground,
        lambda: shell(f"settings put system user_rotation {random.randint(0, 1)}"),
        lambda: shell(f"svc wifi {random.choice(['disable', 'enable'])}"),
        lambda: adb("shell", f"monkey -p {PKG} -s {random.randint(1, 10 ** 6)} --throttle 30 --pct-syskeys 0 --pct-appswitch 0 120", timeout=60),
        lambda: shell(f"input tap {random.randint(50, 1030)} {random.randint(200, 2300)}"),
        lambda: shell(f"input swipe {random.randint(100, 1000)} {random.randint(400, 2000)} {random.randint(100, 1000)} {random.randint(400, 2000)} 150"),
        lambda: (Handler.transcripts.append(f"caos {random.choice(list(MODES))}"), broadcast("DEBUG_TALK", "--es", "source", "BUTTON"), time.sleep(1), broadcast("DEBUG_AUDIO", "--es", "path", "ux_speech.wav")),
        lambda: shell(f"cmd uimode night {random.choice(['yes', 'no'])}"),
    ]
    i = 0
    while time.time() < end:
        t0 = time.time()
        action = random.choice(actions)
        try:
            action()
        except Exception as e:
            run.note("ERROR", f"chaos action {e!r}")
        time.sleep(random.uniform(0.2, 4))
        i += 1
        for c in run.crashes(t0):
            run.note("CRASH", f"chaos step {i}: {c}")
            run.shot("chaos-crash")
        if i % 15 == 0:
            run.shot("chaos")
            run.configure()
    shell("svc wifi enable; svc data enable")
    shell("settings put system user_rotation 0")
    shell("cmd uimode night no")


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--port", type=int, default=8788)
    p.add_argument("--out", default="build/chaos")
    p.add_argument("--only", default="")
    p.add_argument("--chaos-minutes", type=float, default=0)
    p.add_argument("--seed", type=int, default=int(time.time()))
    p.add_argument("--serve", action="store_true")
    args = p.parse_args()
    random.seed(args.seed)
    server = ThreadingHTTPServer(("0.0.0.0", args.port), Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    if args.serve:
        print(f"chaos mock on :{args.port}", flush=True)
        threading.Event().wait()
    os.makedirs(args.out, exist_ok=True)
    logcat = Logcat(os.path.join(args.out, "logcat.txt"))
    logcat.start()
    run = Run(args.out, logcat, args.port)
    print(f"seed {args.seed}", flush=True)
    run.configure()
    shell("svc power stayon true")
    shell("input keyevent KEYCODE_WAKEUP")
    run.foreground()
    time.sleep(2)
    only = set(filter(None, args.only.split(",")))
    for name, fn in SCENARIOS:
        if not only or name in only:
            run.scenario(name, fn)
    if args.chaos_minutes:
        run.scenario("chaos", lambda r, t0: chaos_loop(r, args.chaos_minutes))
    with open(os.path.join(args.out, "findings.txt"), "w") as f:
        f.write("\n".join(run.findings) + "\n")
    with open(os.path.join(args.out, "mock.txt"), "w") as f:
        f.writelines(f"{t:.1f} {k} {v}\n" for t, k, v in LOG)
    logcat.stop()
    server.shutdown()
    print("DONE", flush=True)


if __name__ == "__main__":
    main()
