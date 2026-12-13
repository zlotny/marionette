import json
import sys
import wave
from pathlib import Path

import numpy as np


def load(path):
    with wave.open(str(path)) as w:
        return np.frombuffer(w.readframes(w.getnframes()), np.int16).astype(np.float32) / 32768


def frame_db(x, frame=160):
    n = len(x) // frame
    if n == 0:
        return np.array([-120.0])
    f = x[: n * frame].reshape(n, frame)
    return 10 * np.log10((f**2).mean(axis=1) + 1e-12)


def stats(x):
    db = frame_db(x)
    floor = float(np.percentile(db, 10))
    speech = float(np.percentile(db, 95))
    peak = float(20 * np.log10(np.abs(x).max() + 1e-9))
    limited = float((np.abs(x) > 0.89).mean() * 100)
    return floor, speech, peak, limited


def main(folder):
    rows = []
    for meta_path in sorted(Path(folder).glob("*.json")):
        stem = meta_path.stem
        meta = json.loads(meta_path.read_text())
        raw = load(meta_path.with_name(f"{stem}-raw.wav"))
        heard = load(meta_path.with_name(f"{stem}-heard.wav"))
        rf, rs, rp, _ = stats(raw)
        hf, hs, hp, hl = stats(heard)
        ends = ",".join(f"{e['event']}{'=' + str(e['value']) if e.get('value') else ''}@{e['ms']}" for e in meta.get("events", []))
        rows.append(
            dict(
                take=stem,
                engine=meta.get("engine"),
                trigger=meta.get("trigger"),
                screen=meta.get("screenOn"),
                idle_s=meta.get("sinceLastListenSeconds"),
                secs=round(meta.get("seconds", 0), 1),
                raw_floor=round(rf, 1),
                raw_speech=round(rs, 1),
                raw_snr=round(rs - rf, 1),
                raw_peak=round(rp, 1),
                heard_floor=round(hf, 1),
                heard_speech=round(hs, 1),
                heard_peak=round(hp, 1),
                limited_pct=round(hl, 2),
                gain=f"{meta.get('gainDbAtStart', 0):.1f}->{meta.get('gainDbAtEnd', 0):.1f}",
                events=ends,
                transcript=meta.get("transcript"),
            )
        )
    for r in rows:
        print(json.dumps(r, ensure_ascii=False))


if __name__ == "__main__":
    main(sys.argv[1])
