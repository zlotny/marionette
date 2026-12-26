#!/usr/bin/env python3
import argparse
import json
import os
import queue
import subprocess
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PKG = "dev.marionette.debug"
FILES = f"/sdcard/Android/data/{PKG}/files"
SHOW_WINDOW_MS = 400
IDLE_OVERLAY_MS = 6000
CANCEL_HIDE_MS = 1500
SEND_NOW_MS = 1000
VOICE_GONE_CUT_MS = (6000, 9500)
SETTLE_S = 7.5
BUSY_PERCENT = 85
IDLE_PHASES = {"OFF", "PAUSED", "WAITING"}

REPLIES = [
    ("déjalos tar", {"tool": "end_conversation", "args": {}}),
    ("déjame en paz", {"text": "Vale, te dejo tranquilo.", "tool": "end_conversation", "args": {}}),
    ("qué hora es", {"text": "Son las diez y cuarto."}),
    ("tokio", {"text": "En Tokio son las seis de la tarde."}),
    ("temporizador", {"tool": "set_timer", "args": {"seconds": 300}, "after": "Temporizador de cinco minutos en marcha."}),
    ("sms", {"tool": "send_sms", "args": {"to": "Lucía Martínez", "text": "Llego tarde"}, "after": "Vale, no lo envío."}),
    ("factura", {"text": "Gasto de la factura:\n\n| Concepto | Importe |\n|---|---|\n| Luz | 40,20 € |\n| Agua | 18,75 € |\n\n**Total: 58,95 €**"}),
    ("espera", {"text": "Ya está, he terminado la tarea larga.", "delay": 12}),
    ("olvida", {"tool": "new_conversation", "args": {}}),
    ("viaje", {"tool": "ask_choice", "args": {"question": "¿Cómo prefieres viajar?", "options": ["Tren", "Coche", "Avión"], "other": True}}),
    ("receta", {"text": "Una tortilla de patatas lleva huevos, patatas, aceite y sal.", "tool": "suggest_replies", "args": {"replies": ["¿Con cebolla?", "¿Cuánto tarda?", "Versión sin huevo"]}}),
    ("prioridades", {"tool": "ask_choice", "args": {"question": "¿Qué te importa más en el hotel?", "options": ["Precio", "Ubicación", "Desayuno", "Piscina"], "type": "rank"}}),
    ("borrador", {"text": "Aquí tienes dos versiones.", "tool": "draft_message", "args": {"kind": "message", "to": "Lucía", "variants": [{"label": "Cercano", "body": "¡Hola Lucía! Llego unos diez minutos tarde, perdona."}, {"label": "Formal", "body": "Hola Lucía, llegaré con unos diez minutos de retraso. Disculpa las molestias."}]}}),
    ("restaurantes", {"text": "Tres sitios cerca de ti.", "tool": "show_places", "args": {"title": "Restaurantes cerca", "places": [{"name": "O Pazo", "address": "Rúa Real 12, Vimianzo", "latitude": 43.11, "longitude": -9.03, "note": "Marisco, menú del día 14 €", "rating": 4.6, "phone": "+34981000000"}, {"name": "Casa Pepe", "address": "Praza do Concello 3", "latitude": 43.112, "longitude": -9.031, "note": "Pulpo y carnes", "rating": 4.3}]}}),
    ("configurar", {"tool": "show_steps", "args": {"title": "Activar la depuración USB", "steps": [{"title": "Abre Ajustes", "detail": "Desliza hacia abajo y toca el engranaje."}, {"title": "Entra en Información del teléfono"}, {"title": "Toca 7 veces Número de compilación", "detail": "Verás un aviso de que ya eres desarrollador."}, {"title": "Vuelve a Sistema > Opciones para desarrolladores"}, {"title": "Activa Depuración USB"}]}}),
    ("paella", {"text": "Una paella sencilla para cuatro.", "tool": "show_recipe", "args": {"title": "Paella de pollo", "servings": 4, "ingredients": [{"name": "arroz bomba", "amount": 400, "unit": "g"}, {"name": "muslos de pollo", "amount": 4}, {"name": "caldo", "amount": 1.2, "unit": "l"}, {"name": "azafrán"}], "steps": [{"text": "Dora el pollo en la paellera con aceite."}, {"text": "Añade el arroz y el caldo caliente con el azafrán."}, {"text": "Cuece a fuego medio sin remover.", "timer_seconds": 1080}, {"text": "Deja reposar tapada.", "timer_seconds": 300}], "notes": "Si quieres socarrat, sube el fuego el último minuto."}}),
    ("compra", {"tool": "show_checklist", "args": {"title": "Lista de la compra", "items": ["Leche", "Huevos", "Pan", "Tomates", "Café"]}}),
    ("examen", {"tool": "show_quiz", "args": {"title": "Capitales", "questions": [{"prompt": "¿Capital de Australia?", "options": ["Sídney", "Canberra", "Melbourne"], "correct": 1, "explanation": "Canberra se eligió como capital en 1908."}, {"prompt": "¿Capital de Canadá?", "options": ["Toronto", "Ottawa", "Vancouver"], "correct": 1}]}}),
    ("tarjetas", {"tool": "show_quiz", "args": {"title": "Verbos en inglés", "mode": "flashcards", "questions": [{"prompt": "go", "options": ["went / gone"], "correct": 0, "explanation": "Verbo irregular."}, {"prompt": "eat", "options": ["ate / eaten"], "correct": 0}]}}),
    ("traduce", {"tool": "show_translation", "args": {"text": "¿Dónde está la estación de tren?", "from": "es", "to": "ja", "translation": "駅はどこですか？", "pronunciation": "eki wa doko desu ka"}}),
    ("enlaces", {"text": "Estas son las mejores fuentes.", "tool": "show_links", "args": {"links": [{"url": "https://developer.android.com/", "title": "Android Developers", "snippet": "Documentación oficial de Android."}, {"url": "https://kotlinlang.org/docs/home.html", "title": "Kotlin docs", "source": "Kotlin"}]}}),
    ("notas", {"tool": "suggest_replies", "args": {"replies": ["Ponme un recordatorio", "Ábreme Keep en Play Store"]}, "after": "No tienes ninguna app de notas ni de recordatorios. Lo más parecido es Calendar."}),
    ("aplicaciones", {"tool": "list_apps", "args": {}, "after": " ".join(["Tienes instaladas muchas aplicaciones, entre ellas el reloj, la cámara, el calendario y los mapas."] * 4)}),
    ("skills", {"text": "Se puede hacer casi todo solo cambiando `openclaw.json` y moviendo carpetas. Lo único que no se puede compartir son las herramientas del móvil.\n\n### Cómo está ahora\n\n| | home (Telegram) | marionette (app) |\n|---|---|---|\n| Skills propias | 18 en `workspace-home/skills` | 17 aprendidas en `agents/marionette/skills` |\n| Herramientas | `exec`, `web_fetch` | las del móvil |\n\n### Qué propongo\n\n1. Mover las skills comunes a `~/.openclaw/skills`.\n2. Dejar las del móvil solo en marionette.\n3. Activar `tools.inherit` en home.",
                "tool": "ask_choice", "args": {"question": "¿Qué aplico?", "options": ["Todo (1, 2 y 3)", "Solo las skills (1 y 2)", "Nada aún, primero quiero ver el diff"], "other": True}}),
    ("informe", {"pace": 0.12, "text": "## Resumen\n\nHe revisado la configuración y hay **tres puntos** que conviene cambiar.\n\n" + "\n\n".join(f"### Punto {i}\n\nEl valor de `opcion_{i}` está en `false` y debería estar en `true`, porque si no el agente no ve las herramientas del grupo {i}. Esto afecta a las peticiones de voz y a las escritas por igual.\n\n- Antes: `opcion_{i} = false`\n- Después: `opcion_{i} = true`" for i in range(1, 6)) + "\n\n```json\n{\n  \"opcion_1\": true,\n  \"opcion_2\": true\n}\n```\n\n¿Quieres que lo aplique?"}),
    ("cuento", {"text": " ".join(["Había una vez un pueblo pequeño junto a un río muy largo, donde cada mañana la gente se despertaba con el canto de los pájaros."] * 6)}),
]

