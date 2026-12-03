import argparse
import struct
from pathlib import Path

import numpy as np
import onnxruntime as ort

from noise_probe_java import samples as noise_probe
from qbe_eval import embeddings, load, segments

NOISE_MARGIN = 0.05
MIN_THRESHOLD = 0.08
REFRACTORY_HOPS = 19
VOTE_HOPS = 4
HOP = 1280
EMBED_LAG = 9
LEVEL_HOPS = 20
VAD_MODEL = Path("app/src/main/assets/vad/silero_vad.onnx")


def load_templates(path):
    data = Path(path).read_bytes()
    count, pos = struct.unpack_from(">i", data)[0], 4
    out = []
    for _ in range(count):
        n = struct.unpack_from(">i", data, pos)[0]
        pos += 4
        out.append(np.array(struct.unpack_from(f">{n * 96}f", data, pos), dtype=np.float32).reshape(n, 96))
        pos += n * 96 * 4
    return [t for t in out if len(t) >= 3]


def dtw(template, stream):
    cost = 1 - template @ stream.T
    n, m = cost.shape
    acc = cost[0].copy()
    start = np.arange(m)
    for i in range(1, n):
        cands = np.full((3, m), np.inf)
        starts = np.zeros((3, m), dtype=int)
        cands[0], starts[0] = acc, start
        cands[1, 1:], starts[1, 1:] = acc[:-1], start[:-1]
        cands[2, 2:], starts[2, 2:] = acc[:-2], start[:-2]
        k = np.argmin(cands, axis=0)
        acc = cost[i] + cands[k, np.arange(m)]
        start = starts[k, np.arange(m)]
    return acc / n, np.arange(m) - start + 1


def best(template, stream, span):
    score, length = dtw(template, stream)
    return np.where(length >= np.ceil(len(template) * span), score, np.inf).min()


def limits(templates, noise, speech, span):
    out = []
    for t in templates:
        limit = best(t, noise, span) - NOISE_MARGIN
        for s in speech:
            limit = min(limit, best(t, s, span))
        out.append(limit)
    return np.array(out)


def hop_levels(x):
    hops = len(x) // HOP
    rms = np.sqrt(np.mean((x[:hops * HOP].reshape(hops, HOP) / 32768) ** 2, axis=1))
    return 20 * np.log10(rms + 1e-9), rms


def gate_loud(x, margin):
    level, rms = hop_levels(x)
    floor, out = np.nan, []
    for lv, r in zip(level, rms):
        loud = r >= 0.0012 or (not np.isnan(floor) and lv >= max(floor, -80) + margin)
        floor = lv if np.isnan(floor) or lv < floor else floor + 2 * HOP / 16000
        out.append(loud)
    return np.array(out), level


class Silero:
    def __init__(self):
        self.s = ort.InferenceSession(str(VAD_MODEL))

    def probs(self, x):
        x = x / 32768
        state = np.zeros((2, 1, 128), dtype=np.float32)
        ctx = np.zeros(64, dtype=np.float32)
        out = []
        for i in range(0, len(x) - 512 + 1, 512):
            w = x[i:i + 512].astype(np.float32)
            p, state = self.s.run(None, {"input": np.concatenate([ctx, w])[None], "state": state, "sr": np.array(16000, dtype=np.int64)})
            ctx = w[-64:]
            out.append(float(p.squeeze()))
        return np.array(out)


