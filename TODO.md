# DailyQuests — TODO i notatki audytowe

Lista jest żywym backlogiem. Po wykonaniu zadania aktualizuj status i dopisz wersję/commit.

## 1.1.24: smok Endu

- [x] Trwały poziom świata, liniowy przyrost HP i nazwa `[Poziom N]`.
- [x] Brak leczenia przy ponownym wczytaniu smoka i zachowanie ustawień aktywnej walki.
- [x] Potwierdzone obrażenia uczestników, overkill/regeneracja, pociski i źródła eksplozji.
- [x] Podsumowanie wszystkich uczestników i globalnie numerowane jajko z datą i ekipą.
- [x] Zachowanie metadanych jajka przez postawienie, teleport, spadanie, pochodnię i tłok.
- [x] Jednorazowe zakończenie SQLite, pending dostawa i wyłączenie dodatkowego jajka vanilla właściwej walki.
- [x] Końcowy lokalny clean package 1.1.24: 374 testy w 36 zestawach bez błędów i pominięć. Artefakt Actions jest sprawdzany dla SHA przekazywanego użytkownikowi.
- [ ] Próba na serwerze Paper: pierwszy smok, respawn, dwóch graczy i wszystkie sposoby zebrania trofeum.

## 1.1.23: poprawki po próbach użytkownika

- [x] Usunięty filtr postawionych bloków. Zadania BREAK i COMBO liczą również bloki wytworzone i postawione przez gracza.
- [x] Regresje prawdziwego handlera kopania z SQLite: dwa diamentowe bloki, zapis i cache, COMBO, nowy przydział, anulowanie/tryb/wymiar, dojrzałe uprawy i retry po błędzie zapisu.
- [x] Polskie opisy zadań i usunięcie ozdobnych separatorów z aktywnych komunikatów.
- [x] Bezpieczna migracja tekstów istniejącego tasks.yml, bez zmiany własnych opisów, nagród i celów.
- [x] Co najmniej jedna zaklęta księga w dziennym zestawie Gerwanta, trwałe przypisanie i brak ponownej gwarancji po odbiorze.
- [x] Końcowy lokalny clean package 1.1.23: 293 testy w 31 zestawach bez błędów i pominięć. Artefakt Actions jest sprawdzany dla SHA przekazywanego użytkownikowi.
- [ ] Potwierdzenie czterech zgłoszonych przypadków na serwerze użytkownika po podmianie JAR.

## 1.1.22: historyczna weryfikacja przed wydaniem

- [x] Rozbudowa domyślnych pul, historia, kategorie i nowe mechaniki.
- [x] Pełny audyt logiki wszystkich 28 klas produkcyjnych i ich integracji, także starszych modułów/NPC. Wynik i ograniczenia: `AUDIT.md`.
- [x] Poprawki wszystkich potwierdzonych błędów audytu: transakcje/nagrody, magazyn, mapy/DoubleChest, skrzynki/RNG/paid ledger, kalendarz/weekly, GUI/lifecycle i migracje własnych konfiguracji.
- [x] Lokalny `clean package` na Java 25: 272 testy bez błędów i pominięć, JAR 1.1.22. Build GitHub Actions należy oceniać dla konkretnego commita po push.
- [x] Testy automatyczne migracji SQLite, zachowania własnych konfiguracji, rollbacku i powtórnego wykonania.
- [ ] Próba aktualizacji pełnej istniejącej instalacji na kopii serwera Paper.
- [x] Regresje listenerów alchemii, craftingu/kowadła, archeologii, snu i licznika dystansu.
- [ ] Rzeczywiste zdarzenia na serwerze, szczególnie łódź/świnia, region protection i interakcje innych pluginów.
- [x] Nazwy materiałów/encji względem API 26.3, transakcyjny odbiór nagród, testy tłoków i pochodzenia bloków.
- [ ] Dostępność receptur i końcowy balans czasu/nagród w świecie graczy.
- [ ] Wydajność/TPS na działającym serwerze; testy jednostkowe nie są pomiarem obciążenia.
- [ ] Ewentualne przypisywanie autorstwa potraw z ogniska; usunięto zawodny licznik prawoklików.
- [x] Trwały koszt i wylosowany wynik skrzynki w czasie animacji/wylogowania/restartu.
- [ ] Osobny trwały protokół wydania XP/przedmiotów odporny na twarde przerwanie procesu pomiędzy SQLite a autosave Minecrafta. Zwykłe wyjątki synchroniczne mają już rollback; ledger animacji nie zamyka tego okna.

Scenariusze i granice obecnej walidacji: `VALIDATION.md`. Otwarte pozycje powyżej to próby serwerowe i odrębne rozszerzenia; nie oznaczają nieukończonych poprawek potwierdzonych w audycie. Poniższe wpisy wcześniejszych wersji zachowują historyczny kontekst.

## Przygotowanie 1.1.13 — audyt puli zadań