SCENARIOS = [
    {"name": "simple", "trigger": "WAKE_WORD", "stt": ["qué hora es"], "inject": 1, "no_boost": True},
    {"name": "assist_key", "trigger": "ASSIST", "stt": ["qué hora es"], "inject": 1},
    {"name": "launch_then_follow_up", "trigger": "WAKE_WORD", "stt": ["pon un temporizador de cinco minutos"], "inject": 1},
    {"name": "follow_up_speech", "trigger": "WAKE_WORD", "stt": ["qué hora es", "y en Tokio"], "inject": 2},
    {"name": "confirm_by_voice", "trigger": "WAKE_WORD", "stt": ["mándale un sms a Lucía que llego tarde", "no"], "inject": 2},
    {"name": "end_conversation_silent", "trigger": "WAKE_WORD", "stt": ["déjalos tar"], "inject": 1, "ends": True, "speaks": False},
    {"name": "end_conversation_spoken", "trigger": "WAKE_WORD", "stt": ["haz eso y déjame en paz"], "inject": 1, "ends": True, "speaks": True},
    {"name": "actions_while_speaking", "trigger": "WAKE_WORD", "stt": ["qué aplicaciones tengo"], "inject": 1, "cancel_after_speak_s": 4},
    {"name": "cancel_while_speaking", "trigger": "WAKE_WORD", "stt": ["cuéntame un cuento"], "inject": 1, "cancel_after_speak_s": 1.5},
    {"name": "volume_key_silences", "trigger": "WAKE_WORD", "stt": ["cuéntame un cuento"], "inject": 1, "key_after_speak_s": (1.5, "KEYCODE_VOLUME_DOWN")},
    {"name": "no_speech", "trigger": "WAKE_WORD", "stt": [], "inject": 0},
    {"name": "voice_gone_over_talk", "trigger": "WAKE_WORD", "stt": ["qué hora es"], "inject": 1, "clip": "ux_me_then_others.wav", "speaker_profile": True},
    {"name": "send_now_over_talk", "trigger": "WAKE_WORD", "stt": ["qué hora es"], "inject": 1, "clip": "ux_talking.wav", "send_after_listen_s": 3},
    {"name": "car_speaker_keeps_channel", "trigger": "WAKE_WORD", "stt": ["qué hora es"], "inject": 1,
     "route": ["--ez", "car", "true"], "expect_route": "android-auto 12 null", "expect_cues": True, "no_boost": True},
    {"name": "car_bluetooth_level", "trigger": "WAKE_WORD", "stt": ["qué hora es"], "inject": 1,
     "route": ["--ez", "car", "true", "--es", "a2dp", "E8:8C"], "expect_route": "bt:E8:8C 1 8", "expect_cues": True, "no_boost": True},
    {"name": "bluetooth_level", "trigger": "WAKE_WORD", "stt": ["qué hora es"], "inject": 1,
     "route": ["--es", "a2dp", "E8:8C"], "expect_route": "bt:E8:8C 1 8", "expect_cues": True, "no_boost": True},
    {"name": "device_volume_lowers", "trigger": "WAKE_WORD", "stt": ["qué hora es"], "inject": 1,
     "route": ["--es", "a2dp", "E8:8C", "--ei", "volume", "-50"], "expect_route": "bt:E8:8C 1 8", "gain_db": [-7, -5]},
    {"name": "device_volume_mutes", "trigger": "WAKE_WORD", "stt": ["qué hora es"], "inject": 1,
     "route": ["--es", "a2dp", "E8:8C", "--ei", "volume", "-100"], "expect_route": "bt:E8:8C 1 8", "out_db": [-120, -90]},
    {"name": "phone_volume_raises", "trigger": "WAKE_WORD", "stt": ["qué hora es"], "inject": 1, "phone_volume": 100, "out_db": [-14, -10]},
    {"name": "car_call_link_phone_speaker", "trigger": "WAKE_WORD", "stt": ["qué hora es"], "inject": 1,
     "route": ["--ez", "car", "true", "--es", "sco", "AA:BB", "--ez", "aa_phone", "true"], "expect_route": "android-auto 13 2", "expect_cues": False},
]

