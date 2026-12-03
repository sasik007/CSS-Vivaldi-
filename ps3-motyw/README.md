# Motyw PS3 „Turkusowe Łuski”

Gotowy plik: **Turkusowe_Luski.p3t**

Wygląd: ciemne tło z łuskami, które przy krawędziach świecą na turkusowo (1920×1080), i 10 kolorowych, błyszczących ikon. Podgląd znajdziesz w `makieta_xmb.png`.

## Instalacja na PS3
1. Skopiuj `Turkusowe_Luski.p3t` na pendrive (FAT32) do folderu `PS3/THEME/`.
2. Na konsoli: **Ustawienia → Ustawienia motywu → Motyw → Pamięć USB → Turkusowe Łuski**.

## Zmiana grafik
Podmień `tlo_1920x1080.jpg` albo `ikona_*_256.png`, a potem uruchom:

    python3 narzedzia/p3t_build.py .

Do działania skrypt potrzebuje biblioteki Pillow. Skrypt `narzedzia/p3t_dump.py` pokazuje zawartość dowolnego pliku .p3t.
