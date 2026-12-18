import os
import subprocess
import sys
from pathlib import Path

import numpy as np
from scipy.signal import butter, sosfilt

sys.path.insert(0, str(Path(__file__).parent))
from qbe_eval import RATE, embeddings, load, scores, segments, template

rng = np.random.default_rng(7)


KIND = os.environ.get("NOISE", "rumble")
DENOISE = os.environ.get("DENOISE_BIN", "build/nscli/denoise")


def road_noise(n):
    white = rng.standard_normal(n)
    sos = butter(1, 500, "lowpass", fs=RATE, output="sos")
    return sosfilt(sos, white) + 0.2 * sosfilt(butter(2, [800, 3000], "bandpass", fs=RATE, output="sos"), rng.standard_normal(n))


def car_noise(n):
    if KIND == "road":
        return road_noise(n)
    white = rng.standard_normal(n + RATE)
    brown = np.cumsum(white)
    brown = sosfilt(butter(2, 20, "highpass", fs=RATE, output="sos"), brown)
    pink_sos = butter(1, 300, "lowpass", fs=RATE, output="sos")
    pink = sosfilt(pink_sos, rng.standard_normal(n + RATE))
    noise = brown / np.std(brown) + 0.15 * pink / np.std(pink)
    return noise[RATE:]


def mix(speech, snr_db):
    if snr_db is None:
        return speech
    noise = car_noise(len(speech))
    active = speech[np.abs(speech) > 0.1 * np.abs(speech).max()]
    gain = np.sqrt(np.mean(active ** 2)) / np.sqrt(np.mean(noise ** 2)) / 10 ** (snr_db / 20)
    return (speech + noise * gain).astype(np.float32)


def highpass(cutoff, order):
    if cutoff is None:
        return lambda x: np.asarray(x, dtype=np.float32)
    sos = butter(order, cutoff, "highpass", fs=RATE, output="sos")
    return lambda x: sosfilt(sos, x).astype(np.float32)


def denoised(f):
    def run(x):
        y = np.asarray(f(x), dtype=np.float32)
        lead = np.tile(y[: int(0.4 * RATE)], 5)
        pcm = np.clip(np.concatenate([lead, y]), -32768, 32767).astype(np.int16).tobytes()
        out = subprocess.run([DENOISE], input=pcm, capture_output=True, check=True).stdout
        z = np.frombuffer(out, dtype=np.int16).astype(np.float32)[len(lead):]
        return np.concatenate([z, np.zeros(len(y) - len(z), dtype=np.float32)])
    return run


def takes(paths):
    out = []
    for p in paths:
        x = load(p)
        for seg in segments(x):
            a = max(0, int((seg[0] - 0.5) * RATE))
            b = min(len(x), int((seg[1] + 0.5) * RATE))
            out.append((x, seg, x[a:b]))
    return out


def main():
    enroll = sorted(Path(sys.argv[1]).glob("enroll-*.wav"))
    hits = [p for p in sorted(Path(sys.argv[1]).glob("hits/*_wake_*.wav")) if "false" not in p.name][: int(sys.argv[2]) if len(sys.argv) > 2 else 30]
    all_takes = takes(enroll)
    print(f"{len(all_takes)} enrollment takes, {len(hits)} real wake hits")
    filters = [("hp120+ns", 120, 4, False, True), ("hp120+ns rawt", 120, 4, True, True)]
    snrs = [None, 10, 5, 0]
    hit_audio = [load(p) for p in hits]
    noise_only = car_noise(RATE * 60).astype(np.float32) * 300
    for name, cutoff, order, raw_templates, ns in filters:
        f = highpass(cutoff, order)
        if ns:
            f = denoised(f)
        ft = (lambda x: np.asarray(x, dtype=np.float32)) if raw_templates else f
        line = []
        for snr in snrs:
            best = []
            for i, (x, seg, clip) in enumerate(all_takes):
                temps = [template(ft(t[0]), t[1]) for j, t in enumerate(all_takes) if j != i]
                best.append(float(scores(temps, embeddings(f(mix(clip, snr)))).min()))
            temps = [template(ft(t[0]), t[1]) for t in all_takes]
            for h in hit_audio:
                best.append(float(scores(temps, embeddings(f(mix(h, snr)))).min()))
            best = np.array(best)
            line.append(f"snr {snr if snr is not None else 'clean'}: median {np.median(best):.3f}, <0.14 {np.mean(best < 0.14) * 100:.0f}%, <0.17 {np.mean(best < 0.17) * 100:.0f}%")
        temps = [template(ft(t[0]), t[1]) for t in all_takes]
        floor = float(scores(temps, embeddings(f(noise_only))).min())
        print(f"{name:8s} | " + " | ".join(line) + f" | car noise alone min {floor:.3f}")


if __name__ == "__main__":
    main()
