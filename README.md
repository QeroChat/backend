<h1 align="center">QeroChat · Backend</h1>

<p align="center">
  REST + WebSocket backend pro <a href="https://qero.chat">QeroChat</a>, real-time chatovací aplikaci, která je aktuálně ve veřejné betě.
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Java-25-orange" alt="Java 25">
  <img src="https://img.shields.io/badge/Spring%20Boot-4.2.1-6DB33F" alt="Spring Boot 4.2.1">
  <img src="https://img.shields.io/badge/MariaDB-003545" alt="MariaDB">
  <img src="https://img.shields.io/badge/MinIO-C72E49" alt="MinIO">
  <img src="https://img.shields.io/badge/verze-1.1.3--beta-blue" alt="Verze 1.1.3-beta">
  <a href="LICENSE.md"><img src="https://img.shields.io/badge/licence-PolyForm%20Shield%201.0.0-lightgrey" alt="Licence PolyForm Shield 1.0.0"></a>
</p>

---

## O projektu

QeroChat Backend obstarává všechno, co se v aplikaci děje na pozadí: účty, přátele, konverzace, posílání zpráv v reálném čase, online stav, nahrávání souborů a betu na pozvánky. Většinově je ručně napsaný ve Spring Bootu a v produkci běží na `api.qero.chat`.

## Využití AI?
Při vývoji backendu mi s některými částmi pomohla AI, ale většina kódu je stále můj.

## Funkce

**Účty a zabezpečení**
- Registrace přes pozvánku, přihlášení, obnova hesla, změna e-mailu a hesla, smazání účtu
- Bezstavová autentizace přes JWT, hashování hesel pomocí BCrypt
- Šifrování citlivých dat v databázi pomocí AES-256-GCM
- Ochrana veřejných auth endpointů proti botům přes Cloudflare Turnstile
- Rate limiting podle IP adresy i uživatele (Bucket4j)
- Audit log bezpečnostně důležitých akcí s automatickým mazáním starých záznamů
- Verzované obchodní podmínky s evidencí souhlasu

**Chat**
- Konverzace jeden na jednoho, víc chatů s jedním kontaktem
- Posílání, úprava a mazání zpráv, stránkování historie
- Odpovědi na zprávy s citací původní zprávy (včetně stavu „upraveno“ a „smazáno“)
- Potvrzení o přečtení a indikátor psaní
- Doručování v reálném čase přes WebSocket (STOMP)
- Online stav viditelný jen pro relevantní uživatele

**Sociální funkce**
- Žádosti o přátelství přes sdílitelné friend kódy
- Blokování a odblokování uživatelů
- Přizpůsobitelný profil: přezdívka, status, avatar, banner, odznaky

**Beta program**
- Přihlášení do čekací listiny s ověřením e-mailu
- Automatické rozesílání pozvánek s jednorázovými tokeny, které expirují
- Odznak pro early supportery

**Soubory a e-maily**
- Nahrávání avatarů a bannerů do MinIO (S3 kompatibilní úložiště)
- Automatický úklid nepoužitých souborů
- HTML e-maily (ověření, obnova hesla, pozvánka do bety)

## Technologie

| Oblast | Technologie |
|---|---|
| Jazyk | Java 25 |
| Framework | Spring Boot 4.2.1 (Web MVC, Security, Data JPA, Validation, WebSocket, Mail) |
| Databáze | MariaDB |
| Úložiště souborů | MinIO |
| Autentizace | JWT (`com.auth0:java-jwt`) |
| Rate limiting | Bucket4j |
| Ochrana proti botům | Cloudflare Turnstile |
| Build | Gradle |

## Architektura

```
client (app.qero.chat) ─┐
                        ├─► nginx ─► Spring Boot (127.0.0.1:8080) ─┬─► MariaDB
landing (qero.chat) ────┘                                          ├─► MinIO
                                                                   └─► SMTP
```

```
src/main/java/cz/rob24dev/chatapp/server
├── config         zabezpečení, CORS, WebSocket, šifrování
├── controllers    REST endpointy (/v1/...)
├── services       business logika, plánované úlohy
├── repositories   Spring Data JPA repozitáře
├── models         JPA entity
├── dto            request / response objekty
├── websocket      real-time události, online stav, psaní
├── exceptions     výjimky a globální handler
└── utils
```

## API

Všechny endpointy jsou verzované pod `/v1`. Přihlášené požadavky posílají `Authorization: Bearer <token>`.

