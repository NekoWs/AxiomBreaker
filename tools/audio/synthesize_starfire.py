"""Synthesize the five Starfire cues using Python, NumPy, SciPy and FFmpeg.

Run python tools/audio/synthesize_starfire.py from any directory. The OGGs
go to the game's asset directory and the full timeline goes to build/starfire-audio.
"""

from pathlib import Path
import re
import subprocess

import numpy as np
from scipy.io import wavfile
from scipy.signal import butter, sosfilt


RATE = 48000
TICKS_PER_SECOND = 20
ROOT = Path(__file__).resolve().parents[2]
SOUNDS = ROOT / "src/main/resources/assets/axiombreaker/sounds"
BUILD = ROOT / "build/starfire-audio"


def seconds(ticks):
    return ticks / TICKS_PER_SECOND


def clock(duration):
    return np.arange(round(RATE * duration)) / RATE


def rise(time, start, end):
    position = np.clip((time - start) / (end - start), 0, 1)
    return (1 - np.cos(np.pi * position)) / 2


def fade(time, start, end):
    return 1 - rise(time, start, end)


def sound_window(time, start, attack, release, end):
    return rise(time, start, attack) * fade(time, release, end)


def filtered(samples, low, high):
    return sosfilt(butter(2, (low, high), fs=RATE, btype="bandpass", output="sos"), samples)


def noise(rng, time, low, high):
    samples = filtered(rng.standard_normal(len(time)), low, high)
    return samples / np.sqrt(np.mean(samples**2))


def sine(hz):
    return np.sin(2 * np.pi * np.cumsum(hz) / RATE)


def place(track, samples, offset):
    start = round(offset * RATE)
    length = min(len(samples), len(track) - start)
    track[start:start + length] += samples[:length]


def reflections(dry, scale):
    wet = dry.copy()
    for delay, gain, low, high in (
        (0.031, -0.23, 100, 3600),
        (0.067, 0.29, 85, 2400),
        (0.113, 0.27, 70, 1600),
        (0.173, -0.20, 66, 1200),
        (0.257, 0.19, 57, 900),
        (0.367, 0.15, 53, 750),
        (0.511, -0.12, 48, 530),
        (0.701, 0.10, 45, 420),
        (0.913, 0.07, 42, 365),
        (1.179, -0.05, 39, 300),
    ):
        place(wet, scale * gain * filtered(dry, low, high), delay)
    return wet


def stone(rng, pitch, duration=0.29):
    time = clock(duration)
    gritty = noise(rng, time, 500, 3250) * np.exp(-time / 0.026)
    edge = noise(rng, time, 2100, 7100) * np.exp(-time / 0.009)
    modes = np.zeros_like(time)
    for ratio, gain, decay in ((1, 0.36, 0.065), (1.87, 0.29, 0.046), (3.19, 0.14, 0.025)):
        modes += gain * sine(pitch * ratio * (1 + 0.10 * np.exp(-time / 0.020))) * np.exp(-time / decay)
    return (0.42 * gritty + 0.21 * edge + modes) * rise(time, 0, 0.004) * fade(time, 0.75 * duration, duration)


def vortex(rng, time, phase_start=0.0):
    phase = time + phase_start
    opening = rise(phase, 0.34, 5.25)
    circulation = 2 * np.pi * (0.83 * phase + 0.11 * phase**2)
    rotation = np.sin(circulation)
    breath = 0.80 + 0.13 * rotation + 0.07 * np.sin(2.17 * circulation)
    turbulence = np.tanh(0.65 * noise(rng, time, 0.95, 3.6))
    core = 0.50 * noise(rng, time, 54, 186) + 0.19 * noise(rng, time, 180, 400)
    shear = 0.35 * noise(rng, time, 335, 1240) + 0.16 * noise(rng, time, 1380, 3710)
    throat = sine(81 + 53 * opening + 7.0 * rotation + 3.0 * turbulence)
    throat += 0.29 * sine(147 + 102 * opening + 13.0 * rotation + 5.0 * turbulence)
    return (0.75 + 0.25 * turbulence) * breath * (core + opening * shear + 0.16 * opening * throat)


def uplift(rng):
    time = clock(seconds(110))
    bed = vortex(rng, time) * rise(time, 0.12, 4.45)
    fracture = [
        (0, 131, 1.35), (2, 177, 0.55), (4, 110, 0.74), (7, 250, 0.39),
        (11, 161, 0.88), (15, 279, 0.37), (20, 209, 0.54), (28, 118, 0.68),
        (35, 193, 0.47), (47, 267, 0.26), (60, 147, 0.34), (80, 242, 0.23),
    ]
    stones = np.zeros_like(time)
    for tick, pitch, gain in fracture:
        place(stones, gain * stone(rng, pitch), seconds(tick))
    for at in rng.uniform(0.07, 3.25, 34):
        place(stones, rng.uniform(0.035, 0.14) * stone(rng, rng.uniform(250, 1350), 0.13), at)

    earth = noise(rng, time, 38, 118) * np.exp(-time / 0.43)
    earth += 0.47 * noise(rng, time, 131, 370) * np.exp(-time / 0.30)
    earth *= rise(time, 0, 0.026)
    return (reflections(stones + earth, 0.51) + 0.94 * bed) * fade(time, seconds(110) - 0.023, seconds(110))


