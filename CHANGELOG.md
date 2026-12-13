## 1.1.24: poziomy smoka Endu i numerowane jajka

- Każdy świat Endu ma trwały poziom kolejnych smoków. Nazwa i pasek bossa pokazują `[Poziom N]`. Domyślnie 200 HP oraz dodatkowe 50 HP na poziom, do 1000 HP; parametry są konfigurowalne.
- Restart i reload zachowują przydzielony limit, bieżące życie oraz zapisane obrażenia. Smok w fazie śmierci nie wraca do pełnego zdrowia.
- Czat po zaakceptowanym zabiciu pokazuje wszystkich uczestników z DMG i udziałem procentowym. Uwzględniono pociski po wylogowaniu, potwierdzone eksplozje kryształów/łóżek/kotwic/TNT, regenerację, overkill i anulowanie zdarzeń.
- Każde zabicie zapisuje globalny numer jajka, datę, poziom i ekipę. Jajko pojawia się obok portalu po animacji śmierci; jawny event Paper blokuje dodatkowe zwykłe jajko tej walki.
- PDC zachowuje pełny opis i tożsamość trofeum po postawieniu, teleportowaniu, spadaniu, pochodni i tłoku. Numer jest potwierdzany przez trwały rekord walki.
- Transakcja SQLite zapisuje licznik, historię uczestników i oczekujące jajko razem. Powtórzone zakończenie nie tworzy drugiej nagrody; nieudany spawn/zapis dostawy pozostawia to samo trofeum do ponowienia.
- Nowe tabele są addytywne. Zachowano wcześniejsze zadania, postępy, nagrody i ustawienia wymiarów.
- Dodano 81 testów smoka. Końcowy lokalny clean package: 374 testy w 36 zestawach, bez błędów i pominięć. Zakres, źródła i pozostałe próby na serwerze opisano w `VALIDATION.md`.

## 1.1.23: poprawki po próbach gracza

- Zadania BREAK i części COMBO liczą postawione bloki, także bloki diamentu. Usunięto stary tracker pochodzenia i jego zapis przy stawianiu/przenoszeniu; dawna tabela w bazie pozostaje nietknięta.
- Zachowano kontrole Survival, anulowanych zdarzeń, wymiaru i dojrzałości upraw. Reguła unikalnych miejsc budowania PLACE/PLANT pozostaje osobna.
- Poprawiono opisy z surowymi ID materiałów, w tym „Postaw 128 dębowych desek”, odmianę nazw i etykiety COMBO. Usunięto ozdobne separatory z aktywnych komunikatów i paneli NPC.
- Migracja tekstów v19 działa także na instalacji z ukończoną v18. Porównuje pojedyncze stare teksty, zachowuje własne opisy i pozostałe pola; przed atomowym zapisem tworzy kopię YAML. Tak samo bezpiecznie poprawiany jest dawny opis kontraktu drewna Michaiła.
- Każdy dzienny zestaw Gerwanta ma co najmniej jedno zadanie z zaklętą księgą. Dodatkowa księga jest trwale przypisana do gracza, dnia, slotu i kontraktu; naturalnie wylosowane księgi pozostają. Aktualizacja uzupełnia także istniejący nieodebrany zestaw, uwzględnia dostępność Netheru i nie dodaje kolejnej księgi po odebraniu poprzedniej.
- Dodano testy obsługi zdarzeń kopania z SQLite/cache, migracji tekstów i gwarancji księgi z ponownym otwarciem bazy. Końcowy lokalny clean package: 293 testy w 31 zestawach, bez błędów i pominięć. Zakres i granice weryfikacji: `VALIDATION.md`.

## 1.1.22 — Quest Diversity Update

### Pełny audyt logiki — 13 grudnia 2026

