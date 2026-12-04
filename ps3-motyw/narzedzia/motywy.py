#!/usr/bin/env python3
"""Buduje dodatkowe motywy: Neonowa Noc, Zimowa Zorza, Sakura i Tecza (uruchom: python3 narzedzia/motywy.py)."""
import os, sys, glob, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from p3t_build import build, POINTER_CLICK

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")

MOTYWY = {
    "neonowa-noc": dict(plik="Neonowa_Noc.p3t", nazwa="Neonowa Noc",
                        opis="Neonowe miasto w stylu lat 80. z siatka i zachodem slonca", gatunek="Retro",
                        # od 6 do 18 zachod slonca, reszta noc z ksiezycem (pierwsze tlo = zapasowe)
                        plan=[("noc", "00", "06"), ("zachod", "06", "18"), ("noc", "18", "23")], kolor=9),
    "zimowa-zorza": dict(plik="Zimowa_Zorza.p3t", nazwa="Zimowa Zorza",
                         opis="Osniezone gory, chatka, lisek i zorza polarna", gatunek="Zima",
                         plan=[("noc", "00", "07"), ("dzien", "07", "16"), ("noc", "16", "23")], kolor=8),
    "sakura": dict(plik="Sakura.p3t", nazwa="Sakura",
                   opis="Kwitnaca wisnia, gora nad jeziorem, pagoda, torii i lampiony", gatunek="Natura",
                   plan=[("noc", "00", "06"), ("zmierzch", "06", "18"), ("noc", "18", "23")], kolor=4),
    "tecza": dict(plik="Tecza.p3t", nazwa="Tecza",
                  opis="Gladkie teczowe tlo z delikatna fala, jasniejsze w dzien, ciemniejsze noca", gatunek="Minimal",
                  plan=[("noc", "00", "07"), ("dzien", "07", "20"), ("noc", "20", "23")], kolor=0),
}

for folder, m in MOTYWY.items():
    d = os.path.join(ROOT, folder)
    icons = {os.path.basename(f)[:-4]: f for f in sorted(glob.glob(os.path.join(d, "ikony", "icon_*.png")))}
    bgs = [{"hd": os.path.join(d, "tla", f"{n}_1920x1080.jpg"), "sd": os.path.join(d, "tla", f"{n}_640x480.jpg"),
            "from": a, "until": b} for n, a, b in m["plan"]]
    info = {"comment": m["opis"], "name": m["nazwa"], "author": "sasik007", "url": "https://github.com/sasik007",
            "version": "1.0", "mtime": time.strftime("%Y%m%d%H%M%S"), "genre": m["gatunek"]}
    out = os.path.join(d, m["plik"])
    size = build(out, icons, bgs, info, color=m["kolor"], showtype="datetime",
                 preview=os.path.join(d, "podglad_480x270.png"), theme_icon=os.path.join(d, "ikona_motywu_64.png"),
                 author_icon=os.path.join(ROOT, "ikona_autora_64.png"),
                 notification=os.path.join(d, "powiadomienie_64.png"),
                 pointers={k: os.path.join(ROOT, "kursory", k + ".png") for k in POINTER_CLICK})
    print(out, size, "bajtow")
