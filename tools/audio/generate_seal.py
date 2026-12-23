"""Generate Heaven's Decree · Seal candidate stems via local Stable Audio ComfyUI."""

import argparse
import json
from pathlib import Path
import subprocess
import time
from urllib.request import Request, urlopen


TAKES = Path(__file__).with_name("stable-audio")
BASE_SEED = 86123101
TAKES_PER_CUE = 3

CUES = [
    ("mark", 1.0,
     "Single crystalline pluck and brief resonant bronze chime as a sacred golden seal illuminates on stone. "
     "Crisp metallic transient right at zero with a clean warm shimmering overtone decaying neatly before one second. "
     "Isolated cinematic sound effect. No music, melody, voices, drums, or long cavern echo."),
    ("charge", 4.0,
     "Sustained even loopable deep bronze resonance drone layered with slowly rising ethereal celestial harmonics "
     "as a giant floating sigil expands in power. Steady hypnotic low-mid weight and clean airy overtones, "
     "mechanically smooth texture, no sharp transients, no sudden impacts, no melody. "
     "Isolated cinematic sound effect. No music, voices, screams, distortion, or clipping."),
    ("tier", 1.5,
     "One bright authoritative brass-bronze bell harmonic flash paired with a tight short deep low-frequency thump "
     "as a concentric magic ring locks into place. Clean shimmering metallic ring decaying smoothly within one second. "
     "Isolated cinematic sound effect. No music, melody, voices, digital beep, or muddy boom."),
    ("fall", 1.5,
     "Colossal impossibly heavy celestial disc plummeting rapidly from the sky, compressing air into a fierce "
     "accelerating rushing howl whose pitch drops deeper as it approaches the ground. Tight turbulent wind pressure "
     "building tension continuously, stops sharply before any crash. "
     "Isolated cinematic sound effect. No impact, explosion, music, voices, siren, or clipping."),
    ("impact", 6.0,
     "Catastrophic giant golden bronze seal slamming violently flat onto bedrock exactly at time zero. "
     "Extremely hard dry instantaneous pressure transient, crushing chest-deep sub-bass boom, heavy rock strata "
     "fracturing around the edges, and a solemn vast bronze bell harmonic tail fading gracefully across a canyon. "
     "Isolated cinematic sound effect. No music, melody, voices, chemical explosion, fire crackle, or distortion."),
    ("collapse", 6.0,
     "Massive circular expanse of solid earth and stone collapsing downward together. Deep rolling tectonic low-frequency "
     "rumble, heavy cascading gravel and rockfall, broad distant thunder reverberation fading smoothly over six seconds. "
     "Warm organic acoustic weight and huge open-air scale. "
     "Isolated cinematic sound effect. No music, melody, voices, metallic ringing, laser, or clipping."),
]


ROUND2_BASE_SEED = 86123201
ROUND2_CUES = [
    ("charge", 6.0,
     "Continuous unwavering loopable deep resonant bronze bell drone blended with delicate sustained high airy "
     "crystalline harmonic shimmer hovering at constant loudness from start to finish. Steady hypnotic warm low-mid "
     "weight around 120 to 300 Hz paired with luminous celestial overtones around 1 to 4 kHz, completely flat steady "
     "amplitude across the full duration, no fade in, no fade out, no sudden hit, no melody, no rhythmic pulsing. "
     "Isolated cinematic sound effect. No music, voices, choir, screams, distortion, or silence."),
    ("tier", 1.5,
     "Single authoritative resonant temple bronze bell strike paired with a tight punchy short low-frequency stone "
     "lock thump right at time zero. Rich warm fundamental around 200 to 400 Hz with bright gleaming brass harmonic "
     "shimmer up to 6 kHz, decaying cleanly within 1.1 seconds. "
     "Isolated cinematic sound effect. No double hit, music, melody, voices, electronic beep, sustained hum, or muddy boom."),
    ("fall", 2.0,
     "Pure non-vocal aerodynamic whoosh of a massive heavy flat stone slab dropping swiftly downward through open air. "
     "Broadband rushing wind turbulence and deep rushing air pressure sweeping smoothly downward in pitch and building "
     "intensity, strictly mechanical wind noise only, cuts off cleanly before hitting the ground. "
     "Isolated cinematic sound effect. No howl, scream, shriek, roar, voices, choir, vocal formant, impact, explosion, "
     "thunder, siren, or music."),
]


