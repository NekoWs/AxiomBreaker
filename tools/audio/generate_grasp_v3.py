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
    ("optical_flash", 1.3, "One immediate cinematic optical flash of pure luminous white energy, blooming from a pinpoint outward in a single short velvet rush of brilliant air, a clean broad soft spectrum transient synchronised with the whiteout. Warm smooth middle frequencies and airy high frequency wash, graceful rapid fade after one quarter second and faint clean spacious tail. No bell, chime, metal, high sine beep, digital notification, melody, electric crackling, or piercing whistle."),
    ("energy_charge", 3.0, "Sustained steady interior resonance of immense white luminous energy held inside a powerful field. Smooth massive crystalline air pressure, quiet rich low-mid harmonics and soft broadband radiance, seamless constant level without rhythmic pulses or individual events. No bells, crackles, burning, squealing, pitch jumps, thin high whistle or sharp transient."),
    ("energy_launch", 3.0, "A cinematic pure white energy sphere suddenly accelerates to immense velocity. Immediately one extremely forceful concise pressure rupture with dark deep bass and a bright but smooth broadband air transient. The sonic head passes at extreme speed, leaving a continuous turbulent aerodynamic tail with a smooth descending Doppler sweep that swiftly vanishes. Immense magical energy with physical gravitas, no gunshot, metallic ringing, screech, fire, fizz, or explosion."),
    ("energy_contact", 1.0, "A massive luminous energy projectile hits a fixed point, one very brief concentrated blunt pressure fracture, deep clean chest-shaking downward bass transient and smooth fast spatial vacuum intake. Over less than three quarters of one second the air recedes into silence. No metallic clink, beep, fire, sparks, gunfire, explosion or piercing whistle."),
    ("energy_bloom", 8.0, "An enormous majestic cinematic release of pure luminous white stellar energy, instantaneous huge physical pressure pulse rather than a chemical explosion. One immense rounded deep sub-bass wave, gradually spreading warm broadband electromagnetic roar and spacious rolling atmospheric reverberation, smooth airy radiant tail rising across the entire sky and fading over seven seconds. No cracking explosives, combustion, fire, sparks, rubble, sizzling, repeated bangs, metallic ringing or screaming.")
]

# Preserve the selected retakes' exact seeds across the unused auditions.
RETAKES = [
    ("flash_air", 1.1, "A gentle cinematic magical white light blooming in an open space, an instantaneous warm whoof, smooth velvety rush of air and a soft dense cloud of light that dissipates quickly. Broad and soft spectrum, warm lower middle frequencies, gentle airy upper harmonics. An isolated single natural sound, softly diffuse with a short natural room decay.", 86122401),
    ("flash_intake", 1.1, "A close broad smooth puff of pressurized air expanding outward all at once into a light radiance, like a very short breath of luminous mist. A rounded soft body with a subtly textured airy crest and a gentle descending amplitude envelope. Warm, organic, spacious, continuous spectrum. Decays in half a second.", 86122402),
    ("flash_body", 1.3, "Cinematic supernatural energy becoming luminous at an instant, a quiet round pulse of mass and soft wide air displacement, smooth spectral texture, crisp yet gentle onset, flowing diffuse tail and naturally soft decay. One short warm broadband whoosh with a sense of real depth and weight.", 86122403),
    ("contact_thud", 1.0, "A single sudden heavy muffled thump of enormous atmospheric mass hitting a solid barrier, a short rounded sub-bass удар and textured smooth pressure pulse, followed by a fast soft inhalation of surrounding air. The sound is tactile, low and weighty, realistic acoustic texture, brief decay.", 86122405),
    ("charge_low", 4.0, "A steady suspended field of immense quiet energy in an empty space. Continuous low-mid air pressure, broad subtly changing wind-like noise texture, smooth soft low resonances and a velvety spacious floating drone. Homogeneous sustained ambient tonal bed, steady dynamic level with long slow evolution.", 86122407),
    ("charge_wind", 4.0, "A soft flowing weightless spatial ambience of invisible magnetic pressure. Wide uninterrupted deep warm noise and diffuse low-middle resonant air, gently fluctuating at an extremely slow rate, organic smooth hum buried in the texture with a sense of large open space. Continuous even sound of sustained pressure.", 86122408),
]


