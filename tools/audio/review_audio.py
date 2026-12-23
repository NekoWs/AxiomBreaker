"""Render spectrogram PNGs and acoustic metrics JSON for audio review (no matplotlib)."""

import argparse
import json
from pathlib import Path
import subprocess

import numpy as np
from PIL import Image, ImageDraw
from scipy.signal import resample_poly, stft


RATE = 48000


def decode(path: Path) -> np.ndarray:
    raw = subprocess.check_output([
        "ffmpeg", "-nostdin", "-loglevel", "error", "-i", str(path),
        "-ac", "1", "-ar", str(RATE), "-f", "f32le", "-",
    ])
    return np.frombuffer(raw, dtype="<f4").astype(np.float64)


def magma_color(v: np.ndarray) -> np.ndarray:
    # Compact perceptual heatmap LUT (dark purple -> crimson -> amber -> cream white).
    stops = np.array([
        [0.00, 10, 8, 22],
        [0.25, 62, 18, 96],
        [0.50, 152, 42, 82],
        [0.75, 232, 118, 42],
        [1.00, 252, 244, 198],
    ])
    t = np.clip(v, 0.0, 1.0)
    out = np.zeros(t.shape + (3,), dtype=np.uint8)
    for c in range(3):
        out[..., c] = np.interp(t, stops[:, 0], stops[:, c + 1]).astype(np.uint8)
    return out


def analyze(path: Path, samples: np.ndarray) -> dict:
    eps = 1e-12
    duration = len(samples) / RATE
    peak_lin = float(np.max(np.abs(resample_poly(samples, 4, 1)))) if len(samples) else 0.0
    true_peak_dbtp = float(20 * np.log10(max(peak_lin, eps)))
    rms_lin = float(np.sqrt(np.mean(samples ** 2))) if len(samples) else 0.0
    rms_dbfs = float(20 * np.log10(max(rms_lin, eps)))
    crest_db = true_peak_dbtp - rms_dbfs
    raw_peak = float(np.max(np.abs(samples))) if len(samples) else 0.0
    thresh = raw_peak * (10 ** (-30 / 20))
    idx = np.flatnonzero(np.abs(samples) >= thresh)
    onset_ms = float(idx[0] * 1000.0 / RATE) if len(idx) else duration * 1000.0
    tail_n = min(len(samples), int(0.05 * RATE))
    tail_rms = float(np.sqrt(np.mean(samples[-tail_n:] ** 2))) if tail_n else 0.0
    tail_dbfs = float(20 * np.log10(max(tail_rms, eps)))
    dc = float(np.mean(samples)) if len(samples) else 0.0
    clipped = int(np.sum(np.abs(samples) >= 0.9999))

    mag = np.abs(np.fft.rfft(samples)) ** 2
    freqs = np.fft.rfftfreq(len(samples), 1.0 / RATE)
    total_e = float(np.sum(mag)) + eps
    centroid = float(np.sum(freqs * mag) / total_e)

    def share(lo, hi):
        mask = (freqs >= lo) & (freqs < hi)
        return round(float(np.sum(mag[mask]) / total_e), 4)

    metrics = {
        "file": str(path),
        "name": path.name,
        "duration_s": round(duration, 4),
        "true_peak_dbtp": round(true_peak_dbtp, 2),
        "rms_dbfs": round(rms_dbfs, 2),
        "crest_db": round(crest_db, 2),
        "onset_ms": round(onset_ms, 2),
        "tail_50ms_dbfs": round(tail_dbfs, 2),
        "dc_offset": round(dc, 6),
        "clipped_samples": clipped,
        "spectral_centroid_hz": round(centroid, 1),
        "bands": {
            "sub_lt60": share(0, 60),
            "low_60_250": share(60, 250),
            "mid_250_2k": share(250, 2000),
            "high_2k_8k": share(2000, 8000),
            "air_gt8k": share(8000, 24001),
        },
    }
    if "charge" in path.stem.lower() and len(samples) > 10:
        seam = float(abs(samples[0] - samples[-1]))
        p99 = float(np.percentile(np.abs(np.diff(samples)), 99)) + eps
        metrics["loop_seam_jump"] = round(seam, 6)
        metrics["loop_p99_step"] = round(p99, 6)
        metrics["loop_seam_ratio"] = round(seam / p99, 3)
    return metrics


