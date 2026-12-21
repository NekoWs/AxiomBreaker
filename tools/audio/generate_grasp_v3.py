"""Generate the gesture and impact stems via the local Stable Audio ComfyUI API."""

import argparse
import json
from pathlib import Path
import subprocess
import time
from urllib.request import Request, urlopen


TAKES = Path(__file__).with_name("stable-audio")
CUES = [
    ("lock", 1.0, "Single supernatural rectangular extradimensional incision. Sharp high brittle crystalline rip exactly at zero, razor precision, a short hard click as the corners seal. Clean isolated transient, no echo after half a second."),
    ("tremor", 1.0, "A single short deep geological sub-bass shudder, solid pressure vibrating the terrain, abridged throb with three extremely close rough low-frequency pulses, abrupt decay after a third of a second."),
    ("lift", 3.0, "Sustained impossibly heavy mountain lifting against gravity. Constant tense low smooth spatial resistance, immense taut bass drone, sliding harmonic friction and airy energy undertow, mechanically even, seamless sustained sound, no transients."),
    ("sever", 3.0, "A continent abruptly disconnects from the universe. Instant simultaneous massive low tectonic snap and brilliant multidimensional photonic crack, tremendous chest pressure and wide deep rumbling reverberation, sharp attack then decay."),
    ("ceiling", 1.5, "Ancient supernatural terrain crashes into invisible rigid dimension barrier. Extremely hard sudden clipped collision, powerful dry low impact and a brittle resonant glass wall ping, abrupt stop with short metallic crystalline reverb."),
    ("land", 2.0, "A world-sized floating block of matter solidifies and becomes permanently real. Firm low compact precise impact, clean coherent crystal chime and dense heavy stone resonance, airy soft decay."),
    ("charge", 3.0, "Dense planet-scale energy accumulation, matter becoming pure stellar energy. Constant bright rising plasma hiss, precise layered shimmering high harmonics and massive smoothly straining sub-bass, sustained nearly even granular ionization."),
    ("ready", 2.0, "Pure white star flashes and crystallizes into perfectly focused energy. An exquisitely clean high crystalline bell flash, ascending bright harmonic light, pure layered glass and pristine celestial resonance that decays naturally, no low explosion."),
    ("fire", 3.0, "A luminous stellar sphere is launched abruptly at extreme speed. Sharp fierce electrical release flash, very fast Doppler air tearing jet rush and falling pitch, a clean fast spatial pass followed by decay. No impact or explosion."),
    ("sonic", 1.0, "An extremely sharp dry supersonic snap impact precisely at zero, followed immediately by inward sucking reverse vacuum pressure whistle that narrows and suddenly cuts to silence by seven tenths of a second. No explosion."),
    ("blast", 8.0, "Catastrophic planetary matter annihilation through deep implosion and a violent immensely wide supernova-like detonation. Extremely hard instantaneous multilayer pressure shock, giant descending sub-bass roar, white sparking crack, overwhelming immense wide turbulent blast and long descending atmospheric thunder. Attack begins instantly."),
    ("launch_accent", 2.0, "One breathtaking high fantasy anime magic projectile launch, huge tightly compressed pressure suddenly explodes at time zero. Instant crackling white electrical discharge, dense percussive bass slam, exceptionally sharp whip crack of shattered space and a roaring fast Doppler air-slicing tail, rapid decay. Bright, clear, colossal magical power, not a conventional gunshot."),
    ("launch_wake", 3.0, "A single exceptionally fast brilliant star-powered sphere streaking through the sky. Furious rising-pitch tearing air wave, high clear metallic energy whistle with a descending Doppler pitch bend, sparkling crystalline electricity and broad powerful rushing wind, progressively receding in under two seconds. No impact."),
    ("blast_celestial", 7.0, "Huge radiant high fantasy anime magical sky rupture and celestial explosion. Immediately at zero an immense luminous supernatural crack, high brilliant crystalline harmonic impact, white-hot magic roaring over resonant ethereal glass, broad cascading radiant metallic overtones that ring away across the sky, a magnificent clear celestial shimmer fading to silence. Layered cosmic grandeur with a long airy harmonic decay, not a conventional bomb."),
]


def workflow(name, seconds, prompt, seed):
    return {
        "25": {"class_type": "CheckpointLoaderSimple", "inputs": {"ckpt_name": "stable_audio_3_medium.safetensors"}},
        "26": {"class_type": "CLIPLoader", "inputs": {"clip_name": "t5gemma_b_b_ul2.safetensors", "type": "stable_audio", "device": "default"}},
        "6": {"class_type": "CLIPTextEncode", "inputs": {"text": prompt + " Isolated cinematic magical sound effect. No music, melody, voice or speech.", "clip": ["26", 0]}},
        "7": {"class_type": "CLIPTextEncode", "inputs": {"text": "", "clip": ["26", 0]}},
        "11": {"class_type": "EmptyLatentAudio", "inputs": {"seconds": seconds, "batch_size": 1}},
        "3": {"class_type": "KSampler", "inputs": {"seed": seed, "steps": 8, "cfg": 1.0, "sampler_name": "lcm", "scheduler": "simple", "denoise": 1.0, "model": ["25", 0], "positive": ["6", 0], "negative": ["7", 0], "latent_image": ["11", 0]}},
        "12": {"class_type": "VAEDecodeAudio", "inputs": {"vae": ["25", 2], "samples": ["3", 0]}},
        "57": {"class_type": "SaveAudioAdvanced", "inputs": {"filename_prefix": "grasp_" + name + "_v3", "format": "flac", "audio": ["12", 0]}},
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", required=True, type=Path, help="Directory used by ComfyUI to save audio")
    parser.add_argument("--url", default="http://127.0.0.1:8193")
    args = parser.parse_args()

    def api(path, payload=None):
        body = json.dumps(payload).encode() if payload is not None else None
        request = Request(args.url + path, body, {"Content-Type": "application/json"})
        with urlopen(request, timeout=15) as response:
            return json.load(response)

    for i, (name, seconds, prompt) in enumerate(CUES):
        seed = 86122301 + i
        destination = TAKES / f"grasp_{name}_v3.flac"
        if destination.exists():
            print(f"{name}: saved", flush=True)
            continue
        graph = workflow(name, seconds, prompt, seed)
        job = api("/prompt", {"prompt": graph})["prompt_id"]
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
                print(f"{name}: generated {destination.name} ({destination.stat().st_size} bytes)", flush=True)
                break
            time.sleep(1)
        else:
            raise TimeoutError(name)


if __name__ == "__main__":
    main()
