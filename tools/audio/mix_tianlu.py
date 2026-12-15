"""Mix the two five-cue Tianlu performances from local Stable Audio 3 Medium takes."""

from functools import cache

import numpy as np
from scipy.signal import fftconvolve

from mixing import RATE, ROOT, SOUNDS, band, fade, frames, impact_bass, layer, monitor, publish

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
GLASS_PULL = (CUES["silence"][0] - 4 - CUES["sentence"][0]) / 20
INHALE = .12
# Return lengths include the decay beyond the direct sound. The first
# three overlap the next cue, but none can spill into the five-tick hush.
RETURNS = {"edict": 3.45, "horizon": 4.05, "gaze": 3.72, "sentence": 2.10, "silence": 2.20}


@cache
def vault(glass, side):
    """Independent image sources and a diffuse tail with faster treble absorption."""
    rng = np.random.default_rng(124 + side)
    t = np.arange(frames(3.4)) / RATE
    tail = np.zeros_like(t)
    # The choir hangs in the low mids. The glass canopy returns brighter, earlier taps.
    for lo, hi, rt60, level in ((100, 570, 4.6, .80), (570, 3100, 3.8, 1.), (3100, 9800, 2.1, .74)):
        decay = rt60 * (.79 if glass else 1.)
        noise = rng.normal(size=len(t)) * 10 ** (-3 * t / decay)
        noise[:frames(.068)] = 0
        fade(noise, .18, .25)
        tail += band(noise / np.linalg.norm(noise), lo, hi) * level
    taps = ((.057, .48), (.133, -.31), (.236, .26), (.408, .14)) if side == 0 else (
        (.081, .45), (.168, .32), (.291, -.24), (.515, .14))
    for delay, gain in taps:
        tail[frames(delay * (.76 if glass else 1))] += gain
    return band(tail, 100, 9300 if glass else 6800)


def facet_time(i):
    return .04 + .41 * i - .016 * i * i


