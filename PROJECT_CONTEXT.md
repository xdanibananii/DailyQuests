# DailyQuests — kontekst projektu

> Ten plik jest głównym punktem startowym dla każdej nowej sesji pracy nad pluginem. Przed zmianami w kodzie przeczytaj ten plik, `TODO.md`, `CHANGELOG.md` i odpowiednie pliki źródłowe. Kod i konfiguracja są nadrzędne wobec dokumentacji, jeśli występuje rozbieżność.

## Bieżący stan gałęzi develop

- **Wersja kodu:** kandydat 1.1.24, Java 25 i Paper API `26.3.build.242-stable`.
- **Historyczny audyt 1.1.22:** 13 grudnia 2026 przejrzano wszystkie ówczesne 28 klas produkcyjnych i ich współpracę. Potwierdzone błędy poprawiono; zakres, źródła historyczne i ograniczenia są w `AUDIT.md`. Nowa mechanika smoka ma osobny przegląd i regresje opisane w `VALIDATION.md`. To nie jest deklaracja 100% pokrycia testami ani test live.
- **Pula:** 547 definicji / 544 aktywne zadania, 139 COMBO, 52 zadania Endu; 250 kontraktów Michaiła. Wyłączone definicje pozostają czytelne dla wcześniejszych przydziałów.
- **Migracje:** v13/v14/v15 wymagają pełnego historycznego fingerprintu przed zmianą istniejącej definicji; v15 ma flagę w tym samym atomowym zapisie co boost. v16 naprawia rozpoznane uszkodzenia; v18 dodaje defaulty, a v19 poprawia pojedyncze rozpoznane stare teksty. Historyczny zasób zawiera 2048 fingerprintów dla 764 ID. Kontrakty i rewards również mają zachowanie customów, kopie i ścisły odczyt. Niepoprawny YAML nie zastępuje pliku pustą konfiguracją.
- **Postęp:** zdarzenia unikalne są przypisane do zadania i doby. SQLite zatwierdza marker, licznik COMBO i licznik zadania razem; cache zmienia się dopiero po commicie. Historia wcześniejszych instalacji jest migrowana bez resetu.
- **Naliczanie:** osobne listenery dla alchemii, craftingu/kowadła i archeologii sprawdzają rzeczywiste działania. Ruch pomija teleporty i rozdziela ułamki pomiędzy tryby, światy i doby. Postęp jest naliczany w Survival.
- **Nagrody:** dzienne/weekly/set ze streakiem, Michaił, Gerwant i Snaf łączą odpowiednie SQL z odwracalną dostawą. Normalny błąd inventory/XP/drop/commit nie zużywa claimu. Nieudany rollback nie włącza autoCommit, a cleanup po commicie nie cofa przedmiotów. Pełne pojemniki nie są przyjmowane jako dostawa pustych pudełek.
- **Skrzynki/magazyn/mapy:** `dq_crate_pending` utrwala opłacony wynik podczas animacji/restartu; miejsce jest sprawdzane przed RNG. Filip używa ID i treści widocznego stosu oraz transakcyjnych transferów. Ochrona skarbów obejmuje DoubleChest i lejki; zakup mapy ma rollback SQL/ekwipunku/bloku.
- **Kalendarz i weekly:** wspólny `QuestCalendar` dla wszystkich NPC i main. `weekly_challenge_progress` zachowuje postęp różnych wariantów po Nether off/on, z jednym claimem na tydzień. Ukryte dzienne zadania rezerwują swoje sloty.
- **NPC/GUI:** własne holdery i deferred click z kontrolą tożsamości okna. Wspólny strict/atomic `NpcStateFiles`, zachowana nazwa przy przeniesieniu i poprzedni NPC przy błędzie zapisu/anulowaniu spawnu; ładowana zapisana kotwica.
- **Wydobycie od 1.1.23:** na wyraźne życzenie właściciela liczymy również postawione bloki. Usunięto `PlacedBlockTracker` i jego filtr; istniejąca tabela `placed_wood_blocks` jest ignorowana i pozostaje nietknięta. Nadal obowiązują Survival, anulowanie, wymiar i dojrzałość upraw. Unikalne miejsca PLACE/PLANT to odrębna, zachowana reguła.
- **Teksty i Gerwant od 1.1.23:** polskie opisy bez surowych ID i ozdobnych separatorów. Migracja tekstów v19 porównuje każde pole osobno. `gerwant_guaranteed_books` utrwala dodatkową księgę tylko wtedy, gdy dzienny zestaw żadnej dostępnej księgi nie ma; odebrana księga spełnia gwarancję, więc nie dodajemy kolejnej.
- **Walidacja:** lokalny `clean package` wersji 1.1.24 przeszedł: 374 testy w 36 zestawach, 0 failures/errors/skips, w tym 81 nowych testów smoka. Testy obejmują SQLite i kontrolowane zdarzenia na mockach API; zakres i pozostałe próby serwerowe są w `VALIDATION.md`. Historyczne wstrzymanie kompilacji dotyczyło 1.1.13, nie bieżącego kandydata.
- **Smok Endu od 1.1.24:** osobne trwałe poziomy per świat, liniowe 200 HP +50 HP na poziom, cap 1000. Aktywna walka zachowuje przydzielony limit i częściowe zdrowie po restarcie/reload; stan DYING nie jest leczony. Numer jajka jest globalny. Historycznych zabójstw sprzed instalacji nie rekonstruujemy z boola vanilla.
- **Obrażenia i trofea:** `DragonDamageAttribution` potwierdza gracza (w tym pociski po logout i eksplozje). `DragonBossSystem` potwierdza końcowy wynik damage/death eventu, bez powtórnego odczytu HP kolejnego ticka; ogranicza overkill, ale zachowuje dmg po regeneracji. `DragonFightStore` zatwierdza historię, poziom i pending jajka razem. `DragonEggSystem` przenosi pełny snapshot w PDC przedmiotu/chunka/FallingBlock przez place/teleport/fall/torch/piston. Jawny Paper DragonEggFormEvent wyłącza tylko dodatkowe vanilla jajko obsługiwanej walki.
- **Dystrybucja:** `develop` jest kandydatem; brak scalenia do `main`, publicznego wydania i wdrożenia na serwer.

