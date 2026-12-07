"""Pulls raw Opus packets out of an Ogg Opus file, as the pendant would send them."""
import struct
import sys

data = open(sys.argv[1], "rb").read()
i, cur, packets = 0, b"", []
while i < len(data):
    assert data[i:i + 4] == b"OggS", "not an Ogg page"
    nseg = data[i + 26]
    segs = data[i + 27:i + 27 + nseg]
    body = i + 27 + nseg
    for s in segs:
        cur += data[body:body + s]
        body += s
        if s < 255:
            packets.append(cur)
            cur = b""
    i = body
packets = packets[2:]  # OpusHead, OpusTags
with open(sys.argv[2], "wb") as f:
    for p in packets:
        f.write(struct.pack("<H", len(p)) + p)
print(f"{len(packets)} packets, first TOC 0x{packets[0][0]:02x}")
