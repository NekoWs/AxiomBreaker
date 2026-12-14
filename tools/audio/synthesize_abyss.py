"""Render the three Abyss cues from scratch with Python, NumPy, SciPy, and FFmpeg.

Run python tools/audio/synthesize_abyss.py from any working directory.
The argument-free render writes the game's OGGs and scratch WAVs under build/abyss-audio.
"""

from pathlib import Path
import re
import subprocess

import numpy as np
from scipy.io import wavfile
from scipy.signal import butter, sosfilt


RATE = 48000
TICK = 1 / 20
ROOT = Path(__file__).resolve().parents[2]
SOUNDS = ROOT / "src/main/resources/assets/axiombreaker/sounds"
BUILD = ROOT / "build/abyss-audio"


def clock(seconds):
    return np.arange(round(seconds * RATE)) / RATE


def ramp(time, start, end):
    phase = np.clip((time - start) / (end - start), 0, 1)
    return 0.5 - 0.5 * np.cos(np.pi * phase)


def band(samples, low, high):
    return sosfilt(butter(2, [low, high], fs=RATE, btype="bandpass", output="sos"), samples)


def grain(rng, time, low, high):
    samples = band(rng.standard_normal(len(time)), low, high)
    return samples / np.sqrt(np.mean(samples**2))


def oscillator(hz):
    return np.sin(2 * np.pi * np.cumsum(hz) / RATE)


def place(track, samples, at):
    start = round(at * RATE)
    count = min(len(track) - start, len(samples))
    track[start:start + count] += samples[:count]


def water_reflections(dry, scale):
    reflected = np.zeros_like(dry)
    for delay, gain, low, high in (
        (0.037, 0.24, 133, 860),
        (0.071, -0.18, 180, 1080),
        (0.127, 0.17, 97, 680),
        (0.199, 0.14, 83, 520),
        (0.307, -0.12, 74, 460),
        (0.433, 0.10, 62, 380),
        (0.587, 0.08, 56, 340),
        (0.761, -0.06, 52, 300),
        (0.953, 0.04, 47, 260),
        (1.211, 0.025, 42, 235),
    ):
        place(reflected, gain * band(dry, low, high), delay)
    return dry + scale * reflected


def floor_tone(time, pitch, drift=0.9):
    note = pitch + drift * np.sin(2 * np.pi * 1.75 * time)
    return oscillator(note) + 0.23 * oscillator(2 * note) + 0.09 * oscillator(3 * note)


# A descending minor second followed by a tritone recurs at the moments
# when the sky changes scale. Its second and third partials carry on headphones.
G, F_SHARP, C = 97.999, 92.499, 65.406


def iron_tide(rng, time, pitch, tension):
    opening = ramp(time, 0, 0.12)
    breath = 0.72 + 0.28 * np.sin(2 * np.pi * (4.8 * time + 0.7 * time**2))
    low = 0.50 * floor_tone(time, pitch / 2)
    ribs = 0.31 * floor_tone(time, pitch, drift=2.2)
    ribs += 0.19 * floor_tone(time, pitch * 1.501, drift=1.4) * tension
    current = 0.47 * grain(rng, time, 96, 304) + 0.27 * grain(rng, time, 312, 718)
    return (low + ribs + breath * current) * opening


def rupture(rng, duration, pitch, weight, tail):
    local = clock(duration)
    drop = np.exp(-local / 0.070)
    sub = 0.74 * oscillator(pitch / 2 + 79 * drop)
    pressure = 0.42 * oscillator(pitch + 96 * drop)
    pressure += 0.17 * oscillator(2 * pitch + 128 * drop)
    debris = 0.46 * grain(rng, local, 112, 568) * np.exp(-local / 0.105)
    wet_snap = 0.20 * grain(rng, local, 680, 1420) * np.exp(-local / 0.041)
    body = (sub + pressure) * np.exp(-local / tail) + debris + wet_snap
    return weight * body * ramp(local, 0, 0.014) * (1 - ramp(local, duration * 0.72, duration))


