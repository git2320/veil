"""Generate local media fixtures with imageio-ffmpeg. No remote media or licence server is used."""
from pathlib import Path
import subprocess
import imageio_ffmpeg

DEST = Path(__file__).resolve().parents[1] / "app/src/androidTest/assets/download"
DEST.mkdir(parents=True, exist_ok=True)
FFMPEG = imageio_ffmpeg.get_ffmpeg_exe()


def run(folder, extra, audio=True, video=True):
    target = DEST / folder
    target.mkdir(exist_ok=True)
    cmd = [FFMPEG, "-hide_banner", "-loglevel", "error", "-y", "-f", "lavfi", "-i", "testsrc2=size=160x90:rate=10",
           "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100", "-t", "4"]
    if video:
        cmd += ["-map", "0:v:0", "-c:v", "libx264", "-profile:v", "baseline", "-bf", "0", "-g", "10", "-keyint_min", "10", "-sc_threshold", "0", "-pix_fmt", "yuv420p"]
    if audio:
        cmd += ["-map", "1:a:0", "-c:a", "aac", "-b:a", "64k"]
    subprocess.run(cmd + extra, cwd=target, check=True)


run("ts", ["-f", "hls", "-hls_time", "1", "-hls_list_size", "0", "-hls_segment_filename", "segment%03d.ts", "index.m3u8"])
noheaders = DEST / "noheaders"
noheaders.mkdir(exist_ok=True)
(noheaders / "index.m3u8").write_bytes((DEST / "ts/index.m3u8").read_bytes())
for i in range(4):
    data = bytearray((DEST / f"ts/segment{i:03d}.ts").read_bytes())
    if i:
        # Keep TS/PES lengths and timestamps intact, but omit repeated AVC parameter sets.
        for at in range(len(data) - 3):
            if data[at:at + 3] == b"\x00\x00\x01" and data[at + 3] & 31 in (7, 8):
                data[at + 3] = 12  # filler NAL; parameter sets occur only in segment zero.
    (noheaders / f"segment{i:03d}.ts").write_bytes(data)
run("range", ["-f", "hls", "-hls_time", "1", "-hls_list_size", "0", "-hls_flags", "single_file", "index.m3u8"])
run("fmp4", ["-f", "hls", "-hls_time", "1", "-hls_list_size", "0", "-hls_segment_type", "fmp4", "index.m3u8"])
aes = DEST / "aes"
aes.mkdir(exist_ok=True)
(aes / "key.bin").write_bytes(bytes(range(16)))
(aes / "keyinfo.txt").write_text("key.bin\n" + str((aes / "key.bin").resolve()).replace("\\", "/") + "\n00112233445566778899aabbccddeeff\n")
run("aes", ["-f", "hls", "-hls_time", "1", "-hls_list_size", "0", "-hls_key_info_file", "keyinfo.txt", "index.m3u8"])
(aes / "keyinfo.txt").unlink()
run("dash", ["-f", "dash", "-seg_duration", "1", "-use_template", "1", "-use_timeline", "1", "index.mpd"])
run("separate", ["-f", "hls", "-hls_time", "1", "-hls_list_size", "0", "-hls_segment_type", "fmp4", "-hls_fmp4_init_filename", "v-init.mp4", "video.m3u8"], audio=False)
run("separate", ["-f", "hls", "-hls_time", "1", "-hls_list_size", "0", "-hls_segment_type", "fmp4", "-hls_fmp4_init_filename", "a-init.mp4", "audio.m3u8"], video=False)
(DEST / "separate/master.m3u8").write_text('#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="Audio",DEFAULT=YES,URI="audio.m3u8"\n#EXT-X-STREAM-INF:BANDWIDTH=300000,RESOLUTION=160x90,AUDIO="a",CODECS="avc1.42c00b,mp4a.40.2"\nvideo.m3u8\n')
playlist = (aes / "index.m3u8").read_text()
key = next(line for line in playlist.splitlines() if line.startswith("#EXT-X-KEY"))
segment = next(line for line in playlist.splitlines() if line.endswith(".ts"))
(aes / "1000.m3u8").write_text("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:1\n" + key + "\n" + "".join(f"#EXTINF:1.0,\n{segment}?n={i}\n" for i in range(1000)) + "#EXT-X-ENDLIST\n")
(DEST / "ts/live.m3u8").write_text((DEST / "ts/index.m3u8").read_text().replace("#EXT-X-ENDLIST", ""))
(DEST / "ts/discontinuity.m3u8").write_text((DEST / "ts/index.m3u8").read_text().replace("#EXTINF:1.000000,", "#EXT-X-DISCONTINUITY\n#EXTINF:1.000000,"))
print("Generated", DEST)
