# Changelog

Wszystkie istotne zmiany projektu zapisujemy tutaj. Najnowsze wersje na górze.

## [1.1.10] — 2026-11-29
- Zadania Netheru można zaliczać w dowolnym wymiarie (blokowanie, moby, fishing i inne cele).
- Usunięto 33 fillerowe zadania; migracja v13 usuwa je z istniejących serwerowych tasks.yml bez kasowania customowych zadań.
- Dodano/utrwalono combo questy, system bonusowych gwiazdek za komplety i lokalizowane nazwy materiałów w GUI.

## [Unreleased] — prace na develop

## [Unreleased] — combo quest system

- Added combo tasks with multiple independent objectives and shared rewards.
- Combo objectives track progress separately in SQLite and persist across restarts.
- The daily GUI displays each objective and its individual progress; the task completes only when every objective is complete.
- Added examples: swim + fish cod, mine iron + craft iron pickaxes, breed animals + harvest wheat.
- Migration marker bumped to quest-pool-v11.done.



- Zmieniono gwiazdki: 1 ★ za każde odebrane zadanie Overworldu, 2 ★ za każde zadanie Netheru.
- Komplet Overworldu i komplet Netheru liczą się oddzielnie; każdy daje dodatkowe +5 ★ raz dziennie. Bonus Overworldu zachowuje +250 XP i aktualizację streaka.
- Dodano 15 nowych zadań (różne typy, Overworld i Nether) z umiarkowanie lepszymi nagrodami.
- Usunięto zadania powiązane z pryzmarynem; migracja puli usuwa je także z istniejących plików serwerowych.
- GUI pokazuje lokalizowane nazwy materiałów celu i nagród przez translacje klienta Minecraft.

## [1.1.9] — 2026-11-23

- Zaktualizowano numer wersji Maven i pluginu.
- Zaktualizowano nazwę artefaktu GitHub Actions.
- Utrwalono balans zadań dziennych dla etapu midgame (XP i nagrody przedmiotowe).
- Poprawiono układ GUI zadań, w tym rozmieszczenie sekcji wymiarów.
- Zmiany kodu i konfiguracji obecne w gałęzi testowej obejmują również rozwój systemów NPC, kontraktów i zadań.
- Build GitHub Actions zakończył się sukcesem; artefakt został wygenerowany.

> Uwaga: wpis opisuje stan gałęzi testowej 1.1.9. Nie oznacza to jeszcze scalenia do `main` ani opublikowania GitHub Release.

## Starsze wersje

Historia starszych zmian nie została jeszcze w całości odtworzona z commitów. Nie dopisuj niezweryfikowanych szczegółów; kolejne wpisy uzupełniaj na podstawie PR/commitów i potwierdzonych zmian.


## Unreleased — cleanup puli
- Usunięto 33 zadania typu filler o niskiej wartości i nudnym gameplayu.
- Dodano migrację puli v13, która usuwa te ID z istniejących konfiguracji bez resetowania danych graczy.
