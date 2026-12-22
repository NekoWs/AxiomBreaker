"""Mix Stable Audio takes into eleven direct cues and two reflections."""

import argparse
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
    body = loop_layer("grasp_charge_low_v3", .69, 47, 2350, -28)
    return body + loop_layer("grasp_charge_wind_v3", .21, 120, 2460, -33)


def ready():
    # Reverse only the soft lead-in of the air take. Its original loud
    # stop would sound like a second impact over the release.
    mix = bus(.86)
    layer(mix, "grasp_flash_body_v3", 0, -18, trim=.273, length=.81, speed=-.63,
          low=60, high=7200, fade_in=.024, fade_out=.27)
    layer(mix, "grasp_flash_air_v3", 0, -20, trim=.31, length=.80, speed=.61,
          low=700, high=7900, fade_in=.023, fade_out=.28)
    layer(mix, "grasp_charge_low_v3", .014, -21, trim=2.29, length=.83, speed=.82,
          low=44, high=610, fade_in=.026, fade_out=.54)
    layer(mix, "grasp_optical_flash_v3", 0, -33, trim=.045, speed=.82,
          low=2400, high=8000, fade_in=.008, fade_out=.34)
    return mix


def fire():
    mix = bus(3.0)
    layer(mix, "grasp_energy_contact_v3", 0, -21, trim=.2, speed=-1.03, length=.10,
          low=95, high=4200, fade_in=.058, fade_out=.012)
    layer(mix, "grasp_energy_launch_v3", .095, -8, trim=.045, length=2.5,
          low=60, high=12500, fade_in=.002, fade_out=.65)
    layer(mix, "grasp_energy_launch_v3", .103, -15, trim=.045, speed=.82, length=1.46,
          low=35, high=510, fade_in=.006, fade_out=.58)
    impact_bass(mix, .10, .35, 149, 38, .24)
    t = clock(3.0)
    # Retain the initial release and its Doppler tail through arrival,
    # but avoid competing with the following detonation.
    return mix * (1 - .53 * np.clip((t - .42) / .35, 0, 1))


def sonic():
    mix = one("contact_thud", .70, -12, 32, 7200, trim=.037, tail=.09)
    impact_bass(mix, 0, .24, 172, 37, .21)
    layer(mix, "grasp_flash_intake_v3", 0, -16, trim=.067, length=.45, speed=-1.03,
          low=125, high=6100, fade_in=.003, fade_out=.13)
    layer(mix, "grasp_flash_body_v3", .10, -15, trim=.25, length=.56, speed=1.06,
          low=85, high=6100, fade_in=.24, fade_out=.045)
    fade(mix, .002, .059)
    mix[-frames(.018):] = .0
    return mix


def blast():
    mix = bus(7.4)
    layer(mix, "grasp_blast_v4_wave", 0, -10, trim=.008, low=32, high=10500,
          fade_in=.002, fade_out=.6)
    layer(mix, "grasp_blast_v4_eruption", 0, -8.5, trim=.008, low=29, high=360,
          fade_in=.01, fade_out=.8)
    # Keep the initial bloom. The take swells a second time about a second
    # in, producing a pronounced pitch sweep after the impact.
    layer(mix, "grasp_blast_v4_space_tail", .11, -17, trim=.04, length=.97, low=75, high=4200,
          fade_in=.15, fade_out=.58)
    # A look-ahead limiter leaves the individual pressure oscillations intact
    # and lets the spatial tail decay naturally after the leading shock.
    mix *= 10 ** ((3 - peak_db(mix)) / 20)
    limited = subprocess.check_output(
        ["ffmpeg", "-nostdin", "-loglevel", "error", "-f", "f32le", "-ar", str(RATE),
         "-ac", "1", "-i", "-", "-af", "alimiter=limit=0.50:attack=5:release=50:level=0:latency=1",
         "-f", "f32le", "-"], input=mix.astype("<f4").tobytes())
    mix = np.frombuffer(limited, dtype="<f4").astype(float)
    fade(mix, .002, .8)
    return mix


def reflection(left):
    mix = bus(7.4)
    name = "grasp_blast_v4_velvet_tail" if left else "grasp_blast_v4_pressure_tail"
    layer(mix, name, .19 if left else .34, -20, trim=.11 if left else .22,
          low=110, high=3600 if left else 5200, fade_in=.10, fade_out=.9)
    layer(mix, "grasp_blast_v4_space_tail", .40 if left else .51, -29,
          trim=2.53 if left else 2.77, low=85, high=1800, fade_in=.28, fade_out=.9)
    fade(mix, .002, .8)
    return mix * .5


