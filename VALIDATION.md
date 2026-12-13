# Weryfikacja kandydata 1.1.24

## Testy automatyczne: 13 grudnia 2026

Środowisko: Java 25, Maven 3.9.9, Paper API `26.3.build.242-stable`, SQLite JDBC 3.50.3.0. Polecenie: `mvn -B clean package`.

**374 testy w 36 zestawach zakończone powodzeniem, bez błędów i pominięć.** Do 293 regresji poprzedniej wersji dodano 81 testów mechaniki smoka, historii walk, przypisywania obrażeń, trofeów i ustawień HP. `clean package` zakończył się sukcesem; powstał `target/DailyQuests-1.1.24.jar`, zawierający pięć nowych klas mechaniki smoka, sterownik SQLite, zasób dawnych tekstów v19 i poprawione domyślne opisy. JAR nie zawiera usuniętego trackera ani klas testowych. Wersje Maven i plugin.yml są zgodne; w archiwum potwierdzono nowe ustawienia oraz zachowane zasoby migracji.

Zakres poprzedniego audytu 1.1.22 oraz uzupełnienie po próbach użytkownika opisano w [AUDIT.md](AUDIT.md). Wyniki pochodzą z raportów Surefire końcowego lokalnego builda; GitHub Actions należy oceniać dla SHA opublikowanego kandydata.

| Obszar | Testy | Sprawdzane przypadki |
|---|---:|---|
| Historia walk smoka | 21 | Poziom per świat, wspólne numery jajek, UUID uczestników, procenty, restart, niezmienny snapshot, jedna śmierć, pending, błędy zapisu/commitu/rollbacku i addytywny schemat. |
| Cykl walki i dostawa trofeum | 23 | Nowy smok 250 HP po pierwszym zabiciu, częściowe HP po reload/restarcie, DYING, final damage i overkill, regeneracja, późne anulowanie, ponowienie zapisu śmierci, jedno jajko po animacji, chunk, anulowany drop i acknowledgement. |
| Autorstwo obrażeń | 12 | Gracz/pocisk/TNT, właściciel po wylogowaniu, niepotwierdzony UUID, kryształ bez nearest-player fallback, łóżko i kotwica, dokładny świat/blok/tick oraz anulowanie. |
| Numerowane jajko | 17 | Pełne lore i tożsamość PDC, data/strefa, postawienie, teleport przez granicę chunków, spadanie, pochodnia, tłok, anulowanie, nowsza operacja na tej samej pozycji i walidacja w SQLite po restarcie. |
| Ustawienia smoka | 8 | Przyrost liniowy i limit, własne wartości, przepełnienie, ścisła walidacja typów/zakresów, brakujące defaulty i zachowanie ustawień administratora. |
| Alchemia | 24 | Rzeczywisty transfer, sposoby odbioru, ponowne wkładanie, wieloklik, anulowanie, data, świat i Survival. |
| Archeologia | 10 | Prawdziwe szczotkowanie, właściwy gracz, brak nagrody za kopanie/pusty drop/anulowanie. |
| Crafting i kowadło | 19 | Shift, kolejne kliknięcia i refille w jednym ticku, zużycie wejścia, rzeczywisty wynik i koszt kowadła. |
| Ruch | 8 | Ułamki dystansu, osobne tryby/dni/światy, reset teleportu, nieprawidłowe segmenty, izolacja graczy. |
| Sen | 7 | Lokalny i globalny skok nocy, wykluczenie innego świata, anulowanie, komendy i gracze nieuczestniczący we śnie. |
| Przydziały i kalendarz | 12 | Ukryte/brakujące definicje, rezerwacja slotów, 5/3/3, historia, reroll i XP, alias pomocy, malformed config, północ/strefa/tydzień ISO. |
| Tygodniówka | 5 | Osobny progres zmienianych celów, restart/migracja, jeden claim na tydzień, błąd zapisu, limity i cudza transakcja. |
| Michaił | 16 | Migracja tabel, dokładny rollback dostawy/XP, błędy zapisu/commitu/rollbacku, nieaktualny kontrakt, pełne pojemniki i przerzut. |
| Pula kontraktów | 12 | Zachowanie obecnych 250 ID, własne materiały/nagrody, historyczny cleanup, scalar entries, zły shape/YAML, kopia i ponowienie; dokładna zmiana dawnego opisu drewna bez naruszania własnych pól. |
| Magazyn Filipa | 13 | Wpłata, pełna/częściowa wypłata, CAS po ID i treści, stale GUI, metadane, błędy inventory/SQL/commit/rollback. |
| NPC i pliki stanu | 14 | Anulowany spawn, stare/następne GUI, oba kierunki mount, offhand, Survival i Nether u Gerwanta; strict YAML/atomic save/own fields. |
| Zapis postępu | 7 | Atomowość postępu/COMBO/unikalnego znacznika, duplikaty, inny przydział, rollback i ponowienie. |
| Migracja znaczników | 6 | Zachowanie istniejącego stanu, konkretne części COMBO, nowy przerzut bez starych blokad, powtarzalność migracji. |
| Nagrody i serie | 13 | Jednorazowy odbiór, gwiazdki/statystyki/streak, nieukończone/stare przydziały, błąd portfela i fizycznej dostawy, ponowienie bonusu. |
| Nieudany rollback | 4 | Wspólna regresja: odbiór, progres, tygodniówka i migracja nie włączają autoCommit po nieudanym rollbacku. |
| Kopanie i zadania budowy | 11 | Handler onBreak, dwa postawione diamentowe bloki z dawnego pliku zadań, obie części COMBO, zapis SQLite i cache, pierwszy event nowego przydziału, anulowanie, tryby gry, wymiar, rudy, dojrzałe uprawy i retry po błędzie zapisu. |
| Migracje tasks od v13 do v19 | 41 | Nowe defaulty, pełne historyczne fingerprinty, własne konfiguracje/scalar/puste sekcje, kopia, błędny YAML, idempotencja boostu v15, integracja startu, naprawa v16 bez ponownego włączenia; v19 dla istniejącej v18, pojedyncze teksty, stare etykiety, brak zmian gameplay/DB, backup/retry i strict YAML. |
| Skrzynki i płatne wyniki | 24 | Lista YAML/wagi, custom rewards, contents, RNG-space exploit, saldo, snapshot wyniku, restart/wylogowanie, jeden odbiór i błędy SQL/inventory. |
| Nagrody Gerwanta | 8 | CAS claim, wallet, przedmioty/XP, commit, limity salda i cleanup po sukcesie. |
| Gwarancja księgi Gerwanta | 11 | 512 dziennych zestawów, 15 wyników wcześniejszego generatora, istniejący postęp/claimed, ponowne otwarcie SQLite, dostępność Netheru, błąd zapisu/retry, zgodność GUI i jednorazowa wypłata księgi. |
| Mapy i skarby | 13 | DoubleChest/hopper/ownership, discovery, close/clear, świeży BlockState bez starego inventory, błąd DB, world border, renderer i mount. |
| Dostawa świata/ekwipunku | 15 | Rezerwacja SQL, dokładne metadane, częściowa zapłata/overflow, anulowany drop, commit/rollback/cleanup i cudza transakcja. |

