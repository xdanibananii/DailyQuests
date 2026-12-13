# DailyQuests 1.1.22 — pełny przegląd logiki

Data: **13 grudnia 2026**. Gałąź: `develop`. Punkt odniesienia: `91d127f4bb2787974946d924fdc4c8d82aadc935`.

## Uzupełnienie po próbach użytkownika: 1.1.23

Zgłoszenie z serwera wykazało, że dotychczasowa blokada postawionych bloków uniemożliwiała zadanie rozbijania wytworzonych bloków diamentu. Na prośbę właściciela usunięto cały mechanizm filtrowania pochodzenia. Dawne zapisy bloków nie są odczytywane ani usuwane. Dodano regresje rzeczywistego handlera `onBreak`, dostarczonej definicji zadania, SQLite i cache, obejmujące też COMBO oraz ponowne wczytanie postępu. Poprzednie testy trackera sprawdzały odrzuconą teraz regułę, więc zostały usunięte.

Poprawiono również polskie teksty i dodano niezależną migrację v19 dla istniejących plików. Gerwant ma co najmniej jedną księgę w dziennym zestawie, z trwałym zapisem dodatkowej nagrody i zachowaniem odbioru. Poniższy audyt opisuje historyczny stan 1.1.22; fragmenty o ochronie pochodzenia bloków nie opisują już aktywnego zachowania. Aktualny zakres testów jest w `VALIDATION.md`.

## Wynik i znaczenie audytu wersji 1.1.22

Przejrzano **wszystkie 28 klas produkcyjnych** obecnego kandydata, zasoby YAML i fingerprinty migracji, schemat SQLite, komendy, uprawnienia, cykl życia pluginu oraz build Maven/GitHub Actions. Obejmuje to starsze moduły skarbca, magazynu, map i wszystkich NPC, a także nowe mechaniki naliczania. Przegląd dotyczył całych klas i współpracy modułów; nie ograniczał się do ostatniego diffu.

Potwierdzone błędy opisane poniżej zostały poprawione. Zmiany mają regresje na prawdziwym SQLite oraz kontrolowanych zdarzeniach API Paper. Końcowy wynik kompilacji, liczby testów i plan prób serwerowych znajdują się w [VALIDATION.md](VALIDATION.md).

To **audyt statyczny logiki i ukierunkowane testy regresji**, a nie formalny dowód braku błędów ani 100% pokrycia wszystkich gałęzi testami. Nie uruchomiono pełnego serwera Paper, nie zmierzono TPS i nie potwierdzono każdej kombinacji innych pluginów. Te granice są częścią wyniku audytu.

## Pokrycie kodu

