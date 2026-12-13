# DailyQuests

**DailyQuests 1.1.24** to plugin Minecraft dla serwerów Paper. Dodaje indywidualne zadania dzienne, kontrakty NPC, system gwiazdek i skrzynek, wyzwania tygodniowe, mapy skarbów oraz kolejne poziomy smoka Endu z numerowanymi trofeami.

Plugin korzysta z Paper API i SQLite. Nie wymaga Citizens ani innych pluginów zewnętrznych.

## Wymagania

- Paper zgodny z API 26.3.
- Java 25.
- SQLite jest dołączone do pliku JAR.

Nie zakładaj zgodności ze starszymi wersjami Paper/Minecraft bez osobnego testu.

## Instalacja i aktualizacja

1. Zatrzymaj serwer.
2. Zrób kopię całego katalogu `plugins/DailyQuests/`, szczególnie `dailyquests.db`.
3. Umieść `DailyQuests-1.1.24.jar` w katalogu `plugins`.
4. Uruchom serwer i sprawdź konsolę pod kątem błędów.

Nie usuwaj bazy `dailyquests.db`, jeśli chcesz zachować postępy i dane graczy. Nie aktualizuj działającego serwera bez kopii zapasowej.

## Funkcje

- 5 indywidualnych zadań Overworldu dla każdego gracza.
- Po włączeniu Netheru dochodzą 3 zadania Netheru; po włączeniu Endu kolejne 3 zadania Endu.
- Pula 547 definicji zadań (544 aktywne), w tym 52 zadania Endu i 139 COMBO.
- Nether i End są sterowane niezależnymi przełącznikami.
- Za zadanie: Overworld 1 ★, Nether 2 ★, End 3 ★.
- Za komplet każdej sekcji wymiarowej: dodatkowe 5 ★; komplet Overworldu daje dodatkowo 250 XP.
- Nagrody XP, przedmioty oraz mikstury z przypisanymi efektami odbierane ręcznie w GUI.
- Historia przydzielonych zadań ograniczająca powtórki.
- Wydobycie liczy także bloki postawione przez gracza, w tym wytworzone bloki diamentu.
- W każdym dziennym zestawie Gerwanta co najmniej jedno zadanie ma zaklętą księgę. Nagroda pozostaje taka sama po ponownym otwarciu panelu i restarcie.
- Wyzwania tygodniowe, serie ukończeń i ranking.
- Gwiazdki i skrzynka z animacją losowania nagród.
- Opłacony wynik skrzynki zachowany po wylogowaniu/restarcie; przy pełnym plecaku czeka na odbiór.
- Kontrakty Michaiła Łomonosowa — pula 250 kontraktów.
- NPC Strażnik Skarbca, Krzusław Wędrowny, Filip Sznupacz, Snaf i Gerwant z Rudy.
- Mapy skarbów, wskazówki do skrzyń i funkcje NPC.
- Konfiguracja zadań, kontraktów i nagród w YAML.

## Smok Endu i numerowane trofea

Każdy świat Endu ma trwały licznik pokonanych smoków. Pierwszy smok zarejestrowany przez tę mechanikę otrzymuje `[Poziom 1]`, a po jego zabiciu następny otrzyma `[Poziom 2]`. Poziom jest widoczny w nazwie i na pasku bossa. Wcześniejsze zabicia sprzed instalacji mechaniki nie są zgadywane na podstawie flagi vanilla.

Domyślny przyrost jest liniowy: `200 * (1 + 0.25 * (poziom - 1))`, z limitem 1000 HP.

| Poziom | Maksymalne życie |
|---|---:|
| 1 | 200 HP |
| 2 | 250 HP |
| 3 | 300 HP |
| 5 | 400 HP |
| 10 | 650 HP |
| 17 i kolejne | 1000 HP |

Po zaakceptowanym zabiciu czat pokazuje wszystkich uczestników, ich DMG oraz udział w sumie obrażeń przypisanych graczom, od największego wyniku. Licznik uwzględnia leczenie smoka, ogranicza nadmiar ostatniego ciosu i pomija anulowane trafienia. Obsługuje zwykły atak, pociski, TNT oraz potwierdzone ataki na kryształy i użycie eksplodujących łóżek/kotwic. Trafienia nie mające potwierdzonego gracza nie są przypisywane przypadkowej pobliskiej osobie. Dane uczestnika pozostają po wylogowaniu.

