# Draws the sample book cover: tools/sample/OEBPS/images/cover.png (600 x 900, flat colors, no text).
# Run: python3 -I tools/cover.py   Same output every time. Only the Python standard library.
import struct, zlib, os

W, H = 600, 900
BG = (0x1F, 0x3D, 0x4A)       # deep teal wall
SHELF = (0xC9, 0xA2, 0x6B)    # warm wood
SHADE = (0x15, 0x2B, 0x35)    # shadow under the shelf
LAMP = (0xF4, 0xD0, 0x7A)     # lamp glow
GLOW = (0x2C, 0x55, 0x66)     # soft ring around the lamp
BOOKS = [(0xD9, 0x6C, 0x4F), (0xF1, 0xE6, 0xCF), (0x7F, 0xB0, 0x9A), (0xE3, 0xB5, 0x4A), (0xB5, 0x5D, 0x7A), (0xF1, 0xE6, 0xCF), (0x5B, 0x8F, 0xB9)]

px = [[BG] * W for _ in range(H)]

def rect(x0, y0, x1, y1, c):
    for y in range(max(0, y0), min(H, y1)):
        row = px[y]
        for x in range(max(0, x0), min(W, x1)):
            row[x] = c

def disc(cx, cy, r, c):
    for y in range(cy - r, cy + r + 1):
        for x in range(cx - r, cx + r + 1):
            if 0 <= x < W and 0 <= y < H and (x - cx) ** 2 + (y - cy) ** 2 <= r * r:
                px[y][x] = c

# Lamp in the upper half: a glow and a flame.
disc(300, 270, 150, GLOW)
disc(300, 270, 70, LAMP)

# Shelf with a row of books standing on it.
shelf_top = 700
heights = [190, 150, 220, 170, 200, 140, 180]
x = 60
for i, h in enumerate(heights):
    w = 56 if i % 2 == 0 else 68
    rect(x, shelf_top - h, x + w, shelf_top, BOOKS[i])
    rect(x, shelf_top - h + 22, x + w, shelf_top - h + 30, BG)   # one band near the top of each spine
    x += w + 8
rect(40, shelf_top, W - 40, shelf_top + 26, SHELF)
rect(40, shelf_top + 26, W - 40, shelf_top + 40, SHADE)

raw = b''.join(b'\x00' + b''.join(bytes(p) for p in row) for row in px)

def chunk(kind, data):
    body = kind + data
    return struct.pack('>I', len(data)) + body + struct.pack('>I', zlib.crc32(body) & 0xFFFFFFFF)

png = b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', W, H, 8, 2, 0, 0, 0)) + chunk(b'IDAT', zlib.compress(raw, 9)) + chunk(b'IEND', b'')
out = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'sample', 'OEBPS', 'images', 'cover.png')
with open(out, 'wb') as f:
    f.write(png)
print('wrote', out, len(png), 'bytes')
