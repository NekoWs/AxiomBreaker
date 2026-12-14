"""Render Absolution's five cues using NumPy, SciPy, FFmpeg and the archived Apex mix."""

from pathlib import Path
import subprocess

import numpy as np
from scipy.io import wavfile
from scipy.signal import butter, sosfilt, sosfiltfilt


RATE = 48000
ROOT = Path(__file__).resolve().parents[2]
APEX = Path(__file__).resolve().with_name("apex-original")
SOUNDS = ROOT / "src/main/resources/assets/axiombreaker/sounds"
BUILD = ROOT / "build/absolution/audio"
CUES = {
    "edict": (0, 1.72),
    "horizon": (0.70, 2.59),
    "gaze": (2.70, 2.60),
    "sentence": (5.30, 2.10),
    "silence": (7.40, 2.16),
}


def clock(seconds):
    return np.arange(round(RATE * seconds)) / RATE


def rise(time, start, end):
    unit = np.clip((time - start) / (end - start), 0, 1)
    return 0.5 - 0.5 * np.cos(np.pi * unit)


def band(samples, low, high):
    return sosfilt(butter(2, (low, high), "bandpass", fs=RATE, output="sos"), samples)


def noise(rng, time, low, high):
    samples = band(rng.standard_normal(len(time)), low, high)
    return samples / np.sqrt(np.mean(samples**2))


def wave(hz, phase=0):
    return np.sin(phase + np.cumsum(hz) * (2 * np.pi / RATE))


def place(bus, samples, at, gain=1):
    offset = round(at * RATE)
    count = min(len(samples), len(bus) - offset)
    bus[offset:offset + count] += gain * samples[:count]


def decay(time, attack, lifetime):
    return rise(time, 0, attack) * np.exp(-time / lifetime)


def bell(frequency, seconds):
    time = clock(seconds)
    samples = np.zeros_like(time)
    for ratio, gain, lifetime in (
        (1, .45, .82), (1.48, .14, .53), (2.01, .23, .61),
        (2.42, .08, .29), (3.02, .09, .33), (4.19, .045, .14),
    ):
        samples += gain * np.sin(2 * np.pi * frequency * ratio * time) * decay(time, .013, lifetime)
    return samples * (1 - rise(time, .74 * seconds, seconds))


def temple(bus, dry, at, direct, reflections):
    place(bus, dry, at, direct)
    distant = band(dry, 180, 2600)
    for delay, gain in ((.043, .55), (.093, -.26), (.181, .28), (.297, .17),
                        (.433, -.15), (.599, .13), (.787, .085), (.961, -.055)):
        place(bus, distant, at + delay, reflections * gain)


def choir(rng, frequency, seconds):
    time = clock(seconds)
    vowel = rise(time, .34, 1.24)
    voices = np.zeros_like(time)
    for cents in (-10, 0, 8):
        onset = rng.uniform(.03, .15)
        modulation = rng.uniform(0, 2 * np.pi)
        vibrato = 1.8 * np.sin(2 * np.pi * rng.uniform(3.1, 4.3) * time + modulation)
        pitch = frequency * 2 ** ((cents + vibrato + 8 * np.exp(-time * 9)) / 1200)
        phase = rng.uniform(0, 2 * np.pi)
        voice = np.zeros_like(time)
        # Move from rounded "oo" to open "ah" through overlapping vowel resonances.
        for harmonic in range(1, 15):
            hz = frequency * harmonic
            formants = (
                (.98, 335 + 345 * vowel, 160),
                (.66, 780 + 360 * vowel, 230),
                (.19, 2220 + 180 * vowel, 320),
            )
            resonances = sum(weight * np.exp(-.5 * ((hz - center) / width)**2)
                             for weight, center, width in formants)
            voice += wave(pitch * harmonic, phase * harmonic) * (.13 + resonances) / harmonic**.67
        voice += .040 * noise(rng, time, 570, 2900)
        voices += voice * rise(time, onset, onset + .24) * (1 + .07 * np.sin(time * 11 + modulation))
    return voices / 3 * (1 - rise(time, seconds * .56, seconds))


def impact(rng, seconds, start_hz, end_hz, sub, air, thump, fall, brightness):
    time = clock(seconds)
    hz = end_hz + (start_hz - end_hz) * np.exp(-time / .058)
    pressure = (wave(hz) + .14 * wave(hz * 2)) * decay(time, .008, fall)
    wind = noise(rng, time, 95, 630) * decay(time, .012, fall * 1.1)
    strike = noise(rng, time, 380, brightness) * decay(time, .003, .043)
    return (sub * pressure + air * wind + thump * strike) * (1 - rise(time, seconds * .67, seconds))


def edict(bus, rng):
    time = clock(.31)
    nick = noise(rng, time, 660, 2760) * decay(time, .004, .045)
    place(bus, nick, 0, .049)
    temple(bus, bell(523.25, .99), .007, .132, .07)
    temple(bus, bell(783.99, .73), .092, .042, .036)
    time = clock(.67)
    place(bus, wave(146.83 + 38 * np.exp(-time / .1)) * decay(time, .008, .10), .014, .063)


