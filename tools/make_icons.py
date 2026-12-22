#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""从 assets/logo-source.png（用户设计的 LOGO，白底）生成「AI私人助理」全套 Android 图标。
纯标准库：自带 PNG 解码 / 白底转透明 / 面积平均缩放 / PNG 编码，无第三方依赖。
  用法：python tools/make_icons.py
产出：
  android/.../mipmap-*/ic_launcher.png              白底圆角方块 + LOGO（旧式图标）
  android/.../mipmap-*/ic_launcher_round.png        白底圆形 + LOGO
  android/.../mipmap-*/ic_launcher_foreground.png   透明底 LOGO（自适应图标前景，配白底）
  assets/logo-app-192.png / assets/logo-datauri.txt 界面内用的 LOGO 与 data URI
"""
import os
import struct
import zlib
import base64
from array import array

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.join(HERE, '..')
SRC = os.path.join(ROOT, 'assets', 'logo-source.png')
RES = os.path.join(ROOT, 'android', 'app', 'src', 'main', 'res')


# ---------------- PNG 解码 ----------------
def decode_png(path):
    d = open(path, 'rb').read()
    assert d[:8] == b'\x89PNG\r\n\x1a\n', 'not a png'
    pos = 8
    idat = []
    w = h = bd = ct = inter = 0
    while pos < len(d):
        ln = struct.unpack('>I', d[pos:pos + 4])[0]
        tag = d[pos + 4:pos + 8]
        data = d[pos + 8:pos + 8 + ln]
        if tag == b'IHDR':
            w, h, bd, ct, _, _, inter = struct.unpack('>IIBBBBB', data)
        elif tag == b'IDAT':
            idat.append(data)
        pos += 12 + ln
    assert bd == 8 and ct in (2, 6) and inter == 0, 'unsupported png: bd=%s ct=%s inter=%s' % (bd, ct, inter)
    ch = 4 if ct == 6 else 3
    raw = zlib.decompress(b''.join(idat))
    stride = w * ch
    out = bytearray(h * stride)
    prev = bytearray(stride)
    p = 0
    for y in range(h):
        ft = raw[p]
        p += 1
        line = bytearray(raw[p:p + stride])
        p += stride
        if ft == 1:
            for i in range(ch, stride):
                line[i] = (line[i] + line[i - ch]) & 255
        elif ft == 2:
            for i in range(stride):
                line[i] = (line[i] + prev[i]) & 255
        elif ft == 3:
            for i in range(stride):
                a = line[i - ch] if i >= ch else 0
                line[i] = (line[i] + ((a + prev[i]) >> 1)) & 255
        elif ft == 4:
            for i in range(stride):
                a = line[i - ch] if i >= ch else 0
                b = prev[i]
                c = prev[i - ch] if i >= ch else 0
                pa = abs(b - c)
                pb = abs(a - c)
                pc = abs(a + b - 2 * c)
                pr = a if (pa <= pb and pa <= pc) else (b if pb <= pc else c)
                line[i] = (line[i] + pr) & 255
        out[y * stride:(y + 1) * stride] = line
        prev = line
    px = bytearray(w * h * 4)
    if ch == 4:
        px[:] = out
    else:
        for i in range(w * h):
            px[i * 4] = out[i * 3]
            px[i * 4 + 1] = out[i * 3 + 1]
            px[i * 4 + 2] = out[i * 3 + 2]
            px[i * 4 + 3] = 255
    return w, h, px


def encode_png(w, h, rgba):
    def chunk(tag, data):
        return struct.pack('>I', len(data)) + tag + data + struct.pack('>I', zlib.crc32(tag + data) & 0xffffffff)
    rows = bytearray()
    stride = w * 4
    for y in range(h):
        rows.append(0)
        rows += rgba[y * stride:(y + 1) * stride]
    ihdr = struct.pack('>IIBBBBB', w, h, 8, 6, 0, 0, 0)
    return b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', ihdr) + chunk(b'IDAT', zlib.compress(bytes(rows), 9)) + chunk(b'IEND', b'')


# ---------------- 白底 → 透明（color-to-alpha）+ 裁边 ----------------
def white_to_alpha(w, h, px):
    out = bytearray(w * h * 4)
    minx, miny, maxx, maxy = w, h, -1, -1
    for i in range(w * h):
        r, g, b, a0 = px[i * 4], px[i * 4 + 1], px[i * 4 + 2], px[i * 4 + 3]
        if a0 < 255:
            r = 255 - ((255 - r) * a0 // 255)
            g = 255 - ((255 - g) * a0 // 255)
            b = 255 - ((255 - b) * a0 // 255)
        a = max(255 - r, 255 - g, 255 - b) / 255.0
        if a < 0.07:          # 白纸纹理噪声底直接透明
            continue
        a = min(1.0, a)
        cr = int(max(0, min(255, (r - 255 * (1 - a)) / a)))
        cg = int(max(0, min(255, (g - 255 * (1 - a)) / a)))
        cb = int(max(0, min(255, (b - 255 * (1 - a)) / a)))
        aa = int(a * 255)
        out[i * 4:i * 4 + 4] = bytes((cr, cg, cb, aa))
        if aa >= 40:
            x, y = i % w, i // w
            if x < minx: minx = x
            if x > maxx: maxx = x
            if y < miny: miny = y
            if y > maxy: maxy = y
    pad = max(3, int((maxx - minx) * 0.01))
    x0, y0 = max(0, minx - pad), max(0, miny - pad)
    x1, y1 = min(w - 1, maxx + pad), min(h - 1, maxy + pad)
    cw, ch = x1 - x0 + 1, y1 - y0 + 1
    crop = bytearray(cw * ch * 4)
    for y in range(ch):
        s = ((y0 + y) * w + x0) * 4
        d = y * cw * 4
        crop[d:d + cw * 4] = out[s:s + cw * 4]
    return cw, ch, crop


# ---------------- 预乘 float 通道 + 面积平均缩放 ----------------
def to_pm(rgba, w, h):
    n = w * h
    R = array('f', [0.0]) * n
    G = array('f', [0.0]) * n
    B = array('f', [0.0]) * n
    A = array('f', [0.0]) * n
    for i in range(n):
        a = rgba[i * 4 + 3] / 255.0
        R[i] = rgba[i * 4] * a
        G[i] = rgba[i * 4 + 1] * a
        B[i] = rgba[i * 4 + 2] * a
        A[i] = a
    return R, G, B, A


def box_down(R, G, B, A, sw, sh, dw, dh):
    oR = array('f', [0.0]) * (dw * dh)
    oG = array('f', [0.0]) * (dw * dh)
    oB = array('f', [0.0]) * (dw * dh)
    oA = array('f', [0.0]) * (dw * dh)
    sx, sy = sw / float(dw), sh / float(dh)
    for dy in range(dh):
        y0, y1 = dy * sy, (dy + 1) * sy
        iy0, iy1 = int(y0), min(sh, int(y1 + 0.999999))
        wy = [(yy, min(y1, yy + 1.0) - max(y0, yy)) for yy in range(iy0, iy1)]
        for dx in range(dw):
            x0, x1 = dx * sx, (dx + 1) * sx
            ix0, ix1 = int(x0), min(sw, int(x1 + 0.999999))
            wx = [(xx, min(x1, xx + 1.0) - max(x0, xx)) for xx in range(ix0, ix1)]
            sr = sg = sb = sa = ws = 0.0
            for yy, w_y in wy:
                base = yy * sw
                for xx, w_x in wx:
                    wgt = w_x * w_y
                    k = base + xx
                    sr += R[k] * wgt
                    sg += G[k] * wgt
                    sb += B[k] * wgt
                    sa += A[k] * wgt
                    ws += wgt
            if ws > 0:
                k = dy * dw + dx
                oR[k] = sr / ws
                oG[k] = sg / ws
                oB[k] = sb / ws
                oA[k] = sa / ws
    return oR, oG, oB, oA


def in_round_rect(x, y, S, r):
    return ((x < r and y < r and (x - r) ** 2 + (y - r) ** 2 > r * r) or
            (x > S - r and y < r and (x - (S - r)) ** 2 + (y - r) ** 2 > r * r) or
            (x < r and y > S - r and (x - r) ** 2 + (y - (S - r)) ** 2 > r * r) or
            (x > S - r and y > S - r and (x - (S - r)) ** 2 + (y - (S - r)) ** 2 > r * r))


def in_circle(x, y, S):
    c = S / 2.0
    return (x - c) ** 2 + (y - c) ** 2 <= (S / 2.0) ** 2


def draw_logo(S, logo_pm, lw, lh, target_w, bg=None):
    """把预乘 LOGO 缩到 target_w 宽居中画到 SxS：bg(x,y) 为真的像素铺白底。"""
    R, G, B, A = logo_pm
    dw = max(1, int(round(target_w)))
    dh = max(1, int(round(target_w * lh / float(lw))))
    dR, dG, dB, dA = box_down(R, G, B, A, lw, lh, dw, dh)
    ox, oy = (S - dw) // 2, (S - dh) // 2
    cR = array('f', [0.0]) * (S * S)
    cG = array('f', [0.0]) * (S * S)
    cB = array('f', [0.0]) * (S * S)
    cA = array('f', [0.0]) * (S * S)
    if bg is not None:
        for y in range(S):
            for x in range(S):
                if bg(x + 0.5, y + 0.5):
                    k = y * S + x
                    cR[k] = cG[k] = cB[k] = 255.0
                    cA[k] = 1.0
    for y in range(dh):
        cy = oy + y
        if not (0 <= cy < S):
            continue
        for x in range(dw):
            cx = ox + x
            if not (0 <= cx < S):
                continue
            k = y * dw + x
            a = dA[k]
            if a <= 0:
                continue
            nf = 1.0 - a
            j = cy * S + cx
            cR[j] = dR[k] + cR[j] * nf
            cG[j] = dG[k] + cG[j] * nf
            cB[j] = dB[k] + cB[j] * nf
            cA[j] = a + cA[j] * nf
    out = bytearray(S * S * 4)
    for i in range(S * S):
        a = cA[i]
        if a <= 0.0001:
            continue
        out[i * 4] = max(0, min(255, int(round(cR[i] / a))))
        out[i * 4 + 1] = max(0, min(255, int(round(cG[i] / a))))
        out[i * 4 + 2] = max(0, min(255, int(round(cB[i] / a))))
        out[i * 4 + 3] = max(0, min(255, int(round(a * 255))))
    return out


DENSITIES = {'mdpi': 1.0, 'hdpi': 1.5, 'xhdpi': 2.0, 'xxhdpi': 3.0, 'xxxhdpi': 4.0}


def main():
    w, h, px = decode_png(SRC)
    cw, ch, logo = white_to_alpha(w, h, px)
    print('source', w, h, '-> logo bbox', cw, ch)
    # 先缩到 480 宽的工作尺寸（之后各尺寸都从它面积平均，快且够精度）
    pm = to_pm(logo, cw, ch)
    ww = min(cw, 480)
    wh = max(1, int(round(ch * ww / float(cw))))
    if (ww, wh) != (cw, ch):
        pm = box_down(pm[0], pm[1], pm[2], pm[3], cw, ch, ww, wh)
    else:
        ww, wh = cw, ch
    for name, k in DENSITIES.items():
        d = os.path.join(RES, 'mipmap-' + name)
        if not os.path.isdir(d):
            os.makedirs(d)
        S = int(round(48 * k))
        r = S * 0.20
        ic = draw_logo(S, pm, ww, wh, S * 0.78, bg=lambda x, y, S=S, r=r: not in_round_rect(x, y, S, r))
        open(os.path.join(d, 'ic_launcher.png'), 'wb').write(encode_png(S, S, ic))
        ir = draw_logo(S, pm, ww, wh, S * 0.68, bg=lambda x, y, S=S: in_circle(x, y, S))
        open(os.path.join(d, 'ic_launcher_round.png'), 'wb').write(encode_png(S, S, ir))
        F = int(round(108 * k))
        fg = draw_logo(F, pm, ww, wh, F * 0.56, bg=None)
        open(os.path.join(d, 'ic_launcher_foreground.png'), 'wb').write(encode_png(F, F, fg))
        print('ok', name, S, F)
    app = draw_logo(192, pm, ww, wh, 192 * 0.98, bg=None)
    png = encode_png(192, 192, app)
    open(os.path.join(ROOT, 'assets', 'logo-app-192.png'), 'wb').write(png)
    uri = 'data:image/png;base64,' + base64.b64encode(png).decode('ascii')
    open(os.path.join(ROOT, 'assets', 'logo-datauri.txt'), 'w').write(uri)
    print('app logo png bytes', len(png), 'datauri chars', len(uri))

    # 启动页：宣纸底 + 居中 LOGO
    splash_sizes = {
        'port-mdpi': (320, 480), 'port-hdpi': (480, 800), 'port-xhdpi': (720, 1280),
        'port-xxhdpi': (960, 1600), 'port-xxxhdpi': (1280, 1920),
        'land-mdpi': (480, 320), 'land-hdpi': (800, 480), 'land-xhdpi': (1280, 720),
        'land-xxhdpi': (1600, 960), 'land-xxxhdpi': (1920, 1280),
    }
    PAPER = (244, 237, 221)
    for name, (W, H) in splash_sizes.items():
        d = os.path.join(RES, 'drawable-' + name)
        if not os.path.isdir(d):
            continue
        # 纸底
        cR = array('f', [PAPER[0] * 1.0]) * (W * H)
        cG = array('f', [PAPER[1] * 1.0]) * (W * H)
        cB = array('f', [PAPER[2] * 1.0]) * (W * H)
        cA = array('f', [1.0]) * (W * H)
        tw = int(min(W, H) * 0.42)
        dw, dh = tw, max(1, int(round(tw * wh / float(ww))))
        dR, dG, dB, dA = box_down(pm[0], pm[1], pm[2], pm[3], ww, wh, dw, dh)
        ox, oy = (W - dw) // 2, (H - dh) // 2
        for y in range(dh):
            for x in range(dw):
                k = y * dw + x
                a = dA[k]
                if a <= 0:
                    continue
                j = (oy + y) * W + (ox + x)
                nf = 1.0 - a
                cR[j] = dR[k] + cR[j] * nf
                cG[j] = dG[k] + cG[j] * nf
                cB[j] = dB[k] + cB[j] * nf
        out = bytearray(W * H * 4)
        for i in range(W * H):
            out[i * 4] = max(0, min(255, int(round(cR[i]))))
            out[i * 4 + 1] = max(0, min(255, int(round(cG[i]))))
            out[i * 4 + 2] = max(0, min(255, int(round(cB[i]))))
            out[i * 4 + 3] = 255
        # 编码成 RGB（不带 alpha，省体积）
        open(os.path.join(d, 'splash.png'), 'wb').write(encode_rgb_png(W, H, out))
        if name == 'port-xxxhdpi':
            open(os.path.join(RES, 'drawable', 'splash.png'), 'wb').write(encode_rgb_png(W, H, out))
        print('splash', name, W, H)


def encode_rgb_png(w, h, rgba):
    def chunk(tag, data):
        return struct.pack('>I', len(data)) + tag + data + struct.pack('>I', zlib.crc32(tag + data) & 0xffffffff)
    rows = bytearray()
    for y in range(h):
        rows.append(0)
        r0 = y * w * 4
        for x in range(w):
            rows += rgba[r0 + x * 4:r0 + x * 4 + 3]
    ihdr = struct.pack('>IIBBBBB', w, h, 8, 2, 0, 0, 0)
    return b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', ihdr) + chunk(b'IDAT', zlib.compress(bytes(rows), 9)) + chunk(b'IEND', b'')


if __name__ == '__main__':
    main()
