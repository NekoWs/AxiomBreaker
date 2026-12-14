"""Mix the two five-cue Tianlu performances from local Stable Audio 3 Medium takes."""

from functools import cache
from pathlib import Path
import subprocess

import numpy as np
from scipy.io import wavfile
from scipy.signal import butter, fftconvolve, resample_poly, sosfilt


RATE = 48000
ROOT = Path(__file__).resolve().parents[2]
TAKES = Path(__file__).with_name("stable-audio")
SOUNDS = ROOT / "src/main/resources/assets/axiombreaker/sounds"
BUILD = ROOT / "build/tianlu-audio"
# Verdict starts one sound at CUT. FOLD is a second transient inside that file.
CUES = {
    "edict": (0, 1.72),
    "horizon": (14, 2.59),
    "gaze": (54, 2.60),
    "sentence": (106, 2.10),
    "silence": (148, 2.16),
}
FOLD = (124 - CUES["sentence"][0]) / 20
HUSH = (143 - CUES["sentence"][0]) / 20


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


@cache
def hall():
    # One shared space for both spells. Keep the sub and the sharpest debris dry.
    t = np.arange(frames(1.6)) / RATE
    tail = np.random.default_rng(148).normal(size=len(t)) * np.exp(-4.6 * t)
    tail[:frames(.032)] = 0
    tail /= np.linalg.norm(tail)
    for delay, level in ((.043, .47), (.071, -.29), (.114, .26), (.167, .18)):
        tail[frames(delay)] += level
    return band(tail, 190, 6200)


def absolution(cues):
    seal, sky, wings, hits, end = cues.values()
    layer(seal, "bronze", 0, -22, trim=.065, speed=.75, fade_out=.61)
    layer(seal, "halo", .012, -31, speed=.56, fade_out=.62, high=8000)
    layer(seal, "drum", 0, -22, speed=1.33, high=470)
    layer(seal, "gale", .01, -33, trim=.82, speed=1.45, fade_in=.17, fade_out=.73)
    layer(sky, "eclipse", 0, -23, speed=1.19, fade_in=.26, fade_out=.87, high=850)
    layer(sky, "gale", .05, -31, trim=.29, speed=1.34, fade_in=.33, fade_out=.75, low=200)
    layer(sky, "bronze", .013, -28, trim=.056, speed=.565, fade_in=.048, fade_out=.90)
    layer(sky, "halo", .22, -37, trim=.02, speed=-.71, length=1.80, fade_out=.29)
    layer(sky, "gong", 0, -29, speed=.76, fade_in=.12, fade_out=1.23, high=1400)

    # Seraph opens the three pairs of wings 4.1 ticks apart.
    for i, speed in enumerate((1.07, .91, .75)):
        layer(wings, "wings", .205 * i, -24 + i, trim=.10, speed=speed,
              length=.51, fade_in=.045, fade_out=.24, low=98)
        layer(wings, "feather", .205 * i, -29 + i, trim=.29, speed=speed, low=145)
    layer(wings, "choir", 0, -20, fade_in=.54, fade_out=.48, low=114)
    layer(wings, "soprano", .24, -24, trim=.10, fade_in=.67, fade_out=.47, low=300)
    layer(wings, "eclipse", 0, -27, trim=.83, speed=.91, fade_in=.35, fade_out=.33)
    layer(wings, "vortex", .75, -23, trim=.50, speed=1.075, length=1.78, fade_out=.135)

    layer(hits, "cut", 0, -21, trim=.09, speed=.78, high=8500)
    layer(hits, "sweep", 0, -21, trim=.472, speed=.82, fade_in=.007)
    layer(hits, "pressure", 0, -23, speed=1.36, length=.54, fade_out=.3, high=540)
    layer(hits, "crack", 0, -26, speed=.52)
    layer(hits, "wings", .30, -28, speed=-1.27, length=.58, fade_in=.07, fade_out=.048)
    layer(hits, "fold", FOLD - .41, -16, trim=.022, speed=1.02, length=.96, fade_out=.39, high=1600)
    layer(hits, "drum", FOLD, -16, trim=.032, speed=1.06, length=.80, fade_out=.28)
    layer(hits, "thunder", FOLD, -21, trim=.145, speed=1.17, length=.54, fade_out=.29, low=155)
    layer(hits, "feather", FOLD - .25, -23, trim=.19, speed=1.35, low=120)
    layer(hits, "vortex", 1.24, -22, trim=1.33, speed=1.78, length=.61, fade_out=.04)

    layer(end, "drum", 0, -11, trim=.032, speed=1.04)
    layer(end, "pressure", 0, -19, speed=1.03, length=1.48, fade_out=1.22, high=700)
    layer(end, "shock", .008, -19, speed=1.01, length=1.48, fade_out=.94, high=2300)
    layer(end, "thunder", 0, -18, trim=.144, speed=.86, fade_out=.84)
    layer(end, "halo", .005, -26, speed=.48, fade_out=1.58)
    layer(end, "gale", 0, -27, trim=1.55, speed=1.02, fade_in=.042, fade_out=1.57)
    layer(end, "choir", .038, -26, trim=.59, speed=.75, fade_in=.12, fade_out=1.48)
    layer(end, "bronze", .86, -30, trim=.064, speed=1.50, fade_in=.013, fade_out=.57)