def reflection(dry, key, glass, side):
    # Delay the ambience, keeping the initial attack and bass at the point of impact.
    length = HUSH if key == "sentence" and not glass else RETURNS[key]
    size = frames(length)
    send = band(dry, 95, 10500)
    reflected = fftconvolve(send, vault(glass, side))[:size]
    gain = {"edict": .56, "horizon": .65, "gaze": .69, "sentence": .44, "silence": .57}[key]
    reflected *= gain * np.linalg.norm(send) / np.linalg.norm(reflected)
    # Motion in the wings, folds and falling fragments should remain audible
    # even while the late reflections are blending together.
    if glass:
        if key == "edict":
            layer(reflected, "prism", (.12, .29)[side], -38, speed=(.89, 1.34)[side])
        elif key == "gaze":
            for i in range(side, 8, 2):
                layer(reflected, "ring", facet_time(i) + .16, -36 + .65 * i,
                      trim=.126, speed=(.436, .55, .655, .873)[i % 4], length=.51, fade_out=.29)
        elif key == "sentence":
            # Shorten the room response at each stop without cutting the dry attacks.
            for tick, duration in ((113, .25), (127, .05), (131, .05), (135, .05)):
                start = frames(glass_verdict_time(tick) - .025)
                duck = np.ones(frames(duration + .05))
                fade(duck, .025, .025)
                reflected[start:start + len(duck)] *= 1 - .68 * duck
            layer(reflected, "shards", (.088, .18)[side], -34, speed=(.83, .54)[side],
                  length=.27, fade_out=.18)
            layer(reflected, "cut", glass_verdict_time(124) + (.012, .046)[side],
                  (-26, -29)[side], trim=.085, speed=(1.23, 1.03)[side],
                  length=.10, fade_out=.078, low=600)
            layer(reflected, "laserice", glass_verdict_time(128) + (.041, .008)[side],
                  (-31, -26)[side], speed=1.28, length=.10, fade_out=.062, low=620)
            layer(reflected, "shards", glass_verdict_time(132) + (.009, .020)[side],
                  -27, trim=.13, speed=(1.45, 1.9)[side], length=.12, fade_out=.075, low=900)
            layer(reflected, "cut", glass_verdict_time(136) + (.009, .017)[side],
                  -29, trim=.085, speed=(1.43, 1.57)[side], length=.12, fade_out=.085, low=600)
        elif key == "silence":
            layer(reflected, "glints", (.51, .82)[side], -33, speed=(.87, 1.31)[side], fade_out=.6)
            layer(reflected, "diamond", (.26, .47)[side], -35, trim=.13,
                  speed=(.56, .84)[side], fade_out=.75)
    elif key == "gaze":
        layer(reflected, "soprano", (.14, .245)[side], -30, speed=(.996, 1.004)[side],
              low=310, high=4800, fade_in=.57, fade_out=1.23)
        layer(reflected, "wings", (.075, .235)[side], -31, speed=(.82, .98)[side], low=180)
    elif key == "sentence":
        layer(reflected, "cut", (.083, .21)[side], -29, trim=.074, speed=(.85, .64)[side], high=5300)
    elif key == "silence":
        layer(reflected, "bronze", (.88, 1.14)[side], -36, trim=.06, speed=(.75, 1.125)[side],
              fade_in=.035, fade_out=.61)
    fade(reflected, .015, .115 if key == "sentence" else .62)
    return reflected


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
    layer(seal, "diamond", 0, -31, trim=.13, speed=.76, fade_out=.59)
    layer(seal, "psaltery", .025, -26, trim=.14, speed=1.08, fade_out=.61)
    layer(seal, "drum", 0, -28, speed=1.5, high=530)
    layer(seal, "prism", .19, -34, trim=.08, speed=.58, fade_out=.66)
    # Opposite pillars rise in pairs. Accent every other pair, 5.6 ticks apart.
    layer(seal, "basalt", .30, -29, trim=.42, speed=.94, length=1.39,
          low=36, high=360, fade_in=.12, fade_out=.55)
    for i, speed in enumerate((.86, .71, .95)):
        layer(seal, "quarry", (6 + 5.6 * i) / 20, -36 - i, trim=.038, speed=speed,
              length=.42, low=112, high=960, fade_out=.23)
    layer(sky, "vault", 0, -29, speed=1.126, fade_in=.34, fade_out=.8)
    layer(sky, "eclipse", 0, -27, speed=.92, fade_in=.84, fade_out=.73)
    layer(sky, "ice", .10, -34, speed=-.71, fade_in=.22, fade_out=.53)
    layer(sky, "chimefall", .03, -35, speed=-.89, fade_in=.51, fade_out=.87)
    # The first loose stones lift at tick 24, ten ticks into horizon.
    layer(sky, "quarry", .50, -35, trim=.04, speed=.61, length=.71,
          low=57, high=810, fade_out=.48)

    layer(cube, "glints", .006, -32, speed=.66, high=7600, fade_out=.53)
    layer(cube, "bowed", 0, -28, trim=.60, speed=.96, fade_in=.46, fade_out=.42)
    # The facets spin faster as their two projected planes close up.
    for i in range(8):
        at = facet_time(i)
        layer(cube, "lattice", at, -40 + 1.16 * i, speed=.53 + .105 * i, trim=.27 * i,
              length=.48 - .03 * i, fade_in=.08, fade_out=.09, high=4500)
        layer(cube, "feather", at, -33 + .65 * i, speed=1.13 + .18 * i, trim=.24,
              length=.51 - .03 * i, fade_in=.07, fade_out=.09, high=2000)
    layer(cube, "harp", .13, -25, trim=.12, speed=-1.04, length=2.24, fade_out=.165)
    layer(cube, "eclipse", 0, -25, speed=-1.21, fade_in=.61, fade_out=.31)
    layer(cube, "vortex", .28, -23, trim=.31, speed=.904, length=2.25, fade_in=1.37, fade_out=.14)
    layer(cube, "shards", 1.85, -27, speed=-1.14, length=.60, fade_out=.052)

    glass_verdict(hits)

    layer(end, "cataclysm", 0, -14, trim=.081, speed=1.08)
    layer(end, "crack", 0, -24, speed=.51)
    layer(end, "chandelier", 0, -19, speed=.71, fade_out=.81, high=10200)
    layer(end, "pressure", 0, -18, speed=1.22, fade_out=1.14, high=2100)
    layer(end, "flare", .038, -29, speed=.63, fade_out=1.51, high=7400)
    layer(end, "chimefall", .065, -28, speed=1.17, fade_out=1.15)
    layer(end, "glints", .74, -34, speed=1.115, fade_out=.69, high=7600)