Porównanie nazw w zasobach z rzeczywistym API potwierdza istniejące materiały i typy encji. Pula ma 547 definicji, 544 aktywne zadania, 139 COMBO oraz 250 kontraktów. Wszystkie wcześniejsze ID są zachowane; `CHAIN` i `SCUTE` są normalizowane do aktualnych identyfikatorów. W wersji 1.1.23 porównanie pełnego tasks.yml z jej poprzednim commitem potwierdziło 399 zmian wyłącznie tekstowych w 260 zadaniach; 1.1.24 nie zmienia tej puli. Zasób v19 rozpoznaje 615 dawnych pól, w tym 216 starszych angielskich etykiet COMBO. Rozpoznawanie pełnych historycznych defaultów ma 2048 fingerprintów dla 764 ID. Samo istnienie materiału nie jest testem przepisu craftingu ani dostępności przedmiotu w danym świecie.

Testy listenerów używają kontrolowanych zdarzeń i mocków API. Testowy provider rejestrów obsługuje identyfikatory `Sound`/`MapCursor`/`Attribute`/`BlockType`; nie symuluje prawdziwego świata i nie trafia do JAR. Logi testów zawierają celowo wywołane błędy SQL/YAML/rollbacku. Nie uruchomiono pełnego serwera Paper, nie wykonano pomiarów TPS ani testów wielu równoległych graczy. Pomyślna kompilacja nie zastępuje poniższych prób.

## Zakres nowej mechaniki smoka

Testy cyklu walki używają rzeczywistych zdarzeń Paper i SQLite oraz kontrolowanego schedulera. Obejmują ostatni cios, końcowe modyfikatory obrażeń, późne anulowanie zdarzenia, regenerację, dwie poprawne porcje obrażeń w tym samym ticku, ponowienie zapisu oraz ponowne otwarcie bazy. Nie uruchamiają AI, lotu do portalu ani animacji śmierci. Dostawa jajka jest sprawdzana przy obecnej/nieobecnej encji smoka i przy załadowanym/niezaładowanym chunku.

Testy trofeum sprawdzają tożsamość PDC, kolejność zdarzeń i zachowanie pełnego snapshotu. Serializer ItemStack oraz bloki są kontrolowanymi fixture; test nie zastępuje rzeczywistego zapisu chunków, serializera Paper ani fizyki spadania. Restart jest sprawdzany jako prawidłowe zamknięcie i ponowne otwarcie stanu, bez deklaracji odporności na dowolny twardy crash procesu.

