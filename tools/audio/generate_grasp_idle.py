"""Generate suspended-star idle sound takes via the local Stable Audio 3 API."""
import argparse
import json
from pathlib import Path
import subprocess
import time
from urllib.request import Request, urlopen

from generate_grasp_v3 import workflow

TAKES = [
    ("grasp_idle_mass", 8.0, "A sustained steady deep warm resonant hum of a tiny sun suspended motionless by a magical force field. Smooth coherent rounded low pitched vibration with rich soft lower midrange harmonics, extremely subtle airy texture like radiant pressure, gentle constant intensity and pitch over the whole recording. No rhythm, music, melody, attack, swell, sweep, metallic ringing, sparks, crackles, distortion or high whistle.", 86122601),
    ("grasp_idle_field", 8.0, "A stationary ball of pure cosmic energy held in the open air, a peaceful constant deep soft humming resonance. Full warm physical chest resonance and smooth rounded audible harmonic body, delicate unfocused airy undertone. An isolated continuous sustained sound effect with stable pitch and volume. No music, voices, motor, electricity crackling, harsh buzz, melody, pulses or sweeping pitch.", 86122602),
    ("grasp_idle_core", 8.0, "An ethereal celestial low-frequency hum, the continuous resonance of a perfectly stable luminous star floating in silence. Warm dark velvety harmonic sound, a rich gentle tone together with an extremely soft spacious low-mid air resonance, stationary and placid throughout. No music, voices, insect noise, machinery, hiss, raspy buzz, shrill tones, sudden events or pitch changes.", 86122603),
    ("grasp_idle_glow", 8.0, "Isolated cinematic sound effect of holding a stable orb of immense magical energy, extremely even sustained dark low hum with rounded soft second harmonics, warm low mid body and very faint textured air. A constant stationary sound like a deep soft vowel with no human voice. No melody, music, singing, transients, sizzling, static, metallic ringing or pitch movement.", 86122604),
]

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", required=True, type=Path, help="ComfyUI output directory")
    parser.add_argument("--destination", required=True, type=Path, help="Directory for mono FLAC candidates")
    parser.add_argument("--url", default="http://127.0.0.1:8193")
    args = parser.parse_args()
    args.destination.mkdir(parents=True, exist_ok=True)

    def api(path, payload=None):
        body = json.dumps(payload).encode() if payload is not None else None
        with urlopen(Request(args.url + path, body, {"Content-Type": "application/json"}), timeout=15) as response:
            return json.load(response)

    for name, seconds, prompt, seed in TAKES:
        destination = args.destination / (name + ".flac")
        if destination.exists():
            continue
        job = api("/prompt", {"prompt": workflow(name, seconds, prompt, seed)})["prompt_id"]
        print(f"{name}: queued seed {seed}", flush=True)
        deadline = time.monotonic() + 300
        while time.monotonic() < deadline:
            history = api("/history/" + job)
            if job in history:
                result = history[job]
                if result["status"]["status_str"] != "success":
                    raise RuntimeError(result["status"])
                audio = next(item for items in result["outputs"]["57"].values()
                             for item in items if isinstance(item, dict) and item.get("filename"))
                source = args.output / audio["subfolder"] / audio["filename"]
                subprocess.run(["ffmpeg", "-v", "error", "-nostdin", "-n", "-i", str(source),
                                "-map_metadata", "0", "-af", "pan=mono|c0=0.44*c0+0.44*c1,aresample=48000",
                                "-sample_fmt", "s16", str(destination)], check=True)
                print(f"{name}: {destination.stat().st_size} bytes", flush=True)
                break
            time.sleep(1)
        else:
            raise TimeoutError(name)

if __name__ == "__main__":
    main()