GROUPS = {
    "turn": ["simple", "assist_key", "launch_then_follow_up", "follow_up_speech", "confirm_by_voice", "no_speech", "end_conversation_silent", "end_conversation_spoken"],
    "cancel": ["actions_while_speaking", "cancel_while_speaking", "volume_key_silences", "voice_gone_over_talk", "send_now_over_talk"],
    "audio": ["car_speaker_keeps_channel", "car_bluetooth_level", "bluetooth_level",
              "device_volume_lowers", "device_volume_mutes", "phone_volume_raises", "car_call_link_phone_speaker"],
}


class Mock:
    def __init__(self):
        self.transcripts = []
        self.lock = threading.Lock()
        self.log = []

    def next_transcript(self):
        with self.lock:
            now = time.monotonic()
            if now - getattr(self, "last_stt_at", 0) < 0.3:
                self.last_stt_at = now
                return self.last_stt
            self.last_stt = self.transcripts.pop(0) if self.transcripts else ""
            self.last_stt_at = now
            return self.last_stt


MOCK = Mock()


def reply_for(messages):
    last = messages[-1] if messages else {}
    users = [m for m in messages if m.get("role") == "user"]
    text = users[-1].get("content", "") if users else ""
    if isinstance(text, list):
        text = " ".join(part.get("text", "") for part in text if isinstance(part, dict))
    if "</phone_context>" in text:
        text = text.split("</phone_context>", 1)[1]
    text = text.lower()
    for key, reply in REPLIES:
        if key in text:
            if last.get("role") == "tool":
                return {"text": reply.get("after", "Hecho.")}
            return reply
    return {"text": "Vale."}