Każde zapisane zabicie daje jedną sztukę `Jajo smoka Endu #N`. Numeracja jaj jest wspólna dla serwera. Trofeum pojawia się po zakończeniu animacji śmierci, obok portalu wyjściowego, a jego opis zawiera poziom, datę w strefie `timezone`, świat oraz uczestników z DMG i procentami. Nie ma dodatkowego nienumerowanego jajka vanilla z tej samej obsługiwanej walki. Odbiorcą jest gracz, który podniesie normalnie upuszczony przedmiot.

Dane trofeum pozostają po postawieniu, naturalnym teleportowaniu, spadaniu, podniesieniu po upadku na pochodnię i zniszczeniu tłokiem. Restart nie zeruje poziomu ani obrażeń aktywnej walki i nie leczy smoka. Ponowiony event śmierci nie daje kolejnego numeru. Nieudana dostawa pozostawia to samo jajko do ponowienia.

Ustawienia w `config.yml`:

```yaml
end-dragon:
  enabled: true
  base-health: 200.0
  health-increase-per-level: 0.25
  max-health: 1000.0
```

`health-increase-per-level: 0.25` dodaje 25% **bazowego** życia na poziom, czyli domyślnie 50 HP. `/dq reload` stosuje zmiany do nowych walk; smok już zarejestrowany zachowuje przydzielony limit. `enabled` steruje rozpoczynaniem nowych walk w systemie, a zapisane aktywne walki i trofea są nadal rozliczane. Mechanika dotyczy świata Endu i działa niezależnie od przełącznika dodatkowych zadań Endu.

## Komendy gracza

| Komenda / akcja | Opis |
|---|---|
| `/zadania`, `/dq` | Otwiera panel codziennych zadań. |
| `/dq help`, `/dailyquest` | Wyświetla pomoc; komendy administracyjne w pomocy zależą od uprawnienia. |
| `/dq weekly` | Wyświetla wyzwanie tygodnia. |
| `/dq top` | Wyświetla ranking graczy. |
| `/dq gwiazdki` | Sprawdza saldo gwiazdek. |
| `/dq mapa pomoc` | Prosi Krzusława o wskazówkę do aktywnej mapy. |
| `/dq mapa potwierdz` | Potwierdza zakup wskazówki za 5 poziomów XP. |
| Kliknięcie NPC | Otwiera funkcje danego NPC. |

Gwarancja księgi Gerwanta obejmuje dostępne zadania i uzupełnia także dzisiejszy zapisany zestaw, jeśli brakuje księgi i pozostał nieodebrany kontrakt. Odebranie księgi nie dodaje następnej. Zestaw w całości odebrany przed aktualizacją pozostaje zamknięty.

W GUI można odebrać ukończone nagrody. Przerzut pojedynczego zadania kosztuje 5 poziomów doświadczenia.

## Komendy administratora

Wymagane uprawnienie: `dailyquests.admin` (domyślnie OP).

| Komenda | Opis |
|---|---|
| `/dq roll` | Losuje zadania ponownie wszystkim graczom i zeruje dzisiejszy postęp. |
| `/dq nether on|off` | Włącza/wyłącza dodatkowe zadania Netheru. |
| `/dq end on|off` | Włącza/wyłącza zadania z Endu. |
| `/dq reload` | Przeładowuje konfigurację, wspólną strefę czasu, pulę zadań, nagrody skrzynek i ustawienia kolejnych smoków. |
| `/dq gwiazdki dodaj <gracz> <ilość>` | Dodaje gwiazdki. |
| `/dq gwiazdki usun <gracz> <ilość>` | Odejmuje gwiazdki. |
| `/dq gwiazdki ustaw <gracz> <ilość>` | Ustawia saldo gwiazdek. |
| `/dq gwiazdki sprawdz <gracz>` | Sprawdza saldo gracza. |
| `/dq npc <quest|skarbiec|kartograf|filip|snaf|gerwant> <postaw|usun|tp>` | Zarządza NPC. |
| `/dq npc <typ> rename <nazwa>` | Zmienia nazwę NPC. |
| `/dq kartograf list` | Wyświetla aktywne mapy. |
| `/dq kartograf tp <id>` | Teleportuje do wskazanej mapy. |
| `/dq kartograf wyczysc` | Czyści aktywne wpisy map (wymaga potwierdzenia). |

## Konfiguracja

Pliki znajdują się w `plugins/DailyQuests/`.

### `config.yml`

- `timezone` — strefa czasowa resetu, domyślnie `Europe/Warsaw`.
- `dimensions.nether-enabled` — zadania Netheru (domyślnie wyłączone).
- `dimensions.end-enabled` — zadania Endu (domyślnie wyłączone).
- `end-dragon`: poziomy i życie smoka; szczegóły w sekcji mechaniki smoka powyżej.

