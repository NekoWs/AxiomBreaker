"""Build Heaven's Decree · Seal's full 4-act audio suite + lateral canyon vault
reflections from local Stable Audio 3 Medium stems."""

import numpy as np
from scipy.io import wavfile
from scipy.signal import resample_poly

from mixing import RATE, ROOT, SOUNDS, band, encode, fade, frames, impact_bass, layer, source


PICKS = {
    "mark": 1,
    "charge": (1, 4),
    "tier": (6, 3),
    "fall": (6, 4),
    "impact": 3,
    "collapse": 2,
}


def bus(seconds):
    return np.zeros(frames(seconds))


def make_loop(stem, start_s, size, overlap, low, high, target_rms_db):
    raw = source(stem)
    start = frames(start_s)
    seg = band(raw[start:start + size + overlap], low, high)
    if len(seg) < size + overlap:
        raise ValueError(f"{stem} is too short at {start_s}s for a {size / RATE:.2f}s loop")
    loop = seg[:size].copy()
    angle = np.linspace(0, np.pi / 2, overlap)
    loop[:overlap] = seg[size:] * np.cos(angle) + seg[:overlap] * np.sin(angle)
    loop = np.roll(loop, -overlap // 2)
    rms = np.sqrt(np.mean(loop ** 2))
    if rms < 1e-7:
        raise ValueError(f"Empty loop slice in {stem} at {start_s}s")
    return loop * (10 ** (target_rms_db / 20) / rms)


def mark():
    mix = bus(0.65)
    layer(mix, f"seal_mark_{PICKS['mark']}", 0.0, -23, trim=0.039, length=0.60,
          low=220, high=6500, fade_in=0.002, fade_out=0.22)
    return mix


def charge():
    seconds = 2.0
    overlap = frames(0.30)
    size = frames(seconds)
    base_stem, air_stem = PICKS["charge"]
    drone = make_loop(f"seal_charge_{base_stem}", 0.55, size, overlap, 55, 900, -32)
    shimmer = make_loop(f"seal_charge_{air_stem}", 2.00, size, overlap, 450, 4800, -39)
    loop = drone + shimmer
    loop *= 10 ** (-31 / 20) / np.sqrt(np.mean(loop ** 2))
    return loop


def tier():
    mix = bus(1.15)
    main_take, bright_take = PICKS["tier"]
    layer(mix, f"seal_tier_{main_take}", 0.0, -20.5, trim=0.0, speed=1.0, length=1.10,
          low=90, high=9000, fade_in=0.002, fade_out=0.30)
    layer(mix, f"seal_tier_{bright_take}", 0.0, -26.5, trim=0.017, speed=1.0, length=0.60,
          low=1200, high=9500, fade_in=0.002, fade_out=0.22)
    return mix


def unfold():
    # Act 1 (0.00-0.55s): Rapid upward unfolding of celestial rings & cascading sky seals.
    # Rising radiant air rush + crystalline astrolabe blooms, zero blade-cutting sound.
    mix = bus(0.75)
    layer(mix, "grasp_flash_air_v3", 0.0, -20, trim=0.02, speed=1.25, length=0.55,
          low=160, high=8500, fade_in=0.008, fade_out=0.18)
    layer(mix, "grasp_energy_bloom_v3", 0.02, -21, trim=0.05, speed=1.35, length=0.65,
          low=240, high=9500, fade_in=0.012, fade_out=0.22)
    layer(mix, "astral", 0.04, -24, trim=0.15, speed=1.45, length=0.62,
          low=420, high=9200, fade_in=0.02, fade_out=0.22)
    layer(mix, "halo", 0.08, -26, trim=0.10, speed=1.25, length=0.60,
          low=320, high=7500, fade_in=0.03, fade_out=0.24)
    return mix


def fall():
    # Act 2 (0.50-1.10s, 0.60s dive): Accelerating heavy aerodynamic plunge.
    mix = bus(0.62)
    main_take, heavy_take = PICKS["fall"]
    layer(mix, f"seal_fall_{main_take}", 0.0, -18.5, trim=0.26, speed=1.85, length=0.60,
          low=45, high=7200, fade_in=0.03, fade_out=0.03)
    layer(mix, f"seal_fall_{heavy_take}", 0.04, -22.5, trim=0.55, speed=1.50, length=0.56,
          low=42, high=2400, fade_in=0.035, fade_out=0.03)
    return mix


def shatter():
    # Act 2 progressive sky-seal break: razor crystalline ring shatter + tight sonic punch.
    mix = bus(0.55)
    layer(mix, "shards", 0.0, -21, trim=0.02, speed=1.35, length=0.48,
          low=650, high=10500, fade_in=0.002, fade_out=0.18)
    layer(mix, "rift_crystal", 0.0, -24, trim=0.01, speed=1.25, length=0.45,
          low=1100, high=9800, fade_in=0.002, fade_out=0.16)
    layer(mix, "grasp_contact_thud_v3", 0.0, -23, trim=0.005, speed=1.2, length=0.22,
          low=55, high=1800, fade_in=0.001, fade_out=0.08)
    return mix


def impact():
    # Act 3 onset (tick 22): Hard, tight, heavy piercing slam into bedrock; decays cleanly
    # by 0.74 s so the final 30 ms vacuum pause before Act 4 eruption is dead silent!
    mix = bus(0.75)
    layer(mix, f"seal_impact_{PICKS['impact']}", 0.0, -17.0, trim=0.024, length=0.72,
          low=45, high=10500, fade_in=0.001, fade_out=0.28)
    layer(mix, "shockwave", 0.0, -22.5, trim=0.008, speed=1.12, length=0.68,
          low=48, high=2400, fade_in=0.001, fade_out=0.25)
    impact_bass(mix, 0.0, 0.28, 110, 42, 0.20)
    return mix


def quake():
    # Act 3 (ticks 22..38 = 0.80s): Earth suffering internal injury — escalating subterranean rock
    # fracture & rising rumble, then sudden inward vacuum breath + 32 ms dead silence before core eruption!
    mix = bus(0.80)
    layer(mix, "basalt", 0.0, -20.5, trim=0.35, speed=1.05, length=0.64,
          low=45, high=2200, fade_in=0.04, fade_out=0.05)
    layer(mix, "fracture", 0.06, -22.5, trim=0.12, speed=0.95, length=0.56,
          low=110, high=3800, fade_in=0.03, fade_out=0.06)
    layer(mix, "quarry", 0.22, -21.5, trim=0.035, speed=0.88, length=0.43,
          low=75, high=2800, fade_in=0.04, fade_out=0.05)
    ramp = frames(0.62)
    mix[:ramp] *= np.linspace(0.55, 1.30, ramp)
    layer(mix, "vacuum", 0.55, -21, trim=0.08, speed=1.50, length=0.21,
          low=65, high=4200, fade_in=0.015, fade_out=0.02)
    layer(mix, "grasp_flash_intake_v3", 0.57, -23, trim=0.06, speed=1.55, length=0.19,
          low=140, high=6500, fade_in=0.015, fade_out=0.018)
    cut = frames(0.768)
    fn = frames(0.016)
    mix[cut - fn:cut] *= np.cos(np.linspace(0, np.pi / 2, fn)) ** 2
    mix[cut:] = 0.0
    return mix


def erupt():
    # Act 4 (tick 38): CATACLYSMIC PLANETARY CORE ERUPTION!!
    mix = bus(6.2)
    layer(mix, f"seal_impact_{PICKS['impact']}", 0.0, -15.5, trim=0.024, length=5.9,
          low=36, high=11500, fade_in=0.001, fade_out=1.2)
    layer(mix, "grasp_blast_v4_wave", 0.0, -18.5, trim=0.004, speed=1.0, length=5.4,
          low=34, high=3600, fade_in=0.001, fade_out=1.3)
    layer(mix, "grasp_blast_v4_eruption", 0.0, -21.0, trim=0.004, speed=0.98, length=5.2,
          low=38, high=2600, fade_in=0.001, fade_out=1.3)
    layer(mix, "gong", 0.010, -26.0, trim=0.012, speed=0.84, length=3.8,
          low=100, high=4800, fade_in=0.008, fade_out=1.1)
    impact_bass(mix, 0.0, 0.56, 118, 26, 0.22)
    return mix


def erupt_left():
    mix = bus(6.5)
    layer(mix, "grasp_blast_v4_velvet_tail", 0.020, -19.5, trim=0.05, speed=1.0, length=6.2,
          low=36, high=2900, fade_in=0.015, fade_out=1.5)
    layer(mix, "seal_impact_1", 0.032, -23.0, trim=0.04, speed=0.95, length=5.5,
          low=60, high=4400, fade_in=0.022, fade_out=1.4)
    layer(mix, "thunder", 0.085, -25.5, trim=0.14, speed=0.80, length=3.9,
          low=42, high=1800, fade_in=0.04, fade_out=1.2)
    return mix


def erupt_right():
    mix = bus(6.5)
    layer(mix, "grasp_blast_v4_pressure_tail", 0.026, -19.5, trim=0.08, speed=1.0, length=6.2,
          low=36, high=2900, fade_in=0.018, fade_out=1.5)
    layer(mix, "seal_impact_2", 0.038, -23.0, trim=0.03, speed=1.04, length=5.5,
          low=70, high=4600, fade_in=0.022, fade_out=1.4)
    layer(mix, "gong", 0.060, -28.0, trim=0.04, speed=0.89, length=3.6,
          low=135, high=4400, fade_in=0.03, fade_out=1.2)
    return mix


def collapse():
    mix = bus(5.6)
    layer(mix, f"seal_collapse_{PICKS['collapse']}", 0.0, -18.0, trim=0.025, length=5.50,
          low=46, high=4200, fade_in=0.006, fade_out=1.35)
    layer(mix, "quarry", 0.03, -24.5, trim=0.035, speed=0.82, length=0.90,
          low=90, high=3200, fade_in=0.008, fade_out=0.28)
    layer(mix, "thunder", 0.10, -25.0, trim=0.125, speed=0.85, length=2.60,
          low=48, high=1600, fade_in=0.03, fade_out=0.80)
    return mix


def peak_db(samples):
    return 20 * np.log10(np.max(np.abs(resample_poly(samples, 4, 1))))


def main():
    (SOUNDS / "vault").mkdir(parents=True, exist_ok=True)
    rendered = {}
    targets = [
        ("seal_mark", "mark", mark),
        ("seal_charge", "charge", charge),
        ("seal_tier", "tier", tier),
        ("seal_unfold", "unfold", unfold),
        ("seal_fall", "fall", fall),
        ("seal_shatter", "shatter", shatter),
        ("seal_impact", "impact", impact),
        ("seal_quake", "quake", quake),
        ("seal_erupt", "erupt", erupt),
        ("vault/seal_erupt_left", "erupt_left", erupt_left),
        ("vault/seal_erupt_right", "erupt_right", erupt_right),
        ("seal_collapse", "collapse", collapse),
    ]
    for ogg_name, key, render in targets:
        mix = render()
        if key not in ("charge", "quake"):
            fade(mix, 0.001 if key in ("impact", "erupt", "shatter") else 0.002, 0.02)
        decoded = encode(ogg_name, mix)
        peak = peak_db(decoded)
        rms = 10 * np.log10(np.mean(decoded ** 2))
        print(f"{ogg_name:24} {len(decoded)/RATE:.3f} s  {peak:6.2f} dBTP  {rms:6.2f} dBFS")
        if peak > -3.0:
            raise ValueError(f"{ogg_name} exceeds -3 dBTP ({peak:.2f})")
        rendered[key] = decoded

    loop = rendered["charge"]
    seam = abs(loop[0] - loop[-1])
    reference = np.percentile(np.abs(np.diff(loop)), 99)
    print(f"Loop seam {seam:.5f}; 99th-percentile sample step {reference:.5f}")
    if seam > reference:
        raise ValueError("seal_charge loop discontinuity")

    # True stereo 4-act full timeline (11.2 s):
    # 0.00-2.50s: locked charge + 3 tier rings + max wave
    # 2.50-3.00s: Act 1 upward seal unfolding
    # 3.00-3.60s: Act 2 falling monolith + 5 rapid sky seal shatters!
    # 3.60-4.40s: Act 3 initial slam + inner-injury quake + vacuum breath
    # 4.40s+:     Act 4 CATACLYSMIC CORE ERUPTION + stereo canyon vault + collapse!
    total_s = 11.2
    left = bus(total_s)
    right = bus(total_s)

    def place(key, at_s, gain_l, gain_r=None, max_s=None):
        if gain_r is None:
            gain_r = gain_l
        s = frames(at_s)
        clip = rendered[key]
        if max_s is not None:
            clip = clip[:frames(max_s)]
        end = min(len(left), s + len(clip))
        left[s:end] += clip[:end - s] * gain_l
        right[s:end] += clip[:end - s] * gain_r

    def place_loop(key, at_s, dur_s, gain):
        clip = rendered[key]
        target_n = frames(dur_s)
        buf = np.zeros(target_n)
        pos = 0
        while pos < target_n:
            take = min(len(clip), target_n - pos)
            buf[pos:pos + take] = clip[:take]
            pos += take
        s = frames(at_s)
        end = min(len(left), s + len(buf))
        left[s:end] += buf[:end - s] * gain
        right[s:end] += buf[:end - s] * gain

    place("mark", 0.0, 0.85)
    place_loop("charge", 0.0, 2.5, 0.65)
    place("tier", 0.70, 0.90)
    place("tier", 1.50, 0.90)
    place("tier", 2.40, 1.00)
    place("unfold", 2.50, 0.96)
    place("fall", 3.00, 0.92)
    for idx, t_s in enumerate((3.16, 3.28, 3.38, 3.46, 3.53)):
        place("shatter", t_s, 0.72 + 0.05 * idx)
    place("impact", 3.60, 0.96)
    place("quake", 3.60, 0.96)
    place("erupt", 4.40, 1.00)
    place("erupt_left", 4.40, 0.80, 0.20)
    place("erupt_right", 4.40, 0.20, 0.80)
    place("collapse", 4.40, 0.88)

    combo_peak = max(peak_db(left), peak_db(right))
    print(f"Full 4-act stereo timeline peak: {combo_peak:.2f} dBTP")
    if combo_peak > -1.0:
        raise ValueError(f"Full timeline clips ({combo_peak:.2f} dBTP)")

    preview_dir = ROOT / "build/seal-audio"
    preview_dir.mkdir(parents=True, exist_ok=True)
    stereo = np.stack([left, right], axis=1)
    wavfile.write(preview_dir / "Seal.wav", RATE, np.clip(stereo * 32767.0, -32768, 32767).astype(np.int16))
    print(f"Wrote stereo preview: {preview_dir / 'Seal.wav'}")


if __name__ == "__main__":
    main()
