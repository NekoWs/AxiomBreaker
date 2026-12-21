"""Mix fourteen Stable Audio takes into eleven direct cues and two reflections."""

import numpy as np
import subprocess
from scipy.signal import resample_poly

from mixing import RATE, decode, fade, frames, impact_bass, layer, SOUNDS
from synthesize_grasp import bus, clock, loop_layer, peak_db, ring


def one(name, seconds, db, low, high, *, length=None, trim=0, speed=1, tail=.085):
    mix = bus(seconds)
    layer(mix, "grasp_" + name + "_v3", 0, db, trim=trim, speed=speed, length=length,
          low=low, high=high, fade_in=.002, fade_out=tail)
    return mix


def lock():
    mix = one("lock", .65, -14, 420, 14500, tail=.17)
    ring(mix, .018, [(1320,.45,.12), (2380,.25,.08), (4350,.13,.05)], .045, 1)
    return mix


def tremor():
    mix = one("tremor", .35, -17, 29, 1700, speed=1.12, tail=.12)
    impact_bass(mix, 0, .32, 91, 36, .18)
    return mix


def lift():
    return loop_layer("grasp_lift_v3", .22, 51, 7600, -27)


def sever():
    mix = one("sever", 2.2, -10, 32, 15000, tail=.62)
    layer(mix, "grasp_sever_v3", .014, -16, speed=.77, low=29, high=340,
          fade_in=.004, fade_out=.6)
    impact_bass(mix, .003, .88, 108, 34, .19)
    return mix


def ceiling():
    mix = one("ceiling", .80, -13, 90, 15000, tail=.25)
    impact_bass(mix, .002, .36, 175, 56, .17)
    return mix


def land():
    mix = one("land", 1.50, -13, 40, 14200, tail=.48)
    impact_bass(mix, 0, .54, 133, 48, .13)
    return mix


def charge():
    return loop_layer("grasp_charge_v3", .24, 86, 14000, -25)


def ready():
    mix = one("ready", 1.2, -15, 780, 15400, tail=.36)
    ring(mix, .005, [(1760,.42,.37), (2640,.32,.29), (3520,.21,.25), (5280,.09,.14)], .10, 1.1)
    return mix


def fire():
    mix = bus(3.0)
    layer(mix, "grasp_launch_wake_v3", 0, -18, speed=-1.03, length=.10,
          low=220, high=9200, fade_in=.060, fade_out=.011)
    layer(mix, "grasp_launch_accent_v3", .095, -8, length=1.65,
          low=90, high=15500, fade_in=.001, fade_out=.49)
    layer(mix, "grasp_launch_wake_v3", .103, -13, speed=.97, length=2.4,
          low=85, high=14500, fade_in=.007, fade_out=.76)
    layer(mix, "grasp_fire_v3", .105, -20, speed=.95, length=1.7,
          low=120, high=13500, fade_in=.009, fade_out=.65)
    impact_bass(mix, .10, .35, 166, 40, .20)
    t = clock(3.0)
    # Retain the initial release and its Doppler tail through arrival,
    # but avoid competing with the following detonation.
    return mix * (1 - .53 * np.clip((t - .42) / .35, 0, 1))


def sonic():
    mix = one("sonic", .70, -15, 70, 14600, tail=.07)
    impact_bass(mix, 0, .23, 132, 43, .11)
    layer(mix, "grasp_sonic_v3", .13, -25, speed=-.84, low=100, high=9300,
          fade_in=.28, fade_out=.075)
    fade(mix, .002, .075)
    mix[-frames(.018):] = .0
    return mix


def blast():
    mix = one("blast", 7.4, -9, 26, 16000, tail=1.1)
    layer(mix, "grasp_blast_v3", .043, -12, speed=.83, low=27, high=950,
          fade_in=.012, fade_out=1.25)
    layer(mix, "grasp_sever_v3", .006, -20, length=.9, low=150, high=14500,
          fade_in=.002, fade_out=.37)
    layer(mix, "grasp_blast_celestial_v3", .018, -16, length=6.8, low=700, high=15500,
          fade_in=.007, fade_out=1.35)
    impact_bass(mix, 0, .78, 116, 31, .25)
    return mix


def reflection(left):
    mix = bus(7.4)
    layer(mix, "grasp_blast_v3", .19 if left else .32, -23, trim=.17 if left else .47,
          speed=.88 if left else .78, low=61, high=2450 if left else 3020,
          fade_in=.12, fade_out=1.38)
    layer(mix, "grasp_blast_v3", .43 if left else .56, -30, trim=.62 if left else .31,
          speed=.67 if left else .73, low=110, high=5700 if left else 4480,
          fade_in=.31, fade_out=1.43)
    # Reserve headroom where the stereo reflections coincide with the
    # strongest direct strike at the new, later detonation timestamp.
    return mix * .72


