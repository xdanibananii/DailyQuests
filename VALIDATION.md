# Weryfikacja kandydata 1.1.22

## Testy automatyczne — 13 grudnia 2026

Środowisko: Java 25, Maven 3.9.9, Paper API `26.3.build.242-stable`, SQLite JDBC 3.50.3.0. Polecenie: `mvn -B clean package`.

**120 testów zakończonych powodzeniem, bez błędów i pominięć.** Powstał `target/DailyQuests-1.1.22.jar`, zawierający sterownik SQLite i zasoby migracji.

| Obszar | Testy | Sprawdzane przypadki |
|---|---:|---|
| Alchemia | 24 | Rzeczywisty transfer, sposoby odbioru, ponowne wkładanie, wieloklik, anulowanie, data, świat i Survival. |
| Archeologia | 10 | Prawdziwe szczotkowanie, właściwy gracz, brak nagrody za kopanie/pusty drop/anulowanie. |
| Crafting i kowadło | 19 | Shift, kolejne kliknięcia i refille w jednym ticku, zużycie wejścia, rzeczywisty wynik i koszt kowadła. |
| Ruch | 8 | Ułamki dystansu, osobne tryby/dni/światy, reset teleportu, nieprawidłowe segmenty, izolacja graczy. |
| Sen | 7 | Lokalny i globalny skok nocy, wykluczenie innego świata, anulowanie, komendy i gracze nieuczestniczący we śnie. |
| Michaił | 10 | Migracja tabel, dokładny rollback dostawy, błędy zapisu/commitu, ponowny odbiór, nieaktualny kontrakt i pełne pojemniki. |
| Zapis postępu | 7 | Atomowość postępu/COMBO/unikalnego znacznika, duplikaty, inny przydział, rollback i ponowienie. |
| Migracja znaczników | 6 | Zachowanie istniejącego stanu, konkretne części COMBO, nowy przerzut bez starych blokad, powtarzalność migracji. |
| Nagrody | 6 | Jednorazowy odbiór, gwiazdki i statystyki, niedokończone/stare przydziały, błąd portfela, ponowienie bonusu. |
| Pochodzenie bloków | 11 | Łańcuch tłoka, wycofanie i awaryjna ochrona, obróbka materiału, eksplozje, znikanie i spadające bloki. |
| Pula v18 | 7 | Nowe defaulty, własne konfiguracje, kopia, błędny YAML, stare nazwy materiałów, poprawność puli. |
| Naprawa v16 | 5 | Historyczne uszkodzenia, warianty po v15, zdrowe i zmienione definicje, brakujące/wycofane ID. |

Porównanie nazw w zasobach z rzeczywistym API potwierdza istniejące materiały i typy encji. Pula ma 547 definicji, 544 aktywne zadania, 139 COMBO oraz 250 kontraktów. Wszystkie wcześniejsze ID są zachowane; `CHAIN` i `SCUTE` są normalizowane do aktualnych identyfikatorów. Samo istnienie materiału nie jest testem przepisu craftingu ani dostępności przedmiotu w danym świecie.

Testy listenerów używają kontrolowanych zdarzeń i mocków API. Nie uruchomiono pełnego serwera Paper, nie wykonano pomiarów TPS ani testów wielu równoległych graczy. Pomyślna kompilacja nie zastępuje poniższych prób.

## Próby na kopii serwera przed wdrożeniem

Pracować na kopii katalogu pluginu i świata; nie usuwać produkcyjnej bazy ani znaczników migracji.

| Próba | Oczekiwany wynik |
|---|---|
| Aktualizacja istniejącej instalacji, restart dwa razy | Zachowane zadania, części COMBO, saldo i kontrakty. Brak podwójnego bonusu. Jednorazowe migracje i kopie YAML. |
| Własny `tasks.yml` i celowo błędny YAML na kopii | Zmienione cele/nagrody/niestandardowe pola pozostają. Uszkodzony plik nie zostaje zastąpiony pustą pulą. |
| `/dq nether on/off`, `/dq end on/off` | Odpowiednie zestawy 5/3/3; włączone ponownie zadania i kontrakty zachowują odbiór/postęp. |
| Dzienne zadanie i Michaił: odbiór, przerzut, restart | Jedna zapłata, prawidłowy koszt, brak powtórki celu w historii; brak pobierania towaru przy starym panelu. |
| Panel otwarty przez północ | Pierwszy klik odświeża przydział; nie oddaje towaru ani poziomów za inny cel. |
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
- SQLite i ekwipunek/świat Minecrafta nie są jedną transakcją. Błędy podczas normalnego wykonania są obsługiwane, ale awaryjne przerwanie procesu między zapisem a wydaniem XP/przedmiotu wymaga osobnego mechanizmu trwałej kolejki nagród.
- Zapasowa ochrona ruchu bloków przy błędzie SQLite działa w bieżącym procesie. Restart podczas awarii bazy może utracić niezapisany stan awaryjny; nie zastępuje to przywrócenia poprawnego działania bazy.
- Publicznego wydania i wdrożenia na produkcyjny serwer nie wykonano. Gałąź `develop` pozostaje kandydatem do prób serwerowych.
