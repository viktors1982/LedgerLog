# LedgerLog Privacy Policy & Zero-Internet Guarantee

**Effective Date:** 2026  
**Package ID:** `com.ledgerlog.finance`

## 1. Triple-Layer Zero-Internet Guarantee (`0 INTERNET`)
LedgerLog **never requests `android.permission.INTERNET` or `android.permission.ACCESS_NETWORK_STATE`**. Zero-internet isolation is enforced across three independent layers:
1. **Manifest Merge Strip:** Both `INTERNET` and `ACCESS_NETWORK_STATE` carry `tools:node="remove"` in `app/src/main/AndroidManifest.xml`, preventing any transitive library from introducing network permissions.
2. **Runtime Self-Audit:** On cold start and inside the Privacy & Security Audit dashboard, `LedgerLogApp` inspects the installed APK's `PackageInfo.requestedPermissions` via Android `PackageManager`.
3. **CI Build Gate:** `.github/workflows/android-ci.yml` inspects every merged `AndroidManifest.xml` (Debug & Release) and fails the build if any network permission appears.

LedgerLog cannot connect to any bank API, open-banking aggregator, analytics SDK, crash collector, or cloud server.

## 2. Local On-Device Storage
All accounts, categories, transactions, FX rates, pending notification drafts, investment lots/contributions, and recurring bills are stored exclusively inside an app-private Room SQLite database (`allowBackup="false"`, excluded from Android cloud backup and device-to-device transfer via `backup_rules.xml` and `data_extraction_rules.xml`).

## 3. Strictly Opt-In On-Device Bank Push Notification Listener
`BankNotificationListenerService` is **disabled by default** and never receives notifications unless you explicitly grant Notification Access in Android Settings AND enable in-app draft capture inside LedgerLog.
- When enabled, the listener strictly filters notifications by an explicit allowlist of banking/wallet package IDs (Swedbank, SEB, Luminor, Citadele, Revolut, Wise, Google Wallet, N26, PayPal) and ignores all other apps (messages, email, social apps) without storing their content.
- OTP codes, Smart-ID / 3D Secure authorization alerts, balance-only notifications, and declined transactions are discarded immediately in RAM.
- Parsed drafts remain exclusively on-device in Room until you approve or dismiss them.

## 4. Privacy Mask Mode, Biometric/PIN Vault Lock & `FLAG_SECURE`
- **Privacy Mask Mode** obscures monetary figures (`••••`) across UI screens, charts, Markdown reports, the Jetpack Glance widget, and exported `1080×1350` PNG Story Cards.
- **Biometric + PIN Vault Lock** uses `androidx.biometric.BiometricPrompt` (handled solely by Android OS TEE/Keystore) with a salted PBKDF2-HMAC-SHA256 PIN fallback (100k iterations, constant-time compare, exponential cooldown) and optional `FLAG_SECURE` screenshot/recents blocking.

## 5. User-Controlled Encrypted Exports & Local File Imports
Data enters or leaves LedgerLog only through explicit user actions via Android SAF file pickers or the Android share sheet:
- Local bank statements (`CAMT.053` XML, `MT940`, `OFX/QFX`, `CSV`) are parsed strictly in RAM on-device with XXE disabled by design.
- Encrypted backups (`.ledgervault.json`) use AES-256-GCM + PBKDF2-HMAC-SHA256 (120k iterations, header-bound AAD, GZIP compression).
- LedgerLog provides educational tax and FIRE modeling only and does not provide certified tax, investment, or legal advice.
