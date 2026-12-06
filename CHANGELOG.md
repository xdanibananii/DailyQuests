# Changelog

Wszystkie istotne zmiany projektu zapisujemy tutaj. Najnowsze wersje na górze.

## [1.1.11] — 2026-12-06

- Usunięto testowy reset `player_tasks` z uruchamiania pluginu; aktualizacja nie kasuje dziennego postępu graczy.
- Usunięto przestarzałą opcję `reset-data-on-next-start` z domyślnej konfiguracji i sprzątane jest jej stare wystąpienie w istniejącym configu.
- Naprawiono combo pasterza: strzyżenie owiec zalicza rzeczywistą liczbę uzyskanej białej wełny.
- Dodano bezpieczną migrację puli v14, która poprawia wyłącznie domyślny cel combo pasterza i zachowuje niestandardowe cele.
- Ujednolicono kontrolę wymiaru przy aktualizacji postępu zwykłych zadań i combo.
- Statyczny audyt puli: 250 zadań, w tym 9 combo; wymagane pola i wartości wymiarów są obecne.

> Build i testy funkcjonalne na serwerze Paper 26.3 wymagają potwierdzenia po tej zmianie.

## [1.1.10] — 2026-11-29

- Zadania Netheru można zaliczać w dowolnym wymiarze (blokowanie, moby, fishing i inne cele).
- Usunięto 33 fillerowe zadania; migracja v13 usuwa je z istniejących serwerowych `tasks.yml` bez kasowania customowych zadań.
- Dodano/utrwalono combo questy, system bonusowych gwiazdek za komplety i lokalizowane nazwy materiałów w GUI.

## [1.1.9] — 2026-11-23

- Zaktualizowano numer wersji Maven i pluginu.
- Zaktualizowano nazwę artefaktu GitHub Actions.
- Utrwalono balans zadań dziennych dla etapu midgame (XP i nagrody przedmiotowe).
- Poprawiono układ GUI zadań, w tym rozmieszczenie sekcji wymiarów.
- Zmiany kodu i konfiguracji obecne w gałęzi testowej obejmują również rozwój systemów NPC, kontraktów i zadań.
- Build GitHub Actions zakończył się sukcesem; artefakt został wygenerowany.

> Wpis 1.1.9 opisuje stan gałęzi testowej. Nie oznacza scalenia do `main` ani opublikowania GitHub Release.

## Starsze wersje

Historia starszych zmian nie została jeszcze w całości odtworzona z commitów. Nie dopisuj niezweryfikowanych szczegółów; kolejne wpisy uzupełniaj na podstawie PR/commitów i potwierdzonych zmian.
