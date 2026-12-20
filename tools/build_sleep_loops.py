#!/usr/bin/env python3
"""Rebuild the complete Sleep Sounds pack from pinned sources; see tools/sleep-loops.md."""
import argparse
import array
from dataclasses import dataclass
import hashlib
import json
import math
from pathlib import Path
import re
import subprocess
import sys
import tempfile

APP = Path(__file__).resolve().parents[1] / 'app/src/main'
RATE = 48_000
OPUS_PACKET_FRAMES = 960  # 20 ms at 48 kHz.
OPUS_PRE_SKIP = 312  # libopus audio mode; the regression test checks the encoded header.


@dataclass(frozen=True)
class Recording:
    filename: str
    sha256: str
    creator: str
    source: str
    url: str
    start: int
    length: int
    overlap: int
    channels: int = 2
    bitrate: int = 88


RECORDINGS = {
    'rain': Recording(
        'rain.wav', 'aa85a4aa26b261b8d8d9da52df3cb1c7f09aa86f5253e835ff5e15513e2451cb',
        'kvgarlic', 'Light Rain Distant Thunder July 5th 2016 (Wikimedia Commons)',
        'https://commons.wikimedia.org/wiki/File:Light_Rain_Distant_Thunder_July_5th_2016.wav',
        31, 65, 4,
    ),
    'ocean': Recording(
        '852108__myloop__sailboat-bow.wav', 'a9c925775bdd485ae9f8d5bcf7c9af3464908b7d911fa5ed526f9f43cf583457',
        'myLoop', 'Sailboat Bow (Freesound)', 'https://freesound.org/s/852108/',
        0, 74, 3, bitrate=80,
    ),
    'rain-roof': Recording(
        '849800__myloop__rain-in-munich-westpark.wav', '909c8398273d1457916108a70a97bb2d5dacb6598f47f43dee18cc56a6ffcf41',
        'myLoop', 'Rain in Munich Westpark (Freesound)', 'https://freesound.org/s/849800/',
        0, 87, 2, bitrate=80,
    ),
    'thunderstorm': Recording(
        'thunderstorm.flac', '622bb951b18034aaf8d933c79aeedf3228dd2a762b2516458101015a32a04a63',
        'Joseph Sardin', 'Rain and Thunder #2 (BigSoundBank)',
        'https://bigsoundbank.com/rain-and-storm-2-s0740.html',
        50, 89, 5,
    ),
    'campfire': Recording(
        'campfire.wav', 'a4c0b318fba2547ec794b9798b7962a4d72fa40bcf94eac5e1f24cf853b68c44',
        'Joseph Sardin', 'Big branching fire #3 (BigSoundBank)',
        'https://bigsoundbank.com/big-branching-fire-3-s0989.html',
        38, 69, 4, channels=1, bitrate=72,
    ),
    'night': Recording(
        '857809__myloop__bayerwald-wiesn-bavaria-meadow.wav', '6c032e775a6764fff0b54ae8dcc9ee088aa8cc444da92f68445338fe8cb68d64',
        'myLoop', 'Bayerwald Wiesn (Bavaria Meadow) (Freesound)', 'https://freesound.org/s/857809/',
        0, 31, 2, bitrate=80,
    ),
    'fan': Recording(
        '848302__myloop__radom-reisting.wav', 'dcff0e4e360a82686753360fc2497880489b16ada686a659caf9ee88f02da64a',
        'myLoop', 'Radom Reisting (Freesound)', 'https://freesound.org/s/848302/',
        0, 32, 2, bitrate=64,
    ),
    'forest': Recording(
        '848234__myloop__munich-waldfriedhof.wav', '61149381cc4a77b55e8462a300cb1852152657a98d9fe9c135bf6e2886503015',
        'myLoop', 'Munich Waldfriedhof (Freesound)', 'https://freesound.org/s/848234/',
        14, 91, 4, bitrate=80,
    ),
    'river': Recording(
        '848970__myloop__ammer-near-ammersee.wav', '67bdd74241ef9bf4cab271019c1a148680659eedc5093667ab360cf8bd6d545b',
        'myLoop', 'Ammer near Ammersee (Freesound)', 'https://freesound.org/s/848970/',
        0, 19, 1, bitrate=72,
    ),
}
NOISE = {'white': 821, 'pink': 741, 'brown': 604}
CC0 = 'https://creativecommons.org/publicdomain/zero/1.0/'