def sse(handler, chunks, pace=0.02):
    handler.send_response(200)
    handler.send_header("Content-Type", "text/event-stream")
    handler.send_header("Cache-Control", "no-cache")
    handler.end_headers()
    for chunk in chunks:
        handler.wfile.write(b"data: " + json.dumps(chunk).encode() + b"\n\n")
        handler.wfile.flush()
        time.sleep(pace)
    handler.wfile.write(b"data: [DONE]\n\n")
    handler.wfile.flush()


def completion_chunks(reply):
    base = {"id": "mock", "object": "chat.completion.chunk", "model": "mock"}
    if "tool" in reply and reply.get("text"):
        yield {**base, "choices": [{"index": 0, "delta": {"role": "assistant", "content": reply["text"]}, "finish_reason": None}]}
    if "tool" in reply:
        call = {"index": 0, "id": f"call_{int(time.time() * 1000)}", "type": "function",
                "function": {"name": reply["tool"], "arguments": json.dumps(reply["args"], ensure_ascii=False)}}
        yield {**base, "choices": [{"index": 0, "delta": {"role": "assistant", "tool_calls": [call]}, "finish_reason": None}]}
        yield {**base, "choices": [{"index": 0, "delta": {}, "finish_reason": "tool_calls"}]}
    else:
        text = reply["text"]
        for i in range(0, len(text), 24):
            yield {**base, "choices": [{"index": 0, "delta": {"content": text[i:i + 24]}, "finish_reason": None}]}
        yield {**base, "choices": [{"index": 0, "delta": {}, "finish_reason": "stop"}]}
    yield {**base, "choices": [], "usage": {"prompt_tokens": 100, "completion_tokens": 10, "total_tokens": 110}}