- Przegląd wszystkich 28 klas produkcyjnych i starszych modułów; szczegółowy zakres oraz jawne granice w `AUDIT.md`.
- Magazyn Filipa wiąże kliknięcie ze stałym ID i treścią stosu, a transfer obejmuje SQL i odwracalny ekwipunek.
- Ochrona skarbów obejmuje obie połowy DoubleChest i lejki. Zakup mapy ma spójną płatność/rekord/dostawę; cele respektują border, discovery wymaga faktycznego otwarcia, clear nie odtwarza starego inventory ani nie zostawia wiecznej blokady.
- Skrzynki sprawdzają miejsce przed RNG, zapisują koszt i pełną wygraną w trwałym ledgerze i nie dają darmowego przerzutu przez wylogowanie. Niepoprawne własne rewards nie są zastępowane defaultem; poprawiono migracje listy wag, shulkery, książki i przepełnienie salda.
- Nagrody daily/weekly/set/streak/Michaiła/Gerwanta/Snafa mają odwracalne wydanie przy zwykłym błędzie inventory/XP/drop/SQL. Naprawiono niebezpieczny reset autoCommit po nieudanym rollbacku oraz fałszywą porażkę po zatwierdzonym commicie.
- Wspólny kalendarz obejmuje main i NPC. Weekly zachowuje osobny postęp zmienianych celów i jedną nagrodę na tydzień. Ukryte/brakujące definicje nie zwalniają dodatkowych slotów z nagrodami.
- Starsze migracje v13/v14/v15 wymagają pełnego historycznego fingerprintu przed zmianą istniejących definicji; boost ma atomową flagę. Pula Michaiła nie resetuje customów po materiale. Zapis YAML jest ścisły i atomowy.
- GUI korzystają z holderów/tożsamości przydziału i opóźnionej obsługi kliknięcia. Naprawiono utratę nazw NPC, relokację przy niewczytanym chunku, anulowany spawn, oba kierunki mount i porównania różnych światów.
- `/dailyquest` pokazuje pomoc; `/dq reload` waliduje config i odświeża również strefę czasu i nagrody skrzynek, raportując częściowe błędy.
- Końcowy lokalny `clean package`: **272 testy, zero failures/errors/skips**. Testy Paper live, TPS i odporność na twarde przerwanie pomiędzy SQL a autosave pozostają jawnie niewykonane.

### Funkcje i wcześniejsze poprawki kandydata

- Domyślna pula: 547 definicji zadań (544 aktywne), 139 COMBO, 52 zadania Endu i 250 kontraktów Michaiła.
- Siedmiodniowa historia przydziałów i przerzutów; preferencja różnorodnych kategorii.
- Nowe typy: PLACE, PLANT, SMELT, BOAT, GLIDE, BIOME, BREW, BRUSH, MUSIC.
- Rozszerzono ochronę przed powtarzaniem postawionych bloków i zbalansowano nowe nagrody.
- Poprawiono 108 tematycznych COMBO: polskie nazwy i etykiety, kategorie oraz trudność; dodano 20 powiązanych zestawów celów bez usuwania starych ID.
- Migracja v18 dodaje nowe definicje do istniejących instalacji, tworzy kopię YAML i aktualizuje tylko rozpoznane defaulty. Migracja v16 nie blokuje się na wycofanych ID i nie nadpisuje własnych definicji.
- Mikstury, crafting i kowadło wymagają potwierdzonego odbioru wyniku; kolejne kliknięcia w jednym ticku nie dublują postępu. Archeologia korzysta z rzeczywistego zdarzenia ukończenia szczotkowania.
- Teleporty, anulowane zdarzenia i aktywności poza Survival nie nabijają postępu. Sen jest liczony przy zakończeniu nocy.
- Unikalne biomy, płyty i miejsca budowy należą do konkretnego zadania, więc przerzut nie dziedziczy blokujących znaczników. Marker i postęp są zapisywane atomowo; niezwiązane zdarzenia nie zapisują COMBO.
- Postawione bloki zachowują pochodzenie przy obróbce, ruchu tłoka, spadaniu i przenoszeniu przez Endermana; stare znaczniki są sprzątane po zniszczeniu.
- Odbiór nagrody i gwiazdki są zatwierdzane razem. Bonus kompletu wymaga pełnych 5/3/3 zadań. Przełączenie wymiaru nie odblokowuje ponownego odbioru tygodniówki.
- Michaił zachowuje przydziały wyłączonych wymiarów, nie przyjmuje pełnych pojemników i odtwarza dokładną metadaną dostawy przy błędzie zapisu.
- GUI wiąże kliknięcia z aktualnym dniem i przydziałem; poprawiono ochronę przeciągania w podglądzie tygodniowym.
- Naprawiono nieaktualne nazwy SCUTE i CHAIN; dodano testy regresji. Zakres weryfikacji i próby wymagające serwera opisano w VALIDATION.md.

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
