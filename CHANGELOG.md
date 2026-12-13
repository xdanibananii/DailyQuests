## 1.1.22 — Quest Diversity Update
- Domyślna pula: 500 zadań i 250 kontraktów Michaiła.
- Siedmiodniowa historia przydziałów i przerzutów; preferencja różnorodnych kategorii.
- Nowe typy: PLACE, PLANT, SMELT, BOAT, GLIDE, BIOME, BREW, BRUSH, MUSIC.
- Rozszerzono ochronę przed powtarzaniem postawionych bloków i zbalansowano nowe nagrody.
- Weryfikacja kompilacji i testy serwerowe pozostają wymagane.

## 1.1.18
- Przebudowano układ GUI `/zadania`: pełny separator oddziela górne menu od zadań Overworldu.
- Zadania Netheru i Endu znajdują się obok siebie w jednym rzędzie, po trzy sloty na wymiar, z centralnym separatorem.
- Poprawiono pozycję podsumowania dnia, aby nie nadpisywało wyzwania tygodnia.

## 1.1.17
- Wyśrodkowano górny pasek GUI `/zadania`: sześć elementów jest rozmieszczonych symetrycznie w dwóch równych grupach, z wolnym slotem pośrodku.
- Zaktualizowano obsługę kliknięć wyzwania tygodnia i przerzutu do nowych pozycji.

## 1.1.16
- Przebudowano układ GUI `/zadania`: Overworld, Nether i End mają osobne rzędy z pełnym rzędem odstępu pomiędzy sekcjami.
- Przeniesiono skróty do wyzwania tygodnia, postępu dnia i przerzutu do górnego paska, aby zwolnić miejsce na czytelny układ zadań.
- Zaktualizowano pozycje zadań i obsługę kliknięć zgodnie z nowym układem.

## 1.1.15
- Przebudowano sekcję wymiarów w GUI `/zadania`: zakładki Overworld, Nether i End są zawsze widoczne; wyłączone wymiary są czytelnie oznaczone.
- Wyśrodkowano rzędy zadań w każdym wymiarze, aby GUI było symetryczne i nie sprawiało wrażenia przesuniętego w lewo.

# Changelog

Wszystkie istotne zmiany projektu zapisujemy tutaj. Najnowsze wersje na górze.

## [1.1.14] — 2026-12-06

- Naprawiono rozmieszczenie zadań w GUI `/zadania`: Overworld, Nether i End są mapowane niezależnie od tego, które wymiary są włączone.
- Naprawiono mapowanie kliknięć, odbioru nagród i przerzucania zadań w dynamicznym układzie.

- Naprawiono 15 wpisów puli zadań, w których pozostałości usuniętych zadań nadpisywały cele i nagrody.
- Dodano migrację puli v16, która odtwarza prawidłowe definicje zadań bez resetowania postępów graczy.
- Zachowano balans nagród v15 na istniejących serwerach; czysta instalacja otrzymuje wartości domyślne.
- Oczyszczono `tasks.yml` z osieroconych fragmentów konfiguracji.


## [1.1.12] — 2026-12-06

- Przeprowadzono audyt puli zadań i zwiększono ją do 256 wpisów, w tym 28 zadań Endu i 11 combo.
- Usunięto zadania związane z łupkiem i rudami w łupku; migracja v15 usuwa je także z istniejących konfiguracji oraz usuwa błędne cele wydobywania piglinów.
- Dodano 3 codzienne zadania Endu jako niezależną sekcję GUI. Za zadanie Endu przyznawane są 3 ★, a za komplet kolejne 5 ★.
- Ujednolicono losowanie, zapisywanie postępu, przerzuty i odbiór bonusów dla Overworldu, Netheru i Endu.
- Naprawiono rozbieżności opisów i celów, m.in. refrenus, ametyst, arbuzy, smoczą głowę i zadania niszczenia bloków.
- Zadania zbiorów upraw zaliczają wyłącznie dojrzałe marchewki, ziemniaki, buraki, pszenicę i brodawki Netheru.
- Usunięto niewykonalne zadanie craftowania oddechu smoka oraz dopasowano zadanie „Kuźnia Netheru” do zdarzenia kowadła.
- Nagrody mikstur mają przypisane efekty (szybkość, odporność na ogień); obsługiwane są mikstury zwykłe, rozpryskowe i utrzymujące się.
- Poprawiono opisy celów w GUI, aby jasno wskazywały czynność, np. „Pokonaj: Piglin”, oraz ikony dla upraw i bloków bez przedmiotu w ekwipunku.
- Podniesiono balans nagród: XP +10%, ilości przedmiotów +15%.
- Dodano migrację puli v15; istniejące customowe wpisy poza usuwanymi zadaniami łupkowymi są zachowywane.

> Kompilacja i testy funkcjonalne celowo nie zostały uruchomione — użytkownik poprosił, aby na tym etapie nie kompilować.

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
