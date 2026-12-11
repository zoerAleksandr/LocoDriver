#!/usr/bin/env python3
"""Losslessly package the decoded Android Vera recordings for AVFoundation on iOS."""
import json
from pathlib import Path
import re
import subprocess
import tempfile

import soundfile as sf

root = Path(__file__).resolve().parents[1]
source = root / "features/route/src/main/assets/warnings/vera"
bundle = root / "iosApp/iosApp/ProfileVoiceVera.bundle"
bundle.mkdir(exist_ok=True)
clips = {}
with tempfile.TemporaryDirectory() as temp:
    wav = Path(temp) / "pack.wav"
    with sf.SoundFile(wav, mode="w", samplerate=48000, channels=1, subtype="PCM_16") as out:
        for clip in sorted(source.glob("*.ogg")):
            key = clip.stem
            audio, rate = sf.read(clip, dtype="int16", always_2d=True)
            if not re.fullmatch(r"[a-z0-9_]+", key) or rate != 48000 or audio.shape[1] != 1 or not len(audio):
                raise ValueError(f"{clip}: invalid Vera recording")
            clips[key] = [out.tell(), len(audio)]
            out.write(audio)
    if not clips:
        raise ValueError("No Android Vera recordings")
    target = Path(temp) / "Vera.caf"
    subprocess.run(["afconvert", "-f", "caff", "-d", "alac", str(wav), str(target)], check=True)
    (bundle / "Vera.caf").write_bytes(target.read_bytes())
(bundle / "Vera.json").write_text(json.dumps(clips, separators=(",", ":"), sort_keys=True) + "\n")