def completion_full(reply):
    message = {"role": "assistant", "content": reply.get("text")}
    if "tool" in reply:
        message["tool_calls"] = [{"id": "call_1", "type": "function",
                                  "function": {"name": reply["tool"], "arguments": json.dumps(reply["args"], ensure_ascii=False)}}]
    return {"id": "mock", "object": "chat.completion", "model": "mock",
            "choices": [{"index": 0, "message": message, "finish_reason": "tool_calls" if "tool" in reply else "stop"}],
            "usage": {"prompt_tokens": 100, "completion_tokens": 10, "total_tokens": 110}}


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *args):
        pass

    def send_json(self, body, status=200):
        data = json.dumps(body, ensure_ascii=False).encode()
        self.send_response(status)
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
            text = MOCK.next_transcript()
            MOCK.log.append(("stt", text))
            return self.send_json({"text": text})
        if self.path.endswith("/chat/completions"):
            request = json.loads(body or b"{}")
            reply = reply_for(request.get("messages", []))
            time.sleep(reply.get("delay", 0))
            MOCK.log.append(("llm", reply.get("tool") or reply.get("text", "")[:40]))
            if request.get("stream"):
                self.close_connection = True
                return sse(self, completion_chunks(reply), reply.get("pace", 0.02))
            return self.send_json(completion_full(reply))
        self.send_json({"error": "not found"}, 404)


def adb(*args, check=False, capture=True):
    result = subprocess.run(["adb", *args], capture_output=capture, text=True)
    if check and result.returncode != 0:
        raise RuntimeError(f"adb {' '.join(args)}: {result.stderr.strip()}")
    return result.stdout if capture else ""


def broadcast(action, *extras):
    adb("shell", "am", "broadcast", "-p", PKG, "-a", f"dev.marionette.{action}", *extras)


class Events:
    def __init__(self):
        self.items = []
        self.lock = threading.Lock()
        self.cond = threading.Condition(self.lock)
        self.proc = None

    def start(self):
        adb("logcat", "-c")
        self.proc = subprocess.Popen(["adb", "logcat", "-v", "raw", "-s", "MarionetteUX:I"], stdout=subprocess.PIPE, text=True)
        threading.Thread(target=self.read, daemon=True).start()

    def read(self):
        for line in self.proc.stdout:
            parts = line.strip().split(" ", 3)
            if len(parts) < 3 or parts[0] != "UXE":
                continue
            with self.cond:
                self.items.append((int(parts[1]), parts[2], parts[3] if len(parts) > 3 else ""))
                self.cond.notify_all()

    def stop(self):
        if self.proc:
            self.proc.terminate()

    def snapshot(self):
        with self.lock:
            return list(self.items)


def check(events, end_ms):
    failures = []
    shown = False
    shown_since = None
    phase = "WAITING"
    idle_since = None
    cancelled = False
    launched = False
    shows = [t for t, e, _ in events if e == "overlay_show"]
    turns_open = 0
    hides = [t for t, e, _ in events if e == "overlay_hide"]

    def overlay_idle_check(t):
        if shown and phase in IDLE_PHASES and idle_since is not None:
            start = max(idle_since, shown_since)
            if t - start > IDLE_OVERLAY_MS:
                failures.append(f"overlay visible {t - start} ms in idle phase from {start}")
                return True
        return False

    reported_idle = False
    for t, event, detail in events:
        if not reported_idle:
            reported_idle = overlay_idle_check(t)
        if event == "overlay_show":
            shown, shown_since, launched = True, t, False
        elif event == "overlay_hide":
            shown = False
        elif event == "phase":
            if detail in IDLE_PHASES and phase not in IDLE_PHASES:
                idle_since = t
            phase = detail
        elif event == "launch":
            launched = True
        elif event == "turn_start":
            cancelled = False
            turns_open += 1
        elif event == "turn_end":
            turns_open -= 1
        elif event == "cancel":
            cancelled = True
            if shown and not any(t <= h <= t + CANCEL_HIDE_MS for h in hides):
                failures.append(f"overlay still visible {CANCEL_HIDE_MS} ms after cancel at {t}")
        elif event == "earcon" and detail == "WAKE":
            if cancelled:
                failures.append(f"listening earcon at {t} after cancel")
            if not shown and not any(t <= s <= t + SHOW_WINDOW_MS for s in shows):
                failures.append(f"listening earcon at {t} without overlay")
        elif event == "speak_start":
            if not shown and not launched and not any(t <= s <= t + SHOW_WINDOW_MS for s in shows):
                failures.append(f"speech at {t} without overlay")
    if not reported_idle:
        overlay_idle_check(end_ms)
    if turns_open != 0:
        failures.append(f"{turns_open} turn(s) without turn_end")
    return failures


