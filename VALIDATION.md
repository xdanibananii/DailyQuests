# Weryfikacja kandydata 1.1.22

## Testy automatyczne — 13 grudnia 2026

Środowisko: Java 25, Maven 3.9.9, Paper API `26.3.build.242-stable`, SQLite JDBC 3.50.3.0. Polecenie: `mvn -B clean package`.

**272 testy w 29 zestawach zakończone powodzeniem, bez błędów i pominięć.** To 152 dodatkowe regresje względem poprzedniego kandydata z 120 testami. `clean package` zakończył się sukcesem; powstał `target/DailyQuests-1.1.22.jar`, zawierający sterownik SQLite i zasoby migracji.

Pełny zakres przeglądu wszystkich 28 klas produkcyjnych, znalezione błędy i poprawki opisano w [AUDIT.md](AUDIT.md). Wyniki pochodzą z raportów Surefire końcowego lokalnego builda; GitHub Actions należy oceniać dla SHA opublikowanego kandydata.

| Obszar | Testy | Sprawdzane przypadki |
|---|---:|---|
| Alchemia | 24 | Rzeczywisty transfer, sposoby odbioru, ponowne wkładanie, wieloklik, anulowanie, data, świat i Survival. |
| Archeologia | 10 | Prawdziwe szczotkowanie, właściwy gracz, brak nagrody za kopanie/pusty drop/anulowanie. |
| Crafting i kowadło | 19 | Shift, kolejne kliknięcia i refille w jednym ticku, zużycie wejścia, rzeczywisty wynik i koszt kowadła. |
| Ruch | 8 | Ułamki dystansu, osobne tryby/dni/światy, reset teleportu, nieprawidłowe segmenty, izolacja graczy. |
| Sen | 7 | Lokalny i globalny skok nocy, wykluczenie innego świata, anulowanie, komendy i gracze nieuczestniczący we śnie. |
| Przydziały i kalendarz | 12 | Ukryte/brakujące definicje, rezerwacja slotów, 5/3/3, historia, reroll i XP, alias pomocy, malformed config, północ/strefa/tydzień ISO. |
| Tygodniówka | 5 | Osobny progres zmienianych celów, restart/migracja, jeden claim na tydzień, błąd zapisu, limity i cudza transakcja. |
| Michaił | 16 | Migracja tabel, dokładny rollback dostawy/XP, błędy zapisu/commitu/rollbacku, nieaktualny kontrakt, pełne pojemniki i przerzut. |
| Pula kontraktów | 10 | Zachowanie obecnych 250 ID, własne materiały/nagrody, historyczny cleanup, scalar entries, zły shape/YAML, kopia i ponowienie. |
| Magazyn Filipa | 13 | Wpłata, pełna/częściowa wypłata, CAS po ID i treści, stale GUI, metadane, błędy inventory/SQL/commit/rollback. |
| NPC i pliki stanu | 14 | Anulowany spawn, stare/następne GUI, oba kierunki mount, offhand, Survival i Nether u Gerwanta; strict YAML/atomic save/own fields. |
| Zapis postępu | 7 | Atomowość postępu/COMBO/unikalnego znacznika, duplikaty, inny przydział, rollback i ponowienie. |
| Migracja znaczników | 6 | Zachowanie istniejącego stanu, konkretne części COMBO, nowy przerzut bez starych blokad, powtarzalność migracji. |
| Nagrody i serie | 13 | Jednorazowy odbiór, gwiazdki/statystyki/streak, nieukończone/stare przydziały, błąd portfela i fizycznej dostawy, ponowienie bonusu. |
| Nieudany rollback | 5 | Wspólna regresja: odbiór, progres, tygodniówka, migracja i tłok nie włączają autoCommit po nieudanym rollbacku. |
| Pochodzenie bloków | 11 | Łańcuch tłoka, wycofanie i awaryjna ochrona, obróbka materiału, eksplozje, znikanie i spadające bloki. |
| Migracje tasks v13–v18 | 32 | Nowe defaulty, pełne historyczne fingerprinty, własne konfiguracje/scalar/puste sekcje, kopia, błędny YAML, idempotencja boostu v15, integracja startu, naprawa v16 bez ponownego włączenia. |
| Skrzynki i płatne wyniki | 24 | Lista YAML/wagi, custom rewards, contents, RNG-space exploit, saldo, snapshot wyniku, restart/wylogowanie, jeden odbiór i błędy SQL/inventory. |
| Nagrody Gerwanta | 8 | CAS claim, wallet, przedmioty/XP, commit, limity salda i cleanup po sukcesie. |
| Mapy i skarby | 13 | DoubleChest/hopper/ownership, discovery, close/clear, świeży BlockState bez starego inventory, błąd DB, world border, renderer i mount. |
| Dostawa świata/ekwipunku | 15 | Rezerwacja SQL, dokładne metadane, częściowa zapłata/overflow, anulowany drop, commit/rollback/cleanup i cudza transakcja. |