| Klasy — przejrzane w całości | Sprawdzone ścieżki |
|---|---|
| `DailyQuestsPlugin` | Start/stop, wszystkie migracje, schema, cache i historia, dobór 5/3/3 oraz kategorii/trudności, zmiany wymiarów, przerzuty, zwykłe cele i COMBO, wszystkie komendy/uprawnienia, płatne wskazówki, ranking/serie, GUI, odbiór i bonusy, eventy i czyszczenie stanu gracza. |
| `QuestProgressStore`, `QuestRewardStore`, `WeeklyProgressStore`, `QuestCalendar` | Własność transakcji, progres/unikalność/claim/wallet/streak, brak częściowego commitu, odmowa duplikatu, błędy commit/rollback/cleanup, dzienna i tygodniowa granica czasu, reload strefy, zmiany wyzwania po przełączeniu Netheru. |
| `TaskPoolMigration`, `LegacyTaskPoolDefaults`, `QuestUniqueEventMigration`, `ContractPoolMigration` | Rozpoznawanie historycznych definicji, własne pola i scalar entries, niepoprawny YAML, zapis atomowy i kopie, markery i powtórzenie, migracje starych tabel i per-task znaczników, zachowanie identyfikatorów/przydziałów. |
| `InventoryQuestListener`, `BrewingQuestListener`, `ArchaeologyQuestListener`, `SleepQuestListener` | Rzeczywiste odebranie wyniku, zużycie wejścia i poziomów, shift/hotbar/wieloklik, refille receptury, anulowanie, Survival, dzień/świat, identyfikacja nowego warzenia/znaleziska/przespanej nocy. |
| `MovementProgress`, `PlacedBlockTracker` | Ułamki dystansu, tryb podróży/świat/doba, teleport i nieprawidłowy segment, pochodzenie stawianych bloków, tłok/stripping/zmiana materiału/spadanie/Enderman, eksplozje i znikanie, awaria SQL. |
| `CrateSystem`, `CratePurchaseStore` | Odczyt i migracje wszystkich nagród, wagi i odmiany skrzynki, shulkery/książki, saldo, pełny ekwipunek, losowanie/animacja, wylogowanie/restart, trwały wynik, odbiór, statystyki, wyjątki i efekty po commicie. |
| `QuestNpcSystem`, `FilipNpcSystem`, `SharedStorageStore` | Kontrakty, poziomy/trudność/kategorie, historia, czasowo niedostępne definicje, przerzut i dostawa, pełne pojemniki/metadane; strony wspólnego magazynu, snapshot ID/treści, częściowe i całe stosy, dwóch graczy, CAS i odtwarzanie ekwipunku. |
| `GerwantNpcSystem`, `GerwantRewardStore` | Wszystkie szablony mobów/nagród, seed i przydziały, Nether/Survival, postęp, dzień/slot/ID w GUI, książki i XP, jednorazowy odbiór i saldo. |
| `CartographerNpcSystem` | Wszystkie oferty i loot, wyszukiwanie celu i border, mapa/renderery/restart, płatność, world snapshot, ownership, zwykła i podwójna skrzynia, hopper/break/explosion, discovery/claim, lista/admin teleport/clear oraz współpraca z hintami main. |
| `SnafNpcSystem` | Dzienny limit, przygotowanie trzech porcji, dotychczasowe efekty i proporcje, miejsce/overflow/anulowany drop, GUI, dzień i rollback. |
| `CrateNpcSystem`, `NpcStateFiles` oraz lifecycle wszystkich sześciu NPC | Restore/spawn/remove/rename/teleport, zapisany chunk, UUID i PDC, anulowany spawn, custom name, załadowane duplikaty, uszkodzony YAML i błąd zapisu, świat/kotwica, obie ręce, mount obu stron, obrażenia, cooldowny i cleanup po wyjściu. |
| `WorldRewardTransaction`, `WorldRewardDelivery` | Rezerwacja SQL, dokładny snapshot storage, częściowa dostawa, metadane zapłaty, śledzenie overflow entities, anulowany ItemSpawn, restore, nieudany commit/rollback i cleanup po sukcesie. |

Sprawdzono także `config.yml`, `plugin.yml`, `tasks.yml`, `npc_quests.yml`, `rewards.yml`, trzy zasoby historycznych definicji, `pom.xml` oraz workflow budowania artefaktu. Zgodność pól i materiałów jest testowana; samo istnienie materiału w API nie potwierdza receptury ani dostępności w świecie graczy.

## Potwierdzone błędy i poprawki

P1 oznacza ryzyko utraty/duplikacji danych lub wymuszania nagród. P2 oznacza błędny postęp, dostęp, konfigurację albo cykl NPC. Priorytety opisują scenariusze znalezione w przeglądzie, a nie formalną klasyfikację bezpieczeństwa.

