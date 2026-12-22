"""Mix a quiet, uninterrupted suspended-star hum from selected Stable Audio takes."""
import numpy as np
from scipy.signal import resample_poly, welch
from mixing import RATE, SOUNDS, band, encode, frames, source, decode


def loop(name, trim, speed, seconds, overlap, low, high, rms_db):
    size = frames(seconds)
    fade_size = frames(overlap)
    start = frames(trim)
    take = source(name)[start:start + round((size + fade_size) * speed)]
    take = resample_poly(take, 1000, round(speed * 1000))
    take = band(take, low, high)
    if len(take) < size + fade_size:
        raise ValueError(f"Insufficient recording in {name}")
    # Match joins near the same phase and crossfade over a long, quiet section.
    mix = take[:size].copy()
    window = (1 - np.cos(np.linspace(0, np.pi, fade_size))) * .5
    mix[:fade_size] = take[size:size + fade_size] * (1 - window) + take[:fade_size] * window
    mix = np.roll(mix, -fade_size // 2)
    mix -= np.mean(mix)
    return mix * 10 ** (rms_db / 20) / np.sqrt(np.mean(mix ** 2))


def main():
    # Two octaves of the stable field make the low fundamental audible on
    # speakers with limited bass, without a hard synthesized overtone.
    seconds = 4.0
    fundamental = loop("grasp_idle_field", .5, .25, seconds, .48, 42, 100, -32)
    harmonic = loop("grasp_idle_field", .8, .5, seconds, .48, 80, 180, -35)
    texture = loop("grasp_idle_glow", 1.2, .72, seconds, .65, 80, 500, -41)
    mix = fundamental + harmonic + texture
    mix *= 10 ** (-30 / 20) / np.sqrt(np.mean(mix ** 2))
    decoded = encode("grasp_idle", mix)
    charge = decode(SOUNDS / "grasp_charge.ogg")
    rms = 20 * np.log10(np.sqrt(np.mean(decoded ** 2)))
    charge_rms = 20 * np.log10(np.sqrt(np.mean(charge ** 2)))
    peak = 20 * np.log10(np.max(np.abs(resample_poly(decoded, 4, 1))))
    seam = abs(decoded[0] - decoded[-1])
    limit = np.percentile(np.abs(np.diff(decoded)), 99)
    blocks = np.array_split(decoded, 16)
    levels = [20 * np.log10(np.sqrt(np.mean(segment ** 2))) for segment in blocks]
    print(f"Idle {len(decoded)/RATE:.3f}s, {rms:.2f} dBFS RMS, {peak:.2f} dBTP")
    print(f"Charge {charge_rms:.2f} dBFS RMS, idle range {min(levels):.2f} to {max(levels):.2f} dBFS")
    print(f"Loop seam {seam:.7f}, 99th percentile step {limit:.7f}")
    hz, energy = welch(decoded, fs=RATE, nperseg=32768)
    for low, high in ((40, 90), (90, 180), (180, 500)):
        print(f"{low}-{high} Hz: {100 * energy[(hz >= low) & (hz < high)].sum()/energy.sum():.1f}%")
    if not -31 < rms < -29 or peak > -14 or seam > limit or max(levels) - min(levels) > 4:
        raise ValueError("Idle loop exceeds level or seam limits")


if __name__ == "__main__":
    main()
