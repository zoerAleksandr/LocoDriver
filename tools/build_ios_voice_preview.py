#!/usr/bin/env python3
"""Regenerate iOS's bundled Vera preview from the Android recordings.

Requires python-soundfile and libsndfile with Opus support. The sequence is
WarnPhrases.speedLimit(45, 5, 40), used by Android WarningVoice.playPreview.
"""
from pathlib import Path

import soundfile as sf

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "features/route/src/main/assets/warnings/vera"
OUTPUT = ROOT / "iosApp/iosApp/ProfileVoiceVeraPreview.wav"
KEYS = ("limit_head", "kmh_40", "card_40", "ord_5", "km_nom", "ord_5", "picket_nom")

with sf.SoundFile(OUTPUT, mode="w", samplerate=48_000, channels=1, subtype="PCM_16") as out:
    for key in KEYS:
        audio, rate = sf.read(SOURCE / f"{key}.ogg", dtype="int16", always_2d=True)
        if rate != out.samplerate or audio.shape[1] != out.channels or not len(audio):
            raise ValueError(f"{key}: expected nonempty 48 kHz mono source")
        out.write(audio)