Układ i liczba zadań wynikają obecnie z zestawów 5/3/3 w kodzie. Historyczne pola `daily-tasks`, `gui-title` i `gui-size` nie zmieniają tego układu.

### `tasks.yml`

Pula zadań dziennych. Każde zadanie ma unikalny identyfikator i pola takie jak:

- `name`, `description` — nazwa i opis.
- `type` — typ aktywności, np. `BREAK`, `KILL`, `CRAFT`, `FISH`, `WALK`, `SWIM`, `EAT`, `ENCHANT`, `BREED`, `TRADE`, `ANVIL`, `PLACE`, `PLANT`, `SMELT`, `BOAT`, `GLIDE`, `BIOME`, `BREW`, `BRUSH`, `MUSIC`, `SLEEP` i `COMBO`.
- `target`, `amount` — cel i wymagany postęp.
- `reward-xp`, `reward-item`, `reward-item-amount` — nagroda.
- `reward-potion`, `reward-potion-name` — typ i nazwa mikstury, gdy nagrodą jest `POTION`, `SPLASH_POTION` lub `LINGERING_POTION`.
- `difficulty`, `dimension` — poziom trudności i wymiar.
- `enabled: false` — wyłącza nowe losowania; już przydzielone zadanie nadal można dokończyć.
- `category` — opcjonalna kategoria używana do różnicowania zestawu.
- `combo` — osobne cele ze wspólną nagrodą; każdy cel ma własny trwały licznik.

Migracja v18 dopisuje brakujące zadania i aktualizuje tylko rozpoznane, niezmodyfikowane definicje domyślne. Przed zapisem tworzy `tasks.pre-v18.yml`. Pierwsze migracje v13/v14/v15 również wymagają pełnego rozpoznania historycznego defaultu; własne cele/nagrody pozostają. Trzy wyłączone definicje zachowują zgodność wcześniejszych przydziałów.

Migracja v19 poprawia wyłącznie rozpoznane stare nazwy, opisy i etykiety COMBO, także gdy v18 była już wykonana. Tworzy kopię `tasks.pre-v19.yml`. Własne opisy, wymagania, nagrody i dodatkowe pola pozostają. Przykład poprawionego opisu: „Postaw 128 dębowych desek”.

Po zmianach użyj `/dq reload`. Dla nowego znaczenia celu używaj nowego ID, ponieważ istniejące przydziały czytają aktualną definicję. Usunięcie definicji użytej dzisiaj wstrzyma uzupełnianie zestawu, zachowując zapis gracza do poprawienia puli.

### `npc_quests.yml`

Pula kontraktów Michaiła. Pola obejmują `name`, `description`, `item`, `amount`, `reward-stars` i `reward-xp`.

### `rewards.yml`

Nagrody skrzynki. Wpisy definiują m.in. `tier`, `weight`, `material`, `amount`, `name`, `lore` i opcjonalne zaklęcia. Wagi są względne. `/dq reload` odświeża pulę. Niepoprawny plik blokuje zakup i pozostaje do poprawienia; nie jest automatycznie zastępowany defaultem.

## Dane i kopie zapasowe

- `dailyquests.db` — baza SQLite z postępami, statystykami, gwiazdkami i innymi danymi graczy.
- `tasks.yml`, `npc_quests.yml`, `rewards.yml` — konfiguracje zawartości.
- Pliki stanu NPC/map są przechowywane w katalogu pluginu.

Przed aktualizacją wykonaj kopię całego katalogu `plugins/DailyQuests/`. Nie edytuj bazy SQLite przy uruchomionym serwerze.

## Dokumentacja dla osób rozwijających plugin

- [PROJECT_CONTEXT.md](PROJECT_CONTEXT.md) — aktualny stan, architektura i zasady projektu.
- [TODO.md](TODO.md) — backlog i notatki audytowe.
- [CHANGELOG.md](CHANGELOG.md) — historia wersji.
- [CONTRIBUTING.md](CONTRIBUTING.md) — zasady pracy i kompilacji.
- [VALIDATION.md](VALIDATION.md) — zakres testów i scenariusze do sprawdzenia na serwerze.
- [AUDIT.md](AUDIT.md) — przegląd wersji 1.1.22 oraz uzupełnienie po próbach użytkownika w 1.1.23.

Przy rozpoczynaniu nowej sesji deweloperskiej zacznij od `PROJECT_CONTEXT.md`.
