"""Mix Starfire and Abyss from Stable Audio 3 Medium stems, timed to Verdict."""

import numpy as np
from scipy.signal import fftconvolve

from mixing import RATE, ROOT, SOUNDS, band, fade, frames, impact_bass, layer, monitor, publish


def field(dry, *, depth, dark=False):
    """Two independent decays. Keep bass impacts and heartbeat at the source."""
    returns = []
    send = band(dry, 175 if dark else 135, 4200 if dark else 9200)
    for side in range(2):
        rng = np.random.default_rng(334 + side)
        t = np.arange(frames(2.8)) / RATE
        # Short, scattered reflections in open air, long low echoes under water.
        body = rng.normal(size=len(t)) * np.exp(-t * (2.1 if dark else 3.9))
        body[:frames(.064)] = 0
        fade(body, .19, .31)
        body /= np.linalg.norm(body)
        for delay, gain in ((.051, .55), (.143, -.34), (.32, .27)):
            body[frames(delay * (1.37 if side else 1))] += gain
        wet = fftconvolve(send, body)[:len(dry)]
        returns.append(wet * (depth * np.linalg.norm(send) / np.linalg.norm(wet)))
    return returns


def finish(preview, key, tick, dry, sides):
    # No per-event loudness normalization. Only soften individual peaks above -6 dB.
    def master(x, low):
        x = band(x, low, 16500)
        fade(x, .001, .064)
        peaks = np.abs(x) > .50
        x[peaks] = np.sign(x[peaks]) * (.50 + .22 * np.tanh((np.abs(x[peaks]) - .50) / .22))
        return x

    publish(preview, key, tick, master(dry, 27), [master(side, 115) for side in sides])


def starfire():
    preview = np.zeros((frames(19.4), 2))
    # Stones lift before the furnace catches. The wind travels between the two
    # lateral sources faster and faster until the cloud deck takes it over.
    lift = np.zeros(frames(5.9))
    layer(lift, "gravel", 0, -32, trim=.15, speed=.69, fade_out=.74)
    layer(lift, "ignite", .18, -24, trim=.14, speed=.66)
    layer(lift, "cinder", .25, -34, speed=.82, high=8400, fade_out=.77)
    layer(lift, "twister", .15, -21, speed=.84, fade_in=3.25, fade_out=.98)
    layer(lift, "plasma", 1.25, -23, speed=.79, fade_in=2.54, fade_out=.61)
    layer(lift, "gale", 2.05, -26, speed=-.83, low=230, fade_in=1.6, fade_out=.61)
    layer(lift, "jet", 3.33, -22, speed=.79, low=100, fade_out=.42)
    sides = field(lift, depth=.34)
    for side, wet in enumerate(sides):
        layer(wet, "cinder", .37 + side * .43, -37, speed=.94 + .21 * side, fade_out=.55)
        wind = np.zeros_like(wet)
        layer(wind, "twister", .28, -26, trim=.38, speed=.92 + side * .06, low=160,
              fade_in=1.9, fade_out=.67)
        t = np.arange(len(wet)) / RATE
        wet += wind * (.56 + .44 * np.sin(2 * np.pi * (.39 * t + .087 * t ** 2) + side * np.pi))
    finish(preview, "starfire_uplift", 0, lift, sides)

    storm = np.zeros(frames(5.28))
    layer(storm, "twister", 0, -24, trim=1.17, speed=.83, fade_in=.26, fade_out=.73)
    layer(storm, "plasma", 0, -29, speed=-.78, fade_in=.28, fade_out=.75)
    # Three intersecting pairs of projectiles. The approaches cross left/right.
    collisions = (144, 172, 196)
    for i, tick in enumerate(collisions):
        at = (tick - 110) / 20
        layer(storm, "jet", at - .96 + i * .153, -23 + i, trim=.14, speed=.95 + .25 * i,
              length=1.17 - i * .153, fade_out=.18)
        layer(storm, "break", at, -24 - 3 * i, speed=1.06 - .21 * i, high=8500)
        layer(storm, "bolt", at, -28 + i * 4, trim=.098, speed=1.43 - i * .35, low=125, fade_out=.46)
        impact_bass(storm, at, .68, 110 - 8 * i, 56 - 5 * i, .21 + .055 * i)
    layer(storm, "ignite", 3.10, -22, trim=.14, speed=.48)
    layer(storm, "plasma", 3.13, -25, speed=1.47, length=.65, fade_out=.46)
    layer(storm, "shockwave", 4.30, -24, trim=.012, speed=1.52, fade_out=.65)
    sides = field(storm, depth=.39)
    for i, tick in enumerate(collisions):
        at = (tick - 110) / 20
        layer(sides[i % 2], "jet", at - .99, -27, speed=1.24, low=160, length=1.12, fade_out=.33)
        layer(sides[1 - i % 2], "gravel", at + .07, -32, trim=.66, speed=1.32, fade_out=.48)
    finish(preview, "starfire_tempest", 110, storm, sides)

    core = np.zeros(frames((269 - 204) / 20))
    layer(core, "trench", 0, -25, speed=-1.36, fade_in=.29, fade_out=.7)
    layer(core, "gravity", .02, -19, trim=.75, speed=1.03, fade_in=1.03, fade_out=.062)
    layer(core, "plasma", .17, -27, trim=.33, speed=-1.2, fade_in=.71, fade_out=.23)
    layer(core, "orbit", 1.31, -23, speed=.58, fade_in=1.21, fade_out=.055, high=3300)
    sides = field(core, depth=.32)
    for side, wet in enumerate(sides):
        layer(wet, "gravel", .36 + .39 * side, -32, speed=-.84, fade_in=.87, fade_out=.4)
        layer(wet, "jet", 1.59 + side * .18, -27, speed=-.74, fade_in=.86, fade_out=.12)
    finish(preview, "starfire_collapse", 204, core, sides)

    # The first shock is cut short by the vacuum. At tick 297 the air reverses.
    nova = np.zeros(frames(2.7))
    layer(nova, "nova", 0, -16, trim=.058, speed=1.07, length=1.1, fade_out=.64)
    layer(nova, "bolt", 0, -20, trim=.107, speed=.83, length=.89, fade_out=.6)
    layer(nova, "plasma", .014, -24, speed=1.44, length=.8, fade_out=.55)
    impact_bass(nova, 0, 1.01, 99, 42, .41)
    layer(nova, "jet", 1.15, -21, speed=-.76, fade_in=.49, fade_out=.07)
    layer(nova, "gravity", 1.22, -21, trim=1.78, speed=1.78, fade_in=.84, fade_out=.09)
    sides = field(nova, depth=.36)
    for side, wet in enumerate(sides):
        layer(wet, "bolt", .13 + side * .19, -29, trim=.22, speed=.76, length=.93, fade_out=.64)
        layer(wet, "astral", 1.23 + .18 * side, -34, speed=1.36, fade_in=.59)
    finish(preview, "starfire_nova", 274, nova, sides)

    wave = np.zeros(frames(3))
    layer(wave, "shockwave", 0, -15, trim=.018, speed=.84, fade_out=1.57)
    layer(wave, "nova", .016, -18, trim=.052, speed=.78, fade_out=1.93)
    layer(wave, "cataclysm", 0, -16, trim=.087, speed=.89, high=3100, fade_out=.85)
    layer(wave, "tails", .36, -33, speed=.54, low=460, fade_in=.43, fade_out=1.15)
    impact_bass(wave, 0, 1.76, 89, 34, .54)
    sides = field(wave, depth=.38)
    for side, wet in enumerate(sides):
        layer(wet, "cinder", .37 + .24 * side, -34, trim=.53, speed=1.14 + .33 * side, fade_out=1.3)
        layer(wet, "tails", .69 + .32 * side, -35, speed=.84 + .42 * side, fade_out=.78)
        fade(wet, .02, .86)
    finish(preview, "starfire_echo", 328, wave, sides)
    monitor(ROOT / "build/starfire-audio/Starfire.wav", preview,
            hush=(13.45, 13.7), strikes=(*collisions, 274, 328))


