"""Build Tianlu: Rift's six diegetic cues from local Stable Audio 3 stems."""

import argparse

import numpy as np
from scipy.signal import resample_poly

from mixing import RATE, SOUNDS, band, decode, encode, fade, frames, impact_bass, layer, source


def bus(seconds):
    return np.zeros(frames(seconds))


def pin():
    mix = bus(.52)
    layer(mix, "rift_pin", 0, -27, length=.52, low=450, high=9500,
          fade_in=.002, fade_out=.20)
    return mix


def tension():
    # Overlap the head with the extra tail, then rotate the seam into the
    # middle of the actual crossfade so both endpoints share the same texture.
    seconds = 3.0
    overlap = frames(.30)
    size = frames(seconds)
    raw = band(source("rift_tension")[frames(.40):frames(.40) + size + overlap],
               550, 4700)
    if len(raw) != size + overlap:
        raise ValueError("Tension source is too short")
    loop = raw[:size].copy()
    angle = np.linspace(0, np.pi / 2, overlap)
    loop[:overlap] = raw[size:] * np.cos(angle) + raw[:overlap] * np.sin(angle)
    loop = np.roll(loop, -overlap // 2)
    loop *= 10 ** (-37 / 20) / np.sqrt(np.mean(loop ** 2))
    return loop


def snap():
    mix = bus(.28)
    layer(mix, "rift_snap", 0, -28, length=.28, low=850, high=9600,
          fade_in=.002, fade_out=.10)
    return mix


def cleave():
    mix = bus(1.0)
    layer(mix, "rift_cleave", 0, -21, length=.68, low=130, high=11500,
          fade_in=.001, fade_out=.24)
    layer(mix, "cut", .006, -26, speed=1.24, length=.48, low=220, high=7200, fade_in=.001)
    layer(mix, "shockwave", .047, -19, speed=1.16, low=42, high=1900, fade_out=.40)
    impact_bass(mix, .039, .19, 124, 48, .18)
    layer(mix, "rift_crystal", .067, -32, length=.82, low=1100, high=10500,
          fade_in=.017, fade_out=.28)
    return mix


def echo():
    mix = bus(1.45)
    layer(mix, "rift_echo", 0, -28, speed=.83, length=1.38, low=50, high=3900,
          fade_in=.008, fade_out=.38)
    layer(mix, "thunder", .016, -22, speed=.90, low=45, high=1600, fade_out=.42)
    layer(mix, "nova", .085, -24, speed=.83, low=36, high=620, fade_out=.48)
    layer(mix, "quarry", .159, -26, speed=.78, low=100, high=3200, fade_out=.27)
    layer(mix, "rift_inrush", .12, -41, speed=-.45, length=1.27,
          low=120, high=820, fade_in=.31, fade_out=.21)
    return mix


def slide():
    mix = bus(2.05)
    # The split surface starts grinding immediately, settles after .60 s,
    # and leaves a decaying scree and low cavern rumble.
    layer(mix, "basalt", 0, -17, trim=.65, speed=1.14, length=.71,
          low=60, high=1900, fade_in=.065, fade_out=.18)
    layer(mix, "gravel", .035, -27, trim=.40, speed=.84, length=.66,
          low=135, high=2800, fade_in=.06, fade_out=.18)
    layer(mix, "crack", .105, -25, speed=.73, length=.29,
          low=145, high=4300, fade_out=.11)
    layer(mix, "fracture", .32, -24, trim=.84, speed=.84, length=.38,
          low=180, high=3600, fade_out=.10)
    layer(mix, "quarry", .58, -18, speed=.76, low=72, high=2500,
          fade_in=.006, fade_out=.27)
    layer(mix, "pressure", .575, -23, trim=.53, speed=.96, length=1.46,
          low=34, high=390, fade_in=.052, fade_out=.72)
    layer(mix, "crash", .61, -23, speed=.81, length=1.41,
          low=45, high=1400, fade_in=.036, fade_out=.53)
    layer(mix, "gravel", .76, -32, trim=1.3, speed=.66, length=1.17,
          low=160, high=2500, fade_in=.035, fade_out=.32)
    return mix * .48


def peak_db(samples):
    return 20 * np.log10(np.max(np.abs(resample_poly(samples, 4, 1))))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--slide-only", action="store_true",
                        help="Rebuild only the new slide cue and check it against existing cues")
    args = parser.parse_args()
    rendered = {}
    for render in (pin, tension, snap, cleave, echo, slide):
        mix = render()
        if render != tension:
            fade(mix, .002, .015)
        name = "rift_" + render.__name__
        if args.slide_only and render != slide:
            decoded = decode(SOUNDS / (name + ".ogg"))
        else:
            decoded = encode(name, mix)
        peak = peak_db(decoded)
        rms = 10 * np.log10(np.mean(decoded ** 2))
        print(f"{render.__name__:8} {len(decoded)/RATE:.3f} s {peak:.1f} dBTP {rms:.1f} dBFS")
        if peak > -3:
            raise ValueError("Unexpectedly loud cue")
        rendered[render.__name__] = decoded

    loop = rendered["tension"]
    seam = abs(loop[0] - loop[-1])
    reference = np.percentile(np.abs(np.diff(loop)), 99)
    print(f"Loop seam {seam:.5f}; 99th-percentile sample step {reference:.5f}")
    if seam > reference:
        raise ValueError("Tension loop discontinuity")

    # Stress all cues without distance attenuation, including a moving hand
    # and a pluck just before each slash. The held loop stops on release.
    for hold in (.05, .10, .25):
        combo = bus(4.1)
        for number in range(6):
            for name, delay, gain in (("pin", -hold, .94), ("tension", -hold, .63),
                                      ("snap", -.05, .70), ("cleave", 0., 1.),
                                      ("slide", .15, .90), ("echo", .60, .78)):
                start = frames((number + 1) * .30 + delay)
                cue = rendered[name]
                if name == "tension":
                    cue = cue[:frames(hold)]
                combo[start:start + len(cue)] += cue * gain
        peak = peak_db(combo)
        print(f"Six strikes with {hold:.2f} s draws: {peak:.1f} dBTP")
        if peak > -1:
            raise ValueError("Overlapping strikes clip")


if __name__ == "__main__":
    main()
