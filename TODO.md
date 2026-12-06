# DailyQuests — TODO i notatki audytowe

Lista jest żywym backlogiem. Po wykonaniu zadania aktualizuj status i dopisz wersję/commit.

## Audyt i poprawki 1.1.11

- [x] Usunięto destrukcyjny testowy reset `player_tasks` z uruchamiania pluginu. Start i aktualizacja nie kasują już dziennego postępu.
- [x] Usunięto martwy wpis `reset-data-on-next-start` z domyślnego configu; przy starcie usuwany jest też ten przestarzały klucz z istniejącej konfiguracji.
- [x] Dodano migrację puli v14 naprawiającą cel combo `combo_shepherd`: strzyżenie owiec zlicza rzeczywiście uzyskaną białą wełnę, zamiast nasłuchiwać niepowiązanego zdarzenia niszczenia bloku.
- [x] Zwykły postęp zadań i combo korzysta z tej samej kontroli wymiaru.
- [x] Audyt statyczny `tasks.yml`: 250 zadań, 9 combo, wszystkie wpisy mają wymagane pola, a wartości wymiarów są poprawne.
- [ ] Test funkcjonalny na serwerze Paper 26.3: aktualizacja istniejącej instalacji bez utraty postępu, combo pasterza, restart i odbiór nagród.
- [ ] Testy jednostkowe losowania, filtrów wymiarów, nagród i migracji SQLite.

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