## Stan projektu

- **Projekt:** DailyQuests — plugin Minecraft.
- **Repozytorium:** [xdanibananii/DailyQuests](https://github.com/xdanibananii/DailyQuests)
- **Wersja kodu:** 1.1.24.
- **Główna technologia:** Java + Paper API.
- **Wersja API:** Paper 26.3 (`26.3.build.242-stable`).
- **Wymagana Java:** 25.
- **Build:** Maven, `mvn -B clean package`.
- **Główna gałąź stabilna:** `main`.
- **Gałąź rozwojowa:** `develop`.
- **Poprzedni punkt odniesienia:** commit `01c46a5d57281ca3df8883e1b3f4a0d79606f22c` (DailyQuests 1.1.10 na `develop`).
- **Baza danych:** SQLite, plik `plugins/DailyQuests/dailyquests.db`.
- **Zależności runtime:** Paper; sterownik SQLite jest dołączany do JAR przez Maven Shade. Plugin nie wymaga Citizens.

## Jak zacząć nową sesję z ChatGPT

Wklej:
> Kontynuujemy DailyQuests. Przeczytaj `PROJECT_CONTEXT.md`, `TODO.md` i `CHANGELOG.md` z repozytorium https://github.com/xdanibananii/DailyQuests. Pracujemy na gałęzi `develop`. Przed kompilacją sprawdź aktualny stan GitHuba.

Nie zakładaj, że historia czatu jest kompletnym źródłem prawdy. Zawsze sprawdź aktualny commit i pliki w repozytorium.

## Architektura kodu

Pakiet główny: `pl.dailyquests`.

| Klasa | Odpowiedzialność |
|---|---|
| `DailyQuestsPlugin.java` | Główna klasa pluginu: inicjalizacja, SQLite, dzienne zadania, losowanie i postęp, komendy, GUI, wyzwania tygodniowe, serie, ranking, wskazówki map i obsługa eventów Bukkit/Paper. |
| `QuestProgressStore.java` / `QuestRewardStore.java` | Transakcyjne zapisy postępu, unikalnych zdarzeń i nagród. |
| `QuestCalendar.java` / `WeeklyProgressStore.java` | Wspólna doba/tydzień i trwały postęp poszczególnych wariantów weekly. |
| `TaskPoolMigration.java` / `TaskTextMigration.java` / `QuestUniqueEventMigration.java` | Bezpieczna aktualizacja definicji YAML i historii SQLite. |
| `LegacyTaskPoolDefaults.java` / `ContractPoolMigration.java` | Pełne historyczne fingerprinty i ochrona własnych pul przed dawnymi migracjami. |
| `BrewingQuestListener.java` / `InventoryQuestListener.java` / `ArchaeologyQuestListener.java` | Potwierdzanie rzeczywistych działań gracza. |
| `MovementProgress.java` / `SleepQuestListener.java` | Ułamki dystansu oraz ukończenie nocy. |
| `CrateSystem.java` | Gwiazdki, saldo graczy, skrzynka, losowanie i wydawanie nagród. |
| `CratePurchaseStore.java` | Trwała opłata i wynik skrzynki oczekujący na odbiór. |
| `QuestNpcSystem.java` | NPC Michaił Łomonosow i dzienne kontrakty. |
| `CrateNpcSystem.java` | NPC Strażnik Skarbca i interakcje ze skrzynką. |
| `CartographerNpcSystem.java` | NPC Krzusław Wędrowny, mapy skarbów, aktywne lokalizacje i wskazówki. |
| `FilipNpcSystem.java` | NPC Filip Sznupacz i funkcje wspólnego magazynu. |
| `SharedStorageStore.java` | Transakcyjne wpłaty/wypłaty ze stałą tożsamością stosu. |
| `SnafNpcSystem.java` | NPC Snaf i dzienna zupa/posiłek. |
| `GerwantNpcSystem.java` / `GerwantRewardStore.java` | Kontrakty na moby i transakcyjny odbiór nagrody. |
| `NpcStateFiles.java` | Ścisły odczyt i atomowy zapis stanu sześciu NPC. |
| `DragonBossSystem.java` / `DragonBossSettings.java` | Poziom, HP, cykl walki, potwierdzenie zdarzeń, podsumowanie i dostawa trofeum po animacji. |
| `DragonFightStore.java` | Trwałe poziomy światów, DMG, historia uczestników i globalna numeracja/pending jajek. |
| `DragonDamageAttribution.java` | Potwierdzony sprawca pocisków, kryształów, łóżek, kotwic i TNT. |
| `DragonEggSystem.java` | Kanoniczne lore/PDC trofeum i jego przenoszenie między itemem, blokiem i FallingBlock. |
| `WorldRewardTransaction.java` / `WorldRewardDelivery.java` | Odwracalne wykonanie SQL razem z ekwipunkiem/światem oraz kontrola overflow. |

Aktualnie główna logika jest mocno skupiona w `DailyQuestsPlugin.java`. Nie wykonuj dużego refaktoringu tej klasy przy okazji małej poprawki. Wydzielanie modułów planuj osobno, z zachowaniem działania pluginu i danych graczy.

## Pliki zasobów i konfiguracji

Pliki domyślne znajdują się w `src/main/resources/`; po instalacji użytkownik edytuje ich kopie w `plugins/DailyQuests/`.

- `config.yml`: wspólna strefa czasowa, przełączniki Nether/End i ustawienia smoka `end-dragon`. Historyczne `daily-tasks`, `gui-title`, `gui-size` nie zmieniają obecnego stałego układu 5/3/3.
- `tasks.yml` — 547 definicji zadań dziennych, w tym 52 End i 139 COMBO; 544 definicje aktywne.
- `npc_quests.yml` — pula 250 kontraktów Michaiła.
- `rewards.yml` — nagrody skrzynki i ich wagi.
- `plugin.yml` — wersja, główna klasa, komenda i uprawnienia.

Domyślnie Nether i End są wyłączone w `config.yml`. Nie zmieniaj tego bez wyraźnego wymagania.

## Najważniejsze zasady funkcjonalne

- Zadania dzienne są indywidualne dla gracza i zapisywane w SQLite.
- Podstawowy zestaw ma 5 zadań; po włączeniu Netheru dochodzą 3 zadania, a po włączeniu Endu kolejne 3.
- Zadania wymiarowe muszą respektować ustawienia Nether/End; nie mogą trafiać do puli, gdy dany wymiar jest wyłączony.
- Nagrody zadań odbiera się ręcznie w GUI.
- Przerzut pojedynczego zadania kosztuje 5 poziomów doświadczenia.
- Za zadanie: Overworld 1 ★, Nether 2 ★, End 3 ★. Komplet każdej sekcji daje +5 ★; komplet Overworldu dodatkowo +250 XP i streak.
- Kontrakty NPC są indywidualne dla gracza.
- Saldo gwiazdek i postępy są przechowywane trwale w bazie.
- Przy zmianach puli zadań zachowuj kompatybilność istniejących plików YAML graczy i nie nadpisuj ich własnych wpisów.
- Nie kasuj ani nie resetuj bazy danych graczy jako ubocznego efektu aktualizacji.
- Smok Endu ma liniowy, konfigurowalny wzrost HP i trwały poziom. Jajko numerujemy raz na zaakceptowane zabicie; nie dodajemy kopii vanilla.
- Postawione bloki mają liczyć się w zadaniach BREAK. Nie przywracaj dawnego filtra pochodzenia.
- Gerwant ma co najmniej jedną zaklętą księgę w dziennym zestawie, bez ponawiania gwarancji po odbiorze.
- Teksty dla gracza pisz naturalnie po polsku, bez surowych ID materiałów i ozdobnych separatorów.

## Komendy — stan potwierdzony w kodzie

### Gracz
- `/zadania`, `/dq` — panel zadań.
- `/dq help`, `/dailyquest` — pomoc (komendy administracyjne w pomocy zależą od uprawnienia).
- `/dq weekly` — wyzwanie tygodnia.
- `/dq top` — ranking.
- `/dq gwiazdki` — saldo gwiazdek.
- `/dq mapa pomoc` i `/dq mapa potwierdz` — prośba o wskazówkę i potwierdzenie zakupu.

### Administrator (`dailyquests.admin`, domyślnie OP)
- `/dq roll` — ponowne losowanie zadań dla wszystkich graczy; resetuje dzisiejszy postęp.
- `/dq nether on|off`, `/dq end on|off` — przełączniki wymiarów.
- `/dq reload`: przeładowanie konfiguracji, strefy czasu, puli zadań, nagród skrzynek i ustawień kolejnych smoków.
- `/dq gwiazdki dodaj|usun|ustaw <gracz> <ilość>`.
- `/dq gwiazdki sprawdz <gracz>`.
- `/dq npc quest|skarbiec|kartograf|filip|snaf|gerwant postaw|usun|tp`.
- `/dq npc <typ> rename <nazwa>`.
- `/dq kartograf list`, `/dq kartograf tp <id>`, `/dq kartograf wyczysc` (czyszczenie wymaga potwierdzenia).

Przy niejasnościach zawsze sprawdź `showHelp()` i `onCommand()` w aktualnym `DailyQuestsPlugin.java`; dokumentacja może wymagać aktualizacji po zmianie komend.

## Baza danych i bezpieczeństwo danych

W kodzie główna klasa tworzy tabele m.in. `player_tasks`, `player_stats`, `weekly_tasks` i `task_history`. Gerwant tworzy `gerwant_guaranteed_books` do trwałego przypisania dodatkowej księgi. Historyczna tabela `placed_wood_blocks` nie jest już tworzona ani odczytywana, ale istniejące dane pozostają. Przed każdą aktualizacją wykonuj kopię całego katalogu `plugins/DailyQuests/`, w szczególności `dailyquests.db`.

**Naprawione w 1.1.11:** wcześniejszy testowy mechanizm `test-reset-v2.done` wykonywał `DELETE FROM player_tasks`, jeśli brakowało pliku znacznika. Został usunięty z uruchamiania pluginu; istniejące rekordy i sam plik bazy nie są czyszczone. Historyczny marker może pozostać w katalogu danych i jest ignorowany.

Przestarzały klucz `reset-data-on-next-start` nie jest już częścią domyślnego configu i jest usuwany z istniejącej konfiguracji przy uruchomieniu. Nie należy dodawać mechanizmu automatycznego resetowania postępów do zwykłych aktualizacji.

## Standard pracy i wydawania

1. Pracuj na `develop`, chyba że użytkownik wskaże inną gałąź.
2. Przed zmianami sprawdź `git`/GitHub: aktualny HEAD, otwarte PR-y, pliki i wersję.
3. Zmiany trzymaj w małych, opisowych commitach.
4. Nie zmieniaj zachowania funkcji niezwiązanych z zadaniem.
5. Nie usuwaj danych, tabel, konfiguracji ani gałęzi bez wyraźnej potrzeby i planu migracji.
6. Aktualizuj `CHANGELOG.md`, `TODO.md` i dokumentację, gdy zmiana tego wymaga.
7. Przed przekazaniem JAR wymagany jest udany build GitHub Actions oraz potwierdzony artefakt.
8. Nie wysyłaj użytkownikowi komunikatów postępu podczas kompilowania; odpowiedz dopiero, gdy JAR jest gotowy do pobrania.
9. Nie scalaj PR ani nie publikuj GitHub Release bez osobnej zgody użytkownika.

## Wersjonowanie

- Wersja aplikacji jest definiowana w `pom.xml` i musi zgadzać się z `src/main/resources/plugin.yml`.
- Nazwa artefaktu w GitHub Actions ma być zgodna z wersją Maven.
- Przy każdej nowej wersji zaktualizuj te miejsca oraz `CHANGELOG.md`.
- Nie używaj nazwy gałęzi jako źródła numeru wersji.
