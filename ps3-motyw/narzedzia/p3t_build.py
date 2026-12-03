#!/usr/bin/env python3
"""Buduje plik motywu PS3 (.p3t, kontener CXML "P3TF") z obrazków PNG/JPG.

Układ odtworzony z działającego motywu:
  nagłówek 0x40: "P3TF", wersja 0x110, potem 6 par (offset, rozmiar), big-endian:
  tree, idtable, stringtable, intarray, floatarray, filetable.
  Ikony: GIM 128x128 RGBA8888 (big-endian, "PSP"), skompresowane zlib,
  atrybut size = rozmiar po rozpakowaniu. Tła: JPEG 1920x1080 (atrybut hd).
"""
import struct, zlib, sys, time
from PIL import Image

ICON_IDS = ["icon_setting", "icon_photo", "icon_user", "icon_music", "icon_video",
            "icon_poweroff", "icon_game", "icon_network", "icon_friend", "icon_tv"]

def gim_rgba(img, size=(128, 128)):
    img = img.convert("RGBA")
    if img.size != size:
        img = img.resize(size, Image.LANCZOS)
    w, h = img.size
    px = img.tobytes()
    out = bytearray(b".GIM1.00\x00PSP\x00\x00\x00\x00")
    out += struct.pack(">HHIII", 2, 0, 0x60 + 0x10 + len(px), 0x10, 0x10)          # root
    out += struct.pack(">HHIII", 3, 0, 0x50 + 0x10 + len(px), 0x10, 0x10)          # picture
    out += struct.pack(">HHIII", 4, 0, 0x50 + len(px), 0x50 + len(px), 0x10)       # image
    hdr = struct.pack(">HHHHHHHHHH", 0x30, 0, 3, 0, w, h, 32, 16, 1, 2)
    hdr += struct.pack(">IIIII", 0, 0x30, 0x40, 0x40 + len(px), 0)
    hdr += struct.pack(">HHHH", 1, 1, 3, 1) + struct.pack(">I", 0x40)
    out += hdr.ljust(0x40, b"\x00") + px
    return bytes(out)

class Strings:
    def __init__(s): s.buf = bytearray(); s.map = {}
    def add(s, t):
        if t not in s.map:
            s.map[t] = len(s.buf); s.buf += t.encode("utf-8") + b"\x00"
        return s.map[t]