Kolejność natywnych zdarzeń, obrażenia części smoka, moment zmiany fazy DYING i wywołanie DragonEggFormEvent sprawdzono względem Paper 26.3 build 242, commit `fd28d653a2e04d27ab9d288ee487116f9cfde60c`, oraz bytecode serwera Mojang 26.3. Źródła: [EnderDragon](https://github.com/PaperMC/Paper/blob/fd28d653a2e04d27ab9d288ee487116f9cfde60c/paper-server/patches/sources/net/minecraft/world/entity/boss/enderdragon/EnderDragon.java.patch), [LivingEntity](https://github.com/PaperMC/Paper/blob/fd28d653a2e04d27ab9d288ee487116f9cfde60c/paper-server/patches/sources/net/minecraft/world/entity/LivingEntity.java.patch), [EnderDragonFight](https://github.com/PaperMC/Paper/blob/fd28d653a2e04d27ab9d288ee487116f9cfde60c/paper-server/patches/sources/net/minecraft/world/level/dimension/end/EnderDragonFight.java.patch).

## Próby na kopii serwera przed wdrożeniem

Pracować na kopii katalogu pluginu i świata; nie usuwać produkcyjnej bazy ani znaczników migracji.

| Próba | Oczekiwany wynik |
|---|---|
| Pierwszy smok po aktualizacji, zabicie, ponowne przywołanie kryształami | Poziom 1 ma 200 HP, następny ma poziom 2 i 250 HP. Po zakończeniu animacji jedno numerowane jajko obok portalu; bez dodatkowego jajka vanilla. |
| Walka dwóch graczy: miecz, łuk, łóżko i kryształ | Czat i jajko zawierają wszystkich rzeczywistych uczestników, DMG i procent sumy obrażeń przypisanych graczom. Nadmiar ostatniego ciosu nie zawyża wyniku; regeneracja może zwiększyć sumę ponad maksymalne HP. |
| Częściowe HP, restart, reload i zmiana ustawień HP | Aktywny smok zachowuje limit, życie i zapisane udziały. Nowa konfiguracja dotyczy następnego smoka. Restart w DYING nie leczy smoka. |
| Numerowane jajko: postawienie, teleport przez granicę chunka, spadanie, pochodnia i tłok | Każdy odzyskany przedmiot zachowuje numer, poziom, datę i ekipę; zwykłe jajka pozostają zwykłe. Powtórzyć po zapisie świata i restarcie. |
| Anulowanie obrażeń, śmierci i dropu przez drugi plugin | Anulowany damage/death nie zwiększa liczników. Anulowany drop pozostaje do ponowienia z tym samym numerem. Zwykła próba nie tworzy duplikatu. |
| Wylogowanie po strzale i eksplozja bez potwierdzonego autora | Pocisk z zapisanym graczem zachowuje autorstwo; przypadkowy gracz obok kryształu nie dostaje przypisanych obrażeń. |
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
| Postawienie i rozbicie dwóch bloków diamentu w Survival | Postęp 1/2, potem 2/2; wynik widoczny po ponownym otwarciu zadań i restarcie. Liczą się również dawne oznaczone bloki oraz cele BREAK w COMBO. Dojrzałość upraw nadal obowiązuje. |
| Stary tasks.yml z markerem v18 | Widoczny polski opis „Postaw 128 dębowych desek”, bez surowych ID i separatorów w domyślnych tekstach. Własne opisy/nagrody/ilości zachowane; backup v19 i bezpieczny drugi restart. |
| Gerwant: nowy dzień, dzisiejszy nieodebrany zestaw, odbiór, restart i Nether off/on | Co najmniej jedna księga w dostępnym zestawie, dokładnie ta sama w GUI i wypłacie; odebranie nie generuje następnej. Całkowicie odebrany dawny zestaw pozostaje zamknięty. |
| Zwykły odbiór z pieca, pieca hutniczego i wędzarni | Właściwe ilości CRAFT/SMELT; sprawdzić także odbiór hotbarem i pełny ekwipunek. |
| Logi i obciążenie przy większej grupie | Brak wyjątków; zmierzyć czas głównego wątku/SQLite i TPS. Nie zakładać wyniku na podstawie testów jednostkowych. |

## Istotne granice

- Wynik wyrzucony bezpośrednio przez Q lub odebrany lejkiem nie jest odbiorem do ekwipunku. Nie naliczamy go tymi listenerami.
- Gotowanie jest przypisywane przez rzeczywisty `FurnaceExtractEvent`. Historyczny mechanizm prawokliku na ognisku został usunięty, ponieważ mógł przypisać ten sam drop kilku graczom. Osobne przypisywanie autorstwa potraw z ogniska pozostaje w backlogu.
- SQLite i ekwipunek/świat Minecrafta nie są jedną trwałą transakcją. Błędy podczas normalnego wykonania są odwracane. Ledger skrzynki utrwala płatny wynik podczas animacji/przerwy, ale awaryjne przerwanie procesu między SQL a autosave Minecrafta wymaga osobnego trwałego protokołu wydawania XP/przedmiotów.
- Historia smoków zaczyna się przy włączeniu mechaniki. Poziomy są osobne dla światów, a numery jajek wspólne dla serwera. Dostawa czeka na załadowany chunk po zakończeniu animacji. Jajko pozostaje normalnym przedmiotem do zebrania i nie ma blokady właściciela ani ochrony przed zwykłym despawnem.
- Publicznego wydania i wdrożenia na produkcyjny serwer nie wykonano. Gałąź `develop` pozostaje kandydatem do prób serwerowych.