def thunder(rng, duration):
    time = clock(duration)
    pressure = noise(rng, time, 35, 112) + 0.52 * noise(rng, time, 115, 422)
    stirred = 0.64 + 0.36 * np.sin(2 * np.pi * (3.9 * time + 0.62 * time**2))
    roll = (0.57 * stirred + 0.43 * np.exp(-time / 0.22)) * np.exp(-time / 0.78)
    return pressure * roll * sound_window(time, 0, 0.095, duration * 0.77, duration)


def collision(rng, pitch):
    time = clock(0.37)
    flex = sine(pitch + 103 * np.exp(-time / 0.049)) * np.exp(-time / 0.091)
    floor = noise(rng, time, 52, 250) * np.exp(-time / 0.096)
    crater = 0.77 * stone(rng, pitch * 2.21, duration=0.37)
    return (0.67 * flex + 0.67 * floor) * rise(time, 0, 0.009) * fade(time, 0.26, 0.37) + crater


def tempest(rng):
    duration = seconds(204 - 110)
    time = clock(duration)
    wind = 0.94 * vortex(rng, time, phase_start=seconds(110))
    distant = np.zeros_like(time)
    for tick, gain in ((111, 0.84), (131, 0.68), (151, 0.50), (177, 0.91), (185, 0.56)):
        place(distant, gain * thunder(rng, 1.67), seconds(tick - 110))

    impacts = np.zeros_like(time)
    for tick, pitch, gain in ((144, 74, 1.04), (172, 58, 1.12), (196, 69, 1.26)):
        at = seconds(tick - 110)
        local = clock(0.31)
        flyby = noise(rng, local, 435, 3080)
        flyby += 0.29 * sine(515 + pitch * 3 + 770 * rise(local, 0.02, 0.26))
        flyby *= 0.27 * rise(local, 0, 0.30) * fade(local, 0.30, 0.31)
        place(impacts, flyby, at - 0.31)
        place(impacts, gain * collision(rng, pitch), at)
        place(impacts, 0.24 * stone(rng, 3.9 * pitch), at + 0.041)
    mix = wind + reflections(distant, 0.88) + reflections(impacts, 0.66)
    return mix * sound_window(time, 0, 0.024, duration - 0.035, duration)


def collapse(rng):
    duration = seconds(274 - 204)
    time = clock(duration)
    draw_start = seconds(230 - 204)
    cut = seconds(269 - 204)
    heat = rise(time, 0.0, 1.4)
    throat = sine(104 + 33 * heat + 3.0 * np.sin(14 * time))
    throat += 0.31 * sine(212 + 96 * heat + 6.5 * np.sin(15.7 * time))
    glow = 0.11 * sine(469 + 367 * heat + 9.3 * np.sin(10.4 * time))
    room = (0.47 * vortex(rng, time, phase_start=seconds(204)) + 0.43 * thunder(rng, duration))
    room *= fade(time, draw_start - 0.20, draw_start + 0.83)
    thermal = (0.15 + 0.23 * heat) * throat + heat * glow
    thermal *= fade(time, draw_start, cut - 0.10)

    squeeze = np.clip((time - draw_start) / (cut - draw_start), 0, 1)
    rush = noise(rng, time, 103, 594) * (1 - 0.66 * squeeze)
    rush += noise(rng, time, 492, 2000) * (0.34 + 0.51 * squeeze)
    rush += noise(rng, time, 1710, 4600) * (0.05 + 0.51 * squeeze**2)
    rush += 0.21 * sine(390 + 1490 * squeeze**2)
    rush *= rise(time, draw_start, draw_start + 0.25) * (0.31 + 0.77 * squeeze)
    grains = np.zeros_like(time)
    for tick in (230, 235, 241, 246, 250, 253, 256, 259, 261, 263, 265, 267):
        tension = (tick - 230) / (269 - 230)
        at = seconds(tick - 204)
        local = clock(0.17 - 0.10 * tension)
        whip = noise(rng, local, 330 + 550 * tension, 1420 + 1990 * tension)
        whip += 0.24 * sine(290 + 700 * tension + 520 * rise(local, 0, local[-1]))
        whip *= rise(local, 0, 0.81 * local[-1]) * fade(local, 0.91 * local[-1], local[-1])
        place(grains, (0.16 + 0.18 * tension) * whip, at)
    before_draw = reflections(room + thermal, 0.55)
    return (before_draw + rush + grains) * sound_window(time, 0, 0.040, cut - 0.083, cut)


