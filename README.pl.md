<div align="center">

<img src="docs/images/icon.png" width="96" alt="">

# Strażnik Baterii (BatteryWatch)

**Sprawdź, które aplikacje zjadają baterię, ogranicz je jednym dotknięciem i cofnij to, kiedy chcesz.**

[![Najnowsza wersja](https://img.shields.io/github/v/release/Jack4B/BatteryWatch?label=wersja)](../../releases/latest)
[![CI](../../actions/workflows/ci.yml/badge.svg)](../../actions/workflows/ci.yml)
![Android 12+](https://img.shields.io/badge/Android-12%2B-3DDC84?logo=android&logoColor=white)
[![Licencja: MIT](https://img.shields.io/badge/licencja-MIT-blue)](LICENSE)

🇬🇧 [English](README.md) · 🇵🇱 Polski

### [⬇ Pobierz APK](../../releases/latest)

</div>

Strażnik Baterii czyta te same dane, z których korzysta Android (`dumpsys batterystats` i inne), wskazuje aplikacje, które nie dają
telefonowi zasnąć, i wyjaśnia dlaczego. Bez reklam, bez śledzenia i bez uprawnienia do internetu. Interfejs jest po polsku i angielsku.

## Zrzuty ekranu

<table>
<tr>
<td align="center"><img src="docs/screenshots/overview-pl.png" width="240" alt="Przegląd z kartą baterii i największymi podejrzanymi"><br><b>Przegląd</b></td>
<td align="center"><img src="docs/screenshots/suspects-pl.png" width="240" alt="Lista podejrzanych z ocenami"><br><b>Podejrzani</b></td>
<td align="center"><img src="docs/screenshots/app-pl.png" width="240" alt="Karta aplikacji z powodami oceny"><br><b>Karta aplikacji</b></td>
</tr>
<tr>
<td align="center"><img src="docs/screenshots/manage-pl.png" width="240" alt="Zarządzaj z historią zmian i cofaniem"><br><b>Zmiany i cofanie</b></td>
<td align="center"><img src="docs/screenshots/charging-pl.png" width="240" alt="Podsumowanie sesji ładowania"><br><b>Ładowanie</b></td>
<td align="center"><img src="docs/screenshots/history-pl.png" width="240" alt="Wykresy poziomu baterii i temperatury"><br><b>Historia</b></td>
</tr>
</table>

<sub>Dane przykładowe, nie z prawdziwego telefonu.</sub>

## Czym różni się od oryginału

To osobna wersja [BatteryWatch od FoxSoftware](https://github.com/FoxSoftware-code/BatteryWatch), rozwijana od wersji 1.4.2.
Odczyt statystyk baterii, monitor ładowania, historia i plan naprawy pochodzą z oryginału. Ta wersja dodaje:

| | Oryginał 1.4.2 | Ta wersja |
|---|---|---|
| **Która aplikacja jest winna** | ustalenia i tabele danych | każda aplikacja z oceną **0–100** i powodami opisanymi zwykłym językiem |
| **Źródła danych** | `batterystats`, `cpuinfo` | także wakelocki, alarmy, zadania w tle, usługi, Doze i kubełki czuwania |
| **Ograniczanie aplikacji** | po jednej, jeden poziom | dwa gotowe profile, kilka aplikacji naraz, osobne przełączniki na karcie aplikacji |
| **Cofanie** | po jednej zmianie | także całej aplikacji albo wszystkiego; stan odczytywany przed zmianą i sprawdzany po niej |
| **Chronione aplikacje** | ekran główny, klawiatury, telefon, SMS, dostępność, aplikacje zegarków i auta zgłoszone przez system | także budzik, Shizuku, menedżery baterii producentów oraz znane aplikacje zegarków i auta, których system nie zgłasza |
| **Aktualizacje** | ręczne | w tle z GitHuba, przez Shizuku |
| **Konfiguracja** | baner „Brakuje uprawnień” | ekran prowadzący krok po kroku |
| **Raport dla AI** | brak | dane z gotowym poleceniem do wklejenia w dowolnego asystenta AI |
| **Preset z AI** | brak | wklejasz odpowiedź, zaznaczasz zmiany i stosujesz; najpierw powstaje kopia |
| **Powiadomienia** | alerty podczas ładowania | także zużycie, temperatura, noc i ustawienia zmienione poza aplikacją |
| **Zgłaszanie problemu** | ręcznie | raport przygotowany w aplikacji, bez danych osobowych |
| **Android 12–15** | brak zużycia aplikacji | działa |

Pełna lista jest w [CHANGELOG.md](CHANGELOG.md) (po angielsku).

> [!IMPORTANT]
> Ta wersja ma inny klucz podpisu, więc nie zainstaluje się na oryginale.
> Najpierw odinstaluj oryginał. To usuwa jego historię.

## Co jest w środku

- **Przegląd**: poziom, prąd, moc i temperatura teraz, ostatnia doba i prognoza, na jak długo wystarczy bateria, trzej najwięksi podejrzani, procesy najbardziej obciążające procesor i opcjonalna pływająca nakładka.
- **Diagnoza**: podejrzani z ocenami, plan naprawy z szacowanym zyskiem w %/h i szczegółowe dane z eksportem do CSV.
- **Zarządzaj**: wszystkie zmiany z cofaniem, ustawienia telefonu wpływające na baterię, i aplikacje, których nie ruszamy.
- **Ładowanie**: działa tylko na zasilaniu. Tempo, moc, temperatura, szacowana pojemność baterii oraz alerty przy 80–100% i przy przegrzaniu.
- **Historia**: próbka co 15 minut, przechowywana 30 dni, z osobnym tempem zużycia dla ekranu włączonego i zgaszonego oraz wykresem kolejnych nocy.
- **Powiadomienia**: szybkie zużycie przy zgaszonym ekranie, gorący telefon, bateria, która nie wystarczy do rana, ustawienie zmienione poza aplikacją i podsumowanie nocy. Każde można wyłączyć.

## Instalacja

Potrzebny jest Android 12 lub nowszy.

1. Pobierz plik **`.apk`** z [Releases](../../releases/latest) i zainstaluj go. Play Protect może wyświetlić ostrzeżenie, jak przy aplikacjach spoza Sklepu Play.
2. Zainstaluj [Shizuku](https://shizuku.rikka.app/) i uruchom je przez Debugowanie bezprzewodowe. Komputer nie jest potrzebny.
3. Otwórz Strażnika Baterii. Ekran **Konfiguracja** poprowadzi Cię przez resztę.

> [!TIP]
> **OnePlus, OPPO, realme:** najpierw włącz **„Wyłącz monitorowanie uprawnień”** w Opcjach programisty, inaczej system odrzuci uprawnienia.

Wolisz komputer? Zamiast kroków 2 i 3 uruchom [`setup_permissions.sh`](setup_permissions.sh) przez ADB. Bez Shizuku aplikacja otwiera ekran
ustawień systemu, a ograniczenie wprowadzasz ręcznie. Nie ma też wtedy aktualizacji w tle.

## Pytania

**Czy to bezpieczne?**
Przed każdą zmianą aplikacja zapisuje poprzedni stan, a gdy nie może go odczytać, niczego nie zmienia. Nigdy nie ogranicza ekranu głównego,
klawiatur, telefonu, SMS-ów, usług dostępności, aplikacji zegarków ani kluczowych części systemu.
[Więcej o bezpieczeństwie](docs/SZCZEGOLY.md#bezpieczeństwo).

**Jak się aktualizuje bez uprawnienia do internetu?**
Plik pobiera osobny proces uruchomiony przez Shizuku, tylko z GitHuba. Możesz to wyłączyć w **Ustawienia → Aktualizacje**.
[Jak to działa](docs/SZCZEGOLY.md#aktualizacje).

**Jak zapytać o radę AI?**
Otwórz **Diagnoza → Plan naprawy → Raport dla AI**, a potem skopiuj raport albo udostępnij go asystentowi, np. Claude, ChatGPT lub Gemini.
Aplikacja niczego sama nie wysyła. [Co jest w raporcie](docs/SZCZEGOLY.md#raport-dla-ai).
Na końcu odpowiedzi jest preset: skopiuj ją, dotknij **Wgraj preset**, sprawdź listę i zastosuj. [Jak działają presety](docs/SZCZEGOLY.md#preset-z-ai).

**Co znaczy „Szybkie zużycie”?**
Telefon traci ponad 1,5% na godzinę przy zgaszonym ekranie. To ocena zużycia od ostatniego ładowania, a nie stanu samej baterii.

**Na moim telefonie czegoś brakuje.**
Najpierw zajrzyj do ekranu Konfiguracja. Jeśli to nie pomoże, otwórz **Ustawienia → Pomoc**: aplikacja przygotuje raport, który możesz przeczytać i skopiować.

## Dla programistów

[Jak to działa](docs/SZCZEGOLY.md): ocena, uprawnienia, ograniczenia, bezpieczeństwo, struktura projektu, testy i budowanie ze źródeł.

```bash
./gradlew testDebugUnitTest lint assembleDebug
```

## Autorzy i licencja

Na podstawie [BatteryWatch](https://github.com/FoxSoftware-code/BatteryWatch), którego autorem jest Piotr Foks (FoxSoftware). Licencja [MIT](LICENSE).