def check_route(sc, events):
    failures = []
    routes = {d for _, e, d in events if e == "route"}
    if "expect_route" in sc and routes != {sc["expect_route"]}:
        failures.append(f"route {routes}, expected {sc['expect_route']}")
    levels = [d for _, e, d in events if e == "speech_level"]
    if sc.get("no_boost") and levels:
        failures.append(f"speech level changed at 100% volume: {levels}")
    if "out_db" in sc and (not levels or not sc["out_db"][0] <= int(levels[-1].split()[5]) <= sc["out_db"][1]):
        failures.append(f"speech level {levels}, expected out in {sc['out_db']}")
    if "gain_db" in sc:
        gain = int(levels[-1].split()[5]) - int(levels[-1].split()[1]) if levels else None
        if gain is None or not sc["gain_db"][0] <= gain <= sc["gain_db"][1]:
            failures.append(f"speech gain {gain} dB, expected {sc['gain_db']}")
    if "expect_cues" not in sc:
        return failures
    opened = [t for t, e, _ in events if e == "cue_open"]
    closed = [t for t, e, _ in events if e == "cue_close"]
    if not sc["expect_cues"]:
        if opened:
            failures.append("cue channel opened on the phone speaker")
        return failures
    if not opened or not closed:
        return failures + ["cue channel did not open and close"]
    for t, e, d in events:
        if e in ("earcon", "speak_start") and not opened[0] <= t <= closed[-1]:
            failures.append(f"{e} {d} at {t} outside the cue channel")
    return failures


def device_ms():
    out = adb("shell", "cat", "/proc/uptime").split()
    return int(float(out[0]) * 1000)


def screencap(path):
    with open(path, "wb") as f:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=f)


def wait_profile(events, kind):
    begin = len(events.snapshot())
    broadcast("DEBUG_RELOAD")
    deadline = time.time() + 180
    while time.time() < deadline:
        if any(e == "speaker_profile" and kind in (None, d) for _, e, d in events.snapshot()[begin:]):
            return
        time.sleep(0.2)
    raise RuntimeError(f"speaker profile {kind} not ready")


def check_voice_gone(sc, events):
    if not sc.get("speaker_profile"):
        return []
    gone = next((d for _, e, d in events if e == "voice_gone"), None)
    if gone is None:
        return ["turn did not end by voice_gone"]
    if not VOICE_GONE_CUT_MS[0] <= int(gone) <= VOICE_GONE_CUT_MS[1]:
        return [f"audio cut at {gone} ms"]
    return []


def check_send_now(sc, events):
    if not sc.get("send_after_listen_s"):
        return []
    sent = next((t for t, e, _ in events if e == "send_now"), None)
    if sent is None:
        return ["no send_now event"]
    transcribing = next((t for t, e, d in events if e == "phase" and d == "TRANSCRIBING"), None)
    if transcribing is None or transcribing < sent:
        return [f"listening ended before send_now at {sent}: TRANSCRIBING at {transcribing}"]
    if transcribing - sent > SEND_NOW_MS:
        return [f"TRANSCRIBING {transcribing - sent} ms after send_now"]
    return []


def check_ends(sc, events):
    if not sc.get("ends"):
        return []
    names = [e for _, e, _ in events]
    failures = []
    if "conversation_end" not in names:
        failures.append("the conversation did not end")
    if "follow_up" in names:
        failures.append("listened again after end_conversation")
    if ("speak_start" in names) != sc["speaks"]:
        failures.append("spoke" if "speak_start" in names else "did not speak the sentence")
    return failures


def check_silence(sc, events):
    if not sc.get("key_after_speak_s"):
        return []
    silenced = [t for t, e, _ in events if e == "silenced"]
    if not silenced:
        return ["speech was not silenced by the key"]
    at = silenced[0]
    failures = []
    if not any(e == "speak_end" and at <= t <= at + 1000 for t, e, _ in events):
        failures.append("speech did not end within 1 s of the key")
    if not any(e == "turn_end" and at <= t <= at + 1000 for t, e, _ in events):
        failures.append("turn did not end within 1 s of the key")
    if any(e == "earcon" and d == "WAKE" and t > at for t, e, d in events):
        failures.append("listening earcon after the key ended the turn")
    return failures


