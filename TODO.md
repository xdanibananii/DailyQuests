# DailyQuests — TODO i notatki audytowe

Lista jest żywym backlogiem. Po wykonaniu zadania aktualizuj status i dopisz wersję/commit.

## 1.1.22 — weryfikacja przed wydaniem

- [x] Rozbudowa domyślnych pul, historia, kategorie i nowe mechaniki.
- [x] Lokalny `clean package` na Java 25: 120 testów bez błędów, JAR 1.1.22. Build GitHub Actions należy oceniać dla konkretnego commita po push.
- [x] Testy automatyczne migracji SQLite, zachowania własnych konfiguracji, rollbacku i powtórnego wykonania.
- [ ] Próba aktualizacji pełnej istniejącej instalacji na kopii serwera Paper.
- [x] Regresje listenerów alchemii, craftingu/kowadła, archeologii, snu i licznika dystansu.
- [ ] Rzeczywiste zdarzenia na serwerze, szczególnie łódź/świnia, region protection i interakcje innych pluginów.
- [x] Nazwy materiałów/encji względem API 26.3, transakcyjny odbiór nagród, testy tłoków i pochodzenia bloków.
- [ ] Dostępność receptur i końcowy balans czasu/nagród w świecie graczy.
- [ ] Wydajność/TPS na działającym serwerze; testy jednostkowe nie są pomiarem obciążenia.
- [ ] Ewentualne przypisywanie autorstwa potraw z ogniska; usunięto zawodny licznik prawoklików.
- [ ] Trwała kolejka nagród XP/przedmiotów odporna na przerwanie procesu między zapisem a wydaniem.

Scenariusze i granice obecnej walidacji: `VALIDATION.md`.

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
- [ ] Sprawdzić build GitHub Actions po zgodzie użytkownika na kompilację.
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

- [ ] Przygotować checklistę testów na serwerze Paper 26.3: nowa instalacja, aktualizacja ze starszej wersji, restart, reset doby, Nether/End, GUI, NPC i nagrody.
- [ ] Zweryfikować zachowanie wszystkich NPC po restarcie i po zmianie nazwy/pozycji.
- [ ] Zweryfikować, czy README i help komend są zgodne z aktualnym kodem.

## Priorytet 2 — utrzymanie kodu

- [ ] Rozważyć stopniowe wydzielanie logiki z `DailyQuestsPlugin.java` do osobnych serwisów (zadania, tygodniówki, GUI, baza danych, komendy). Każdy etap osobno i z buildem.
- [ ] Dodać warstwę dostępu do SQLite / migracje schematu zamiast rozbudowywać SQL bezpośrednio w głównej klasie.
- [ ] Dodać walidację YAML przy starcie i czytelne komunikaty o błędnych wpisach.
- [ ] Ujednolicić nazewnictwo i formatowanie kodu bez masowych zmian niezwiązanych z funkcjonalnością.

## Notatki z audytu 1.1.9

- [x] Build Maven/GitHub Actions dla commita `de719276df23768ba37b0c8424ba28b7038e4684` zakończony sukcesem.
- [x] Artefakt `DailyQuests-1.1.9` został wygenerowany.
- [x] Potwierdzono 79 kontraktów w `npc_quests.yml` (starsza dokumentacja README mówiła o 59).
- [x] Nether i End domyślnie wyłączone w `config.yml`.
- [ ] Nie przeprowadzono testów funkcjonalnych na żywym serwerze Minecraft; udany build potwierdza kompilację, nie poprawność wszystkich mechanik.

## Cleanup puli zadań (v13)

- Usunięto 33 banalne/zapychające zadania: krótkie spacery, zbieranie podstawowych bloków i roślin, crafting drobnych przedmiotów, jedzenie banalnych produktów oraz zabijanie zwierząt gospodarskich.
- Migracja `quest-pool-v13.done` usuwa te konkretne ID także z istniejących serwerowych `tasks.yml`; inne customowe zadania pozostają zachowane.