| Priorytet / obszar | Problem i skutek | Obecne zachowanie |
|---|---|---|
| P1 — magazyn Filipa | Zawartość strony była odczytywana ponownie po kliknięciu. Wypłata innego gracza przesuwała wiersze i zmieniała przedmiot pod tym samym slotem. | Holder przechowuje rzeczywiste ID oraz serializację widocznego stosu. Wypłata porównuje oba pola; nieaktualne okno nie pobiera następnego przedmiotu. |
| P1 — transfery magazynu | SQL i ekwipunek zmieniały się oddzielnie; overflow bywał ignorowany. | Transakcyjny transfer i dokładny snapshot metadanych. Błąd zapisu, zmiany ekwipunku albo commit przywraca stan; pełna pojemność jest sprawdzana przed wypłatą. |
| P1 — ochrona skarbu | Dołączenie zwykłej skrzyni tworzyło DoubleChest, którego stare listenery nie rozpoznawały. Obcy gracz/lejek mógł obejść ochronę. | Sprawdzane są obie połowy i rzeczywisty właściciel/pozycja z SQLite. Ochrona obejmuje otwarcie, transfery, rozbicie i eksplozję; nowe połączenie ze skarbem jest blokowane. |
| P1 — zakup mapy | Wyjątek po płatności mógł zwrócić walutę, pozostawiając darmowy skarb/rekord/mapę. Refund surowców tracił metadane. | Płatność i rekord w jednej transakcji; dokładne snapshoty świata/ekwipunku. Efekty GUI/dźwięku są wykonywane po zatwierdzeniu i nie powodują refundu. |
| P1 — losowanie skrzynki | Miejsce sprawdzano dopiero dla wylosowanej nagrody. Wypełnienie plecaka odpowiednimi stosami pozwalało ponawiać losowanie bez kosztu do pożądanego wyniku. | Przed RNG i płatnością sprawdzana jest możliwość pomieszczenia każdej pojedynczej możliwej nagrody z wybranej puli. |
| P1 — animacja skrzynki | Wylogowanie zwracało koszt, nawet po rozpoznaniu wyniku; awaria animacji mogła zgubić opłatę. | `dq_crate_pending` zapisuje koszt i pełny wynik razem z pobraniem gwiazdek. Wylogowanie/restart zachowują ten sam wynik do odbioru. Przy braku miejsca wygrana czeka. |
| P1 — migracje nagród skrzynki | Odczyt listy YAML jak sekcji niszczył strukturę, a walidator zastępował niepoprawny własny plik defaultem. | Modyfikowana jest pełna lista map; zapis atomowy, marker po sukcesie. Własny/błędny plik pozostaje; niepoprawna pula blokuje zakup. Wagi własne nie są automatycznie zmieniane. |
| P1 — nagrody i bonusy | Część odbiorów zapisywała claim przed gwiazdkami/XP/przedmiotem. Anulowany drop lub zwykły wyjątek mógł bezpowrotnie zużyć nagrodę. Seria dni zapisywała się po bonusie osobno. | Daily, weekly, set/streak, Michaił, Gerwant i Snaf łączą odpowiednie SQL z odwracalną dostawą. Zachowane snapshoty przedmiotów/XP i overflow. Streak i bonus są atomowe; przygotowanie przedmiotów poprzedza claim. |
| P1 — granice JDBC | `setAutoCommit(true)` po nieudanym rollback mógł zatwierdzić odrzuconą operację. Błąd resetu po dobrym commicie bywał odczytywany jako porażka. | Tryb połączenia jest przywracany dopiero po zakończonym commit/rollback. Nieudany rollback pozostawia połączenie zablokowane; reset po commicie loguje problem bez cofania wydanej nagrody. |
| P1 — pierwsze migracje tasks | v13/v14/v15 mogły nadpisać własny typ/cel/nagrodę po samym ID albo opisie. Brak `.done` po zapisie umożliwiał powtórzenie boostu. | Pełne fingerprinty historycznych defaultów bramkują zmiany. Własne definicje/scalar entries zostają. Wycofane defaulty są wyłączane bez usuwania definicji dla zapisanych przydziałów. Flaga v15 jest zapisywana atomowo z nagrodami. |
| P1 — pula Michaiła | Restart usuwał kontrakty po materiale, a następnie odtwarzał defaulty, gubiąc własne ilości/nagrody także aktualnych ID. | Cleanup rozpoznaje wyłącznie dokładne, wycofane historyczne defaulty. Obecne 250 ID i własne wpisy pozostają. Ścisły YAML, kopia i atomowy zapis. |
| P2 — przydziały dzienne | Ukryta/usunięta definicja mogła zwolnić slot, a po przywróceniu gracz otrzymywał dodatkowy zestaw nagród. | Wyłączone zadanie nadal rezerwuje swój slot. Przy brakującej definicji uzupełnianie zestawu jest wstrzymane do poprawienia puli; istniejące rekordy i widoczny postęp zostają. |
| P2 — wyzwanie tygodnia | Przełączenie Netheru zmieniało cel i nadpisywało postęp poprzedniego wyzwania. | Osobny postęp per challenge w `weekly_challenge_progress`, nadal jedna globalna nagroda na tydzień. Istniejący progres/claim jest migrowany. |
| P2 — przerzut i XP | Nowy przydział zapisywał się przed pobraniem poziomów; zwykły wyjątek mógł dać bezpłatny reroll. | Dzienne zadanie i Michaił używają CAS z odwracalnym kosztem XP. Po błędzie pozostaje stary przydział, historia i doświadczenie. |
| P2 — zegar/reload | Main pamiętał starą strefę, NPC liczyły dzień z nowej lub błędnej konfiguracji. | Wspólny `QuestCalendar`; reload stosuje tę samą poprawną strefę wszędzie. Błędna strefa zachowuje ostatnią poprawną, błędny YAML nie zastępuje konfiguracji pustą. Reload obejmuje również nagrody skrzynek i raportuje częściowy błąd. |
| P2 — GUI | Część okien rozpoznawano po samym tytule; opóźnione/stare kliknięcie mogło dotyczyć nowej doby, innego wiersza lub już innego okna. | Własne holdery, tożsamość gracza/przydziału/wiersza, ponowne sprawdzenie okna. Zmiana GUI i transfer wykonywane po kliknięciu, w następnym ticku. |
| P2 — Gerwant | Creative naliczał postęp; przy wyłączonym Netherze losowano zależne od niego moby. | Survival i dostępność wymiaru obowiązują przy losowaniu/postępie. Już zapisane kontrakty są wstrzymane i wracają z postępem po włączeniu. |
| P2 — zapis NPC | Przeniesienie kasowało stary plik przed odczytem nazwy/zapisem nowej encji; niewczytany chunk zostawiał poprzedniego NPC. | Ścisły i atomowy zapis, zachowanie nazwy/pól, ładowanie zapisanej kotwicy, potwierdzenie prawdziwego spawnu przed zastąpieniem. Komendy raportują faktyczny wynik. |
| P2 — zachowanie NPC | Niesymetryczne blokady mount i odległość między różnymi światami powodowały obejścia/wyjątki. | Blokada NPC jako pasażera i pojazdu, kontrola świata i kotwicy przed odległością, brak podwójnego otwierania z drugiej ręki. |
| P2 — mapy | Cel mógł wypaść poza border, discovery było zapisywane przy samym kliknięciu, admin clear zostawiał wieczną blokadę PDC. | Cel w granicy świata, discovery po rzeczywistym otwarciu, odłączenie starych tagów po clear bez usuwania lootu. Aktualizowany świeży BlockState, bez przywracania starego inventory. |
| P2/P3 — pozostałe | Overflow salda, utrata contents shulkera w zwykłej skrzynce, złe enchanty książki, duplikowany marker mapy, teleport do ziemi, alias pomocy i opis bonusu. | Limit/odczyt salda bez zawijania int, zachowane contents i stored enchantments, pojedynczy marker, bezpieczniejsza wysokość teleportu, działające `/dailyquest`, komunikat serii zgodny z kompletem 5 Overworld. |