def build(out_path, icons, backgrounds, info, font=2, color=9, preview=None, theme_icon=None):
    S = Strings(); files = bytearray(); ids = bytearray()

    def addfile(data):
        off = len(files); files.extend(data)
        files.extend(b"\x00" * (-len(files) % 16)); return off, len(data)

    # drzewo: (nazwa, [atrybuty], [dzieci]); atrybut = (nazwa, typ, a, b) lub ('id', 'ref', idname)
    def E(name, attrs=(), kids=()): return [name, list(attrs), list(kids), 0]
    icon_els = []
    for iid in ICON_IDS:
        g = gim_rgba(Image.open(icons[iid]))
        off, size = addfile(zlib.compress(g, 9))
        icon_els.append(E("icon", [("src", 6, off, size), ("id", "ref", iid), ("size", 1, len(g), 0)]))
    bg_els = []
    for p in backgrounds:
        # p = sciezka do tla HD albo para (HD 1920x1080, SD 640x480)
        hd, sd = (p, None) if isinstance(p, str) else p
        attrs = [("hd", 6, *addfile(open(hd, "rb").read()))]
        if sd:
            attrs.append(("sd", 6, *addfile(open(sd, "rb").read())))
        bg_els.append(E("bgimage", attrs))
    info_attrs = [(k, 3, info[k]) for k in ("comment", "name", "author", "url", "version", "mtime", "genre")]
    if preview and theme_icon:
        # jak w oficjalnych motywach: podglad 480x270 i ikona motywu 64x64 (GIM + zlib)
        pg = gim_rgba(Image.open(preview), (480, 270)); ig = gim_rgba(Image.open(theme_icon), (64, 64))
        pf = addfile(zlib.compress(pg, 9)); jf = addfile(zlib.compress(ig, 9))
        info_attrs = [info_attrs[0], ("previewsize", 1, len(pg), 0), info_attrs[1], ("iconsize", 1, len(ig), 0),
                      *info_attrs[2:], ("preview", 6, *pf), ("icon", 6, *jf)]
    root = E("theme", kids=[
        E("icontable", kids=icon_els),
        E("infotable", kids=[E("info", info_attrs)]),
        E("pointertable"),
        E("bgimagetable", kids=bg_els),
        E("font", [("selection", 1, font, 0)]),
        E("color", [("selection", 1, color, 0)]),
        E("notification"),
        E("setable"),
    ])

    # przydział offsetów w drzewie (pre-order)
    order = []
    def assign(e, pos):
        e[3] = pos; order.append(e); pos += 28 + 16 * len(e[1])
        for k in e[2]: pos = assign(k, pos)
        return pos
    tree_size = assign(root, 0)
    parent = {id(k): e for e in order for k in e[2]}

    # nazwy w kolejności występowania + idtable
    idoff = {}
    for e in order:
        S.add(e[0])
        for a in e[1]:
            S.add(a[0])
            if a[1] == 3: S.add(a[2])
            if a[1] == "ref":
                idoff[a[2]] = len(ids); ids += struct.pack(">I", e[3]) + a[2].encode() + b"\x00"

    tree = bytearray()
    for e in order:
        p = parent.get(id(e)); sib = p[2] if p else [e]; i = sib.index(e)
        prev = sib[i - 1][3] if i > 0 else -1
        nxt = sib[i + 1][3] if i + 1 < len(sib) else -1
        fc = e[2][0][3] if e[2] else -1; lc = e[2][-1][3] if e[2] else -1
        tree += struct.pack(">7i", S.map[e[0]], len(e[1]), p[3] if p else -1, prev, nxt, fc, lc)
        for a in e[1]:
            if a[1] == 3:   tree += struct.pack(">4I", S.map[a[0]], 3, S.map[a[2]], len(a[2].encode()))
            elif a[1] == "ref": tree += struct.pack(">4I", S.map[a[0]], 7, idoff[a[2]], 0)
            else:           tree += struct.pack(">4I", S.map[a[0]], a[1], a[2], a[3])
    assert len(tree) == tree_size

    def al(n): return (n + 15) & ~15
    t_off = 0x40; i_off = t_off + len(tree); s_off = al(i_off + len(ids)); n_off = al(s_off + len(S.buf))
    f_off = n_off
    body = bytearray(f_off + len(files))
    hdr = struct.pack(">4sI12I", b"P3TF", 0x110, t_off, len(tree), i_off, len(ids), s_off, len(S.buf),
                      n_off, 0, n_off, 0, f_off, len(files))
    body[0:len(hdr)] = hdr
    body[t_off:t_off + len(tree)] = tree
    body[i_off:i_off + len(ids)] = ids
    body[s_off:s_off + len(S.buf)] = S.buf
    body[f_off:] = files
    open(out_path, "wb").write(body)
    return len(body)

if __name__ == "__main__":
    import os
    d = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(__file__), "..")
    names = {"icon_setting": "ustawienia", "icon_photo": "zdjecia", "icon_user": "uzytkownicy",
             "icon_music": "muzyka", "icon_video": "wideo", "icon_poweroff": "wylacz", "icon_game": "gry",
             "icon_network": "siec", "icon_friend": "znajomi", "icon_tv": "tv"}
    icons = {k: os.path.join(d, f"ikona_{v}_256.png") for k, v in names.items()}
    info = {"comment": "Ciemne luski z turkusowa poswiata, kolorowe ikony", "name": "Turkusowe Luski",
            "author": "sasik007", "url": "https://github.com/sasik007", "version": "1.0",
            "mtime": time.strftime("%Y%m%d%H%M%S"), "genre": "Abstract"}
    out = os.path.join(d, "Turkusowe_Luski.p3t")
    print(out, build(out, icons, [(os.path.join(d, "tlo_1920x1080.jpg"), os.path.join(d, "tlo_sd_640x480.jpg"))], info,
                     preview=os.path.join(d, "podglad_480x270.png"),
                     theme_icon=os.path.join(d, "ikona_motywu_64.png")), "bajtow")