def ninefold(cues):
    seal, sky, cube, hits, end = cues.values()
    layer(seal, "prism", .01, -26, trim=.042, speed=.67, fade_out=.66)
    layer(seal, "shards", 0, -27, speed=.72)
    layer(seal, "harp", 0, -25, trim=.098, speed=1.18, fade_out=.84)
    layer(seal, "drum", 0, -21, speed=1.56, high=550)
    layer(seal, "feather", 0, -26, trim=.27, speed=.77, fade_in=.018, low=98)
    layer(sky, "vault", 0, -25, speed=1.126, fade_in=.34, fade_out=.8)
    layer(sky, "eclipse", 0, -22, speed=.92, fade_in=.42, fade_out=.73)
    layer(sky, "ice", .10, -35, speed=-.71, fade_in=.22, fade_out=.53)
    layer(sky, "gale", 0, -31, trim=.65, speed=1.21, fade_in=.38, fade_out=.71)

    layer(cube, "glints", .006, -32, speed=.66, high=7600, fade_out=.53)
    layer(cube, "bowed", 0, -26, trim=.60, speed=.96, fade_in=.46, fade_out=.42)
    # The facets spin faster as their two projected planes close up.
    for i in range(8):
        at = .04 + .41 * i - .016 * i * i
        layer(cube, "lattice", at, -39 + .55 * i, speed=.53 + .105 * i, trim=.27 * i,
              length=.48 - .03 * i, fade_in=.08, fade_out=.09, high=4500)
        layer(cube, "feather", at, -33 + .65 * i, speed=1.13 + .18 * i, trim=.24,
              length=.51 - .03 * i, fade_in=.07, fade_out=.09, high=2000)
    layer(cube, "harp", .13, -25, trim=.12, speed=-1.04, length=2.24, fade_out=.165)
    layer(cube, "eclipse", 0, -23, speed=-1.21, fade_in=.18, fade_out=.31)
    layer(cube, "vortex", .28, -21, trim=.31, speed=.904, length=2.25, fade_out=.14)
    layer(cube, "shards", 1.85, -27, speed=-1.14, length=.60, fade_out=.052)

    layer(hits, "cut", 0, -21, trim=.085, speed=1.21, high=9100)
    layer(hits, "shards", 0, -22, speed=.58, length=.89, fade_out=.22)
    layer(hits, "drum", 0, -17, trim=.024, speed=1.43, high=1200)
    layer(hits, "gong", 0, -25, speed=1.56, length=.84, fade_out=.54, high=1200)
    layer(hits, "prism", .16, -30, trim=.09, speed=-1.54, length=.73, fade_out=.05)
    layer(hits, "sweep", FOLD - .39, -20, trim=.054, speed=1.19)
    layer(hits, "crash", FOLD, -18, trim=.088, speed=1.14, fade_out=.38, high=8800)
    layer(hits, "drum", FOLD, -16, trim=.029, speed=1.19, fade_out=.33)
    for i, speed in enumerate((.436, .55, .655, .873, .98, .655, .55, .873, 1.31)):
        layer(hits, "ring", FOLD + i * .013, -35 - i * .5, trim=.126, speed=speed, fade_out=.48)
    layer(hits, "vortex", 1.23, -23, trim=.78, speed=1.86, length=.84, fade_out=.065)
    layer(hits, "bloom", 1.19, -28, trim=.08, speed=-1.37, length=.86, fade_out=.094)

    layer(end, "drum", 0, -13, trim=.03, speed=1.015)
    layer(end, "crack", 0, -22, speed=.51)
    layer(end, "crash", 0, -19, trim=.086, speed=.73, fade_out=1.22, high=10200)
    layer(end, "pressure", 0, -18, speed=1.22, fade_out=1.14, high=2100)
    layer(end, "flare", .038, -29, speed=.63, fade_out=1.51, high=7400)
    layer(end, "bloom", .065, -24, speed=.67, fade_out=1.15)
    layer(end, "glints", .74, -34, speed=1.115, fade_out=.69, high=7600)


def render(prefix, arrange, name, wet, drive):
    cues = {key: np.zeros(frames(length)) for key, (_, length) in CUES.items()}
    arrange(cues)
    preview = np.zeros(frames(9.6))
    for key, mix in cues.items():
        mix += wet * fftconvolve(mix, hall())[:len(mix)]
        mix = band(mix, 29, 17000)
        mix = .77 * np.tanh(drive * mix / .77)
        fade(mix, .001, .18 if key != "sentence" else .03)
        if key == "sentence" and arrange is absolution:
            # Gate the hall return too, leaving five ticks of silence before CLOSE.
            fade(mix[:frames(HUSH)], 0, .051)
            mix[frames(HUSH):] = 0
        path = SOUNDS / (prefix + key + ".ogg")
        subprocess.run([
            "ffmpeg", "-nostdin", "-loglevel", "error", "-y",
            "-f", "f32le", "-ar", str(RATE), "-ac", "1", "-i", "-",
            "-c:a", "libvorbis", "-q:a", "8", "-fflags", "+bitexact", str(path),
        ], input=mix.astype("<f4").tobytes(), check=True)
        # Preview the encoded assets with the same overlaps as in the game.
        start = frames(CUES[key][0] / 20)
        decoded = decode(path)
        if abs(len(decoded) - len(mix)) > 256 or not np.any(decoded):
            raise ValueError(f"Unexpected Vorbis output for {path.name}")
        preview[start:start + len(decoded)] += decoded
    peak = np.max(np.abs(preview))
    if not np.isfinite(peak) or peak >= 1:
        raise ValueError(f"Invalid peak for {name}: {peak}")
    print(f"{name}: {len(preview) / RATE:.2f} s, {20 * np.log10(peak):.1f} dBFS peak")
    wavfile.write(BUILD / (name + ".wav"), RATE, np.rint(preview * 32767).astype("<i2"))


if __name__ == "__main__":
    BUILD.mkdir(parents=True, exist_ok=True)
    render("", absolution, "Absolution", wet=.35, drive=1.08)
    render("glass_", ninefold, "NinefoldGlass", wet=.29, drive=1.15)