# Selected full-rate pressure wave, low-frequency strike and spatial tails.
BLAST_RETAKES = [
    ('grasp_blast_v4_wave', 8.0, 'A vast supernatural shockwave of pure radiant power bursting outward suddenly. Single tight heavy low frequency pressure punch, an instantly expanded broad low-mid turbulent rush whose natural dark rumble rolls away across a huge open valley, with a smooth long cavernous decay. The texture is organic deep non-tonal air displacement and distant thunder, warm and spacious, spectacular large scale. Isolated cinematic sound effect. No music, melody, voices, screams, tonal whistles, metallic resonance, chemical explosives, fire, electricity, crackling debris, recurring impacts, clipping or distortion.', 86122512),
    ('grasp_blast_v4_eruption', 8.0, 'An immense cinematic sonic release of the radiant energy of a star, a sudden single very loud powerful broad acoustic pressure pulse, hard physical onset with a weighty lower midrange body, instantaneously flowing into dense expansive non-tonal roar, then smooth naturally decaying textured air rushing across a huge landscape. Exceptionally huge acoustic dimension, solid realistic dynamic body and extended low rumble. Isolated cinematic sound effect. No music, melody, voices, screams, tonal whistles, metallic resonance, chemical explosives, fire, electricity, crackling debris, recurring impacts, clipping or distortion.', 86122532),
    ('grasp_blast_v4_space_tail', 8.0, 'Long atmospheric echo bed of an exceptionally gigantic burst of pure supernatural energy. One broad low-mid broadband roaring wave composed of organically fluctuating noise and smooth heavy distant atmospheric rumble with diffuse spacious reflections. Constantly flowing soft textured noise, very expansive and deep, smoothly and gradually fading in amplitude from beginning to end over seven seconds. Isolated cinematic ambience sound effect. No music, melody, voices, screams, tonal whistles, pitched sweep, metallic resonance, chemical explosives, fire, electricity, crackling debris, distinct secondary impacts, clipping or distortion.', 86122523),
    ('grasp_blast_v4_velvet_tail', 8.0, 'One huge receding atmospheric soft bass roar caused by an impossible mass of air expanding all the way to the horizon. Extremely broad and dark acoustic texture made of billowing continuous wind noise and deep diffuse spatial reflections; spacious, awesome, rich. Initially very strong, fades smoothly in volume over seven seconds, no change in pitch. Isolated cinematic ambience sound effect. No music, melody, voices, screams, tonal whistles, pitched sweep, metallic resonance, chemical explosives, fire, electricity, crackling debris, distinct secondary impacts, clipping or distortion.', 86122525),
    ('grasp_blast_v4_pressure_tail', 8.0, 'An immense pure energy force flood rushing away into infinite sky. A deeply textured continuous roar of pressurized air with an organic low rumbling body and a broad midrange noise texture, distant reverberation and long enveloping tail. Deep and soft nonmusical broadband acoustic detail, smooth gradual amplitude decay. An isolated sustained roar of air, no sharp onset or distinct new sounds. Isolated cinematic ambience sound effect. No music, melody, voices, screams, tonal whistles, pitched sweep, metallic resonance, chemical explosives, fire, electricity, crackling debris, distinct secondary impacts, clipping or distortion.', 86122524),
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
    args = parser.parse_args()

    def api(path, payload=None):
        body = json.dumps(payload).encode() if payload is not None else None
        request = Request(args.url + path, body, {"Content-Type": "application/json"})
        with urlopen(request, timeout=15) as response:
            return json.load(response)

    suffix = " Isolated cinematic magical sound effect. No music, melody, voice or speech."
    jobs = [(name, seconds, prompt + suffix, 86122301 + i) for i, (name, seconds, prompt) in enumerate(CUES)]
    jobs = [(f"grasp_{name}_v3", seconds, prompt, seed) for name, seconds, prompt, seed in jobs + RETAKES]
    for name, seconds, prompt, seed in jobs + BLAST_RETAKES:
        destination = TAKES / f"{name}.flac"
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