## Zachowanie danych i kompatybilność

- Nie resetowano `dailyquests.db`, portfeli, dziennych przydziałów, COMBO ani kontraktów. Nie zmieniano wersji 1.1.22, cen skrzynek 10/20, nagród gwiazdkowych ani domyślnych wyłączonych wymiarów.
- Nowe tabele są addytywne: `dq_crate_pending` i `weekly_challenge_progress`. Druga kopiuje znany historyczny postęp bez zmiany globalnego `claimed` tygodnia.
- Zachowano format serializacji magazynu. Uszkodzone wiersze są identyfikowane w logu, a nie kasowane automatycznie.
- Historyczne defaulty tasks rozpoznaje zasób z 47 poprawnie parsowanych wersji z historii `develop` do `91d127f`: 764 ID i 1788 pełnych fingerprintów. Jeden uszkodzony historyczny YAML został pominięty, bez zgadywania zawartości. Brak/błąd zasobu daje bezpiecznie pusty zbiór uprawnionych zmian.
- Migracje tworzą kopie YAML przed podmianą. Ponowienie po błędzie markera nie zwiększa drugi raz nagród v15. Własne definicje i dodatkowe pola nie stają się defaultami tylko przez podobne ID/materiał.
- `clearActiveMaps` nadal oznacza celowe usunięcie rekordów administracyjną komendą z potwierdzeniem. Fizyczne skrzynie i łupy pozostają; przestają być aktywnymi skarbami pluginu.