Porównanie nazw w zasobach z rzeczywistym API potwierdza istniejące materiały i typy encji. Pula ma 547 definicji, 544 aktywne zadania, 139 COMBO oraz 250 kontraktów. Wszystkie wcześniejsze ID są zachowane; `CHAIN` i `SCUTE` są normalizowane do aktualnych identyfikatorów. Samo istnienie materiału nie jest testem przepisu craftingu ani dostępności przedmiotu w danym świecie.

Testy listenerów używają kontrolowanych zdarzeń i mocków API. Testowy provider rejestrów obsługuje identyfikatory `Sound`/`MapCursor`; nie symuluje prawdziwego świata i nie trafia do JAR. Logi testów zawierają celowo wywołane błędy SQL/YAML/rollbacku. Nie uruchomiono pełnego serwera Paper, nie wykonano pomiarów TPS ani testów wielu równoległych graczy. Pomyślna kompilacja nie zastępuje poniższych prób.

## Próby na kopii serwera przed wdrożeniem

Pracować na kopii katalogu pluginu i świata; nie usuwać produkcyjnej bazy ani znaczników migracji.

| Próba | Oczekiwany wynik |
|---|---|
| Aktualizacja istniejącej instalacji, restart dwa razy | Zachowane zadania, części COMBO, saldo i kontrakty. Brak podwójnego bonusu. Jednorazowe migracje i kopie YAML. |
| Własny `tasks.yml` i celowo błędny YAML na kopii | Zmienione cele/nagrody/niestandardowe pola pozostają. Uszkodzony plik nie zostaje zastąpiony pustą pulą. |
| `/dq nether on/off`, `/dq end on/off` | Odpowiednie zestawy 5/3/3; włączone ponownie zadania i kontrakty zachowują odbiór/postęp. |
| Dzienne zadanie i Michaił: odbiór, przerzut, restart | Jedna zapłata, prawidłowy koszt, brak powtórki celu w historii; brak pobierania towaru przy starym panelu. |
| Panel otwarty przez północ | Pierwszy klik odświeża przydział; nie oddaje towaru ani poziomów za inny cel. |
| Zmiana strefy i `/dq reload`; błędny config/rewards na kopii | Wszystkie dzienne limity używają tej samej doby. Błąd nie podmienia pliku pustym/defaultem, komunikat reload nie zgłasza pełnego sukcesu. |
| Częściowy weekly, Nether off/on i restart | Oba warianty zachowują własny postęp, tylko jedna nagroda tygodniowa. |
| Dwóch graczy w magazynie na tej samej stronie | Zaległy klik nie wypłaca innego stosu; metadane i ilości zachowane przy częściowym transferze. |
| Skrzynka: pełny ekwipunek, wylogowanie i restart podczas animacji | Sprawdzenie miejsca poprzedza RNG; opłacony wynik wraca bez darmowego ponownego losowania. Pełny plecak odracza odbiór. |
| Daily/weekly/Gerwant/Snaf: anulowany overflow przez inny plugin | Normalny błąd dostawy zachowuje claim do ponowienia oraz odtwarza przedmioty i XP. |
| Istniejący DoubleChest skarbu, nietagowana połowa i lejek | Właściciel może otworzyć; obcy gracz/lejek nie omija ochrony. Nowe połączenie ze skarbem jest blokowane. |
| Zakup mapy blisko border, discovery przy zablokowanym open | Cel pozostaje w border; niedoszłe otwarcie nie usuwa aktywnej wskazówki. |
| Admin clear przy otwartej skrzyni | Znika wyłącznie rekord/ochrona; loot zostaje, stare snapshoty nie odtwarzają wcześniej wyjętych przedmiotów. |
| Każdy NPC: rename, postaw, unloaded chunk, restart, anulowany spawn | Własna nazwa i plik zachowane; normalna relokacja nie pozostawia poprzedniej encji; nieudana operacja nie raportuje sukcesu. |
| Biomy/płyty/budowanie, potem przerzut | W obrębie zadania każde zdarzenie liczone raz; nowe zadanie ma własny zakres historii. |
| Warzenie i różne sposoby odbioru | Każda rzeczywiście uwarzona butelka liczy się raz, również przy shift/hotbarze; reinsercja nie nabija postępu. |
| Crafting szybkim klikiem, shift i książką receptur | Licznik odpowiada rzeczywistym wytworzonym przedmiotom; kolejne kliknięcia nie nakładają pomiarów. |
| Kowadło: brak XP, pełny ekwipunek, anulowanie przez plugin | Brak postępu bez rzeczywistego odbioru i zapłaty; prawidłowa naprawa/połączenie zalicza jedną operację. |
| Szczotkowanie przez dwóch graczy, kopanie, plugin ochrony regionu | Postęp otrzymuje gracz kończący prawdziwe znalezisko; kopanie/anulowanie nie zalicza. |
| Chodzenie, łódź, świnia, elytra, teleport i Creative | Dystans liczy właściwy tryb; teleport i Creative nie naliczają; łódź nie liczy dwukrotnie. |
| Sen przy lokalnym i globalnym zegarze | Zaliczenie dopiero za przespaną noc; bez punktów za samo wejście do łóżka lub noc innego świata. |
| Postawienie/obróbka/tłok/spadanie/Enderman i wydobycie | Postawiony blok nie zmienia się w naturalny cel zadania wskutek przeniesienia. Dojrzałe uprawy nadal liczą zbiory. |
| Zwykły odbiór z pieca, pieca hutniczego i wędzarni | Właściwe ilości CRAFT/SMELT; sprawdzić także odbiór hotbarem i pełny ekwipunek. |
| Logi i obciążenie przy większej grupie | Brak wyjątków; zmierzyć czas głównego wątku/SQLite i TPS. Nie zakładać wyniku na podstawie testów jednostkowych. |

## Istotne granice

- Wynik wyrzucony bezpośrednio przez Q lub odebrany lejkiem nie jest odbiorem do ekwipunku. Nie naliczamy go tymi listenerami.
- Gotowanie jest przypisywane przez rzeczywisty `FurnaceExtractEvent`. Historyczny mechanizm prawokliku na ognisku został usunięty, ponieważ mógł przypisać ten sam drop kilku graczom. Osobne przypisywanie autorstwa potraw z ogniska pozostaje w backlogu.
- SQLite i ekwipunek/świat Minecrafta nie są jedną trwałą transakcją. Błędy podczas normalnego wykonania są odwracane. Ledger skrzynki utrwala płatny wynik podczas animacji/przerwy, ale awaryjne przerwanie procesu między SQL a autosave Minecrafta wymaga osobnego trwałego protokołu wydawania XP/przedmiotów.
- Zapasowa ochrona ruchu bloków przy błędzie SQLite działa w bieżącym procesie. Restart podczas awarii bazy może utracić niezapisany stan awaryjny; nie zastępuje to przywrócenia poprawnego działania bazy.
- Publicznego wydania i wdrożenia na produkcyjny serwer nie wykonano. Gałąź `develop` pozostaje kandydatem do prób serwerowych.