- [x] Rozszerzono pulę do 256 zadań; End ma 28 zadań, w tym 2 combo.
- [x] Usunięto 4 zadania dotyczące łupku i rud w łupku oraz dodano migracyjne czyszczenie błędnych celów `BREAK PIGLIN` (pigliny są celami `KILL`).
- [x] Dodano migrację v15, która dopisuje nowe zadania do istniejących `tasks.yml`, usuwa zadania łupkowe i poprawia znane błędne definicje.
- [x] Naprawiono opisy zadań, w których opis mówił o przedmiocie/dropie, a licznik śledził blok (m.in. refrenus, ametyst, arbuzy i bloki dekoracyjne).
- [x] Zadania zbiorów upraw liczą wyłącznie dojrzałe marchewki, ziemniaki, buraki, pszenicę i brodawki Netheru.
- [x] Usunięto niewykonalne zadanie craftowania oddechu smoka; zadanie alchemiczne Netheru dopasowano do faktycznego zdarzenia kowadła.
- [x] Nagrody mikstur mają jawne efekty: szybkość i odporność na ogień; kod obsługuje też mikstury rozpryskowe i utrzymujące się.
- [x] Dodano osobny zestaw Endu: 3 zadania dziennie, 3 ★ za zadanie, +5 ★ za komplet.
- [x] Zmieniono losowanie, zapisy slotów, przerzut i GUI tak, aby Overworld, Nether i End miały niezależne sekcje.
- [x] Podniesiono nagrody w puli: XP +10%, ilości przedmiotów +15% (zaokrąglenie do pełnej sztuki).
- [x] Historyczne wstrzymanie kompilacji zakończone w pracach nad 1.1.22; bieżący wynik jest w sekcji powyżej.
- [ ] Test Paper 26.3: przełączanie End/Nether, zachowanie postępu z SQLite, komplet Endu, gwiazdki, przerzuty w obrębie wymiaru, mikstury i dojrzałość upraw.
- [ ] Zweryfikować wizualnie GUI przy aktywnych obu wymiarach jednocześnie.

## Audyt i poprawki 1.1.11



- [x] Usunięto destrukcyjny testowy reset `player_tasks` z uruchamiania pluginu. Start i aktualizacja nie kasują już dziennego postępu.
- [x] Usunięto martwy wpis `reset-data-on-next-start` z domyślnego configu; przy starcie usuwany jest też ten przestarzały klucz z istniejącej konfiguracji.
- [x] Dodano migrację puli v14 naprawiającą cel combo `combo_shepherd`: strzyżenie owiec zlicza rzeczywiście uzyskaną białą wełnę, zamiast nasłuchiwać niepowiązanego zdarzenia niszczenia bloku.
- [x] Zwykły postęp zadań i combo korzysta z tej samej kontroli wymiaru.
- [x] Audyt statyczny `tasks.yml`: 250 zadań, 9 combo, wszystkie wpisy mają wymagane pola, a wartości wymiarów są poprawne.
- [ ] Test funkcjonalny na serwerze Paper 26.3: aktualizacja istniejącej instalacji bez utraty postępu, combo pasterza, restart i odbiór nagród.
- [x] Testy transakcyjnych nagród i migracji SQLite.
- [ ] Rozbudowane testy samego losowania i filtrów wymiarów na działającym serwerze.

## Priorytet 1 — stabilność i testy

- [x] Przygotować checklistę testów na serwerze Paper 26.3: nowa instalacja, aktualizacja ze starszej wersji, restart, reset doby, Nether/End, GUI, NPC i nagrody — `VALIDATION.md`.
- [ ] Zweryfikować zachowanie wszystkich NPC po restarcie i po zmianie nazwy/pozycji.
- [x] Zweryfikować README/help: publiczna pomoc i alias, Gerwant, rzeczywisty zakres reload i stały układ 5/3/3.

## Priorytet 2 — utrzymanie kodu

- [ ] Rozważyć stopniowe wydzielanie logiki z `DailyQuestsPlugin.java` do osobnych serwisów (zadania, tygodniówki, GUI, baza danych, komendy). Każdy etap osobno i z buildem.
- [ ] Dodać warstwę dostępu do SQLite / migracje schematu zamiast rozbudowywać SQL bezpośrednio w głównej klasie.
- [x] Ścisły odczyt YAML config/tasks/contracts/rewards/NPC, bez nadpisywania błędnych plików pustymi defaultami; pełna walidacja semantyczna dowolnych własnych celów/receptur pozostaje odrębnym rozszerzeniem.
- [ ] Ujednolicić nazewnictwo i formatowanie kodu bez masowych zmian niezwiązanych z funkcjonalnością.

## Notatki z audytu 1.1.9

- [x] Build Maven/GitHub Actions dla commita `de719276df23768ba37b0c8424ba28b7038e4684` zakończony sukcesem.
- [x] Artefakt `DailyQuests-1.1.9` został wygenerowany.
- [x] Potwierdzono 79 kontraktów w `npc_quests.yml` (starsza dokumentacja README mówiła o 59).
- [x] Nether i End domyślnie wyłączone w `config.yml`.
- [ ] Nie przeprowadzono testów funkcjonalnych na żywym serwerze Minecraft; udany build potwierdza kompilację, nie poprawność wszystkich mechanik.

## Cleanup puli zadań (v13)

- Usunięto 33 banalne/zapychające zadania: krótkie spacery, zbieranie podstawowych bloków i roślin, crafting drobnych przedmiotów, jedzenie banalnych produktów oraz zabijanie zwierząt gospodarskich.
- Historyczna migracja `quest-pool-v13.done` usuwała te ID. W kandydacie 1.1.22 rozpoznaje pełne defaulty i wyłącza nowe przydziały zamiast usuwać definicje potrzebne zapisanym zadaniom; własne zmienione wpisy pozostają.
