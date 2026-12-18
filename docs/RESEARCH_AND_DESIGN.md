# LedgerLog v1.0.0 — Research, Financial Mathematics & Architecture

## 1. Design Philosophy & Suite Placement
**LedgerLog** is the 8th application in the **Log Suite** (`com.ledgerlog.finance`), complementing **LogHub**, **VoltLog**, **WiCellLog**, **VektorLog**, **FlightLog**, **VitalLog**, and **MacroLog**. It addresses a core gap in mobile personal finance: modern budget apps either monetize sensitive bank histories in the cloud or depend on brittle paid open-banking links. LedgerLog adopts a strict **Zero-Cloud, Zero-Internet (`0 INTERNET`)** local-first architecture styled in **OLED Pure Black (`#000000`)** with signature **Vault Rose (`#F43F5E`)**.

## 2. Exact Integer Minor-Unit Double-Entry Engine (`LedgerEngine`)
IEEE-754 binary floating-point types (`Float`, `Double`) cannot represent decimal fractions such as `0.10` or `19.99` exactly, causing cumulative penny drift across thousands of transactions. LedgerLog stores every monetary value across Room SQLite and domain structures as exact **`Long` minor units (cents)**:
- **Parsing**: User and statement decimal strings (`1 234,50`, `1,234.56`, `-€19.99`) are parsed via `BigDecimal.movePointRight(2)` with `RoundingMode.HALF_UP` — never via `toDouble() * 100`.
- **Signed Double-Entry Balances**:
  - `INCOME` adds `+amountMinor` to `accountId`.
  - `EXPENSE` subtracts `-amountMinor` from `accountId`.
  - `TRANSFER` subtracts `-amountMinor` from `accountId` and adds `+(transferToAmountMinor ?: amountMinor)` to `transferAccountId`.
  - Debt accounts (`LOAN`, `CARD`) carry signed negative balances; paying down a loan via a `TRANSFER` from `CHECKING` reduces checking and reduces loan debt simultaneously while leaving Net Worth invariant and excluding the transfer from monthly income/expense cashflow.
- **Exact Integer FX Engine**: Offline FX rates are anchored to `EUR` as exact integer micros (`1_000_000L == 1.000000 EUR`). Cross-currency conversions compute `sign * ((|amount| * fromRate + toRate/2) / toRate)` via `BigInteger`, avoiding both `Long` overflow and binary float drift.

## 3. Baltic & EU Bank Statement Parsers (`BankImportEngine`)
Baltic and European retail banks expose standardized local exports:
1. **ISO 20022 `CAMT.053` XML**: Implemented with a compact, zero-dependency, pure-Kotlin XML tree parser that strips `<!DOCTYPE>`/`<!ENTITY>` declarations (XXE-proof by construction), resolves namespace prefixes (`ns:Ntry`), handles both single-entry and multi-`<TxDtls>` batch entries, and extracts `<Amt Ccy=...>`, `<CdtDbtInd>`, `<BookgDt>`, `<RltdPties>` counterparty name/IBAN, and `<RmtInf>/<Ustrd>`.
2. **SWIFT `MT940`**: Stateful tag-block parser supporting multi-line `:86:` continuations, German/EU `?20..?33` subfields, `/NAME/` `/REMI/` `/IBAN/` SEPA tags, and `D`/`C`/`RD`/`RC` debit/credit/reversal indicators.
3. **OFX / QFX**: Dual SGML 1.x (unclosed tags) and XML 2.x `<STMTTRN>` extractor.
4. **Smart Baltic/EU CSV**: Auto-detects `;`, `,`, or `\t` delimiters outside RFC-4180 quotes, recognizes multilingual EN + LV headers (Swedbank `D/K`, SEB, Luminor, Citadele, Revolut, Wise), parses European decimal commas, and ignores opening/closing balance summary rows.
5. **SHA-256 Deduplication**: Every imported row receives a deterministic SHA-256 hex digest of `dateIso|type|amountMinor|currency|normalizedCounterparty|normalizedReference`, enforced at the database layer via `@Index(value = ["dedupHash"], unique = true)` + `INSERT OR IGNORE`.
6. **EPC SEPA QR (`EPC069-12`)**: Decodes `BCD\n001|002\n...\nSCT` payment payloads and validates IBAN check digits via ISO 13616 MOD-97 `BigInteger` arithmetic.

