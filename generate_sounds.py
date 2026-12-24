#!/usr/bin/env python3
"""Original LockStudio sounds, all synthesised here.

No recording is used and nothing is copied from a phone maker's audio.
"""
import math
import random
import struct
import wave
from pathlib import Path

RATE = 44100

# Drop: start s, start Hz, end Hz, glide s, decay s, gain, tick gain.
RECIPES = {
    # Two muted taps stepping down.
    "tone_lock": dict(length=0.26, peak=0.80, echo=0.10, drops=[
        (0.000, 1040.0, 760.0, 0.012, 0.026, 0.80, 0.30),
        (0.072, 700.0, 505.0, 0.016, 0.040, 1.00, 0.22),
    ]),
    # Two water drops stepping up, with a light airy tail.
    "tone_unlock": dict(length=0.42, peak=0.80, echo=0.22, drops=[
        (0.000, 560.0, 790.0, 0.018, 0.034, 0.80, 0.20),
        (0.078, 840.0, 1190.0, 0.020, 0.060, 1.00, 0.14),
        (0.082, 1680.0, 2380.0, 0.020, 0.045, 0.16, 0.00),
    ]),
    # One soft drop, quiet because it repeats often.
    "tone_swipe": dict(length=0.20, peak=0.42, echo=0.14, drops=[
        (0.000, 470.0, 980.0, 0.030, 0.032, 1.00, 0.08),
    ]),
    # A rising fifth with a warm body.
    "tone_charge": dict(length=0.95, peak=0.75, echo=0.18, drops=[
        (0.000, 380.0, 392.0, 0.020, 0.170, 0.75, 0.06),
        (0.130, 570.0, 587.3, 0.020, 0.230, 1.00, 0.04),
        (0.130, 1140.0, 1174.7, 0.020, 0.120, 0.14, 0.00),
    ]),
    # Three quick steps up, slower to fade.
    "tone_charge_chord": dict(length=1.10, peak=0.75, echo=0.20, drops=[
        (0.000, 340.0, 349.2, 0.015, 0.260, 0.70, 0.05),
        (0.110, 430.0, 440.0, 0.015, 0.280, 0.80, 0.04),
        (0.220, 510.0, 523.3, 0.015, 0.320, 1.00, 0.04),
    ]),
    # A soft low swell under one clear note.
    "tone_wireless": dict(length=1.10, peak=0.75, echo=0.24, drops=[
        (0.000, 180.0, 293.7, 0.060, 0.240, 0.90, 0.00),
        (0.160, 700.0, 740.0, 0.030, 0.260, 0.80, 0.03),
    ]),
    # Two level pings.
    "tone_notification": dict(length=0.70, peak=0.75, echo=0.22, drops=[
        (0.000, 1010.0, 987.8, 0.010, 0.090, 0.85, 0.10),
        (0.120, 1200.0, 1174.7, 0.010, 0.150, 1.00, 0.08),
    ]),
    # One bubble, then its answer below.
    "tone_message_receive": dict(length=0.50, peak=0.75, echo=0.16, drops=[
        (0.000, 620.0, 880.0, 0.020, 0.060, 1.00, 0.08),
        (0.110, 900.0, 659.3, 0.020, 0.090, 0.80, 0.05),
    ]),
    # A quick upward sweep.
    "tone_message_send": dict(length=0.40, peak=0.65, echo=0.16, drops=[
        (0.000, 420.0, 1320.0, 0.070, 0.075, 1.00, 0.05),
    ]),
}


def render(length, peak, echo, drops):
    count = int(RATE * length)
    out = [0.0] * count
    noise = random.Random(16)  # Fixed seed keeps every build identical.
    for start, low, high, glide, decay, gain, tick in drops:
        phase = 0.0
        smooth = 0.0
        first = int(start * RATE)
        for i in range(count - first):
            t = i / RATE
            phase += 2 * math.pi * (high + (low - high) * math.exp(-t / glide)) / RATE
            env = min(1.0, t / 0.0025) * math.exp(-t / decay)
            body = math.sin(phase) + 0.12 * math.sin(2 * phase) * math.exp(-t / 0.012)
            smooth += 0.35 * (noise.uniform(-1, 1) - smooth)
            out[first + i] += gain * (env * body + tick * smooth * math.exp(-t / 0.0025))
    # Small early reflections give the sound air without a long tail.
    dry = list(out)
    for delay, level in ((0.023, 1.0), (0.041, 0.7), (0.067, 0.45)):
        shift = int(delay * RATE)
        for i in range(shift, count):
            out[i] += echo * level * dry[i - shift]
    fade = int(0.03 * RATE)
    for i in range(fade):
        out[count - 1 - i] *= i / fade
    scale = peak * 32767 / max(abs(v) for v in out)
    return [round(v * scale) for v in out]


def main():
    raw = Path(__file__).resolve().parent / "app/src/main/res/raw"
    raw.mkdir(parents=True, exist_ok=True)
    for name, recipe in RECIPES.items():
        samples = render(**recipe)
        with wave.open(str(raw / (name + ".wav")), "wb") as f:
            f.setnchannels(1)
            f.setsampwidth(2)
            f.setframerate(RATE)
            f.writeframes(struct.pack("<%dh" % len(samples), *samples))
        print("Generated:", name, len(samples))


if __name__ == "__main__":
    main()
