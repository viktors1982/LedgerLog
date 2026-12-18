# LedgerLog — Local-First Exact-Integer Personal Finance, Baltic Bank Importer, Tax & FIRE Vault

**Zero subscriptions · Zero cloud · 0 `INTERNET` permission · Exact Integer Minor-Unit Double-Entry Engine · Vault Rose `#F43F5E` OLED Pure Black · ISO 20022 `CAMT.053` / `MT940` / `OFX` / Baltic CSV + SHA-256 Dedup + EPC SEPA QR · Opt-In On-Device EN/LV Bank Push Drafts · Subscription Bloodhound & Price Creep · FIFO/LIFO + Latvian *Ieguldījumu konts* Tax Estimator · Seeded 10,000-Run Monte Carlo FIRE Lab · Privacy Mask Mode · LogHub Auto-Updater**

[English](#english) · [Latviešu](#latviešu) · [Research & Architecture](docs/RESEARCH_AND_DESIGN.md) · [Privacy Policy](PRIVACY.md)

> Native Android application built with **Kotlin 2.0**, **Jetpack Compose (Material 3 + OLED Pure Black `#000000` + Vault Rose `#F43F5E`)**, **Room SQLite 2.7.1 (WAL mode + schema export)**, **AndroidX Biometric (`1.1.0`)**, **Jetpack Glance (`1.1.1`)**, **DataStore (`1.1.1`)**, and **WorkManager (`2.10.0`)**. Targeting **Android 16 (`compileSdk / targetSdk 36`)** down to **Android 8.0 (API 26)**, with live **English (`en`) + Latvian (`lv`)** localization.

---

## English

### Why LedgerLog?
Most personal finance apps require handing over live bank credentials to third-party open-banking aggregators, store transaction histories in cloud servers, or charge €70–€120/year while using imprecise floating-point math. **LedgerLog** is the **8th app in the Log Suite** — delivering an exact integer minor-unit double-entry ledger, native Baltic/EU statement parsers, opt-in on-device bank push draft parsing, recurring bill price-creep detection, Latvian *Ieguldījumu konts* tax modeling, and a 10,000-run Monte Carlo FIRE simulator with **strict triple-layer zero-internet enforcement** (`tools:node="remove"`, runtime `PackageManager` self-audit, and CI merged-manifest verification).

### Key Capabilities

#### Exact Integer Double-Entry Finance Engine (`LedgerEngine`)
1. **Exact `Long` Minor-Unit Accounting** — every account balance, transaction, transfer, budget envelope, and FX conversion uses exact integer minor units (cents) and `BigInteger`/`BigDecimal` — zero binary floating-point rounding drift.
2. **7 Account Types & Signed Double-Entry Transfers** — `CHECKING`, `SAVINGS`, `CASH`, `CARD`, `INVESTMENT`, `LOAN`, `ASSET`, with cross-currency transfers and automatic Assets vs Liabilities Net Worth reconstruction (transfers never distort monthly income/expense cashflow).
3. **Offline Multi-Currency FX Engine** — defaults to `EUR` with local user-editable exact-micros rates for `USD`, `GBP`, `PLN`, `SEK`, and `CHF`.
4. **Category Envelope Budgets with Pace & Overspend Alerts** — tracks monthly spend, projected month-end spend, and `On Track` / `Fast Pace` / `Overspent` alerts.
5. **Custom OLED Compose Canvas Charts** — 6-Month Net Worth Line & Area chart, Monthly Income vs Expenses grouped bar chart, Category Spend breakdown bars, and 30-Year Monte Carlo FIRE Fan Chart.

#### Baltic/EU Bank Statement Importer & EPC SEPA QR (`BankImportEngine`)
6. **ISO 20022 `CAMT.053` XML Parser** — pure-Kotlin XXE-proof streaming XML parser handling `<Ntry>`, `<Amt Ccy=...>`, `<CdtDbtInd>`, `<BookgDt>`, `<RltdPties>` counterparty/IBAN, `<RmtInf>/<Ustrd>`, and multi-`<TxDtls>` batches from Swedbank, SEB, Luminor, Citadele & EU banks.
7. **SWIFT `MT940` (`:61:` / `:86:`) & `OFX`/`QFX` (`<STMTTRN>`) Parsers** — handles multi-line `:86:` subfields (`?20..?33`, `/NAME/`, `/REMI/`) and both SGML 1.x and XML 2.x OFX statements.
8. **Smart Baltic/EU CSV Importer** — auto-detects `;` vs `,` vs `\t`, parses RFC-4180 quotes, European decimal commas (`1 234,50`), `dd.MM.yyyy` / `yyyy-MM-dd` dates, `D/K` debit/credit columns (Swedbank/SEB/Revolut/Wise), and skips opening/closing balance summary rows.
9. **Deterministic SHA-256 Deduplication** — every imported transaction receives a canonical SHA-256 digest stored under a SQLite `UNIQUE` index so overlapping bank statement re-imports never create duplicate rows.
10. **EPC SEPA QR (`BCD\n002\n...`) Decoder + ISO 13616 MOD-97 IBAN Validator** — decodes European payment QR text to pre-fill an expense or bill in 1 tap.

#### Opt-In On-Device Bank Push Drafts & Subscription Bloodhound
11. **Opt-In Local Bank Notification Draft Parser (`BankNotificationListenerService` + `NotificationDraftParser`)** — off by default until explicitly enabled in Android Notification Access + in-app switch; watches strictly allowlisted banking/wallet packages (Swedbank, SEB, Luminor, Citadele, Revolut, Wise, Google Wallet), parses EN + LV pushes into a Room `PendingDraftEntity` queue for 1-tap Approve/Categorize/Dismiss, and rejects OTP codes, Smart-ID prompts, declined payments, and balance-only alerts.
12. **Subscription Bloodhound (`SubscriptionBloodhoundEngine`)** — detects Monthly (`26–35d`), Quarterly (`85–96d`), and Annual (`355–375d`) recurring merchants, computes exact integer **Annualized Subscription Burn**, flags **Price Creep (`>= +10%`)**, and projects upcoming 30-day obligations.

#### Tax Estimator & 10,000-Run Monte Carlo FIRE Lab (`TaxAndFireEngine`)
13. **Capital Gains Tax Estimator (`FIFO` / `LIFO` / Latvian *Ieguldījumu konts*)** — exact proportional `BigInteger` lot matching plus Latvia's cumulative-contribution vs cumulative-withdrawal Investment Account deferral model (configurable rate, default `25.5%`, explicit non-tax-advice disclaimer) with Tax Deferral Savings vs FIFO.
14. **Seeded 10,000-Run Monte Carlo FIRE Simulator** — deterministic SplitMix64 + Box-Muller Gaussian real-return GBM trajectories outputting **Success Probability `%`**, **P10 / P25 / P50 / P75 / P90** bands, **FI Number**, **Coast-FIRE Number**, and **Median Years to FI**.

#### Privacy Vault, Mask Mode, Widget, Story Card & Demo
15. **Privacy Mask Mode ("Blur/Hide Amounts")** — 1-tap toggle hides monetary figures across screens, charts, Markdown exports, `LedgerLogGlanceWidget`, and the `1080×1350` OLED Wealth & FIRE Story Card PNG.
16. **Hardware Biometric (`BiometricPrompt`) + Salted PBKDF2-SHA256 PIN Vault Lock & `FLAG_SECURE`** — constant-time PIN check, exponential brute-force cooldown after 5 attempts, and configurable background auto-lock timeout.
17. **AES-256-GCM + PBKDF2-SHA256 `.ledgervault.json` Encrypted Backup/Restore** — 120k KDF iterations, header-bound AAD, GZIP compression with 64 MB zip-bomb limit, plus formula-safe CSV & Markdown reports.
18. **1-Tap 6-Month Baltic Household Demo Dataset + LogHub Auto-Updater** — populate 6 months of realistic Swedbank/SEB/ETF/Revolut/Loan data (including Spotify `+25%` price creep & 3 EN/LV bank drafts) and clean-clear in 1 tap.

### Building & Testing
```bash
./gradlew testDebugUnitTest lintDebug assembleDebug assembleRelease
```

---

## Latviešu

**LedgerLog** ir 8. lietotne **Log Suite** ekosistēmā — 100% lokāla, bez-abonementu, bez-mākoņa personīgo finanšu, Baltijas banku izrakstu, nodokļu un FIRE analītikas lietotne ar **0 `INTERNET` atļauju** un **Vault Rose `#F43F5E` OLED** dizainu:

- **Precīzs veselo centu divkāršā ieraksta dzinējs** — visas summas tiek glabātas kā precīzi `Long` centi (nekādu peldošā komata kļūdu), ar 7 kontu veidiem, vairāku valūtu bezsaistes FX kursiem (`EUR`, `USD`, `GBP`, `PLN`, `SEK`, `CHF`), tīrās vērtības vēsturi un kategoriju aplokšņu budžetiem ar tempa un pārtēriņa brīdinājumiem.
- **Baltijas/ES banku izrakstu un EPC SEPA QR imports** — ISO 20022 `CAMT.053` XML (Swedbank, SEB, Luminor, Citadele), `MT940`, `OFX/QFX` un viedais Baltijas/ES CSV ar deterministisku SHA-256 dublikātu aizsardzību un `BCD\n002` SEPA QR dekoderi ar IBAN MOD-97 pārbaudi.
- **Brīvprātīgs bankas paziņojumu melnrakstu parseris ierīcē** — atpazīst Swedbank, SEB, Luminor, Citadele, Revolut, Wise un Google Wallet paziņojumus (LV + EN), droši ignorē OTP/Smart-ID kodus un atlikuma ziņas, un ļauj apstiprināt darījumu ar 1 pieskārienu.
- **Abonementu detektors (Subscription Bloodhound)** — automātiski atrod mēneša, ceturkšņa un gada maksājumus, aprēķina gada slodzi, brīdina par cenas lēcieniem (`>= +10%`) un prognozē tuvāko 30 dienu rēķinus.
- **Kapitāla pieauguma nodoklis un 10 000 ciklu Monte Karlo FIRE** — atbalsta gan **FIFO / LIFO**, gan **Latvijas Ieguldījumu konta** modeli (nodoklis tikai tad, kad izmaksas pārsniedz iemaksas; noklusējuma likme `25,5%`), kā arī deterministisku 30 gadu FIRE P10/P50/P90 grafiku.
- **Privātuma maskas režīms, Biometrija + PIN un šifrēts seifs** — paslēpj summas ar 1 klikšķi, aizsargā ar `BiometricPrompt` + PBKDF2 PIN + `FLAG_SECURE`, eksportē AES-256-GCM `.ledgervault.json`, `1080×1350` OLED karti, **Glance** logrīku un atjauninās caur **LogHub**.