def whispers(rng):
    time = clock(88 * TICK)
    cover = ramp(time, 0, 0.11)
    looming = iron_tide(rng, time, G, 0.50)
    black_water = 0.59 * grain(rng, time, 145, 550) + 0.27 * grain(rng, time, 575, 1100)
    black_water *= cover * (0.55 + 0.45 * np.cos(6.3 * time)) * np.exp(-time / 0.77)
    track = 0.64 * looming + black_water
    place(track, rupture(rng, 0.60, G, 0.63, 0.23), 0)

    uplift = ramp(time, 6 * TICK, 29 * TICK) * (1 - ramp(time, 45 * TICK, 60 * TICK))
    roots = 0.49 * grain(rng, time, 106, 440) + 0.24 * grain(rng, time, 405, 940)
    track += uplift * roots * (0.70 + 0.30 * np.sin(14 * time + 5 * time**2))

    bulk = ramp(time, 26 * TICK, 67 * TICK)
    waterline = ramp(time, 8 * TICK, 28 * TICK) * (1 - ramp(time, 64 * TICK, 78 * TICK))
    current = 0.19 * grain(rng, time, 330, 840) * (0.65 + 0.35 * np.sin(18 * time + 8 * time**2))
    track += current * waterline
    track += 0.091 * waterline * oscillator(G + (F_SHARP - G) * ramp(time, 38 * TICK, 61 * TICK))
    track += 0.32 * bulk * iron_tide(rng, time, F_SHARP, 0.78)
    track += 0.29 * bulk * floor_tone(time, C)
    for index, tick in enumerate((26, 34, 37, 44, 49, 52, 56, 60, 64, 67)):
        local = clock(0.24)
        pitch = 2 * (G, F_SHARP, C)[index % 3]
        wet_lid = 0.33 * oscillator(pitch * (1 + 0.31 * np.exp(-local / 0.058)))
        wet_lid += 0.43 * grain(rng, local, 375, 997)
        wet_lid *= ramp(local, 0, 0.018) * np.exp(-local / 0.081)
        place(track, (0.26 + 0.019 * index) * wet_lid, tick * TICK)

    lock_at = 78 * TICK
    track *= 1 - 0.85 * ramp(time, lock_at - 0.047, lock_at)
    place(track, rupture(rng, 0.23, C, 0.98, 0.098), lock_at)
    return water_reflections(track, 0.79) * (1 - ramp(time, 86.7 * TICK, 88 * TICK))


def mud_pull(rng, time, start, stop, origin):
    enter = (start - origin) * TICK
    exit_at = (stop - origin) * TICK
    motion = time + origin * TICK
    pressure = floor_tone(motion, C, drift=2.2)
    pressure += 0.37 * floor_tone(motion, F_SHARP * 0.5, drift=1.1)
    slap = 0.45 * grain(rng, time, 115, 447) + 0.19 * grain(rng, time, 450, 795)
    drag = 0.41 + 0.59 * (0.5 + 0.5 * np.sin(12 * motion + 1.3 * motion**2))**2
    body = 0.34 * pressure + drag * slap
    depth = ramp(time, enter, enter + 0.36) * (1 - ramp(time, exit_at - 0.14, exit_at))
    return body * depth


def approach(rng):
    time = clock((244 - 100) * TICK)
    iris = ramp(time, 0, (150 - 100) * TICK)
    sea = 0.39 * grain(rng, time, 112, 350) + 0.24 * grain(rng, time, 365, 780)
    sea *= ramp(time, 0, 0.21) * (0.72 + 0.28 * np.sin(13 * time + 2 * time**2))
    track = 0.51 * iron_tide(rng, time, G, iris) + 0.65 * sea
    track += 0.35 * iris * floor_tone(time, F_SHARP, drift=0.40)

    # Wet tissue rises, peels inward, and then tightens around the target.
    for tick, pitch, gain in (
        (160, C, 0.79), (170, F_SHARP, 0.51), (191, C, 0.76),
        (201, G, 0.52), (208, F_SHARP, 0.62), (216, C, 0.71),
    ):
        local = clock(0.77)
        friction = 0.66 * grain(rng, local, 156, 567) + 0.20 * grain(rng, local, 620, 1020)
        friction *= 0.64 + 0.36 * np.sin(37 * local + 19 * local**2)
        flex = oscillator(pitch * (0.67 + 0.62 * ramp(local, 0.04, 0.45)))
        grip = ramp(local, 0, 0.083) * (1 - ramp(local, 0.31, 0.77))
        place(track, gain * (friction + 0.46 * flex) * grip, (tick - 100) * TICK)

    local = clock(0.83)
    squeeze = ramp(local, 0, 0.088) * (1 - ramp(local, 0.16, 0.83))
    density = 0.51 * oscillator(F_SHARP * (1.31 - 0.45 * ramp(local, 0, 0.31)))
    density += 0.61 * grain(rng, local, 98, 470) + 0.25 * floor_tone(local, F_SHARP * 0.5)
    place(track, 0.91 * squeeze * density, (181 - 100) * TICK)

    rub = 0.89 * mud_pull(rng, time, 214, 229, 100)
    rub += 1.18 * mud_pull(rng, time, 233, 250, 100)
    sinking = ramp(time, (214 - 100) * TICK, (242 - 100) * TICK)
    track = water_reflections(track, 0.75) * (1 - 0.83 * sinking)
    track += 1.07 * rub
    return track * (1 - ramp(time, (244 - 100) * TICK - 0.021, (244 - 100) * TICK))