def glass_verdict_time(tick):
    return (tick - CUES["sentence"][0]) / 20


def glass_verdict(hits):
    layer(hits, "cut", 0, -22, trim=.085, speed=1.21, length=.32, fade_out=.19, high=9100)
    layer(hits, "laserice", 0, -23, speed=.77, length=.30, fade_out=.19)
    layer(hits, "drum", 0, -21, trim=.024, speed=1.43, length=.29, fade_out=.14, high=1200)
    layer(hits, "prismatic", .015, -30, speed=1.42, length=.26, fade_out=.14)
    layer(hits, "prism", glass_verdict_time(118), -32, trim=.09, speed=-1.54,
          length=.27, fade_in=.07, fade_out=.02)
    layer(hits, "sweep", glass_verdict_time(120), -29, trim=.054, speed=1.34,
          length=.18, fade_in=.035, fade_out=.025)

    # Short wind breaks keep the three passages distinct before they turn back.
    for tick, speed, drum_speed in ((124, 1.24, 1.19), (128, 1.66, 1.63), (132, .92, 1.34)):
        at = glass_verdict_time(tick)
        layer(hits, "sweep", at, -22, trim=.054, speed=speed, length=.135,
              fade_out=.055, low=250, high=8800)
        layer(hits, "drum", at, -21, trim=.029, speed=drum_speed, length=.115,
              fade_out=.065, high=1900)
    layer(hits, "crash", glass_verdict_time(124), -19, trim=.088, speed=1.14,
          length=.16, fade_out=.095, high=8800)
    layer(hits, "ring", glass_verdict_time(124) + .019, -24, trim=.126, speed=1.12,
          length=.12, fade_out=.075, low=980)
    layer(hits, "laserice", glass_verdict_time(128), -19, speed=1.28, length=.16, fade_out=.08)
    layer(hits, "fracture", glass_verdict_time(128) + .028, -27, trim=.86, speed=1.27,
          length=.11, fade_out=.065, low=860)
    layer(hits, "plasma", glass_verdict_time(132), -20, speed=1.17,
          length=.16, fade_out=.082, low=210, high=6300)
    layer(hits, "shards", glass_verdict_time(132) + .025, -24, trim=.13, speed=1.64,
          length=.10, fade_out=.061, low=900)

    layer(hits, "cut", glass_verdict_time(136), -22, trim=.085, speed=1.48,
          length=.14, fade_out=.061, high=9000)
    layer(hits, "crash", glass_verdict_time(137), -22, trim=.088, speed=1.37,
          length=.11, fade_out=.069, low=255, high=8000)
    layer(hits, "vortex", glass_verdict_time(139), -23, trim=.78, speed=2.32,
          length=.23, fade_in=.026, fade_out=.043, low=210)
    for tick, speed, level in ((139, 1.16, -29), (141, 1.47, -27), (142.3, 1.78, -25), (143.3, 2.09, -25)):
        layer(hits, "shards", glass_verdict_time(tick), level, trim=.13, speed=speed,
              length=.048, fade_out=.027, low=800, high=10000)


def glass_intake(direct, tails):
    # Pull the existing sound field inward after the room has been rendered.
    # Only the dry intake reaches the centre. Leave the last 80 ms empty.
    end = frames(GLASS_PULL + .026)
    for bus in (direct, *tails):
        fade(bus[:end], 0, .026)
        bus[end:] = 0
    layer(direct, "inrush", GLASS_PULL, -29, trim=1.31, speed=2.21, length=INHALE,
          low=145, high=3200, fade_in=.03, fade_out=.014)
    layer(direct, "vacuum", GLASS_PULL, -31, trim=1.51, speed=1.94, length=INHALE,
          low=410, high=6200, fade_in=.034, fade_out=.016)