def horizon(bus, rng):
    time = clock(2.59)
    swell = rise(time, .04, .86) * (1 - rise(time, 1.17, 2.45))
    pedal = .066 * wave(73.42 - 13 * np.exp(-time / .55))
    pedal += .027 * wave(110 - 6 * np.exp(-time / .50), 1.6)
    bus += swell * (pedal + .028 * noise(rng, time, 95, 620))
    temple(bus, bell(146.83, 1.64), .30, .024, .036)


def gaze(bus, rng):
    for at, frequency, gain in (
        (.016, 146.83, .175), (.122, 220, .155), (.259, 293.66, .138),
        (.398, 349.23, .125), (.543, 440, .090), (.673, 587.33, .062),
    ):
        temple(bus, choir(rng, frequency, 2.19 - at), at, gain, gain * .52)
    temple(bus, bell(196.0, 2.17), .114, .033, .097)
    temple(bus, bell(293.66, 1.72), .534, .015, .054)
    bus *= 1 - rise(clock(2.60), 1.93, 2.46)


def sentence(bus, rng):
    time = clock(.36)
    edge = noise(rng, time, 850, 3400) * decay(time, .004, .042)
    edge += .43 * wave(930 * np.exp(-time / .073) + 335) * decay(time, .005, .065)
    place(bus, edge, 0, .128)
    place(bus, impact(rng, .68, 105, 51, .183, .06, .036, .122, 1670), .029)
    time = clock(.73)
    folding = rise(time, 0, .69) * (1 - rise(time, .69, .73))
    place(bus, (noise(rng, time, 165, 1120) * .033
                + wave(90 + 37 * time**2) * .035) * folding, .17)
    place(bus, impact(rng, .71, 118, 43, .332, .101, .059, .148, 1850), .90)
    time = clock(.25)
    pinch = rise(time, 0, .185) * (1 - rise(time, .198, .25))
    swept_hz = 106 + 680 * (time / .25)**2.2
    sweep = .125 * wave(swept_hz) + .036 * wave(swept_hz * 2.01)
    place(bus, (sweep + .075 * noise(rng, time, 270, 2310)) * pinch, 1.60)


def silence(bus, rng):
    place(bus, impact(rng, 1.08, 125, 39, .51, .16, .11, .210, 2090), 0)
    time = clock(.57)
    aperture = rise(time, 0, .014) * (1 - rise(time, .048, .57))
    radiance = noise(rng, time, 600, 2370) * .053
    radiance += .071 * wave(677 - 81 * time) + .031 * wave(1015 - 122 * time, 1.5)
    place(bus, radiance * aperture, .014)
    temple(bus, bell(392.0, 1.36), .78, .022, .017)
    temple(bus, bell(587.33, .79), 1.09, .008, .007)
    bus *= 1 - rise(clock(2.16), 1.95, 2.16)


def apex_texture(name, time):
    pcm = subprocess.run(
        ["ffmpeg", "-nostdin", "-loglevel", "error", "-i", str(APEX / (name + ".ogg")),
         "-f", "f32le", "-ac", "1", "-ar", str(RATE), "-"],
        check=True, capture_output=True,
    )
    samples = np.frombuffer(pcm.stdout, dtype="<f4")
    # Vorbis can discard decoder padding at stream boundaries. The cue clock is authoritative.
    original = np.zeros_like(time)
    count = min(len(samples), len(time))
    original[:count] = samples[:count]
    low, high, gain = {
        "edict": (265, 2760, .34),
        "horizon": (150, 1120, .30),
        "gaze": (155, 1350, .25),
        "sentence": (190, 1530, .32),
        "silence": (100, 1160, .29),
    }[name]
    original = gain * band(original, low, high)
    cutoff = {
        "edict": (1.40, 1.69),
        "horizon": (2.16, 2.52),
        "gaze": (2.03, 2.44),
        "sentence": (1.42, 1.64),
        "silence": (.35, 1.05),
    }[name]
    return original * (1 - rise(time, *cutoff))


def main():
    rng = np.random.default_rng(700943)
    BUILD.mkdir(parents=True, exist_ok=True)
    preview = np.zeros_like(clock(9.56))
    renderers = (edict, horizon, gaze, sentence, silence)
    for (name, (start, length)), render in zip(CUES.items(), renderers, strict=True):
        time = clock(length)
        mix = apex_texture(name, time)
        render(mix, rng)
        highpass = butter(2, 28, "highpass", fs=RATE, output="sos")
        mix = sosfiltfilt(highpass, mix)
        mix *= rise(time, 0, .002) * (1 - rise(time, length - .026, length))
        if name == "sentence":
            mix *= 1 - rise(time, 1.81, 1.85)
        # Soft saturation preserves the contrast between impacts and leaves Vorbis headroom.
        mix = .77 * np.tanh(mix / .77)
        place(preview, mix, start)
        wav = BUILD / (name + ".wav")
        wavfile.write(wav, RATE, mix.astype(np.float32))
        subprocess.run(
            ["ffmpeg", "-nostdin", "-loglevel", "error", "-y", "-i", str(wav),
             "-c:a", "libvorbis", "-q:a", "8", str(SOUNDS / (name + ".ogg"))],
            check=True,
        )
    wavfile.write(BUILD / "Preview.wav", RATE, preview.astype(np.float32))


if __name__ == "__main__":
    main()
