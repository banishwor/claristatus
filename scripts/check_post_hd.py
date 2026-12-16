"""Inspect actual direct-post MP4 parts in timeline order. Requires ffprobe.
Example: python3 scripts/check_post_hd.py FHD 2250 part1.mp4 part2.mp4 part3.mp4
Use --silent for a timeline with no audio. This cannot verify visual effects,
content sync or encode count from the MP4 alone.
"""
import argparse
import json
import subprocess


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def inspect(path, size, cap, frames, silent, level):
    raw = subprocess.check_output([
        'ffprobe', '-v', 'error', '-show_streams', '-show_packets',
        '-show_entries', 'stream=index,codec_type,codec_name,width,height,profile,level,sample_rate,bit_rate:packet=stream_index,pts_time,duration_time,size,flags',
        '-of', 'json', path])
    result = json.loads(raw)
    video, = (s for s in result['streams'] if s['codec_type'] == 'video')
    audio = [s for s in result['streams'] if s['codec_type'] == 'audio']
    packets = sorted((p for p in result['packets'] if p['stream_index'] == video['index']),
                     key=lambda p: float(p['pts_time']))
    require(len(packets) == frames, f'{path}: expected {frames} frames, found {len(packets)}')
    require((video['width'], video['height']) == size, f'{path}: canvas mismatch')
    require((video['codec_name'], video['profile'], video['level']) == ('h264', 'High', level),
            f'{path}: expected AVC High {level // 10}.{level % 10}')
    keys = []
    bits = [0]
    left = peak = 0
    for index, p in enumerate(packets):
        pts = float(p['pts_time'])
        require(abs(pts - index / 30) <= .001, f'{path}: frame {index} PTS {pts}')
        if 'K' in p['flags']:
            keys.append(index)
        bits.append(bits[-1] + 8 * int(p['size']))
        while round((pts - float(packets[left]['pts_time'])) * 1e6) >= 1000000:
            left += 1
        peak = max(peak, bits[-1] - bits[left])
    require(keys and keys[0] == 0, f'{path}: no initial keyframe')
    gop = max(b - a for a, b in zip(keys, keys[1:] + [frames]))
    require(gop <= 30, f'{path}: GOP {gop}')
    mean = bits[-1] * 30 / frames
    report = dict(file=path, frames=frames, fps=30, video=video, mean_bps=mean,
                  peak_1s_bits=peak, max_gop_frames=gop)
    require(len(audio) == (0 if silent else 1), f'{path}: unexpected track count')
    if audio:
        track, = audio
        require(track['codec_name'] == 'aac' and int(track['sample_rate']) == 44100,
                f'{path}: unexpected audio format')
        samples = [p for p in result['packets'] if p['stream_index'] == track['index']]
        first = float(samples[0]['pts_time'])
        last = float(samples[-1]['pts_time']) + float(samples[-1]['duration_time'])
        report.update(audio=track, start_skew_ms=first*1000, end_skew_ms=(last-frames/30)*1000)
        # Start ≤50 ms (sync), end ≤120 ms (AAC priming/padding tail).
        require(abs(first) <= .05 and abs(last-frames/30) <= .12,
                f'{path}: audio boundary skew start {first*1000:.0f} ms (max 50), '
                f'end {(last-frames/30)*1000:.0f} ms (max 120)')
    print(json.dumps(report, sort_keys=True))
    # Mean is the hard gate; peak_1s_bits is reported only (VBR bursts).
    require(mean <= cap, f'{path}: mean {mean/1e6:.2f} Mbps exceeds {cap/1e6:.2f} Mbps ceiling')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('preset', choices=['FHD', 'HD'])
    parser.add_argument('frames', type=int)
    parser.add_argument('parts', nargs='+')
    parser.add_argument('--silent', action='store_true')
    args = parser.parse_args()
    require(0 < args.frames <= 7200, 'Invalid timeline length')
    # FHD 1152x1920 exceeds Level 4.1 macroblock limits: High 4.2. HD: High 4.1.
    size, step, ceiling, level = ((1152, 1920), 900, 3500000, 42) if args.preset == 'FHD' else ((768, 1280), 1800, 2500000, 41)
    count, tail = divmod(args.frames, step)
    groups = [step] * count
    if tail and groups and tail < 45:
        groups[-1] += tail
    elif tail:
        groups.append(tail)
    require(len(args.parts) == len(groups), f'Expected frame counts {groups}')
    for name, n in zip(args.parts, groups):
        inspect(name, size, ceiling, n, args.silent, level)