| Prefix | Účel |
|---|---|
| `/v1/auth` | přihlášení, obnova hesla, přijetí pozvánky |
| `/v1/users` | profil, nastavení, změna e-mailu a hesla, friend kód |
| `/v1/friends` | žádosti o přátelství, blokování |
| `/v1/chats`, `/v1/conversations` | konverzace a zprávy |
| `/v1/upload` | nahrávání avataru a banneru |
| `/v1/beta` | přihlášení do bety |
| `/qero-websocket` | STOMP endpoint (`/app` → server, `/topic` a `/queue` → klient) |

Chyby se vrací jako JSON ve tvaru `{ "message": "..." }`.

## Spuštění

### Požadavky

- JDK 25
- MariaDB
- MinIO s bucketem `qero-uploads`
- SMTP účet
- Cloudflare Turnstile klíče (pro lokální vývoj stačí testovací)

### Konfigurace

Konfigurace je v `src/main/resources/application.properties`. Citlivé hodnoty se předávají přes proměnné prostředí:

| Proměnná | Popis |
|---|---|
| `DB_USER`, `DB_PASSWORD` | přihlašovací údaje k MariaDB |
| `JWT_SECRET` | klíč pro podepisování JWT tokenů |
| `QERO_DATA_KEY` | 32bajtový klíč v Base64 pro šifrování dat |
| `MAIL_HOST`, `MAIL_USERNAME`, `MAIL_PASSWORD` | SMTP server |
| `MINIO_ENDPOINT`, `MINIO_ACCESS`, `MINIO_SECRET` | připojení k MinIO |
| `CLIENT_URL` | adresa webové aplikace pro odkazy v e-mailech (např. `https://app.qero.chat`) |
| `ALLOWED_ORIGINS` | povolené originy pro CORS a Turnstile, oddělené čárkou (např. `https://app.qero.chat,https://qero.chat`) |
| `QERO_WELCOME_EMAIL` | účet, který vítá nové uživatele bety |
| `TURNSTILE_SECRET` | tajný klíč Cloudflare Turnstile |

Vygenerování klíče pro šifrování:

```bash
openssl rand -base64 32
```

> **`QERO_DATA_KEY` si dobře uschovej.** Když ho ztratíš, zašifrovaná data už nepůjde přečíst.

### Lokální spuštění

```bash
./gradlew bootRun --args='--spring.profiles.active=dev'
```

Profil `dev` povoluje CORS z `localhost:5173` a `localhost:5174`. Server poslouchá na `127.0.0.1:8080`.

Pro lokální testování Turnstile použij testovací klíč od Cloudflaru `1x0000000000000000000000000000000AA` a do `qero.cors.allowed-origins` v dev profilu přidej `http://example.com` – testovací klíče vždy vrací hostname `example.com`.

### Build

```bash
./gradlew build
java -jar build/libs/*.jar
```

## Související repozitáře

- [QeroChat Client](https://github.com/QeroChat/client): webová aplikace
- [QeroChat Landing Page](https://github.com/QeroChat/landing-page): qero.chat

## Přispívání

Nahlášení chyb, nápady i pull requesty jsou vítané. Za nalezené chyby a přijaté příspěvky tě rád uvedu na webu.

### Práva k příspěvkům

Odesláním pull requestu, nebo jiného příspěvku (kód, dokumentace, grafika, návrhy) do tohoto repozitáře:

- potvrzuješ, že jsi autorem příspěvku, nebo k němu máš všechna potřebná práva a že jeho poskytnutím neporušuješ práva nikoho dalšího;
- udělíš autorovi projektu, **bezplatnou, nevýhradní, trvalou, neodvolatelnou a celosvětovou licenci** k užití příspěvku jakýmkoli způsobem, zejména k jeho rozmnožování, úpravám, spojení s jinými díly, šíření, zveřejnění a poskytování dalších licencí (sublicencí), a to i pod jinou licencí než PolyForm Shield;
- souhlasíš s tím, že za příspěvek ti nevzniká nárok na odměnu a že autor projektu není povinen příspěvek použít.

Pokud s těmito podmínkami nesouhlasíš, pull request prosím neposílej.

## Licence

Projekt je **source-available**, ne open source. Je licencován pod **[PolyForm Shield 1.0.0](https://polyformproject.org/licenses/shield/1.0.0)**.

Zjednodušeně (závazné je pouze plné znění v [LICENSE.md](LICENSE.md)):

- ✅ kód si můžeš prohlížet, stáhnout, spustit, upravovat a posílat pull requesty;
- ✅ kód můžeš použít i k jiným účelům, pokud tím nevytváříš produkt, který QeroChatu konkuruje;
- ❌ kód ani jeho části nesmíš použít k vytvoření nebo provozu konkurenční aplikace, a to ani zdarma;
- ❌ licence se nevztahuje na názvy „Qero“ a „QeroChat“ ani na loga.

---

<p align="center">Vytvořil s ❤️ <a href="https://github.com/Rob24Dev">Rob24Dev</a></p>
