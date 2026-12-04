# Motyw PS3 „Turkusowe Łuski”

Gotowe pliki:
- **Turkusowe_Luski.p3t**: stałe turkusowe tło.
- **Turkusowe_Luski_Pory_Dnia.p3t**: tło zmienia się z porą dnia (00–06 noc/granat, 06–12 rano/szmaragd, 12–18 dzień/turkus, 18–22 wieczór/fiolet, po 22 znowu noc).

Oba motywy mają 74 ikony, kolorowe kursory, ikonę autora, ramkę powiadomień, podgląd i tło SD 640×480.

Wygląd: ciemne tło z łuskami, które przy krawędziach świecą na turkusowo (1920×1080), kolorowa wstęga przez środek i 72 kolorowe ikony (wszystkie menu i podmenu, lista w `wszystkie_ikony.png`). Podgląd znajdziesz w `makieta_xmb.png`.

## Instalacja na PS3
1. Skopiuj wybrany plik `.p3t` na pendrive (FAT32) do folderu `PS3/THEME/`.
2. Na konsoli: **Ustawienia → Ustawienia motywu → Motyw → Pamięć USB → Turkusowe Łuski**.

## Zmiana grafik
Podmień tła w folderze `tla/`, kursory w `kursory/` albo dowolną ikonę w folderze `ikony/` (nazwa pliku = identyfikator ikony), a potem uruchom:

    python3 narzedzia/p3t_build.py .

Do działania skrypt potrzebuje biblioteki Pillow. Skrypt `narzedzia/p3t_dump.py` pokazuje zawartość dowolnego pliku .p3t.

## Dodatkowe motywy

| Motyw | Plik | Tła |
|---|---|---|
| Neonowa Noc | `neonowa-noc/Neonowa_Noc.p3t` | 06–18 zachód słońca, poza tym noc z księżycem |
| Zimowa Zorza | `zimowa-zorza/Zimowa_Zorza.p3t` | 07–16 słoneczny dzień, poza tym noc z zorzą polarną |

Smaczki: w Neonowej Nocy jest neon „SASIK” na dachu, czarny kot na dachu wieżowca i spadająca gwiazda nocą. W Zimowej Zorzy jest lisek, bałwanek, chatka z dymem z komina i drogowskaz „sasik”.
Oba motywy mają po 74 ikony we własnym stylu: neonowe ramki albo lodowe kulki z czapką śniegu. Przebudowanie: `python3 narzedzia/motywy.py`.