def render_cue(name, mix, loop=False):
    if not loop:
        fade(mix, .002, .025)
        mix = (.63 if name == "blast" else .52) * np.tanh(mix / .36)
        limit = -5 if name == "blast" else -8 if name == "sonic" else -6
        peak = peak_db(mix)
        if peak > limit:
            mix *= 10 ** ((limit - peak) / 20)
        if name == "fire":
            mix *= .76
            mix *= 1 - .16 * np.clip((clock(3.0) - .37) / .32, 0, 1)
        elif name == "sonic":
            # Preserve the leading crack. Taper the reverse suction before
            # a latency-compensated collapse can land on its loudest part.
            t = clock(.70)
            mix *= 1 + 1.95 * np.clip((.39 - t) / .25, 0, 1)
            mix *= 1 - .72 * np.clip((t - .146) / .31, 0, 1)
    path = SOUNDS / ((name if name.startswith("vault/") else "grasp_" + name) + ".ogg")
    subprocess.run(["ffmpeg", "-nostdin", "-loglevel", "error", "-y", "-f", "f32le",
                    "-ar", str(RATE), "-ac", "1", "-i", "-", "-c:a", "libvorbis",
                    "-q:a", "8", "-fflags", "+bitexact", str(path)],
                   input=mix.astype("<f4").tobytes(), check=True)
    duration = int(subprocess.check_output(["ffprobe", "-v", "error", "-show_entries",
                   "stream=duration_ts", "-of", "csv=p=0", str(path)]))
    if duration != len(mix):
        raise ValueError(f"Unexpected Vorbis duration for {name}")
    decoded = decode(path)
    # Some short files end with Vorbis overlap padding in ffmpeg's
    # decoder. The granule position is validated separately above.
    if abs(len(decoded) - duration) > 1024:
        raise ValueError(f"Unexpected Vorbis decode length for {name}")
    decoded = np.pad(decoded[:duration], (0, max(0, duration - len(decoded))))
    peak = peak_db(decoded)
    rms = 10 * np.log10(np.mean(decoded ** 2))
    print(f"{name:24} {len(decoded) / RATE:.3f}s  {peak:.2f}dBTP  RMS {rms:.2f}dBFS")
    if not np.isfinite(peak) or peak > -3 or rms < -48:
        raise ValueError(f"Invalid cue {name}")
    if loop and abs(decoded[0] - decoded[-1]) > np.percentile(np.abs(np.diff(decoded)), 99):
        raise ValueError(f"Loop seam in {name}")
    if name == "sonic" and np.max(np.abs(decoded[-frames(.010):])) > .006:
        raise ValueError("Sonic peak tail exceeds the allowed level")
    return decoded


def check_release(rendered):
    """Sum decoded launch, impact pressure, detonation and reflections."""
    def pitched(samples, speed):
        positions = np.arange(0, len(samples), speed)
        return resample_poly(np.interp(positions, np.arange(len(samples)), samples), 4, 1)

    direct = rendered["blast"]
    left = rendered["vault/grasp_blast_left"]
    right = rendered["vault/grasp_blast_right"]
    channels = (direct + .75 * left + .12 * right, direct + .75 * right + .12 * left,
                direct + .75 * (left + right))
    sonic = pitched(rendered["sonic"], 1.0)
    worst = (-np.inf, 0, 0, 0)
    # GraspShotTiming keeps the two-tick windup intact. Include every
    # compressed contact/detonation pair, plus the full synthetic timeline.
    timings = {(2 + int(np.ceil((flight - 2) * (duration - 2) / (flight + 12))), duration)
               for flight in range(5, 10) for duration in range(3, flight + 15)}
    # Match Grasp.power: a full 32³ cube now reaches the pitch floor.
    for count in (1, 27, 81, 243, 729, 4913, 8192, 16384, 24576, 32768):
        power = .24 + .76 * min(1, (np.cbrt(count) - 1) / 31) ** .68
        shot = pitched(rendered["fire"], 1.03 - .1 * power)
        for channel in channels:
            blast = pitched(channel, 1.02 - .12 * power)
            for ticks, detonation in timings:
                arrival = ticks * 4 * frames(.05)
                impact = detonation * 4 * frames(.05)
                mixed = np.zeros(max(len(shot), arrival + len(sonic), impact + len(blast)))
                gain = .50 if detonation < 10 else 1.
                mixed[:len(shot)] += shot * gain
                mixed[arrival:arrival + len(sonic)] += sonic * gain
                mixed[impact:impact + len(blast)] += blast
                worst = max(worst, (20 * np.log10(np.max(np.abs(mixed))), count, ticks, detonation))
    print(f"{len(timings)} timing pairs with sonic and reflections: " +
          "%.2fdBTP (%d blocks, contact at %d, detonation at %d)" % worst)
    if worst[0] >= -1:
        raise ValueError("Concurrent release, sonic and blast cues exceed peak budget")


def main():
    rendered = {cue.__name__: render_cue(cue.__name__, cue(), cue in (lift, charge))
                for cue in (lock, tremor, lift, sever, ceiling, land, charge, ready, fire, sonic, blast)}
    for left in (True, False):
        name = "vault/grasp_blast_" + ("left" if left else "right")
        rendered[name] = render_cue(name, reflection(left))
    power_delta = 10 * np.log10(np.mean(rendered["blast"] ** 2) / np.mean(rendered["fire"] ** 2))
    print(f"Blast average level above launch: {power_delta:.2f}dB")
    if not 9 <= power_delta <= 14:
        raise ValueError("Launch and detonation contrast outside the desired range")
    check_release(rendered)


if __name__ == "__main__":
    main()