def render_cue(name, mix, loop=False):
    if not loop and name != "blast" and not name.startswith("vault/"):
        fade(mix, .002, .025)
        mix = .52 * np.tanh(mix / .36)
        limit = -8 if name == "sonic" else -6
        peak = peak_db(mix)
        if peak > limit:
            mix *= 10 ** ((limit - peak) / 20)
        if name == "fire":
            mix *= .76
            mix *= 1 - .16 * np.clip((clock(3.0) - .37) / .32, 0, 1)
        elif name == "ready":
            # Leave space for an immediate throw. The air continues to
            # decay after the pulse, without masking the pressure transient.
            mix *= .81 * (1 - .75 * np.clip((clock(.86) - .085) / .23, 0, 1))
        elif name == "sonic":
            # The new contact take carries its own strong leading shock.
            # Keep the reverse suction underneath even if latency compresses
            # the time until detonation.
            t = clock(.70)
            mix *= .85 * (1 - .72 * np.clip((t - .146) / .31, 0, 1))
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
    star = pitched(rendered["ready"], 1.0)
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
                gain = .38 if detonation < 10 else 1.
                mixed[:len(shot)] += shot * gain
                if detonation >= 8:  # GraspShotTiming.separateContact
                    mixed[arrival:arrival + len(sonic)] += sonic * gain
                mixed[impact:impact + len(blast)] += blast
                worst = max(worst, (20 * np.log10(np.max(np.abs(mixed))), count, ticks, detonation))
                # Releasing immediately after the ready cue can leave its
                # quiet optical bloom audible under the launch.
                for offset in range(0, len(star), 4 * frames(.05)):
                    remaining = star[offset:]
                    peak = np.max(np.abs(mixed[:len(remaining)] + remaining))
                    worst = max(worst, (20 * np.log10(peak), count, ticks, detonation))
    print(f"{len(timings)} timing pairs with sonic and reflections: " +
          "%.2fdBTP (%d blocks, contact at %d, detonation at %d)" % worst)
    if worst[0] >= -1:
        raise ValueError("Concurrent release, sonic and blast cues exceed peak budget")


def check_ready(rendered):
    # Tone.volume is about .04 at full charge. Include the preceding tick
    # and varying loop phase at the instant the ready cue starts.
    cue = rendered["ready"]
    loop = rendered["charge"]
    t = np.arange(len(cue)) / RATE
    envelope = .12 - .08 * np.minimum(1., t / .05)
    worst = -np.inf
    position = np.arange(len(cue)) * 1.45
    for i in range(0, len(loop), frames(.025)):
        positions = (position + i) % len(loop)
        tail = np.interp(positions, np.arange(len(loop)), loop)
        worst = max(worst, peak_db(cue + tail * envelope))
    print(f"Ready flash with residual charging loop: {worst:.2f}dBTP")
    if worst >= -1:
        raise ValueError("Ready flash overlaps charging tone")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--blast-only", action="store_true",
                        help="Replace only the blast and its two reflections")
    args = parser.parse_args()
    if args.blast_only:
        rendered = {name: decode(SOUNDS / f"grasp_{name}.ogg")
                    for name in ("charge", "ready", "fire", "sonic")}
    else:
        rendered = {cue.__name__: render_cue(cue.__name__, cue(), cue in (lift, charge))
                    for cue in (lock, tremor, lift, sever, ceiling, land, charge, ready, fire, sonic)}
    rendered["blast"] = render_cue("blast", blast())
    for left in (True, False):
        name = "vault/grasp_blast_" + ("left" if left else "right")
        rendered[name] = render_cue(name, reflection(left))
    for seconds in (.2, 1.):
        start = slice(0, frames(seconds))
        power_delta = 10 * np.log10(np.mean(rendered["blast"][start] ** 2) /
                                     np.mean(rendered["fire"][start] ** 2))
        print(f"Blast level above launch in first {seconds:g}s: {power_delta:.2f}dB")
        if power_delta < 3:
            raise ValueError("Launch and detonation contrast outside the desired range")
    check_release(rendered)
    check_ready(rendered)


if __name__ == "__main__":
    main()