def explosion(rng, duration, pitch, sharpness):
    time = clock(duration)
    phase = np.clip(time / 0.0044, 0, 1)
    shock_front = 2.0 * np.sin(2 * np.pi * phase) * (1 - phase)
    flash = noise(rng, time, 1050, 8000) * np.exp(-time / 0.018)
    fracture = noise(rng, time, 360, 2150) * np.exp(-time / 0.072)
    compression = sine(pitch + 126 * np.exp(-time / 0.052)) * np.exp(-time / 0.115)
    support = sine(0.58 * pitch + 35 * np.exp(-time / 0.121)) * np.exp(-time / 0.231)
    fireball = noise(rng, time, 41, 283) * np.exp(-time / 0.253)
    shell = noise(rng, time, 155, 781) * np.exp(-time / 0.218)
    mix = sharpness * (shock_front + 0.65 * flash + 0.63 * fracture)
    mix += 0.97 * compression + 0.90 * support + 0.87 * fireball + 0.38 * shell
    return mix * sound_window(time, 0, 0.0011, duration * 0.74, duration)


def nova(rng):
    duration = seconds(328 - 274)
    time = clock(duration)
    blast = np.zeros_like(time)
    place(blast, explosion(rng, 0.82, 65, 1.12), 0)
    blast = reflections(blast, 0.96)
    backflow = seconds(297 - 274)
    # Mute the reflected pressure tail before the incoming air starts.
    blast *= fade(time, 0.53, 0.83)

    energy = rise(time, backflow, duration)
    rotor = 2 * np.pi * (4.9 * time + 13.0 * np.maximum(time - backflow, 0)**2)
    sweep = 0.68 + 0.32 * np.sin(rotor)
    arrival = noise(rng, time, 66, 322) * (0.42 + 0.25 * energy)
    arrival += noise(rng, time, 370, 1290) * (0.31 + 0.34 * energy)
    arrival += noise(rng, time, 1300, 3800) * (0.079 + 0.28 * energy)
    intake = 0.31 * sine(151 + 378 * energy + 8.5 * np.sin(rotor))
    wind = (sweep * arrival + intake) * energy
    wind *= fade(time, duration - 0.016, duration)
    return 1.24 * blast + wind


def echo(rng):
    duration = seconds(388 - 328)
    time = clock(duration)
    blast = np.zeros_like(time)
    place(blast, 0.90 * explosion(rng, 0.88, 80, 0.73), 0)
    for offset, pitch, gain in ((0.090, 231, 0.40), (0.196, 317, 0.36), (0.34, 174, 0.27)):
        place(blast, gain * stone(rng, pitch, duration=0.32), offset)
    place(blast, 0.42 * thunder(rng, 2.33), 0)
    dust = noise(rng, time, 182, 640) + 0.45 * noise(rng, time, 648, 2240)
    dust *= 0.12 * rise(time, 0.13, 0.29) * np.exp(-time / 0.68)
    return (reflections(blast, 1.10) + dust) * fade(time, 2.18, duration)


def ffmpeg(*arguments):
    return subprocess.run(
        ["ffmpeg", "-hide_banner", "-nostats", "-y", *arguments],
        check=True,
        capture_output=True,
        encoding="utf-8",
        errors="replace",
    )


def measure(path):
    report = ffmpeg("-i", str(path), "-af", "ebur128=peak=true", "-f", "null", "-").stderr
    summary = report.rsplit("Summary:", 1)[-1]
    loudness = float(re.search(r"I:\s+(-?[\d.]+) LUFS", summary)[1])
    peak = float(re.search(r"Peak:\s+(-?[\d.]+) dBFS", summary)[1])
    return loudness, peak


def main():
    BUILD.mkdir(parents=True, exist_ok=True)
    preview = []
    low_cut = butter(2, 27, fs=RATE, btype="highpass", output="sos")
    ceiling = 10 ** (-5.5 / 20)
    cues = (
        ("uplift", uplift, 912018, -24.2),
        ("tempest", tempest, 200386, -22.1),
        ("collapse", collapse, 387632, -23.8),
        ("nova", nova, 688411, -20.2),
        ("echo", echo, 172242, -22.6),
    )
    for name, synth, seed, target in cues:
        samples = sosfilt(low_cut, synth(np.random.default_rng(seed)))
        scratch = BUILD / f"starfire_{name}.wav"
        destination = SOUNDS / f"starfire_{name}.ogg"
        wavfile.write(scratch, RATE, samples.astype(np.float32))
        raw_loudness, _ = measure(scratch)
        gain = 10 ** ((target - raw_loudness) / 20)
        mastered = (ceiling * np.tanh(samples * gain / ceiling)).astype(np.float32)
        wavfile.write(scratch, RATE, mastered)
        ffmpeg(
            "-i", str(scratch), "-map_metadata", "-1", "-fflags", "+bitexact",
            "-c:a", "libvorbis", "-q:a", "8", str(destination),
        )
        loudness, peak = measure(destination)
        if peak > -4:
            raise RuntimeError(f"{name} exceeds the decoded peak ceiling ({peak:.1f} dBTP)")
        print(f"{name}: {len(mastered) / RATE:.3f} s, {loudness:.1f} LUFS, {peak:.1f} dBTP")
        preview.append(mastered)
    wavfile.write(BUILD / "Preview.wav", RATE, np.concatenate(preview))


if __name__ == "__main__":
    main()