def ff(*args, data=None, verbose=False):
    return subprocess.run(
        ['ffmpeg', '-hide_banner', '-nostdin', '-v', 'info' if verbose else 'error', *map(str, args)],
        input=data, stdout=subprocess.PIPE, stderr=subprocess.PIPE, check=True,
    )


def pcm_bytes(*args):
    return ff(*args, '-f', 'f32le', '-c:a', 'pcm_f32le', '-').stdout


def circular(samples, channels, overlap):
    """Rotate past the head and overlap the tail with it; units are frames."""
    width = overlap * channels
    if overlap < 2 or len(samples) % channels or len(samples) <= 2 * width:
        raise ValueError('Expected complete frames with room for the overlap')
    period = samples[width:-width]
    for i in range(overlap):
        angle = math.pi * i / (2 * (overlap - 1))
        tail, head = (1.0, 0.0) if i == 0 else (0.0, 1.0) if i == overlap-1 else (math.cos(angle), math.sin(angle))
        for ch in range(channels):
            at = i * channels + ch
            period.append(samples[-width + at] * tail + samples[at] * head)
    return period


def hash_file(path):
    with path.open('rb') as handle:
        return hashlib.file_digest(handle, 'sha256').hexdigest()


def render(inputs, only=None):
    for name, recording in RECORDINGS.items():
        if only is not None and name not in only:
            continue
        if hash_file(inputs / recording.filename) != recording.sha256:
            raise ValueError(f'{recording.filename}: original source hash mismatch')
    catalog_path = APP / 'assets/sleep_sounds.json'
    catalog = json.loads(catalog_path.read_text())
    catalog['version'] = 3
    updates = set(RECORDINGS) | {f'{color}-noise' for color in NOISE}
    ids = [sound['id'] for sound in catalog['sounds']]
    if len(ids) != len(set(ids)):
        raise ValueError('Duplicate sleep sound IDs in catalog')
    missing = updates.difference(ids)
    if missing or set(ids) != updates:
        raise ValueError(f'Catalog does not match source recipes: missing {sorted(missing)}, unexpected {sorted(set(ids) - updates)}')
    flags = lambda ch: ('-f', 'f32le', '-ar', RATE, '-ac', ch, '-i', '-')
    with tempfile.TemporaryDirectory(prefix='nipper-sleep-build-') as temp:
        temp = Path(temp)
        for sound in catalog['sounds']:
            name = sound['id']
            if only is not None and name not in only:
                continue
            generated = name not in RECORDINGS
            if generated:
                color = name.removesuffix('-noise')
                seed, channels, rate, start, length, overlap = NOISE[color], 1, 80, 1, 31, 1
                filt = 'highpass=f=25,atrim=start=1:end=32' if color == 'brown' else 'atrim=start=1:end=32'
                source = pcm_bytes('-f', 'lavfi', '-i', f'anoisesrc=color={color}:sample_rate={RATE}:amplitude=0.15:duration=32:seed={seed}', '-af', filt)
                original = dict(creator='Generated (FFmpeg anoisesrc)', source='Generated', sourceUrl='', seed=seed)
            else:
                r = RECORDINGS[name]
                channels, rate, start, length, overlap = r.channels, r.bitrate, r.start, r.length, r.overlap
                source = pcm_bytes('-ss', start, '-i', inputs / r.filename, '-map', '0:a:0', '-t', length, '-ar', RATE, '-ac', channels)
                original = dict(creator=r.creator, source=r.source, sourceUrl=r.url, sourceSha256=r.sha256)
            samples = array.array('f')
            samples.frombytes(source)
            if len(samples) != length * RATE * channels:
                raise ValueError(f'{name}: unexpected input length: {len(samples)} samples')
            # This Android repeat path emitted the nominal duration plus Ogg's
            # final discard padding. Align before the overlap so the tail ends
            # on a full packet without cutting a finished seam or adding zeros.
            overlap_frames = overlap * RATE
            target_frames = length * RATE - overlap_frames
            trim = (target_frames + OPUS_PRE_SKIP) % OPUS_PACKET_FRAMES
            if trim:
                del samples[-trim * channels:]
            pcm = circular(samples, channels, overlap_frames).tobytes()
            frames = len(pcm) // (4 * channels)
            analysis = ff(*flags(channels), '-af', 'loudnorm=print_format=json', '-f', 'null', '-', data=pcm, verbose=True)
            measurement = re.search(r'\{\s*"input_i".*?\}', analysis.stderr.decode(), re.S)
            if measurement is None:
                raise ValueError(f'{name}: FFmpeg did not return a loudness measurement')
            info = json.loads(measurement.group())
            # Measure using BS.1770, then apply one gain to the complete period.
            gain = min(-23 - float(info['input_i']), -2 - float(info['input_tp']))
            filename = sound['res'] + '.ogg'
            dest = temp / filename
            ff(*flags(channels), '-af', f'volume={gain:.4f}dB', '-c:a', 'libopus', '-b:a', f'{rate}k',
               '-application', 'audio', '-frame_duration', '20', '-fflags', '+bitexact', dest, data=pcm)
            decoded = pcm_bytes('-i', dest)
            if len(decoded) != len(pcm):
                raise ValueError(f'{name}: Opus decode did not preserve the loop frame count')
            clip = array.array('f')
            clip.frombytes(decoded)
            if max(map(abs, clip)) >= 1.0:
                raise ValueError(f'{name}: clipping detected after Opus decode')
            treatment = '; 25 Hz high-pass before loop' if name == 'brown-noise' else ''
            layout = 'mono' if channels == 1 else 'stereo'
            sound.update(original, durationMs=round(frames * 1000 / RATE), bytes=dest.stat().st_size,
                         sha256=hash_file(dest), license='CC0 1.0', licenseUrl=CC0,
                         attributionRequired=False, generated=generated, channels=channels, sampleRateHz=RATE,
                         sourceStartFrame=start * RATE, sourceLengthFrames=length * RATE - trim,
                         loopFrames=frames, overlapFrames=overlap_frames, gainDb=round(gain, 4),
                         modifications=f'Circular equal-power overlap ({overlap} s), constant loudness gain{treatment}; packet-aligned Ogg Opus 48 kHz {layout} ({rate} kbps target).')
            print(f'{name}: {frames} frames, {layout}, {dest.stat().st_size} bytes')
        # Publish only after every candidate has rendered and passed validation.
        for dest in temp.iterdir():
            (APP / 'res/raw' / dest.name).write_bytes(dest.read_bytes())
        catalog_path.write_text(json.dumps(catalog, ensure_ascii=False, indent=2) + '\n')


def main():
    if sys.byteorder != 'little':
        raise SystemExit('This script requires a little-endian host')
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('originals', type=Path, help='directory with the pinned inputs listed in tools/sleep-loops.md')
    parser.add_argument('--only', nargs='+', choices=sorted(set(RECORDINGS) | {f'{color}-noise' for color in NOISE}),
                        help='re-encode only these IDs; leave the others byte-for-byte unchanged')
    args = parser.parse_args()
    try:
        render(args.originals, args.only)
    except subprocess.CalledProcessError as error:
        raise SystemExit(error.stderr.decode(errors='replace')) from error
    except (OSError, ValueError) as error:
        raise SystemExit(str(error)) from error


if __name__ == '__main__':
    main()