def render_png(path: Path, samples: np.ndarray, metrics: dict, out_png: Path):
    w, spec_h, wave_h, pad_l, pad_t, pad_b = 960, 320, 96, 62, 28, 12
    total_w = w + pad_l + 16
    total_h = spec_h + wave_h + pad_t + pad_b

    nperseg = min(2048, max(256, len(samples) // 4))
    noverlap = int(nperseg * 0.75)
    f, t, z = stft(samples, fs=RATE, nperseg=nperseg, noverlap=noverlap, boundary="zeros")
    db = 20 * np.log10(np.maximum(np.abs(z), 1e-6))
    top_db = max(float(np.percentile(db, 99.5)), -40.0)
    norm = (db - (top_db - 78.0)) / 78.0

    # Resample spectrogram onto log-frequency rows (30 Hz..20 kHz).
    log_freqs = np.geomspace(30.0, 20000.0, spec_h)[::-1]
    row_idx = np.interp(log_freqs, f, np.arange(len(f)))
    row_lo = np.clip(np.floor(row_idx).astype(int), 0, len(f) - 1)
    row_hi = np.clip(row_lo + 1, 0, len(f) - 1)
    row_w = (row_idx - row_lo)[:, None]
    log_norm = norm[row_lo] * (1.0 - row_w) + norm[row_hi] * row_w

    col_idx = np.linspace(0, max(0, log_norm.shape[1] - 1), w)
    col_lo = np.floor(col_idx).astype(int)
    col_hi = np.clip(col_lo + 1, 0, max(0, log_norm.shape[1] - 1))
    col_w = (col_idx - col_lo)[None, :]
    img_arr = log_norm[:, col_lo] * (1.0 - col_w) + log_norm[:, col_hi] * col_w

    canvas = Image.new("RGB", (total_w, total_h), (14, 14, 18))
    spec_img = Image.fromarray(magma_color(img_arr), mode="RGB")
    canvas.paste(spec_img, (pad_l, pad_t))
    draw = ImageDraw.Draw(canvas)

    title = (f"{path.name}  |  {metrics['duration_s']:.2f}s  "
             f"TP {metrics['true_peak_dbtp']:.1f} dBTP  RMS {metrics['rms_dbfs']:.1f} dBFS  "
             f"onset {metrics['onset_ms']:.1f} ms  centroid {metrics['spectral_centroid_hz']:.0f} Hz")
    draw.text((pad_l, 8), title, fill=(235, 232, 225))

    for hz in (50, 100, 250, 500, 1000, 2000, 4000, 8000, 16000):
        frac = (np.log10(hz) - np.log10(30.0)) / (np.log10(20000.0) - np.log10(30.0))
        y = int(pad_t + (1.0 - frac) * (spec_h - 1))
        draw.line([(pad_l - 4, y), (pad_l, y)], fill=(180, 180, 190))
        label = f"{hz // 1000}k" if hz >= 1000 else str(hz)
        draw.text((6, y - 6), label, fill=(175, 175, 185))

    # Waveform envelope strip below spectrogram.
    wy0 = pad_t + spec_h + 6
    wy_mid = wy0 + wave_h // 2
    draw.rectangle([(pad_l, wy0), (pad_l + w, wy0 + wave_h - 6)], fill=(20, 20, 28), outline=(56, 56, 70))
    peak = max(float(np.max(np.abs(samples))), 1e-6)
    bins = np.array_split(samples, w)
    for x, chunk in enumerate(bins):
        if len(chunk) == 0:
            continue
        hi = float(np.max(chunk)) / peak
        lo = float(np.min(chunk)) / peak
        y1 = int(wy_mid - hi * (wave_h * 0.44))
        y2 = int(wy_mid - lo * (wave_h * 0.44))
        draw.line([(pad_l + x, y1), (pad_l + x, y2)], fill=(244, 196, 102))

    canvas.save(out_png)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("inputs", nargs="+", type=Path)
    parser.add_argument("--out-dir", required=True, type=Path)
    args = parser.parse_args()
    args.out_dir.mkdir(parents=True, exist_ok=True)
    summary = []
    for path in args.inputs:
        samples = decode(path)
        metrics = analyze(path, samples)
        render_png(path, samples, metrics, args.out_dir / (path.stem + ".png"))
        (args.out_dir / (path.stem + ".json")).write_text(json.dumps(metrics, indent=2), encoding="utf-8")
        summary.append(metrics)
        print(f"{path.name:28} {metrics['duration_s']:5.2f}s  TP {metrics['true_peak_dbtp']:6.2f}  "
              f"RMS {metrics['rms_dbfs']:6.2f}  onset {metrics['onset_ms']:6.1f} ms  "
              f"cent {metrics['spectral_centroid_hz']:6.0f} Hz")
    (args.out_dir / "summary.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")


if __name__ == "__main__":
    main()
