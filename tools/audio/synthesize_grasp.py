"""Build Tianlu Grasp's seven events and explosion reflections from its Stable Audio 3 stems."""

import numpy as np
from scipy.signal import resample_poly

from mixing import RATE, band, encode, fade, frames, impact_bass, layer, source


def bus(seconds):
    return np.zeros(frames(seconds))


def clock(seconds):
    return np.arange(frames(seconds)) / RATE


def loop_layer(name, trim, low, high, db, seconds=2.0):
    """Overlap-add into a circular recording, with the join inside the crossfade."""
    size = frames(seconds)
    overlap = frames(.24)
    start = frames(trim)
    raw = band(source(name)[start:start + size + overlap], low, high)
    if len(raw) != size + overlap:
        raise ValueError(f"Insufficient material for {name} loop")
    mix = raw[:size].copy()
    window = (1 - np.cos(np.linspace(0, np.pi, overlap))) / 2
    mix[:overlap] = raw[size:] * (1 - window) + raw[:overlap] * window
    mix = np.roll(mix, -overlap // 2)
    mix -= np.mean(mix)
    return mix * 10 ** (db / 20) / np.sqrt(np.mean(mix ** 2))


def ring(track, at, modes, strength, tail):
    """Excite inharmonic glass modes and let the bright partials die first."""
    start = frames(at)
    duration = (len(track) - start) / RATE
    t = clock(duration)
    shimmer = np.zeros_like(t)
    for hz, amplitude, decay in modes:
        phase = 2 * np.pi * hz * t + .12 * np.sin(2 * np.pi * (hz * .007) * t)
        shimmer += amplitude * np.sin(phase) * np.exp(-t / (decay * tail))
    fade(shimmer, .003, .13)
    track[start:] += strength * shimmer


def lock():
    mix = bus(.65)
    # A geometric incision travels across a brittle boundary, then seals in a click.
    layer(mix, "grasp_cut", 0, -22, trim=.04, speed=1.02, length=.42, low=250, high=10500,
          fade_in=.004, fade_out=.20)
    layer(mix, "grasp_incise", .070, -25, trim=1.51, speed=1.0, length=.52, low=800, high=10300,
          fade_in=.003, fade_out=.10)
    layer(mix, "grasp_glass_resonance", .090, -31, trim=.12, length=.55, low=1200, high=11500,
          fade_in=.012, fade_out=.25)
    ring(mix, .091, [(1350, .58, .09), (2282, .35, .07), (4010, .10, .04)], .050, 1)
    return mix


def lift():
    # Smooth low air displacement under a suspended, slowly turning resonant field.
    t = clock(2.0)
    rotation = 2 * np.pi * t / 2.0
    mix = loop_layer("grasp_spatial", .30, 90, 2600, -34)
    mix += loop_layer("grasp_conversion", .40, 350, 4200, -44)
    resonator = (np.sin(2 * np.pi * 88 * t + .7 * np.sin(rotation))
                 + .42 * np.sin(2 * np.pi * 132.5 * t - .5 * np.cos(rotation))
                 + .17 * np.sin(2 * np.pi * 265 * t + .9 * np.sin(2 * rotation)))
    mix += .022 * (1 + .15 * np.sin(2 * rotation)) * resonator
    return mix


def land():
    mix = bus(1.50)
    impact_bass(mix, 0, .51, 122, 41, .16)
    layer(mix, "grasp_settle", .015, -20, speed=1.12, length=1.15, low=42, high=2500,
          fade_in=.002, fade_out=.48)
    layer(mix, "grasp_glass_resonance", .040, -21, trim=.09, speed=.96, length=1.45, low=450, high=11800,
          fade_in=.003, fade_out=.36)
    layer(mix, "grasp_glass_resonance", .075, -26, trim=.20, speed=.78, length=1.32, low=950, high=9200,
          fade_in=.005, fade_out=.40)
    ring(mix, .039, [(713, .42, .30), (1426, .23, .23), (2260, .24, .28),
                     (3645, .12, .15), (6029, .08, .075)], .072, 1)
    return mix


def sever():
    """The bottom plane clears the original ground in a single dimensional break."""
    mix = bus(2.2)
    layer(mix, "grasp_sever_v2", 0, -12, length=2.2, low=36, high=13500,
          fade_in=.001, fade_out=.64)
    layer(mix, "grasp_sever_v2", .014, -18, speed=.71, length=2.186, low=32, high=370,
          fade_in=.002, fade_out=.49)
    layer(mix, "grasp_incise", .004, -23, trim=1.51, length=.51, low=1100, high=12500,
          fade_in=.001, fade_out=.17)
    impact_bass(mix, .003, .87, 106, 34, .19)
    return mix


def charge():
    t = clock(2.0)
    rotation = np.pi * t
    mix = loop_layer("grasp_conversion_v2", .34, 85, 11300, -25)
    mix += loop_layer("grasp_conversion", .40, 230, 6500, -33)
    mix += loop_layer("grasp_spatial", .40, 1050, 6500, -44)
    # All frequencies complete an integer number of cycles in two seconds.
    # Rising pitch in play alters the complete field without a rhythmic restart.
    mix += .024 * (np.sin(2 * np.pi * 220 * t + .28 * np.sin(rotation)) +
                   .43 * np.sin(2 * np.pi * 330 * t + .40 * np.sin(rotation + 1.2)) +
                   .23 * np.sin(2 * np.pi * 660 * t + .65 * np.sin(2 * rotation)))
    mix *= 1 + .06 * np.sin(4 * rotation)
    return mix


def fire():
    mix = bus(3.0)
    # Tight leading flash, a chest-level sonic boom and a sustained glassy wake.
    layer(mix, "grasp_fire_v2", 0, -12, length=3.0, low=160, high=13000,
          fade_in=.001, fade_out=.68)
    impact_bass(mix, .008, .46, 160, 52, .19)
    layer(mix, "grasp_lance", 0, -13, length=1.35, low=120, high=13000,
          fade_in=.001, fade_out=.28)
    layer(mix, "grasp_lance", .025, -21, speed=.94, length=2.75, low=38, high=1300,
          fade_in=.004, fade_out=.78)
    layer(mix, "grasp_beam_wake", .11, -20, trim=.18, speed=.82, length=2.89, low=330, high=6400,
          fade_in=.025, fade_out=1.16)
    layer(mix, "grasp_conversion", .23, -28, trim=.20, speed=.87, length=2.70,
          low=1250, high=12200, fade_in=.12, fade_out=1.05)
    ring(mix, .09, [(880, .37, .52), (1320, .27, .45), (1978, .14, .39),
                    (2815, .14, .35), (4191, .075, .23)], .085, 1.35)
    return mix


def blast():
    """Detonation starts at sample zero. Gameplay schedules its propagation delay."""
    mix = bus(7.4)
    layer(mix, "grasp_blast_v2", 0, -9, length=7.4, low=27, high=15000,
          fade_in=.002, fade_out=1.15)
    layer(mix, "grasp_blast_v2", .047, -14, speed=.82, length=7.353, low=29, high=980,
          fade_in=.008, fade_out=1.31)
    impact_bass(mix, 0, .72, 113, 32, .27)
    layer(mix, "grasp_blast_crack", 0, -12, length=1.32, low=85, high=14500,
          fade_in=.001, fade_out=.36)
    layer(mix, "grasp_blast_core", .018, -12, length=5.78, low=31, high=4500,
          fade_in=.005, fade_out=1.02)
    layer(mix, "grasp_blast_core", .10, -17, trim=.20, speed=.72, length=5.30,
          low=43, high=680, fade_in=.046, fade_out=1.25)
    layer(mix, "grasp_blast_storm", .16, -16, trim=.22, speed=.70, length=5.64, low=70, high=5900,
          fade_in=.10, fade_out=1.40)
    layer(mix, "grasp_blast_enduring", .36, -13, trim=.18, speed=.65, length=5.44,
          low=45, high=3200, fade_in=.14, fade_out=1.34)
    layer(mix, "grasp_blast_reflection", .44, -24, trim=.35, length=5.36, low=100, high=2900,
          fade_in=.38, fade_out=1.75)
    ring(mix, .11, [(640, .28, .45), (1280, .23, .39), (2075, .14, .33),
                    (3052, .09, .21), (4727, .07, .17)], .042, 1.3)
    return mix


def blast_side(left):
    """Distinct propagated reflections for two world-space sound emitters."""
    mix = bus(7.4)
    layer(mix, "grasp_blast_v2", .20 if left else .32, -25, trim=.14 if left else .53,
          speed=.88 if left else .79, low=62, high=1850 if left else 2800,
          fade_in=.11, fade_out=1.37)
    delay = .105 if left else .164
    speed = .97 if left else .88
    layer(mix, "grasp_blast_reflection", delay, -22, trim=0 if left else .47,
          speed=speed, length=5.8 - delay, low=115, high=3400 if left else 2700,
          fade_in=.075, fade_out=1.24)
    echo = .29 if left else .40
    layer(mix, "grasp_blast_storm", echo, -27, trim=.14 if left else .66,
          speed=.75 if left else .68, length=5.8 - echo, low=145, high=4600,
          fade_in=.16, fade_out=1.30)
    layer(mix, "grasp_blast_enduring", .50 if left else .68, -27,
          trim=.60 if left else .27, speed=.71 if left else .63,
          low=115, high=2200, fade_in=.28, fade_out=1.20)
    # Hold the close reflections back only under the initial pressure wave.
    # The field expands to full width as the dry detonation recedes.
    t = np.arange(len(mix)) / RATE
    spread = .5 - .5 * np.cos(np.pi * np.clip((t - .62) / .56, 0, 1))
    return mix * (.54 + .46 * spread)


def peak_db(samples):
    return 20 * np.log10(np.max(np.abs(resample_poly(samples, 4, 1))))


def check_release(rendered):
    # Use the same two pitch curves as GraspClient. Resample each emitter
    # before summing, including a short or long server tick at the impact.
    def pitched(samples, speed):
        positions = np.arange(0, len(samples), speed)
        return np.interp(positions, np.arange(len(samples)), samples)

    direct = rendered["blast"]
    left = rendered["vault/grasp_blast_left"]
    right = rendered["vault/grasp_blast_right"]
    channels = (direct + .75 * left + .12 * right, direct + .75 * right + .12 * left,
                direct + .75 * (left + right))
    worst = (-np.inf, 0, 0)
    for count in (1, 27, 81, 243, 729, 4913, 17576, 35937, 125000, 274625):
        power = .24 + .76 * min(1, (np.cbrt(count) - 1) / 64) ** .68
        shot = resample_poly(pitched(rendered["fire"], 1.03 - .1 * power), 4, 1)
        for channel in channels:
            blast = resample_poly(pitched(channel, 1.02 - .12 * power), 4, 1)
            for ms in (100, 150, 200, 250, 350, 450, 550):
                start = 4 * frames(ms / 1000)
                overlap = shot[start:] + blast[:len(shot) - start]
                peak = max(np.max(np.abs(overlap)), np.max(np.abs(blast)), np.max(np.abs(shot)))
                worst = max(worst, (20 * np.log10(peak), count, ms))
    print("Release mix including reflections: %.2fdBTP (%d blocks, %dms)" % worst)
    if worst[0] >= -1:
        raise ValueError("Concurrent release and blast cues exceed peak budget")


def main():
    rendered = {}
    cues = [(render.__name__, render(), render in (lift, charge))
            for render in (lock, lift, sever, land, charge, fire, blast)]
    cues += [("vault/grasp_blast_left", blast_side(True), False),
             ("vault/grasp_blast_right", blast_side(False), False)]
    for name, mix, loop in cues:
        if not loop:
            fade(mix, .002, .025)
            # Soft saturation of overlapping layers preserves sustained force
            # while keeping the ice transients and blast away from clipping.
            if name == "blast":
                mix = .63 * np.tanh(mix / .31)
            elif name in ("land", "sever", "fire"):
                mix = .56 * np.tanh(mix / .40)
                if name == "fire":
                    # Leave the beam's attack intact. Its tail makes room for
                    # the detonation, including a frame-early impact.
                    t = np.arange(len(mix)) / RATE
                    onset = .5 - .5 * np.cos(np.pi * np.clip((t - .056) / .036, 0, 1))
                    release = .5 - .5 * np.cos(np.pi * np.clip((t - 1.1) / .75, 0, 1))
                    mix *= (1 + .10 * (1 - onset)) * (1 - .63 * onset * (1 - release))
            # Keep the attack's natural dynamics and reserve mix headroom.
            peak = peak_db(mix)
            ceiling = -4.5 if name == "blast" else -5
            if peak > ceiling:
                mix *= 10 ** ((ceiling - peak) / 20)
        file_name = name if name.startswith("vault/") else "grasp_" + name
        decoded = encode(file_name, mix)
        peak = peak_db(decoded)
        rms = 10 * np.log10(np.mean(decoded ** 2))
        print(f"{name:24} {len(decoded) / RATE:.3f}s  {peak:.2f}dBTP  RMS {rms:.2f}dBFS")
        if not np.isfinite(peak) or peak > -3:
            raise ValueError("Invalid peak")
        if loop:
            seam = abs(decoded[-1] - decoded[0])
            reference = np.percentile(np.abs(np.diff(decoded)), 99)
            print(f"         loop step {seam:.6f}, 99th-percentile step {reference:.6f}")
            if seam > reference:
                raise ValueError("Audible loop discontinuity")
        rendered[name] = decoded

    fire_power = np.mean(rendered["fire"] ** 2)
    blast_power = np.mean(rendered["blast"] ** 2)
    power_delta = 10 * np.log10(blast_power / fire_power)
    print(f"Blast average level above beam: {power_delta:.2f}dB")
    if power_delta < 5:
        raise ValueError("Blast must have greater sustained impact than its beam")
    if np.array_equal(rendered["vault/grasp_blast_left"], rendered["vault/grasp_blast_right"]):
        raise ValueError("The two explosion reflections must differ")

    check_release(rendered)


if __name__ == "__main__":
    main()