def glass_fall(direct, tails):
    strike = CUES["silence"][0]

    def at(tick):
        return (tick - strike) / 20

    # Leave space after the last of the scattered fragments for the single final contact.
    for bus in (direct, *tails):
        cut = frames(at(185))
        fade(bus[:cut], 0, .56)
        bus[cut:] = 0

    layer(direct, "fracture", at(164), -21, trim=.86, speed=1.2, length=.24,
          fade_out=.11, low=510, high=9600)
    layer(tails[0], "shards", at(164) + .025, -28, speed=1.07, length=.25,
          fade_out=.12, low=790, high=8200)
    layer(tails[1], "shards", at(164) + .064, -29, speed=.81, length=.24,
          fade_out=.12, low=780, high=7400)
    for tick, side, speed, level in (
        (169, 0, 1.13, -26), (172, 1, .82, -24), (176, 0, .94, -28),
        (179, 1, 1.22, -29), (182, 0, 1.02, -31),
    ):
        layer(tails[side], "ring", at(tick), level, trim=.126, speed=speed, length=.105,
              fade_out=.061, low=940, high=9200)
        layer(direct, "ring", at(tick), level - 9, trim=.126, speed=speed, length=.09,
              fade_out=.05, low=720, high=7800)
    layer(direct, "ring", at(187), -22, trim=.126, speed=1.31, length=.19,
          fade_out=.09, low=820, high=8400)
    for side, delay in enumerate((.025, .044)):
        layer(tails[side], "ring", at(187) + delay, -37 - side, trim=.126, speed=1.31,
              length=.19 - delay, fade_out=.095, low=1150, high=6100)


def render(prefix, arrange, name, drive):
    cues = {key: np.zeros(frames(length)) for key, (_, length) in CUES.items()}
    arrange(cues)
    preview = np.zeros((frames(9.6), 2))
    for key, dry in cues.items():
        direct = band(dry, 29, 17000)
        tails = [reflection(dry, key, arrange is ninefold, side) for side in range(2)]
        if arrange is ninefold:
            if key == "sentence":
                impact_bass(direct, 0, .48, 126, 62, .24)
                impact_bass(direct, FOLD, .16, 109, 65, .27)
                impact_bass(direct, glass_verdict_time(128), .13, 137, 72, .19)
                impact_bass(direct, glass_verdict_time(132), .16, 117, 53, .23)
                impact_bass(direct, glass_verdict_time(136), .19, 143, 64, .21)
                glass_intake(direct, tails)
            elif key == "silence":
                impact_bass(direct, 0, 1.19, 94, 41, .42)
                glass_fall(direct, tails)
        if arrange is absolution and key in ("sentence", "silence"):
            # Keep the low end in the direct source, out of the lateral returns.
            if key == "sentence":
                impact_bass(direct, 0, .74, 96, 48, .32)
                impact_bass(direct, FOLD, .59, 85, 43, .29)
            else:
                impact_bass(direct, 0, 1.45, 82, 35, .28)
            # Keep the fold and the downbeat ahead of the first strong returns.
            start = frames(FOLD) if key == "sentence" else 0
            attack = np.ones(frames(.11))
            fade(attack, .006, .055)
            direct[start:start + len(attack)] *= 1 + .18 * attack
        mix = .77 * np.tanh(drive * direct / .77)
        fade(mix, .001, .03 if key == "sentence" or (arrange is ninefold and key == "silence") else .18)
        if key == "sentence" and arrange is absolution:
            fade(mix[:frames(HUSH)], 0, .051)
            mix[frames(HUSH):] = 0
        publish(preview, prefix + key, CUES[key][0], mix,
                [.77 * np.tanh(drive * tail / .77) for tail in tails])
    quiet_at = HUSH if arrange is absolution else GLASS_PULL + INHALE
    monitor(BUILD / (name + ".wav"), preview, strikes=(106, 124, 148) if arrange is ninefold else (124, 148),
            hush=(CUES["sentence"][0] / 20 + quiet_at, CUES["silence"][0] / 20))


if __name__ == "__main__":
    BUILD.mkdir(parents=True, exist_ok=True)
    (SOUNDS / "vault").mkdir(exist_ok=True)
    render("", absolution, "Absolution", drive=.97)
    render("glass_", ninefold, "NinefoldGlass", drive=1.02)