def run_scenario(sc, out_dir, events):
    MOCK.transcripts = list(sc["stt"])
    broadcast("DEBUG_ROUTE", *sc.get("route", []))
    broadcast("DEBUG_BACKEND", "--ei", "phone_volume", str(sc.get("phone_volume", 0)))
    MOCK.log.clear()
    if sc.get("speaker_profile"):
        adb("shell", "chmod", "644", "/data/local/tmp/ux_speech_profile.wav")
        adb("shell", "run-as", PKG, "sh", "-c", "'mkdir -p files/wake-samples && cp /data/local/tmp/ux_speech_profile.wav files/wake-samples/speech-1.wav'")
        wait_profile(events, "speech")
    shots = os.path.join(out_dir, sc["name"])
    os.makedirs(shots, exist_ok=True)
    adb("shell", "am", "start", "-n", f"{PKG}/dev.marionette.ui.MainActivity")
    broadcast("DEBUG_RESET")
    time.sleep(1.5)
    begin = len(events.snapshot())
    if sc["trigger"] == "ASSIST":
        adb("shell", "input", "keyevent", "219")
    else:
        broadcast("DEBUG_TALK", "--es", "source", sc["trigger"])
    injected = 0
    seen = begin
    deadline = time.time() + 60
    ended_at = None
    cancel_at = None
    send_at = None
    key_at = None
    shot = 0
    while time.time() < deadline:
        items = events.snapshot()
        for t, event, detail in items[seen:]:
            if event == "earcon" and detail == "WAKE":
                time.sleep(0.3)
                shot += 1
                screencap(os.path.join(shots, f"{shot:02d}_listen.png"))
                if "route" in sc:
                    with open(os.path.join(shots, f"{shot:02d}_audio.txt"), "w") as f:
                        f.write(adb("shell", "dumpsys", "audio"))
                if injected < sc["inject"]:
                    injected += 1
                    broadcast("DEBUG_AUDIO", "--es", "path", sc.get("clip", "ux_speech.wav"))
                    if sc.get("send_after_listen_s"):
                        send_at = time.time() + sc["send_after_listen_s"]
            elif event == "speak_start":
                shot += 1
                screencap(os.path.join(shots, f"{shot:02d}_speak.png"))
                if sc.get("cancel_after_speak_s") and cancel_at is None:
                    cancel_at = time.time() + sc["cancel_after_speak_s"]
                if sc.get("key_after_speak_s") and key_at is None:
                    key_at = time.time() + sc["key_after_speak_s"][0]
            elif event == "turn_end":
                ended_at = time.time()
        seen = len(items)
        if cancel_at and time.time() >= cancel_at:
            cancel_at = float("inf")
            shot += 1
            screencap(os.path.join(shots, f"{shot:02d}_before_cancel.png"))
            broadcast("DEBUG_CANCEL")
        if key_at and time.time() >= key_at:
            key_at = float("inf")
            shot += 1
            screencap(os.path.join(shots, f"{shot:02d}_before_key.png"))
            adb("shell", "input", "keyevent", sc["key_after_speak_s"][1])
        if send_at and time.time() >= send_at:
            send_at = None
            shot += 1
            screencap(os.path.join(shots, f"{shot:02d}_send_button.png"))
            broadcast("DEBUG_SEND_NOW")
        if ended_at and time.time() - ended_at >= SETTLE_S:
            break
        time.sleep(0.05)
    shot += 1
    screencap(os.path.join(shots, f"{shot:02d}_end.png"))
    scenario_events = events.snapshot()[begin:]
    failures = check(scenario_events, device_ms())
    failures += check_route(sc, scenario_events)
    failures += check_send_now(sc, scenario_events)
    failures += check_voice_gone(sc, scenario_events)
    failures += check_silence(sc, scenario_events)
    failures += check_ends(sc, scenario_events)
    if sc.get("speaker_profile"):
        adb("shell", "run-as", PKG, "rm", "-f", "files/wake-samples/speech-1.wav")
        wait_profile(events, None)
    if ended_at is None:
        failures.append("turn did not end within 60 s")
    with open(os.path.join(shots, "events.txt"), "w") as f:
        f.writelines(f"{t} {e} {d}\n" for t, e, d in scenario_events)
        f.writelines(f"mock {kind} {text}\n" for kind, text in MOCK.log)
    return failures