## 4. Opt-In On-Device Bank Push Draft Parser (`NotificationDraftParser`)
When explicitly enabled by the user in Android Notification Access and inside LedgerLog, `BankNotificationListenerService` filters strictly against an explicit allowlist of Baltic/EU banking and wallet packages. `NotificationDraftParser` executes a 6-stage pipeline:
1. Package allowlist check.
2. Immediate rejection of OTP / 3D Secure / Smart-ID / login verification alerts and declined/failed payments.
3. Stripping of trailing balance clauses (`Pieejamais atlikums: ...`, `Available balance: ...`) so the parser extracts the transaction amount rather than the post-transaction account balance.
4. Rejection of balance-only alerts lacking transaction verbs or explicit signs.
5. Exact minor-unit amount + currency + direction (`INCOME` vs `EXPENSE`) + merchant extraction across EN/LV Swedbank, SEB, Luminor, Citadele, Revolut, Wise, and Google Wallet formats.
6. Deterministic `dedupKey` preventing duplicate drafts when Android updates an active notification.

## 5. Subscription Bloodhound (`SubscriptionBloodhoundEngine`)
Groups expenses by normalized merchant key (stripping terminal IDs, store numbers, and billing tokens), deduplicates same-day charges, and inspects inter-charge day deltas:
- **Monthly**: median `26–35d` (≥60% within `24–38d`).
- **Quarterly**: median `85–96d`.
- **Annual**: median `355–375d`.
To prevent false positives on irregular grocery/fuel spending while still catching sudden subscription price hikes, stability is evaluated on prior baseline charges (`spread <= 35%`), while comparing the latest charge against the prior average to flag **Price Creep (`>= +10%`)**.

## 6. Capital Gains Tax & Seeded 10,000-Run Monte Carlo FIRE Lab (`TaxAndFireEngine`)
- **FIFO / LIFO Lot Matching**: Maintains chronological per-ticker lot queues with exact `BigInteger` half-up proportional cost basis on partial sells, incorporating buy fees into cost basis and deducting sell fees from proceeds.
- **Latvian *Ieguldījumu konts* (PIT Law §11.⁹)**: Tracks cumulative cash contributions vs cumulative withdrawals. Internal trades and reinvested dividends inside the registered investment account defer tax (`0` immediate tax) until cumulative withdrawals exceed cumulative contributions; excess withdrawals are taxed at the user-configurable rate (default `25.5%`).
- **Monte Carlo FIRE Simulator**: Uses a deterministic **SplitMix64** PRNG paired with **Box-Muller** Gaussian sampling to run 10,000 log-normal real-return Geometric Brownian Motion trajectories (`drift = ln(1 + r_real) - 0.5 σ²`), transitioning each trajectory from accumulation to retirement drawdown upon reaching the FI Number (`Annual Spend / SWR`), and reporting Success Probability `%`, P10/P25/P50/P75/P90 percentile bands, Coast-FIRE number, and Median Years to FI.

## 7. Room v1 Schema & Cryptographic Vault (`LedgerVaultCrypto`)
Room 2.7.1 exports `app/schemas/com.ledgerlog.finance.data.local.LedgerLogDatabase/1.json` across 7 normalized tables (`accounts`, `categories`, `transactions`, `fx_rates`, `pending_drafts`, `investment_events`, `recurring_bills`) with SQLite foreign-key enforcement (`CASCADE` / `SET NULL`) verified in unit tests via `sqlite-jdbc`.
Encrypted `.ledgervault.json` exports use `PBKDF2WithHmacSHA256` (120,000 iterations, 16-byte `SecureRandom` salt, 256-bit key) + `AES/GCM/NoPadding` (12-byte IV, 128-bit tag, header-bound AAD) over GZIP-compressed lossless JSON (with a 64 MB decompression guard and explicit `keyBytes.fill(0)` cleanup).
