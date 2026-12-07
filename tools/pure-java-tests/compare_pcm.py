"""Checks that our Ogg decodes to the same samples as the original, allowing for
the original's pre-skip (ffmpeg trims it; ours declares none)."""
import array
import sys

a = array.array("h", open(sys.argv[1], "rb").read())
b = array.array("h", open(sys.argv[2], "rb").read())
best = None
for shift in range(0, 2000):
    n = min(len(a), len(b) - shift) - 10
    if n <= 0:
        break
    diff = max(abs(a[k] - b[k + shift]) for k in range(1000, n, 997))
    if best is None or diff < best[1]:
        best = (shift, diff)
    if diff == 0:
        break
shift, diff = best
ok = diff <= 2
print(("PASS" if ok else "FAIL"),
      f"decoded audio matches original (offset {shift} samples = pre-skip, max diff {diff}); "
      f"lengths {len(a)/48000:.2f}s vs {len(b)/48000:.2f}s")
sys.exit(0 if ok else 1)