def select(only, group):
    names = [n for n in only.split(",") if n] + [n for g in group.split(",") if g for n in GROUPS.get(g, [f"group {g}"])]
    unknown = set(names) - {sc["name"] for sc in SCENARIOS}
    if unknown:
        sys.exit(f"unknown: {', '.join(sorted(unknown))}; groups: {', '.join(GROUPS)}; scenarios: {', '.join(sc['name'] for sc in SCENARIOS)}")
    return [sc for sc in SCENARIOS if not names or sc["name"] in names]


def missing_audio(sc):
    paths = [f"{FILES}/{sc.get('clip', 'ux_speech.wav')}"] if sc["inject"] else []
    if sc.get("speaker_profile"):
        paths.append("/data/local/tmp/ux_speech_profile.wav")
    return [p for p in paths if adb("shell", "ls", p).strip() != p]


def cpu_times():
    with open("/proc/stat") as f:
        values = [int(v) for v in f.readline().split()[1:9]]
    return sum(values), values[3] + values[4]


def cpu_busy(since):
    total, idle = (now - then for now, then in zip(cpu_times(), since))
    return round(100 * (1 - idle / total)) if total else 0


def configure(url):
    broadcast("DEBUG_BACKEND", "--es", "provider", "CUSTOM", "--es", "url", url, "--es", "model", "mock", "--es", "key", "mock",
              "--ez", "onboarded", "true", "--es", "stt_engine", "CLOUD", "--es", "stt_cloud", "OPENAI", "--es", "stt_model", "gpt-4o-mini-transcribe",
              "--es", "stt_url", url, "--es", "tts_engine", "SYSTEM", "--ei", "follow_up", "4", "--ez", "overlay", "true")
    broadcast("DEBUG_KEY", "--es", "credential", "OPENAI", "--es", "key", "mock")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--port", type=int, default=8787)
    parser.add_argument("--out", default="build/ux")
    parser.add_argument("--only", default="")
    parser.add_argument("--group", default="", help=", ".join(GROUPS))
    parser.add_argument("--list", action="store_true")
    parser.add_argument("--serve", action="store_true")
    parser.add_argument("--configure", action="store_true")
    args = parser.parse_args()
    selected = select(args.only, args.group)
    if args.list:
        print("\n".join(sc["name"] for sc in selected))
        return
    url = f"http://10.0.2.2:{args.port}/v1"
    server = ThreadingHTTPServer(("0.0.0.0", args.port), Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    if args.serve:
        if args.configure:
            configure(url)
        print(f"mock on :{args.port}", flush=True)
        threading.Event().wait()
    configure(url)
    events = Events()
    events.start()
    os.makedirs(args.out, exist_ok=True)
    results = []
    started = time.time()
    for sc in selected:
        missing = missing_audio(sc)
        if missing:
            results.append("SKIP")
            print(f"SKIP {sc['name']}: missing {', '.join(missing)}", flush=True)
            continue
        cpu, begin = cpu_times(), time.time()
        try:
            failures = run_scenario(sc, args.out, events)
        except Exception as e:
            failures = [f"{type(e).__name__}: {e}"]
        busy = cpu_busy(cpu)
        results.append("FAIL" if failures else "PASS")
        overload = ", host overloaded: rerun this scenario when the CPU is free" if failures and busy >= BUSY_PERCENT else ""
        print(f"{results[-1]} {sc['name']} ({time.time() - begin:.0f} s, host CPU {busy}%{overload})", flush=True)
        for failure in failures:
            print(f"  - {failure}", flush=True)
    events.stop()
    server.shutdown()
    print(f"{results.count('PASS')} passed, {results.count('FAIL')} failed, {results.count('SKIP')} skipped in {time.time() - started:.0f} s", flush=True)
    sys.exit(1 if "FAIL" in results else 0)


if __name__ == "__main__":
    main()