def abyss():
    preview = np.zeros((frames(19), 2))
    whispers = np.zeros(frames(4.4))
    layer(whispers, "reed", 0, -34, speed=.69, fade_out=.79)
    layer(whispers, "rib", .03, -30, trim=.21, speed=.52, fade_out=.75, high=4700)
    layer(whispers, "trench", .33, -29, speed=.62, fade_in=1.23, fade_out=.4)
    layer(whispers, "sigil", 1.43, -27, speed=.71, fade_in=1.29, fade_out=.4)
    layer(whispers, "whisper", 2.16, -30, speed=-1.28, fade_in=.73, fade_out=.26)
    layer(whispers, "blink", 3.9, -23, trim=.326, speed=.59)
    layer(whispers, "rend", 3.9, -19, trim=.022, speed=1.37, fade_out=.24)
    impact_bass(whispers, 3.9, .46, 88, 44, .21)
    sides = field(whispers, depth=.45, dark=True)
    # InvertedSea.Watcher: each lid opens from a different corner before lock.
    for side, ticks in enumerate(((46, 55, 60, 62, 65), (50, 52, 57, 64, 67))):
        wet = sides[side]
        layer(wet, "names", .4 + side * .76, -35, speed=(-.69, .81)[side], fade_in=.66, fade_out=.57)
        layer(wet, "whisper", 1.25 + side * .47, -34, speed=(.87, -.94)[side], fade_out=.56)
        for i, tick in enumerate(ticks):
            layer(wet, "blink", tick / 20, -39 + 1.5 * i, trim=.302,
                  speed=.67 + .13 * i + .16 * side, length=.24, fade_out=.105)
        fade(wet, .01, .18)
    finish(preview, "abyss_whispers", 0, whispers, sides)

    # At 5 s the sky opens. The voice grows over two seconds, then the close
    # details move from the eyelid to the coils and the two pulls of the bog.
    approach = np.zeros(frames(7.55))
    layer(approach, "rib", 0, -30, trim=.41, speed=.41, high=3800, fade_out=1.29)
    layer(approach, "leviathan", .02, -18, speed=.95, fade_in=1.16, fade_out=1.36)
    layer(approach, "growl", .83, -23, speed=.77, fade_in=1.21, fade_out=1.52)
    layer(approach, "sigil", .52, -30, speed=-.66, fade_in=1.2, fade_out=.46)
    layer(approach, "plunge", 2.84, -28, trim=.13, speed=1.38, fade_out=.65)
    for i, at in enumerate((3, 3.46, 3.81)):
        layer(approach, "lash", at, -30 + i, trim=.225, speed=1.17 - .21 * i)
    layer(approach, "blink", 4.04, -26, trim=.31, speed=.54)
    layer(approach, "rend", 4.17, -20, trim=.028, speed=.78)
    impact_bass(approach, 4.2, .83, 83, 40, .27)
    layer(approach, "growl", 4.28, -27, trim=.43, speed=1.02, fade_in=.31, fade_out=.9)
    layer(approach, "bog", 4.51, -29, speed=.72, high=4700, fade_in=.39, fade_out=.28)
    for i, at in enumerate((5.7, 6.55)):
        layer(approach, "lash", at, -24 + 2 * i, trim=.254, speed=.83 - .16 * i)
        layer(approach, "plunge", at + .06, -23 + i, trim=.095, speed=1.47 - .31 * i,
              length=.79 + .14 * i, fade_out=.45)
    sides = field(approach, depth=.43, dark=True)
    for side, wet in enumerate(sides):
        layer(wet, "reed", .46 + side * .64, -31, speed=.72 + .18 * side, fade_out=.89)
        layer(wet, "lash", 3.19 + .58 * side, -31, trim=.178, speed=.67 + .55 * side)
        layer(wet, "bog", 4.68 + .53 * side, -33, trim=.66, speed=.79 + .34 * side, fade_out=.53)
        fade(wet, .02, .39)
    finish(preview, "abyss_approach", 100, approach, sides)

    below = np.zeros(frames(6.8))
    layer(below, "plunge", 0, -22, trim=.156, speed=.69, high=1200, fade_out=1.26)
    layer(below, "trench", .22, -24, speed=.58, fade_in=.32, fade_out=.81)
    layer(below, "rend", .50, -19, trim=.021, speed=.91, high=1600)
    layer(below, "soul", .53, -29, speed=.73, fade_in=.39, fade_out=.74)
    layer(below, "blink", 1.69, -25, trim=.31, speed=.39)
    layer(below, "leviathan", 1.74, -22, trim=.13, speed=.65, length=2.47, fade_out=1.19)
    impact_bass(below, 1.8, .98, 77, 39, .32)
    layer(below, "whisper", 2.25, -31, speed=-1.43, fade_in=1.47, fade_out=.34)
    layer(below, "sigil", 2.83, -29, trim=.5, speed=-1.09, length=1.50, fade_in=.83, fade_out=.24)
    # Accelerating double beats stop before the lid closes on the verdict.
    for i, at in enumerate((.51, 1.44, 2.21, 2.86, 3.39, 3.81, 4.13)):
        layer(below, "heart", at, -21 + i, trim=.10, speed=1.17 + i * .043, length=.25)
        # The raw take is centred at 37 Hz. Its upper partials carry the rhythm
        # on small speakers without making the low doublet ring into the next beat.
        layer(below, "heart", at, -28 + i, trim=.10, speed=1.85, low=141, length=.16)
        layer(below, "heart", at + .165 - i * .011, -26 + i, trim=.10, speed=1.74, low=68, length=.17)
    verdict = (334 - 244) / 20
    layer(below, "rend", verdict, -13, trim=.045, speed=.88)
    layer(below, "rib", verdict, -21, trim=.751, speed=.57, length=.71, fade_out=.53, high=4400)
    layer(below, "lash", verdict, -21, trim=.283, speed=.61)
    layer(below, "soul", verdict + .03, -25, trim=.48, speed=1.44, fade_out=1.19)
    layer(below, "drop", 6.05, -30, speed=1.08, fade_out=.26)
    impact_bass(below, verdict, 1.18, 94, 36, .47)
    sides = field(below, depth=.38, dark=True)
    for side, wet in enumerate(sides):
        layer(wet, "bog", .21 + side * .37, -34, trim=1.22, speed=.61 + .28 * side, high=1700, fade_out=.9)
        layer(wet, "names", 2.25 + .34 * side, -33, speed=(-1.09, .91)[side], length=1.64, fade_out=.26)
        layer(wet, "reed", verdict + .08 + .13 * side, -31, speed=1.38 - .38 * side, fade_out=1.03)
        fade(wet, .02, .44)
    finish(preview, "abyss_rend", 244, below, sides)
    monitor(ROOT / "build/abyss-audio/Abyss.wav", preview,
            hush=(4.4, 5), strikes=(78, 184, 280, 334))


if __name__ == "__main__":
    (SOUNDS / "vault").mkdir(exist_ok=True)
    starfire()
    abyss()