def rend(rng):
    time = clock((380 - 244) * TICK)
    track = mud_pull(rng, time, 233, 250, 244) * ramp(time, 0, 0.018)

    local = clock(0.68)
    extraction = 0.41 * grain(rng, local, 315, 1170)
    extraction += 0.32 * oscillator(F_SHARP * (0.95 + 2.55 * ramp(local, 0.03, 0.22)))
    extraction *= ramp(local, 0, 0.033) * np.exp(-local / 0.15)
    pulse = 0.36 * floor_tone(local, C, drift=0.35) * ramp(local, 0, 0.066) * np.exp(-local / 0.16)
    place(track, 1.10 * (extraction + pulse), (254 - 244) * TICK)

    press = (278 - 244) * TICK
    opening = (320 - 244) * TICK
    cutoff = (334 - 244) * TICK

    local = clock(0.87)
    press_down = 0.56 * grain(rng, local, 98, 424) + 0.22 * floor_tone(local, C / 2)
    press_down += 0.56 * oscillator(C * (1.29 - 0.38 * ramp(local, 0, 0.41)))
    press_down *= ramp(local, 0, 0.094) * (1 - ramp(local, 0.22, 0.87))
    place(track, 1.03 * press_down, press)

    for index, tick in enumerate((266, 273, 285, 293, 300, 306, 311, 315, 318, 321, 324, 327, 330, 332)):
        local = clock(0.24)
        tension = index / 13
        grain_height = 790 + 380 * tension
        flutter = 0.43 * grain(rng, local, 365, grain_height)
        flutter += 0.28 * oscillator((2 * F_SHARP + 83 * tension) * (1 - 0.17 * ramp(local, 0, 0.15)))
        flutter *= ramp(local, 0, 0.019) * np.exp(-local / (0.081 - 0.034 * tension))
        place(track, (0.34 + 0.30 * tension) * flutter, (tick - 244) * TICK)

    gaze = ramp(time, opening - 0.38, cutoff - 0.048)
    iris = ramp(time, opening, cutoff - 0.044)
    rigid = 0.55 * floor_tone(time, C * 0.5, drift=0.07)
    rigid += 0.64 * floor_tone(time, F_SHARP, drift=0.16)
    rigid += 0.22 * floor_tone(time, G, drift=0.09)
    rigid += 0.21 * iris * floor_tone(time, 2 * C, drift=0.09)
    track += gaze * rigid

    for tick, gain in ((313, 0.17), (320, 0.24), (326, 0.28), (331, 0.27)):
        local = clock(0.17)
        heart = floor_tone(local, C * 0.78, drift=0.2)
        heart *= ramp(local, 0, 0.028) * np.exp(-local / 0.043)
        place(track, gain * heart, (tick - 244) * TICK)

    direct = track * (1 - ramp(time, cutoff - 0.010, cutoff))
    out = water_reflections(direct, 0.49)
    local = clock(0.44)
    fracture = 0.48 * grain(rng, local, 625, 1380)
    fracture += 0.27 * oscillator(271 - 96 * ramp(local, 0.025, 0.24))
    fracture *= ramp(local, 0, 0.014) * np.exp(-local / 0.093)
    place(out, 0.48 * fracture, cutoff)

    recover = (340 - 244) * TICK
    air = 0.054 * grain(rng, time, 330, 950) + 0.029 * grain(rng, time, 880, 1510)
    out += air * ramp(time, recover, recover + 0.7)

    local = clock(0.41)
    drop = 0.11 * oscillator(310 - 149 * ramp(local, 0.009, 0.084))
    drop += 0.07 * grain(rng, local, 680, 1330)
    drop *= ramp(local, 0, 0.016) * np.exp(-local / 0.083)
    place(out, drop, (365 - 244) * TICK)
    return out * (1 - ramp(time, (372 - 244) * TICK, (380 - 244) * TICK))


def ffmpeg(*arguments):
    return subprocess.run(
        ["ffmpeg", "-hide_banner", "-nostats", "-y", *arguments],
        check=True,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
    )


def measure(path):
    report = ffmpeg("-i", str(path), "-af", "ebur128=peak=true", "-f", "null", "-").stderr
    summary = report.rsplit("Summary:", 1)[-1]
    loudness = float(re.search(r"I:\s+(-?[\d.]+) LUFS", summary)[1])
    peak = float(re.search(r"Peak:\s+(-?[\d.]+) dBFS", summary)[1])
    return loudness, peak


def render(name, samples, target):
    scratch = BUILD / f"{name}.wav"
    destination = SOUNDS / f"{name}.ogg"
    wavfile.write(scratch, RATE, samples.astype(np.float32))
    loudness, _ = measure(scratch)
    gain = 10 ** ((target - loudness) / 20)

    # Softly round isolated transients before encoding, then inspect the decoded file.
    ceiling = 10 ** (-6.5 / 20)
    mastered = ceiling * np.tanh(samples * gain / ceiling)
    wavfile.write(scratch, RATE, mastered.astype(np.float32))
    ffmpeg(
        "-i", str(scratch), "-map_metadata", "-1", "-fflags", "+bitexact",
        "-c:a", "libvorbis", "-q:a", "8", str(destination),
    )
    loudness, peak = measure(destination)
    print(f"{name}: {len(samples) / RATE:.3f} s, {loudness:.1f} LUFS, {peak:.1f} dBTP")


def main():
    BUILD.mkdir(parents=True, exist_ok=True)
    for name, synth, seed, target in (
        ("abyss_whispers", whispers, 63198, -23.0),
        ("abyss_approach", approach, 71891, -23.15),
        ("abyss_rend", rend, 92801, -23.2),
    ):
        render(name, synth(np.random.default_rng(seed)), target)


if __name__ == "__main__":
    main()
