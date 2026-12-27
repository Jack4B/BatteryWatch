# Strażnik Baterii (BatteryWatch)

🇬🇧 [English](README.md) · 🇵🇱 Polski

[![CI](../../actions/workflows/ci.yml/badge.svg)](../../actions/workflows/ci.yml)
![Android 12+](https://img.shields.io/badge/Android-12%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white)
[![Licencja: MIT](https://img.shields.io/badge/licencja-MIT-blue)](LICENSE)

Aplikacja na Androida, która pokazuje, **co naprawdę zużywa baterię**, i pomaga ją oszczędzać.
Odczytuje te same dane, z których korzysta system (`dumpsys batterystats`, `dumpsys cpuinfo`),
zamienia je w czytelną diagnozę i proponuje konkretne poprawki. Każdą z nich można cofnąć.

> Aplikacja **nie ma uprawnienia do internetu**. Jedyne połączenie z siecią to [aktualizacja](#aktualizacje), którą wykonuje Shizuku i którą można wyłączyć. Wszystkie pomiary i historia zostają na telefonie.

Interfejs jest dostępny po **polsku** i **angielsku** i dopasowuje się do języka systemu. Na Androidzie 13+
język można też wybrać osobno dla aplikacji: Ustawienia → Aplikacje → Strażnik Baterii → Język.

## Zrzuty ekranu

<table>
<tr><th align="center">Przegląd</th><th align="center">Podejrzani</th><th align="center">Karta aplikacji</th><th align="center">Zarządzaj</th><th align="center">Konfiguracja</th></tr>
<tr><td><img src="docs/screenshots/overview-pl.png" width="160" alt="Przegląd"></td><td><img src="docs/screenshots/suspects-pl.png" width="160" alt="Podejrzani"></td><td><img src="docs/screenshots/app-pl.png" width="160" alt="Karta aplikacji"></td><td><img src="docs/screenshots/manage-pl.png" width="160" alt="Zarządzaj"></td><td><img src="docs/screenshots/setup-pl.png" width="160" alt="Konfiguracja"></td></tr>
</table>

## Funkcje

| Zakładka | Co pokazuje |
|---|---|
| **Przegląd** | „Kondycja baterii teraz”: poziom, prąd (mA), moc (W), temperatura, stan Doze i Shizuku. Niżej trzej najwięksi **podejrzani** (dotknij, aby otworzyć kartę aplikacji), wykres prądu, procesy najbardziej obciążające procesor (bieżąca lista wymaga Shizuku; bez niego aplikacje według zużycia od ostatniego ładowania) i opcjonalna **pływająca nakładka** z mA, W i °C nad innymi aplikacjami. Dane odświeżają się tylko przy otwartym ekranie. |
| **Diagnoza** | Trzy strony. **Podejrzani**: aplikacje ocenione od 0 do 100 według tego, jak bardzo przeszkadzają telefonowi oszczędzać baterię, z powodami opisanymi zwykłym językiem. **Plan naprawy**: ponumerowane kroki z szacowanym zyskiem w %/h, gotowe akcje i porównanie z poprzednim cyklem ładowania. **Dane**: aplikacje, wakelocki, wybudzenia, sieć i usługi pierwszoplanowe, z eksportem do CSV. |
| **Zarządzaj** | Wszystkie zmiany wprowadzone w aplikacji, pogrupowane według aplikacji, z cofaniem jednej albo wszystkich. Do tego automatyczna jasność, czas wygaszania ekranu, skanowanie Wi-Fi i Bluetooth w tle oraz lista aplikacji, których nie ruszamy. |
| **Ładowanie** | Monitor, który działa wyłącznie przy podłączonym zasilaniu i uruchamia się sam po podłączeniu ładowarki. Co 10 s zapisuje poziom, prąd, napięcie, moc, temperaturę i stan ekranu. Dla każdej sesji liczy tempo w %/h, czas do 80% i 100%, dodane mAh i szacowaną pojemność baterii, moc szczytową i średnią oraz czas powyżej 40 °C. Wykrywa dławienie temperaturowe i przerwy w ładowaniu. Rysuje wykresy, przechowuje historię z 30 dni i wysyła alerty o osiągnięciu progu (80/85/90/100%) oraz o przegrzaniu. |
| **Historia** | Próbka co 15 minut (WorkManager, bez stałej usługi w tle), przechowywana przez 30 dni. Osobne tempo rozładowania dla ekranu zgaszonego i włączonego, wykresy poziomu i temperatury z osią czasu oraz podsumowanie dzienne: zużycie baterii, czas włączonego ekranu, ładowania i maksymalna temperatura. |

### Jak liczona jest ocena podejrzanych

Ocena to suma sześciu składowych. Te same dane zawsze dają ten sam wynik. Niedostępne źródło liczy się jako zero i jest
pokazane jako „brak danych”, więc bez Shizuku ocena może być zaniżona, ale nigdy zawyżona.

| Składowa | Punkty | Komplet punktów przy |
|---|---|---|
| Zużycie przy zgaszonym ekranie | 35 | 0,5% baterii na godzinę |
| Wakelocki | 20 | 10% czasu zgaszonego ekranu |
| Alarmy budzące telefon | 15 | 12 na godzinę |
| Zadania w tle | 10 | 20 na godzinę; powtarzające się przekroczenia czasu, błędy albo awarie dają co najmniej 6 |
| Procesor teraz | 10 | 15% |
| Wyjątek z optymalizacji baterii | 10 | tylko gdy pozostałe składowe dają razem co najmniej 15 |

Od 60 punktów ryzyko jest wysokie, od 30 średnie. Aplikacji poniżej 10 punktów nie ma na liście.

### Ograniczanie aplikacji

Karta aplikacji ma dwa profile i osobne przełączniki. Z tych samych profili korzysta ograniczanie kilku aplikacji naraz na stronie Podejrzani.

| Profil | Co robi |
|---|---|
| **Bezpieczne ograniczenie w tle** | wyłącza `RUN_ANY_IN_BACKGROUND`, ustawia kubełek *rare* |
| **Mocne ograniczenie + Force stop** | dodatkowo usuwa wyjątek z Doze, wyłącza `RUN_IN_BACKGROUND`, ustawia kubełek *restricted* i zatrzymuje aplikację |

- Przed zmianą aplikacja odczytuje obecny stan. Gdy się to nie uda, niczego nie zmienia, bo nie byłoby jak tego cofnąć.
- Każdy krok ma własny wpis w historii zmian, a wynik sprawdza ponowny odczyt stanu.
- Nigdy nie są ograniczane: ekran główny, klawiatury, domyślne aplikacje telefonu i SMS, usługi dostępności, aplikacje zegarków,
  opasek i Android Auto, aplikacja z najbliższym budzikiem, Shizuku ani kluczowe usługi systemu i producenta.

## Wymagania

- Android 12 (API 31) lub nowszy. Aplikacja była rozwijana i testowana na **OnePlus CPH2609 z Androidem 16**. Na innych telefonach część danych może być niedostępna albo mieć inny format.
- Komputer z [ADB](https://developer.android.com/tools/adb) i włączonym debugowaniem USB lub bezprzewodowym w telefonie.
- Do zbudowania aplikacji: JDK 17+ (np. JDK dołączony do Android Studio) i Android SDK.
- Opcjonalnie [Shizuku](https://shizuku.rikka.app/) do akcji wymagających uprawnień powłoki.

## Instalacja

### Ze źródeł

```bash
# JDK z Android Studio (macOS); na innych systemach ustaw własną ścieżkę
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"

./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
./setup_permissions.sh
```

Zamiast budować samemu, możesz pobrać podpisany plik APK z zakładki [**Releases**](../../releases/latest). Po instalacji i tak trzeba uruchomić `setup_permissions.sh`.

> Pobierz plik **`.apk`** z sekcji *Assets*, a nie „Source code (zip)” – archiwum z kodem nie da się zainstalować.
> Komunikat **„Błąd podczas analizowania pakietu”** zwykle oznacza Androida starszego niż 12 albo niepełne pobranie pliku.
> Ostrzeżenie **Play Protect** pojawia się przy każdej aplikacji spoza Sklepu Play; to nie jest wykryte zagrożenie.

Od wersji 1.4.1 pliki APK w Releases budowane są automatycznie przez GitHub Actions z oznaczonego tagu, a do każdego dołączona jest suma SHA-256
i [poświadczenie pochodzenia](../../attestations). Możesz sprawdzić, że plik powstał z kodu w tym repozytorium:

```bash
gh attestation verify BatteryWatch-*.apk --repo Jack4B/BatteryWatch
```

### Uprawnienia

Dane o baterii są w Androidzie chronione uprawnieniami systemowymi, których zwykła aplikacja nie może dostać.
Skrypt [`setup_permissions.sh`](setup_permissions.sh) nadaje je jednorazowo przez ADB:

| Uprawnienie | Po co |
|---|---|
| `DUMP`, `BATTERY_STATS`, `PACKAGE_USAGE_STATS` | odczyt `dumpsys batterystats` i `cpuinfo` |
| `WRITE_SECURE_SETTINGS`, `WRITE_SETTINGS` | akcje: jasność, wygaszanie, skanowanie Wi-Fi/BT |
| `POST_NOTIFICATIONS` | powiadomienia monitora ładowania |
| `INTERACT_ACROSS_USERS` | nazwy aplikacji z Private Space lub profilu służbowego (opcjonalnie; bez niego widać numery UID) |
| `SYSTEM_ALERT_WINDOW` | pływająca nakładka (opcjonalnie; aplikacja może też o nie poprosić) |
| wyjątek z optymalizacji baterii | uruchamianie monitora ładowania z tła po podłączeniu ładowarki |

Uprawnienia przetrwają restart telefonu. Trzeba je nadać ponownie tylko po odinstalowaniu aplikacji.

> **OnePlus / OPPO / realme:** przed uruchomieniem skryptu włącz w Opcjach programisty
> **„Wyłącz monitorowanie uprawnień”**. Bez tego system odrzuci polecenia ADB.
> Po nadaniu uprawnień przełącznik można z powrotem wyłączyć.

#### Bez komputera: Shizuku

[Shizuku](https://shizuku.rikka.app/) da się uruchomić na samym telefonie przez **Debugowanie bezprzewodowe**
(Opcje programisty), bez komputera. Ekran **Konfiguracja** (ikona klucza u góry) prowadzi krok po kroku: instalacja Shizuku,
uruchomienie, zgoda, a na końcu **„Nadaj przez Shizuku”**. Aplikacja wykonuje przez Shizuku te same polecenia co `setup_permissions.sh`.
Uprawnienia zostają po wyłączeniu Shizuku i po restarcie. Nawet bez tego, dopóki Shizuku działa, Diagnoza czyta przez
nie `dumpsys batterystats`, więc działa bez uprawnienia `DUMP`. Uwaga o OnePlus / OPPO / realme powyżej dotyczy też tej drogi.

### Shizuku (opcjonalnie)

Gdy [Shizuku](https://shizuku.rikka.app/) działa, aplikacja może też:

- od razu ograniczać i zatrzymywać aplikacje (`appops`, `am set-standby-bucket`, `deviceidle whitelist`, `am force-stop`) i to cofać;
  bez Shizuku otwiera ekran ustawień danej aplikacji, a zmianę wprowadzasz ręcznie,
- odczytać kubełki czuwania i bieżące użycie procesora do oceny podejrzanych oraz pokazać listę **najbardziej obciążających procesów**.
  Android nie pozwala zwykłym aplikacjom odczytać `dumpsys cpuinfo`, nawet z uprawnieniem `DUMP`.

### Aktualizacje

Gdy działa Shizuku, aplikacja dwa razy na dobę sprawdza [wydania](../../releases) tego repozytorium, pobiera nowszą wersję przez
sieć bez limitu danych i instaluje ją w tle. Czeka, gdy używasz aplikacji albo trwa pomiar ładowania. Możesz sprawdzić od razu
albo wyłączyć tę funkcję w **Zarządzaj → Aktualizacje**. Bez Shizuku aplikacja nie łączy się z siecią wcale.

- Sama aplikacja nie ma uprawnienia `INTERNET`. Plik pobiera osobny proces uruchomiony przez Shizuku
  ([`UpdateFetcher.kt`](app/src/main/java/pl/foxsoftware/batterywatch/update/UpdateFetcher.kt)), tylko po HTTPS i tylko z GitHuba.
- Zapytanie nie zawiera danych o Tobie ani o telefonie. GitHub widzi Twój adres IP, jak przy każdym pobieraniu.
- Przed instalacją aplikacja sprawdza sumę SHA-256, nazwę pakietu i wersję. Android odrzuci plik podpisany innym kluczem.

## FAQ

**Czym to się różni od Ustawienia → Bateria albo AccuBattery / Battery Guru?**
Wbudowany ekran i większość aplikacji pokazują procent zużycia na aplikację albo szacują kondycję baterii.
Strażnik Baterii czyta pełny `dumpsys batterystats` i pokazuje *przyczyny*: kto trzyma wakelocki i budzi telefon
przy zgaszonym ekranie, co działa w tle, ile zjada sieć komórkowa, latarka czy GPS. Do większości ustaleń jest gotowa,
odwracalna akcja. Bez reklam, bez paywalla, bez śledzenia.

**Ile baterii zużywa sama aplikacja?**
Bardzo mało: dane na żywo odświeżają się tylko przy otwartym ekranie, historia to jedna próbka co 15 min (WorkManager,
bez stałej usługi), monitor ładowania działa wyłącznie przy podłączonej ładowarce, a opcjonalna nakładka odświeża się tylko przy
włączonym ekranie. Na telefonie autora to ok. 0,5%
całego rozładowania. Możesz też zainstalować, przejrzeć diagnozę, zastosować poprawki i odinstalować.

**Czy to bezpieczne? Uprawnienia przez ADB są mocne.**
Tak, są mocne, dlatego kod jest otwarty, a aplikacja **nie ma uprawnienia `INTERNET`**. Z siecią łączy się tylko kod [aktualizacji](#aktualizacje), który uruchamia Shizuku i który wyłącznie pobiera pliki z GitHuba.
Dane systemowe czyta `dumpsys` (`batterystats`, `power`, `alarm`, `jobscheduler`, `deviceidle`, `activity`, `appops`, `companiondevice`) tylko przy otwartej aplikacji; próbka
historii co 15 min go nie wywołuje. Zmiany (`appops`, `am set-standby-bucket`, `deviceidle whitelist`, `am force-stop`, ustawienia) wykonują się
dopiero po Twoim dotknięciu, a wszystkie poza zatrzymaniem aplikacji da się cofnąć. Z Shizuku polecenia działają jako użytkownik shell, który ma dostęp do sieci,
więc tam gwarancją jest sam kod: stała lista poleceń, bez dowolnych danych wejściowych.
APK z Releases da się zweryfikować (patrz [Instalacja](#ze-źródeł)). Przegląd kodu przez AI to pomoc, a nie dowód –
model można zmanipulować tekstem w samym repozytorium.

**Na moim Samsungu / Pixelu / Xiaomi nic się nie wyświetla.**
Najczęściej brakuje uprawnień – uruchom `setup_permissions.sh` (sekcja [Uprawnienia](#uprawnienia)) albo, bez komputera,
uruchom Shizuku i przejdź ekran Konfiguracja (sekcja [Bez komputera](#bez-komputera-shizuku)). Aplikacja była
testowana głównie na OnePlus; jeśli po nadaniu uprawnień czegoś dalej brakuje, [zgłoś to](../../issues) z modelem i wersją Androida.

**Jak aplikacja wykrywa np. latarkę włączoną w kieszeni?**
`batterystats` liczy czas działania latarki przy zgaszonym ekranie. Gdy przekracza próg, Diagnoza pokazuje ustalenie
„latarka przy zgaszonym ekranie” (wysoka waga powyżej 20 min) z nazwą aplikacji, która ją włączyła, a na OnePlus/OPPO wskazuje skrót do gestów
przy zgaszonym ekranie, które mogą ją włączać.

**Pojemność baterii w mAh to dokładny pomiar?**
Nie – to szacunek z licznika ładunku, a nie model chemii ogniwa. Diagnoza nie potrzebuje dokładnych mAh: wakelocki,
wybudzenia i czasy pracy to liczniki zdarzeń. Pomysły na lepsze szacowanie pojemności – mile widziane w issue lub PR.

**Czy będzie w Sklepie Play / F-Droid / na iOS?**
F-Droid jest w toku. Sklep Play: aplikacja opiera się na uprawnieniach nadawanych przez ADB, których sklep nie nada,
więc większość funkcji i tak by stamtąd nie działała. iOS nie udostępnia aplikacjom danych tego typu, więc wersji na iPhone'a nie będzie.

## Struktura projektu

```
app/src/main/java/pl/foxsoftware/batterywatch/
├── data/       odczyt urządzenia, bazy historii i sesji ładowania
│   ├── dumps/  parsery dumpsys power, deviceidle, alarm, jobscheduler, activity
│   └── diag/   dziennik diagnostyki, zapis awarii, usuwanie danych osobowych, raport błędu
├── domain/     reguły diagnozy (FindingsEngine), DrainSuspectsEngine, reguły ochrony, zmiany i cofanie
├── state/      stan wspólny dla ekranów: uprawnienia, analiza, akcje, komunikaty
├── update/     aktualizacja w tle przez Shizuku
├── charging/   usługa monitora ładowania i jej automatyczne uruchamianie
├── overlay/    pływająca nakładka
└── ui/         ekrany Jetpack Compose, ViewModel na każdy obszar, motyw
```

## Testy

```bash
./gradlew testDebugUnitTest lint
```

Parser i reguły diagnozy są sprawdzane na prawdziwym, **zanonimizowanym** zrzucie `batterystats`
z OnePlus CPH2609 ([`app/src/test/resources`](app/src/test/resources)). Adresy e-mail i nazwy
aplikacji firm trzecich zostały w nim zastąpione wartościami `example.com` i `com.example.appNN`.

Jeśli chcesz dodać zrzut z własnego telefonu (`adb shell dumpsys batterystats > dump.txt`),
przed publikacją usuń z niego adresy e-mail i listę zainstalowanych aplikacji.

## Bezpieczeństwo

- Aplikacja nie wysyła żadnych danych. Jedyne połączenie z siecią to [aktualizacja](#aktualizacje) przez Shizuku, którą można wyłączyć.
- Każda zmiana zapisuje poprzednią wartość, więc można ją cofnąć z poziomu aplikacji. Mocne ograniczenie, zatrzymanie aplikacji i kroki planu wymagają potwierdzenia.
- Uprawnienia nadawane przez ADB są silne (`WRITE_SECURE_SETTINGS`, `DUMP`). Instaluj tylko APK zbudowane z tego kodu albo z Releases (1.4.1+) zweryfikowane `gh attestation verify`.

## Zgłaszanie błędów

Dotknij ikony robaka u góry aplikacji albo **Zgłoś błąd** przy komunikacie o błędzie. Aplikacja przygotuje raport w układzie
formularza na GitHubie: wersja, model telefonu, uprawnienia, stan Shizuku i ostatnie błędy. Najpierw widzisz całą treść,
a potem ją kopiujesz, udostępniasz jako `.md` lub `.zip` albo zapisujesz w Pobranych. Po nieoczekiwanym zamknięciu
aplikacja sama zaproponuje raport przy następnym uruchomieniu.

Adresy e-mail, nazwy kont, nazwy sieci Wi-Fi, adresy IP i numery seryjne są usuwane przed zapisem do dziennika
(do 200 KB, tylko na telefonie). Pierwsze linie zrzutów systemowych trafiają do raportu tylko wtedy, gdy to włączysz.
Aplikacja nigdy niczego sama nie wysyła.

Gotowy raport wklej w [zgłoszenie](../../issues). Nie wklejaj pełnego zrzutu `batterystats`,
bo zawiera on dane osobowe.

## Licencja

[MIT](LICENSE)
