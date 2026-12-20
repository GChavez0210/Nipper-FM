"""Offline regression checks. Run: python3 -m unittest discover -s tools -v."""
import array
import hashlib
import json
import math
from pathlib import Path
import shutil
import statistics
import struct
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import build_sleep_loops as builder

ROOT = Path(__file__).resolve().parents[1] / 'app/src/main'
RATE = 48_000


def decoded(path):
    if shutil.which('ffmpeg'):
        pcm = subprocess.check_output([
            'ffmpeg', '-v', 'error', '-i', str(path), '-f', 'f32le', '-c:a', 'pcm_f32le', '-'
        ])
    elif shutil.which('gst-launch-1.0'):
        pcm = subprocess.check_output([
            'gst-launch-1.0', '-q', 'filesrc', f'location={path}', '!',
            'oggdemux', '!', 'opusdec', '!', 'audioconvert', '!',
            'audio/x-raw,format=F32LE', '!', 'fdsink', 'fd=1',
        ])
    else:
        raise RuntimeError('Neither ffmpeg nor gst-launch-1.0 is available to decode Ogg Opus')
    samples = array.array('f')
    samples.frombytes(pcm)
    return samples


def _opus_packet_samples_48k(pkt):
    """RFC 6716 TOC parser: returns total 48 kHz samples encoded in one Opus packet."""
    toc = pkt[0]
    cfg = toc >> 3
    if cfg < 12:
        frame_ms = (10, 20, 40, 60)[cfg % 4]
    elif cfg < 16:
        frame_ms = (10, 20)[cfg % 2]
    else:
        frame_ms = (2.5, 5, 10, 20)[cfg % 4]
    code = toc & 0x03
    if code == 0:
        frames = 1
    elif code in (1, 2):
        frames = 2
    else:
        frames = pkt[1] & 0x3F
    return int(round(frame_ms * 48)) * frames


def _probe_ogg_opus_packets(path):
    """Returns (pre_skip, discard_padding) via ffprobe if available, else RFC 3533/7845 parser."""
    if shutil.which('ffprobe'):
        probe = subprocess.check_output([
            'ffprobe', '-v', 'error', '-select_streams', 'a:0', '-show_packets',
            '-show_entries', 'packet_side_data=skip_samples,discard_padding', '-of', 'json',
            str(path),
        ])
        side = [item for packet in json.loads(probe)['packets'] for item in packet.get('side_data_list', [])]
        return (
            sum(item.get('skip_samples', 0) for item in side),
            sum(item.get('discard_padding', 0) for item in side),
        )
    data = Path(path).read_bytes()
    pos = 0
    packets = []
    cur = bytearray()
    last_granule = 0
    while pos < len(data):
        if data[pos:pos + 4] != b'OggS':
            raise ValueError(f'Invalid Ogg page sync in {path} at offset {pos}')
        granule = struct.unpack_from('<q', data, pos + 6)[0]
        nseg = data[pos + 26]
        lacing = data[pos + 27:pos + 27 + nseg]
        body_pos = pos + 27 + nseg
        for seg_len in lacing:
            cur.extend(data[body_pos:body_pos + seg_len])
            body_pos += seg_len
            if seg_len < 255:
                packets.append(bytes(cur))
                cur = bytearray()
        if granule > 0:
            last_granule = granule
        pos = body_pos
    head = packets[0]
    if head[:8] != b'OpusHead':
        raise ValueError(f'Missing OpusHead in {path}')
    pre_skip = struct.unpack_from('<H', head, 10)[0]
    total_coded_samples = sum(_opus_packet_samples_48k(pkt) for pkt in packets[2:])
    discard_padding = total_coded_samples - last_granule
    return pre_skip, discard_padding


def rms(samples):
    return math.sqrt(sum(s*s for s in samples) / len(samples))


