"""Print the times at which "Mark problem" was tapped in an AR session recording.

Usage: python3 tools/recording-marks.py <recording.mp4>

Prints one time per line, in seconds from the start of the recording; nothing for a recording
without marks. The app records its actions in its own track (SessionRecorder.kt), recognised here
by its MIME type; ffprobe (part of ffmpeg) reads its samples.
"""
import struct
import subprocess
import sys

ACTIONS_MIME = b"application/x-arhomedecor-actions"
# UserAction.encode(): format version 1, then the action type (4 = MarkProblem).
MARK_PROBLEM = "0104"


def boxes(f, start, end):
    """(type, payload start, box end) of the MP4 boxes between start and end."""
    offset = start
    while offset + 8 <= end:
        f.seek(offset)
        size, kind = struct.unpack(">I4s", f.read(8))
        header = 8
        if size == 1:
            size = struct.unpack(">Q", f.read(8))[0]
            header = 16
        elif size == 0:
            size = end - offset
        if size < header:
            return
        yield kind, offset + header, offset + size
        offset += size


def child(f, start, end, kind):
    return next(((s, e) for k, s, e in boxes(f, start, end) if k == kind), None)


def actions_track_index(path):
    """Index of the app's actions track among the file's tracks (ffprobe's stream index)."""
    with open(path, "rb") as f:
        f.seek(0, 2)
        moov = child(f, 0, f.tell(), b"moov")
        if moov is None:
            return None
        index = 0
        for kind, start, end in boxes(f, *moov):
            if kind != b"trak":
                continue
            stsd = None
            box = (start, end)
            for name in (b"mdia", b"minf", b"stbl", b"stsd"):
                box = child(f, *box, name) if box else None
            stsd = box
            if stsd:
                f.seek(stsd[0])
                if ACTIONS_MIME in f.read(min(stsd[1] - stsd[0], 4096)):
                    return index
            index += 1
    return None


def mark_times(path):
    index = actions_track_index(path)
    if index is None:
        return []
    out = subprocess.run(
        ["ffprobe", "-v", "error", "-select_streams", str(index), "-show_packets", "-show_data",
         "-of", "compact", path],
        check=True, capture_output=True, text=True,
    ).stdout
    times = []
    for packet in out.split("packet|")[1:]:
        fields = dict(f.split("=", 1) for f in packet.split("|") if "=" in f and not f.startswith("data="))
        data = packet.split("data=", 1)[1] if "data=" in packet else ""
        # Hex dump lines look like "00000000: 0104 0000 ...".
        words = data.replace("\\n", "\n").split(":", 1)
        if len(words) == 2 and words[1].split()[:1] == [MARK_PROBLEM]:
            times.append(float(fields["pts_time"]))
    return sorted(times)


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    for t in mark_times(sys.argv[1]):
        print(f"{t:.1f}")
