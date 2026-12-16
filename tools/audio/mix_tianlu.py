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
# Tick, left-to-right position, and contact level relative to the strongest blade.
PASSES = (
    (121, -.74, -4), (122.55, .39, -3), (124, -.16, 0),
    (125.37, .68, -5), (126.65, -.53, -4), (127.85, .15, -2),
    (129, -.63, -5), (130.08, .73, -4), (131.1, .25, -6),
)
BITES = ((137.6, .35, -2), (141, -.46, -1), (143.7, .05, 0))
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
            layer(reflected, "shards", (.088, .18)[side], -34, speed=(.83, .54)[side],
                  length=.27, fade_out=.18)
            glass_pass(reflected, side)
            for tick, pan, level in BITES:
                offset = (pan if side == 1 else -pan) * 6
                delay = (.016, .027)[side]
                layer(reflected, "prism", glass_verdict_time(tick) + delay, -33 + level + offset,
                      trim=.12, length=.085, fade_in=.018, fade_out=.049, low=740, high=4900)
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


def glass_pass(bus, side=None):
    air = np.zeros(frames(.83))
    shine = np.zeros_like(air)
    start = glass_verdict_time(119)
    time = start + np.arange(len(air)) / RATE
    if side is None:
        layer(air, "sweep", 0, -21, trim=.054, length=.80,
              fade_in=.18, fade_out=.22, low=230, high=7100)
        layer(shine, "bowed", 0, -28, trim=.60, length=.76,
              fade_in=.20, fade_out=.23, low=1050, high=7400)
    else:
        layer(air, "feather", .017, -29, trim=(.11, .19)[side], length=.76,
              fade_in=.18, fade_out=.23, low=390, high=6500)
        layer(shine, "prism", .03, -33, trim=(.14, .25)[side], length=.74,
              fade_in=.20, fade_out=.24, low=1120, high=7400)
    # The blades shape a single ribbon of harmonics. Their envelopes overlap without retriggering the takes.
    envelope = np.full_like(time, .58)
    for tick, pan, level in PASSES:
        lateral = 1 if side is None else 1 + pan * (.6 if side == 1 else -.6)
        envelope += .38 * 10 ** (level / 20) * lateral * np.exp(
            -.5 * ((time - glass_verdict_time(tick)) / .031) ** 2
        )
    index = frames(start)
    bus[index:index + len(air)] += air + shine * envelope


def glass_verdict(hits):
    layer(hits, "cut", 0, -22, trim=.085, speed=1.21, length=.32, fade_out=.19, high=9100)
    layer(hits, "laserice", 0, -23, speed=.77, length=.30, fade_out=.19)
    layer(hits, "drum", 0, -21, trim=.024, speed=1.43, length=.29, fade_out=.14, high=1200)
    layer(hits, "prismatic", .015, -30, speed=1.42, length=.26, fade_out=.14)
    glass_pass(hits)
    layer(hits, "sweep", FOLD - .037, -24, trim=.35, length=.14,
          fade_in=.032, fade_out=.075, low=400, high=6800)

    layer(hits, "gale", glass_verdict_time(131.3), -32, trim=1.03,
          length=.27, fade_in=.105, fade_out=.061, low=270, high=5400)
    for i, (tick, _, level) in enumerate(BITES):
        at = glass_verdict_time(tick)
        layer(hits, "sweep", at - .057, -24 + level, trim=.27 + i * .104,
              length=.13, fade_in=.038, fade_out=.049, low=185, high=5500)
        layer(hits, ("fracture", "ice", "crash")[i], at, -22 + level,
              trim=(.86, .21, .088)[i], length=.083, fade_in=.009, fade_out=.055,
              low=510, high=6200)
        layer(hits, "pressure", at - .024, (-16, -17, -18)[i] + level, trim=.014 + i * .054,
              length=.109, fade_in=.031, fade_out=.056, low=69, high=1170)


def glass_fragments(direct, tails):
    # Vary the source, spacing and decay across the nine crossing contacts.
    fragments = (
        ("shards", .022, 1.04, .006, .044, -28),
        ("fracture", .86, 1.18, .015, .039, -31),
        ("shards", .109, .93, .003, .079, -24),
        ("ice", .21, 1.13, .018, .040, -33),
        ("fracture", .91, .85, .007, .054, -29),
        ("shards", .194, 1.16, .004, .064, -27),
        ("ice", .27, .94, .022, .049, -33),
        ("shards", .053, .85, .010, .055, -30),
        ("fracture", .86, 1.05, .013, .064, -31),
    )
    for (tick, pan, _), (take, trim, speed, delay, length, level) in zip(PASSES, fragments):
        at = glass_verdict_time(tick) + delay
        layer(direct, take, at, level, trim=trim, speed=speed, length=length,
              fade_in=.003, fade_out=.025, low=820, high=6600)
        near = int(pan > 0)
        layer(tails[near], take, at + .012, level - 8, trim=trim, speed=speed,
              length=length + .028, fade_in=.008, fade_out=.037, low=1020, high=5600)

    # Two offset inward sweeps meet in the centre a fraction ahead of the first shear.
    for side, (tick, trim, speed, length) in enumerate(((127.1, .105, -.90, .43),
                                                       (128.25, .024, -1.09, .37))):
        layer(tails[side], "shards", glass_verdict_time(tick), -33, trim=trim, speed=speed,
              length=length, fade_in=.16, fade_out=.066, low=870, high=5300)
    layer(direct, "fracture", glass_verdict_time(131.25), -26, trim=.86, speed=-.82,
          length=.28, fade_in=.12, fade_out=.026, low=610, high=5000)


def glass_shear(direct):
    for (tick, _, _), (take, trim, speed, level, weight) in zip(BITES, (
        ("fracture", .86, .97, -24, -22),
        ("ice", .21, 1.09, -22, -20),
        ("crash", .088, 1.24, -18, -16),
    )):
        at = glass_verdict_time(tick)
        layer(direct, take, at, level, trim=trim, speed=speed, length=.052,
              fade_in=.002, fade_out=.035, low=1100, high=6800)
        layer(direct, "drum", at, weight, trim=.024, speed=speed, length=.108,
              fade_in=.002, fade_out=.067, low=58, high=320)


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
                impact_bass(direct, FOLD, .11, 107, 73, .14)
                glass_fragments(direct, tails)
                glass_shear(direct)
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
    # The 143.7 bite has only 15 ms before the intake cutoff begins, so omit it from the 150 ms comparison.
    monitor(BUILD / (name + ".wav"), preview, strikes=(124, 137.6, 141, 148) if arrange is ninefold else (124, 148),
            hush=(CUES["sentence"][0] / 20 + quiet_at, CUES["silence"][0] / 20))


if __name__ == "__main__":
    BUILD.mkdir(parents=True, exist_ok=True)
    (SOUNDS / "vault").mkdir(exist_ok=True)
    render("", absolution, "Absolution", drive=.97)
    render("glass_", ninefold, "NinefoldGlass", drive=1.02)