def run(clip, lims, threshold, rule, args, vad):
    scores, spans, sizes, x, loud, level, vprobs = clip
    eligible = int(np.sum(lims >= MIN_THRESHOLD))
    if rule["quorum"] == "app":
        need = min(2, max(1, int(np.sum(lims >= threshold))))
    else:
        need = min(2, len(lims))
    span_ok = spans >= np.ceil(sizes[:, None] * rule["span"]) if rule["span"] else np.ones_like(scores, dtype=bool)
    hit = (scores < np.minimum(threshold, lims)[:, None]) & span_ok
    last = np.full(len(lims), -10 ** 9)
    out, last_wake = [], -10 ** 9
    for i in range(scores.shape[1]):
        last[hit[:, i]] = i
        votes = int(np.sum(i - last < VOTE_HOPS))
        if votes == 0 or votes < need or i - last_wake <= REFRACTORY_HOPS:
            continue
        j = min(i + EMBED_LAG, len(level) - 1)
        if level[max(0, j - LEVEL_HOPS + 1):j + 1].max() < args.min_dbfs:
            continue
        if rule["sustain"] and loud[max(0, j - args.sustain_window + 1):j + 1].sum() < args.sustain_hops:
            continue
        if rule["vad"]:
            end = (j + 1) * HOP // 512
            first = max(0, end - int(args.vad_seconds * 16000 / 512))
            if np.sum(vprobs[first:end] >= 0.5) < args.vad_windows:
                continue
        out.append(((i + EMBED_LAG + 1) * HOP / 16000, votes))
        last_wake = i
    return out, need, eligible


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--templates", required=True)
    p.add_argument("--speech", nargs="*", default=[])
    p.add_argument("--false", nargs="*", default=[])
    p.add_argument("--pos", nargs="*", default=[])
    p.add_argument("--neg", nargs="*", default=[])
    p.add_argument("--thresholds", default="0.14,0.17,0.20")
    p.add_argument("--min-dbfs", type=float, default=-1e9)
    p.add_argument("--sustain-window", type=int, default=12)
    p.add_argument("--sustain-hops", type=int, default=3)
    p.add_argument("--vad-seconds", type=float, default=1.5)
    p.add_argument("--vad-windows", type=int, default=4)
    p.add_argument("--span", type=float, default=0)
    a = p.parse_args()

    templates = load_templates(a.templates)
    sizes = np.array([len(t) for t in templates])
    noise = embeddings(noise_probe())
    speech = [embeddings(load(f)) for f in a.speech]
    false = [embeddings(load(f)) for f in a.false]
    vad = Silero()

    def prep(f):
        x = load(f)
        e = embeddings(x)
        res = [dtw(t, e) for t in templates]
        loud, level = gate_loud(x, 9)
        return np.stack([r[0] for r in res]), np.stack([r[1] for r in res]), sizes, x, loud, level, vad.probs(x)

    pos = [(Path(f).stem, prep(f), segments(load(f))) for f in a.pos]
    neg = [(Path(f).stem, prep(f)) for f in a.neg]
    minutes = sum(len(c[3]) for _, c in neg) / 16000 / 60
    print(f"templates {len(templates)}, negatives {minutes:.1f} min, false marks {len(false)}")
    base = dict(quorum="app", span=a.span, sustain=False, vad=False)
    rules = {
        "app": base,
        "+quorum": {**base, "quorum": "fixed"},
        "+sustain": {**base, "quorum": "fixed", "sustain": True},
        "+vad": {**base, "quorum": "fixed", "sustain": True, "vad": True},
        "only sustain": {**base, "sustain": True},
        "only vad": {**base, "vad": True},
    }
    for marks in sorted({0, len(false)}):
        lims = limits(templates, noise, speech + false[:marks], a.span)
        print(f"\nmarks {marks}: limits {' '.join(f'{v:.3f}' for v in lims)}")
        for threshold in [float(v) for v in a.thresholds.split(",")]:
            for name, rule in rules.items():
                tp = total = 0
                for _, clip, truth in pos:
                    hits, need, _ = run(clip, lims, threshold, rule, a, vad)
                    tp += sum(any(s - 0.3 <= h <= e + 1.6 for h, _ in hits) for s, e in truth)
                    total += len(truth)
                fa = [(n, run(c, lims, threshold, rule, a, vad)) for n, c in neg]
                need = fa[0][1][1] if fa else 0
                fas = sum(len(r[0]) for _, r in fa)
                print(f"  thr {threshold:.2f} {name:13s} need {need}: recall {tp}/{total} | FA {fas}")


main()