def workflow(stem, seconds, prompt, seed):
    return {
        "25": {"class_type": "CheckpointLoaderSimple", "inputs": {"ckpt_name": "stable_audio_3_medium.safetensors"}},
        "26": {"class_type": "CLIPLoader", "inputs": {"clip_name": "t5gemma_b_b_ul2.safetensors", "type": "stable_audio", "device": "default"}},
        "6": {"class_type": "CLIPTextEncode", "inputs": {"text": prompt, "clip": ["26", 0]}},
        "7": {"class_type": "CLIPTextEncode", "inputs": {"text": "", "clip": ["26", 0]}},
        "11": {"class_type": "EmptyLatentAudio", "inputs": {"seconds": seconds, "batch_size": 1}},
        "3": {"class_type": "KSampler", "inputs": {"seed": seed, "steps": 8, "cfg": 1.0, "sampler_name": "lcm", "scheduler": "simple", "denoise": 1.0, "model": ["25", 0], "positive": ["6", 0], "negative": ["7", 0], "latent_image": ["11", 0]}},
        "12": {"class_type": "VAEDecodeAudio", "inputs": {"vae": ["25", 2], "samples": ["3", 0]}},
        "57": {"class_type": "SaveAudioAdvanced", "inputs": {"filename_prefix": stem, "format": "flac", "audio": ["12", 0]}},
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", required=True, type=Path, help="Directory used by ComfyUI to save audio")
    parser.add_argument("--url", default="http://127.0.0.1:8193")
    parser.add_argument("--only", nargs="*", help="Optional cue names to generate (e.g. mark impact)")
    parser.add_argument("--round2", action="store_true", help="Generate round-2 replacement takes 4..6 for charge, tier, and fall")
    args = parser.parse_args()

    def api(path, payload=None):
        body = json.dumps(payload).encode() if payload is not None else None
        req = Request(args.url.rstrip("/") + path, data=body, headers={"Content-Type": "application/json"})
        with urlopen(req, timeout=30) as response:
            return json.loads(response.read().decode())

    TAKES.mkdir(parents=True, exist_ok=True)
    selected = set(args.only) if args.only else None
    cue_list = ROUND2_CUES if args.round2 else CUES
    seed = ROUND2_BASE_SEED if args.round2 else BASE_SEED
    take_start = 4 if args.round2 else 1
    for cue, seconds, prompt in cue_list:
        for take in range(take_start, take_start + TAKES_PER_CUE):
            current_seed = seed
            seed += 1
            if selected and cue not in selected:
                continue
            stem = f"seal_{cue}_{take}"
            destination = TAKES / f"{stem}.flac"
            if destination.exists():
                print(f"{stem}: saved", flush=True)
                continue
            graph = workflow(stem, seconds, prompt, current_seed)
            job = api("/prompt", {"prompt": graph})["prompt_id"]
            print(f"{stem}: queued seed {current_seed}", flush=True)
            deadline = time.monotonic() + 300
            while time.monotonic() < deadline:
                history = api("/history/" + job)
                if job in history:
                    result = history[job]
                    if result["status"]["status_str"] != "success":
                        raise RuntimeError(result["status"])
                    audio = next(
                        item for items in result["outputs"]["57"].values()
                        for item in items if isinstance(item, dict) and item.get("filename")
                    )
                    source = args.output / audio["subfolder"] / audio["filename"]
                    subprocess.run([
                        "ffmpeg", "-v", "error", "-nostdin", "-n", "-i", str(source),
                        "-map_metadata", "0",
                        "-af", "pan=mono|c0=0.44*c0+0.44*c1,aresample=48000",
                        "-sample_fmt", "s16", str(destination),
                    ], check=True)
                    print(f"{stem}: generated {destination.name} ({destination.stat().st_size} bytes)", flush=True)
                    break
                time.sleep(1)
            else:
                raise TimeoutError(stem)


if __name__ == "__main__":
    main()