class BundledLoopsTest(unittest.TestCase):
    def setUp(self):
        catalog = json.loads((ROOT / 'assets/sleep_sounds.json').read_text())
        self.sounds = {entry['id']: entry for entry in catalog['sounds']}

    def path(self, sound):
        return ROOT / 'res/raw' / (sound['res'] + '.ogg')

    def test_every_tile_is_rebuilt_from_a_pinned_source_or_seed(self):
        expected = {'rain', 'rain-roof', 'thunderstorm', 'ocean', 'campfire', 'night', 'fan',
                    'white-noise', 'pink-noise', 'brown-noise', 'forest', 'river'}
        self.assertEqual(set(self.sounds), expected)
        self.assertEqual(set(builder.RECORDINGS) | {f'{color}-noise' for color in builder.NOISE}, expected)
        for sound in self.sounds.values():
            with self.subTest(id=sound['id']):
                self.assertGreaterEqual(sound['durationMs'], 17_000)
                self.assertGreater(sound['loopFrames'], 0)

    def test_noise_wrap_does_not_fade_to_silence(self):
        for color in ('white', 'pink', 'brown'):
            with self.subTest(color=color):
                pcm = decoded(self.path(self.sounds[color + '-noise']))
                ms10 = RATE // 100
                edge = pcm[-ms10:] + pcm[:ms10]
                typical = statistics.median(rms(pcm[i:i+ms10]) for i in range(ms10, len(pcm)-ms10, RATE//4))
                self.assertLess(abs(20*math.log10(rms(edge)/typical)), 2.5)

    def test_loop_boundary_does_not_introduce_a_large_step(self):
        short = RATE // 100
        long = RATE // 10
        for sound in self.sounds.values():
            pcm = decoded(self.path(sound))
            channels = sound['channels']
            for channel in range(channels):
                with self.subTest(id=sound['id'], channel=channel):
                    head = pcm[channel:long*channels:channels]
                    tail = pcm[len(pcm)-long*channels+channel::channels]
                    near = sorted(abs(b-a) for segment in (tail[-short:], head[:short])
                                  for a,b in zip(segment, segment[1:]))
                    p99 = near[int(.99 * len(near))]
                    self.assertLessEqual(abs(head[0]-tail[-1]), 1.75 * p99)
                    self.assertLess(abs(20*math.log10(rms(head)/rms(tail))), 4.0)

    def test_recording_sources_and_formats_match_the_pinned_recipes(self):
        for name, recording in builder.RECORDINGS.items():
            with self.subTest(name=name):
                sound = self.sounds[name]
                self.assertEqual(sound['sourceStartFrame'], recording.start * RATE)
                self.assertEqual(sound['overlapFrames'], recording.overlap * RATE)
                self.assertLessEqual(recording.length * RATE - sound['sourceLengthFrames'], 959)
                self.assertEqual(sound['channels'], recording.channels)
                self.assertEqual(sound['license'], 'CC0 1.0')
                self.assertFalse(sound['generated'])
                self.assertEqual(sound['sourceUrl'], recording.url)
                self.assertEqual(sound['sourceSha256'], recording.sha256)
                self.assertEqual(sound['creator'], recording.creator)

    def test_all_opus_packets_have_no_tail_discard(self):
        for name in self.sounds:
            with self.subTest(name=name):
                sound = self.sounds[name]
                pre_skip, discard_padding = _probe_ogg_opus_packets(self.path(sound))
                self.assertEqual(pre_skip, 312)
                self.assertEqual(discard_padding, 0)
                self.assertEqual((sound['loopFrames'] + 312) % 960, 0)

    def test_all_frame_counts_match_recipe_and_decode(self):
        for name in [*builder.RECORDINGS, *(f'{color}-noise' for color in builder.NOISE)]:
            with self.subTest(name=name):
                sound = self.sounds[name]
                self.assertEqual(sound['sampleRateHz'], RATE)
                self.assertGreater(sound['overlapFrames'], 0)
                self.assertEqual(sound['loopFrames'], sound['sourceLengthFrames'] - sound['overlapFrames'])
                self.assertEqual(len(decoded(self.path(sound))), sound['loopFrames'] * sound['channels'])
                if name not in builder.RECORDINGS:
                    self.assertTrue(sound['generated'])
                    self.assertEqual(sound['channels'], 1)
                    self.assertEqual(sound['seed'], builder.NOISE[name.removesuffix('-noise')])

    def test_builder_rejects_missing_sound_before_rendering(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            (root / 'assets').mkdir()
            remaining = [sound for sound in self.sounds.values() if sound['id'] != 'rain']
            (root / 'assets/sleep_sounds.json').write_text(json.dumps({'sounds': remaining}))
            hashes = {item.filename: item.sha256 for item in builder.RECORDINGS.values()}
            with (patch.object(builder, 'APP', root),
                  patch.object(builder, 'hash_file', side_effect=lambda file: hashes[file.name]),
                  patch.object(builder, 'pcm_bytes', side_effect=AssertionError('Unexpected rendering'))):
                with self.assertRaisesRegex(ValueError, 'rain'):
                    builder.render(root)

    def test_catalog_matches_all_bundled_bytes(self):
        self.assertEqual(len(self.sounds), 12)
        for sound in self.sounds.values():
            with self.subTest(id=sound['id']):
                data = self.path(sound).read_bytes()
                self.assertEqual(sound['bytes'], len(data))
                self.assertEqual(sound['sha256'], hashlib.sha256(data).hexdigest())
                if 'loopFrames' in sound:
                    self.assertEqual(sound['durationMs'], round(sound['loopFrames'] * 1000 / RATE))


if __name__ == '__main__':
    unittest.main()