## Pozostałe granice i backlog

1. **Rzeczywisty Paper i inne pluginy.** Trzeba wykonać plan z `VALIDATION.md`: aktualizacja kopii istniejącej instalacji, restart/chunki, GUI, pełny ekwipunek, region protection, anulowane spawn/open/drop/teleport i dwóch graczy na wspólnej stronie magazynu. Mocki nie zastępują tych prób.
2. **Nagłe zakończenie procesu.** SQLite, playerdata i świat Minecrafta nie są jedną trwałą transakcją. Poprawki cofają zwykłe synchroniczne błędy. Ledger skrzynki utrwala wynik animacji, lecz nie gwarantuje dokładnie jednego wydania przy twardym kill lub utracie zasilania pomiędzy zapisem SQL a autosave Minecrafta. Odporność tego okna wymaga osobnego trwałego protokołu, nie samego dodatkowego `commit()`.
3. **Wydajność.** Brak pomiaru TPS. SQL i część wyszukiwania skarbów są synchroniczne; szukanie może sprawdzić 124 lokalizacje i wygenerować do 4 chunków. Ambient NPC nadal odczytuje małe YAML. Optymalizacja powinna wynikać z pomiaru na docelowym serwerze.
4. **Teren i osierocone NPC.** Naturalność terenu pozostaje heurystyką, nie integracją z systemem działek. Przywracanie NPC obejmuje zapisaną kotwicę i załadowane oznaczone encje; nie skanuje wszystkich nigdy niewczytanych chunków. Dawne osierocone postacie mogą wymagać sprzątnięcia przez administratora.
5. **Konfiguracja i receptury.** ID przydziału odwołuje się do aktualnej definicji; świadoma zmiana celu/nagrody pod tym samym ID zmienia odczyt starego przydziału. Dla nowego znaczenia należy użyć nowego ID. Nie wprowadzono pełnego snapshotu definicji do bazy ani dowodu wykonalności wszystkich własnych receptur. Cache kontraktów wykrywa zwykłe zmiany pliku po czasie/rozmiarze; zewnętrzne zachowanie obu wartości może wymagać restartu.
6. **Ognisko i sposób odbioru.** Zawodny licznik prawokliku na ognisku został wcześniej usunięty. Osobne autorstwo gotowania na ognisku pozostaje przyszłą funkcją. Q-drop i hopper nie są odbiorem craftingu/warzenia do ekwipunku w obecnych listenerach.
7. **Awaria SQLite.** Ochrona pochodzenia bloków ma konserwatywny fallback w pamięci, który nie przetrwa restartu podczas awarii bazy. Nieudany rollback pozostawia połączenie zablokowane i wymaga usunięcia przyczyny; nie jest okazją do dalszego zapisu częściowej transakcji.

Wersja pozostaje kandydatem na `develop`. Sam audyt i zielone testy nie oznaczają wykonania prób serwerowych ani wdrożenia na produkcję.
