#!/usr/bin/env python3
"""
Pure-Python anti-aliased launcher icon generator for OpenVision DVR.
Generates mipmap-mdpi..xxxhdpi ic_launcher.png files using zero external dependencies.
"""

import math
import os
import struct
import zlib

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def clamp(v, lo=0.0, hi=255.0):
    return lo if v < lo else (hi if v > hi else v)


def lerp(a, b, t):
    return a + (b - a) * t


def blend(dst, src, alpha):
    if alpha <= 0.0:
        return dst
    if alpha >= 1.0:
        return src
    return (
        lerp(dst[0], src[0], alpha),
        lerp(dst[1], src[1], alpha),
        lerp(dst[2], src[2], alpha),
        min(255.0, dst[3] + src[3] * alpha * (1.0 - dst[3] / 255.0)),
    )


def rounded_rect_sdf(px, py, x0, y0, x1, y1, r):
    cx = min(max(px, x0 + r), x1 - r)
    cy = min(max(py, y0 + r), y1 - r)
    return math.hypot(px - cx, py - cy) - r


def write_png(path, width, height, rgba_bytes):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    raw = bytearray()
    stride = width * 4
    for y in range(height):
        raw.append(0)
        raw.extend(rgba_bytes[y * stride:(y + 1) * stride])

    def chunk(tag, data):
        return (
            struct.pack(">I", len(data))
            + tag
            + data
            + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)
        )

    ihdr = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    compressed = zlib.compress(bytes(raw), 9)
    png = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", compressed) + chunk(b"IEND", b"")
    with open(path, "wb") as f:
        f.write(png)


def render_icon(size):
    buf = bytearray(size * size * 4)
    ss = 2
    margin = size * 0.055
    rad = size * 0.22
    cx = size * 0.5
    cy = size * 0.5

    outer_r = size * 0.34
    outer_ring_w = max(1.6, size * 0.065)
    inner_r = size * 0.225
    inner_ring_w = max(1.0, size * 0.022)
    pupil_r = size * 0.115
    spec_cx = cx - size * 0.045
    spec_cy = cy - size * 0.045
    spec_r = max(1.2, size * 0.036)

    for py in range(size):
        for px in range(size):
            r_acc = g_acc = b_acc = a_acc = 0.0
            for sy in range(ss):
                for sx in range(ss):
                    x = px + (sx + 0.5) / ss
                    y = py + (sy + 0.5) / ss
                    sdf = rounded_rect_sdf(x, y, margin, margin, size - margin, size - margin, rad)
                    if sdf > 1.0:
                        col = (0.0, 0.0, 0.0, 0.0)
                    else:
                        edge_a = clamp(1.0 - max(0.0, sdf), 0.0, 1.0)
                        d = math.hypot(x - cx, y - cy)

                        # Matte obsidian squircle background + subtle center glow
                        glow = max(0.0, 1.0 - d / (size * 0.58))
                        col = (
                            lerp(9.0, 14.0, glow * 0.65),
                            lerp(12.0, 32.0, glow * 0.75),
                            lerp(11.0, 26.0, glow * 0.75),
                            255.0,
                        )

                        # Hairline border
                        if sdf > -max(1.2, size * 0.022):
                            col = blend(col, (30.0, 44.0, 38.0, 255.0), 0.85)

                        # Dark emerald lens fill inside outer ring
                        if d <= outer_r:
                            lens_a = clamp(outer_r - d + 0.8, 0.0, 1.0)
                            col = blend(col, (13.0, 28.0, 23.0, 255.0), lens_a)

                        # Outer emerald optical ring
                        ring_d = abs(d - outer_r)
                        if ring_d <= outer_ring_w * 0.5 + 0.8:
                            ra = clamp((outer_ring_w * 0.5 + 0.8 - ring_d) / 1.2, 0.0, 1.0)
                            col = blend(col, (52.0, 211.0, 153.0, 255.0), ra)

                        # Inner subtle aperture ring
                        aring_d = abs(d - inner_r)
                        if aring_d <= inner_ring_w * 0.5 + 0.8:
                            aa = clamp((inner_ring_w * 0.5 + 0.8 - aring_d) / 1.2, 0.0, 1.0)
                            col = blend(col, (16.0, 185.0, 129.0, 255.0), aa * 0.55)

                        # Center emerald iris pupil
                        if d <= pupil_r + 0.8:
                            pa = clamp(pupil_r + 0.8 - d, 0.0, 1.0)
                            col = blend(col, (52.0, 211.0, 153.0, 255.0), pa)

                        # Specular catchlight dot
                        sd = math.hypot(x - spec_cx, y - spec_cy)
                        if sd <= spec_r + 0.8:
                            sa = clamp(spec_r + 0.8 - sd, 0.0, 1.0)
                            col = blend(col, (241.0, 253.0, 248.0, 255.0), sa * 0.92)

                        col = (col[0], col[1], col[2], col[3] * edge_a)

                    r_acc += col[0] * (col[3] / 255.0)
                    g_acc += col[1] * (col[3] / 255.0)
                    b_acc += col[2] * (col[3] / 255.0)
                    a_acc += col[3]

            n = ss * ss
            alpha = clamp(a_acc / n, 0.0, 255.0)
            idx = (py * size + px) * 4
            if alpha > 0.5:
                scale_rgb = 255.0 / alpha
                buf[idx] = int(clamp(r_acc / n * scale_rgb))
                buf[idx + 1] = int(clamp(g_acc / n * scale_rgb))
                buf[idx + 2] = int(clamp(b_acc / n * scale_rgb))
                buf[idx + 3] = int(round(alpha))
            else:
                buf[idx:idx + 4] = b"\x00\x00\x00\x00"
    return bytes(buf)


def main():
    densities = [
        ("mipmap-mdpi", 48),
        ("mipmap-hdpi", 72),
        ("mipmap-xhdpi", 96),
        ("mipmap-xxhdpi", 144),
        ("mipmap-xxxhdpi", 192),
    ]
    for folder, sz in densities:
        write_png(
            os.path.join(ROOT, "android", "res", folder, "ic_launcher.png"),
            sz, sz, render_icon(sz)
        )
    print("Generated OpenVision DVR launcher icons successfully.")


if __name__ == "__main__":
    main()
