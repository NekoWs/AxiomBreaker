"""Shared 48 kHz stem, spatial monitor and Vorbis export utilities."""

from functools import cache
from pathlib import Path
import subprocess

import numpy as np
from scipy.io import wavfile
from scipy.signal import butter, resample_poly, sosfilt


RATE = 48000
ROOT = Path(__file__).resolve().parents[2]
TAKES = Path(__file__).with_name("stable-audio")
SOUNDS = ROOT / "src/main/resources/assets/axiombreaker/sounds"


def frames(seconds):
    return round(RATE * seconds)


def decode(path):
    raw = subprocess.check_output([
        "ffmpeg", "-nostdin", "-loglevel", "error", "-i", str(path),
        "-ac", "1", "-ar", str(RATE), "-f", "f32le", "-",
    ])
    return np.frombuffer(raw, dtype="<f4").astype(float)


@cache
def source(name):
    return decode(TAKES / (name + ".flac"))


def band(x, low, high):
    return sosfilt(butter(2, [low, high], "bandpass", fs=RATE, output="sos"), x)


def fade(x, attack, release):
    for end, seconds in ((x, attack), (x[::-1], release)):
        n = min(len(x), frames(seconds))
        end[:n] *= np.sin(np.linspace(0, np.pi / 2, n)) ** 2


def layer(bus, name, at, db, *, trim=0, speed=1, length=None, fade_in=.004, fade_out=.08,
          low=32, high=16000):
    """Trim before varispeed. Negative speed reverses the excerpt. Times are in seconds."""
    take = source(name)[frames(trim):]
    start = frames(at)
    size = min(len(bus) - start, frames(length) if length is not None else len(bus))
    take = take[:round(size * abs(speed))]
    if speed < 0:
        take = take[::-1]
    x = resample_poly(take, 1000, round(abs(speed) * 1000))[:size]
    x = band(x, low, high)
    fade(x, fade_in, fade_out)
    # Level by the loudest 50 ms, so a single ice click cannot bury the whole layer.
    power = np.cumsum(np.r_[0., x * x])
    window = min(len(x), frames(.05))
    rms = np.sqrt(np.max(power[window:] - power[:-window]) / window)
    if not np.isfinite(rms) or rms < 1e-7:
        raise ValueError(f"Empty or invalid audio in {name} at {trim}s")
    bus[start:start + len(x)] += x * (10 ** (db / 20) / rms)


def impact_bass(direct, at, duration, start_hz, end_hz, level):
    """A falling resonance under the transient, with a quieter second harmonic."""
    t = np.arange(frames(duration)) / RATE
    # Integrate an exponential pitch drop so the tail settles at end_hz.
    decay = duration * .105
    phase = 2 * np.pi * (end_hz * t + (start_hz - end_hz) * decay * (1 - np.exp(-t / decay)))
    pulse = (np.sin(phase) + .22 * np.sin(2 * phase)) * np.exp(-3.4 * t / duration)
    fade(pulse, .012, duration * .31)
    direct[frames(at):frames(at) + len(pulse)] += level * pulse


def encode(name, mix):
    path = SOUNDS / (name + ".ogg")
    subprocess.run([
        "ffmpeg", "-nostdin", "-loglevel", "error", "-y",
        "-f", "f32le", "-ar", str(RATE), "-ac", "1", "-i", "-",
        "-c:a", "libvorbis", "-q:a", "8", "-fflags", "+bitexact", str(path),
    ], input=mix.astype("<f4").tobytes(), check=True)
    decoded = decode(path)
    if abs(len(decoded) - len(mix)) > 256 or not np.any(decoded):
        raise ValueError(f"Unexpected Vorbis output for {path.name}")
    return decoded


def publish(preview, name, tick, direct, returns):
    """Sum the actual decodes as heard facing the centre. OpenAL pans these in game."""
    start = frames(tick / 20)
    direct = encode(name, direct)
    preview[start:start + len(direct)] += direct[:, None]
    for side, suffix in enumerate(("left", "right")):
        wet = encode(f"vault/{name}_{suffix}", returns[side])
        preview[start:start + len(wet), side] += 1.24 * wet
        preview[start:start + len(wet), 1 - side] += .10 * wet


def monitor(path, preview, *, hush=None, strikes=()):
    if np.array_equal(preview[:, 0], preview[:, 1]):
        raise ValueError(f"Missing stereo separation for {path.stem}")
    if hush:
        quiet = preview[frames(hush[0] + .02):frames(hush[1] - .01)]
        if np.max(np.abs(quiet)) > .001:
            raise ValueError(f"Reflections extend into the hush in {path.stem}")
    # Check the short-term energy, not individual spikes in a brittle attack.
    levels = []
    for tick in strikes:
        offset = frames(tick / 20)
        hit = preview[offset:offset + frames(.15)]
        levels.append(10 * np.log10(np.mean(hit ** 2)))
    peak = np.max(np.abs(resample_poly(preview, 4, 1, axis=0)))
    print(f"{path.stem}: {len(preview) / RATE:.2f} s, {20 * np.log10(peak):.1f} dBTP, "
          f"150 ms hits {[round(float(db), 1) for db in levels]} dBFS")
    if not np.isfinite(peak) or peak >= 10 ** (-1 / 20):
        raise ValueError(f"Invalid peak for {path.stem}: {peak}")
    if any(b <= a for a, b in zip(levels, levels[1:])):
        raise ValueError(f"Impacts must build in strength in {path.stem}")
    path.parent.mkdir(parents=True, exist_ok=True)
    wavfile.write(path, RATE, np.rint(preview * 32767).astype("<i2"))
