#!/usr/bin/env python3
"""Capture reference, repeated WAV, and repeated Opus from a Linux Android emulator.

Requires NumPy, adb, ffmpeg, parec, and the GitHub debug app and test APKs installed.
Use a quiet emulator; the Pulse monitor stream must be the emulator's QEMU audio.
"""
import argparse
import io
from pathlib import Path
import subprocess as sp
import time
import wave

import numpy as np

RATE = 48_000
PERIOD = RATE // 4
ALIGNED_PERIOD = 13 * 960 - 312  # One OpusHead pre-skip and 13 full 20 ms packets.
PACKAGE = 'app.nipperfm'
RUNNER = 'app.nipperfm.test/androidx.test.runner.AndroidJUnitRunner'
TEST = 'app.openradio.playback.SleepSoundSessionTest#renderLoopDiagnostic'


def fixture(cycles, period=PERIOD):
    t = np.arange(period) / RATE
    carrier = 0.19 * np.sin(2*np.pi*151*np.arange(period)/period)
    start = period // 2 - 400
    carrier[start:start+800] += 0.34 * np.hanning(800) * np.sin(2*np.pi*1800*t[start:start+800])
    out = io.BytesIO()
    with wave.open(out, 'wb') as writer:
        writer.setparams((1, 2, RATE, 0, 'NONE', 'not compressed'))
        writer.writeframes(np.tile(np.round(carrier*32767).astype('<i2'), cycles).tobytes())
    return out.getvalue()


def stage_and_capture(adb, device, stream, mode, path):
    ext = 'ogg' if mode.startswith('opus') else 'wav'
    period = ALIGNED_PERIOD if mode == 'opus-aligned' else PERIOD
    data = fixture(156 if mode == 'reference' else 1, period)
    if ext == 'ogg':
        data = sp.check_output(['ffmpeg', '-v', 'error', '-i', '-', '-c:a', 'libopus',
                                '-b:a', '80k', '-frame_duration', '20', '-f', ext, '-'], input=data)
    name = f'cache/sleep-diagnostic.{ext}'
    sp.run([*adb, 'shell', '-T', 'run-as', PACKAGE, 'tee', name], input=data, stdout=sp.DEVNULL, check=True, timeout=10)
    try:
        with path.open('wb') as capture:
            recorder = sp.Popen(['parec', '--raw', f'--device={device}', f'--monitor-stream={stream}',
                                 '--format=s16le', '--channels=1', f'--rate={RATE}'], stdout=capture)
            try:
                time.sleep(0.5)
                if recorder.poll() is not None:
                    raise RuntimeError('PulseAudio capture could not start')
                result = sp.check_output([*adb, 'shell', 'am', 'instrument', '-w', '-e', 'class', TEST,
                                          '-e', 'sleepDiagnostic', mode, RUNNER], text=True, timeout=60)
                if 'OK (1 test)' not in result:
                    raise RuntimeError(result)
            finally:
                recorder.terminate()
                recorder.wait(timeout=5)
    finally:
        sp.run([*adb, 'shell', 'run-as', PACKAGE, 'rm', '-f', name], check=True, timeout=10)


def measure(path, period=PERIOD):
    pcm = np.fromfile(path, dtype='<i2').astype(float) / 32768
    if len(pcm) < 28*RATE:
        raise ValueError('Capture is shorter than the diagnostic playback')
    # Coherent demodulation: the window is exactly 18 marker cycles; reject carrier/leakage.
    marker = pcm * np.exp(2j*np.pi*1800*np.arange(len(pcm))/RATE)
    accumulated = np.r_[0, np.cumsum(marker)]
    levels = abs(accumulated[480:] - accumulated[:-480]) / 480
    hits = np.flatnonzero(levels > max(levels) * 0.45)
    groups = np.split(hits, np.flatnonzero(np.diff(hits) > 240) + 1)
    centers = np.array([int(g[np.argmax(levels[g])]) + 240 for g in groups if len(g)])
    # Ignore startup gain and partial final marker; do not drop internal outliers.
    centers = centers[10:-1]
    intervals = np.diff(centers)
    edges = (centers[:-1] + centers[1:]) // 2
    dips = []
    for edge in edges:
        surround = pcm[edge-1440:edge+1440]
        slices = [surround[i:i+96] for i in range(1200, 1585, 48)]
        baseline = np.mean(surround ** 2)
        weakest = min(np.mean(chunk ** 2) for chunk in slices)
        dips.append(10*np.log10(max(weakest, 1e-15)/max(baseline, 1e-15)))
    if not dips:
        raise ValueError('No loop markers detected in the emulator capture')
    errors = (intervals - period) * (1000/RATE)
    return len(edges), float(np.median(errors)), float(np.max(abs(errors))), int(np.count_nonzero(abs(errors) > 2)), float(min(dips))


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('monitor', help='Pulse monitor source (pactl list short sources)')
    p.add_argument('stream', type=int, help='emulator sink input ID (pactl list short sink-inputs)')
    p.add_argument('output', type=Path, help='directory in which to save captures')
    p.add_argument('--serial', default='emulator-5554')
    p.add_argument('--modes', nargs='+', choices=('reference', 'wav', 'opus', 'opus-aligned'),
                   default=('reference', 'wav', 'opus-aligned'))
    args = p.parse_args()
    if not args.serial.startswith('emulator-'):
        p.error('This capture script is intended for emulators only')
    args.output.mkdir(parents=True, exist_ok=True)
    failed = []
    for mode in args.modes:
        path = args.output / f'{mode}.raw'
        stage_and_capture(['adb', '-s', args.serial], args.monitor, args.stream, mode, path)
        expected = ALIGNED_PERIOD if mode == 'opus-aligned' else PERIOD
        count, median_ms, spacing_ms, outliers, dip_db = measure(path, expected)
        print(f'{mode}: {count} joins, median spacing error {median_ms:+.3f} ms, '
              f'worst {spacing_ms:.3f} ms ({outliers} over 2 ms), '
              f'quietest 2 ms near a join {dip_db:+.2f} dB vs local level', flush=True)
        if count < 100 or spacing_ms > 2 or dip_db < -3:
            failed.append(mode)
    if failed:
        p.exit(1, f'Capture gate failed: {", ".join(failed)}. A failing reference implicates the route/capture.\n')


if __name__ == '__main__':
    main()
