# Code Audit Guide

Audit this repository for logic errors, security flaws, and best-practice violations. Public
Android app wrapping Syncthing: runs `libsyncthingnative.so` as a child process and drives it over
the local REST API and an embedded WebView GUI. Prioritize anything exploitable, abusable,
data-destroying, or leaking sensitive data.

Criteria come from `.ai/BestPractice.md` (§3 classification, §4 profile, §5–§13 checks, §15 report
requirements). This file defines process, scope, skill routing, and output.

## Process

1. Create `outputs/Audit$(openssl rand -hex 4).md` (`mkdir -p outputs`; regenerate the name if it
   exists). Append findings as you go.
2. Baseline: `git rev-parse HEAD`, `git status --short`, `git diff --stat`,
   `git log --oneline -20`. Record revision and dirty state.
3. Orient: `ripwire app/src/main/java --for="<audit focus>"`. Then read in full every file on the
   paths you trace; never judge a symbol from a snippet.
4. Per focus area, load the matching Android skill (see Android skills) if one is installed. Do not
   install skills mid-audit: `android skills add` writes into the project.
5. Trace flows end to end along the §4 pipeline (screen -> ViewModel -> `RestApi`/`ConfigRouter`/
   `ConfigXml` -> `http/` -> `SyncthingRunnable` -> `EventsPoller` -> `EventProcessor` -> UI state).
6. Run the candidate searches below; confirm callers, dispatcher, ownership, and cleanup before
   reporting.
7. Verify from the repo root: `./gradlew assembleDebug`, then `./gradlew testDebugUnitTest`. Say
   so if they cannot run (e.g. no Go/NDK). No unit tests exist, so a green test run is not
   behavioral evidence. Then read the merged manifest
   (`find app/build/intermediates -path '*merged_manifest*' -name AndroidManifest.xml`).

## Scope

- **Skip:** `Audit*`, `audit*`, `outputs/**`, `.ai/**`; `.gitignore`d paths; generated or vendored
  code (`syncthing/src/`, `app/src/main/jniLibs/`, `build/`, `.gradle/`, `.kotlin/`, `*.iml`)
  unless wrapper code misconfigures it; `values-*/strings.xml`. Build outputs are read only as
  evidence (merged manifest, R8 reports).
- **Out of scope (local, user-controlled by design):** zip/archive handling and path traversal,
  unencrypted exports and at-rest encryption, plaintext passwords in local storage, user-invoked
  scripts. Do not report these.
- Never read `local.properties`, `release.keystore`, or `KEYSTORE_*` / `KEY_*` env vars.
- Write only the generated report file.

## Focus areas

- **Exported surface:** `MainActivity` (launcher, leanback, QS tile prefs; `singleTask`, so
  `onNewIntent` is a second entry point), `ShareActivity` (`SEND`/`SEND_MULTIPLE` extras and
  URIs), `AppConfigReceiver` (`CONFIG_APP`), `BootReceiver` action check, the three
  `QuickSettingsTile*` services, `FileProvider` paths. Outgoing: `RestApi#sendBroadcastToApps`
  (`RECEIVE_SYNC_STATUS`). Check the merged manifest, including the
  `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` that `ReceiverManager` relies on below API 33.
- **Local API and TLS:** API-key handling and logging; `ApiRequest#forceLoopbackHost`;
  `SyncthingTrustManager`, `CertificateValidator`, and the user-CA loopback domain config;
  `onReceivedSslError` in both `WebViewActivityScreen` and `RootDestinations`; redirects or host
  rewrites that leak the key or trust exception off loopback; response closing.
- **Native subprocess (`SyncthingRunnable`, `SyncthingService`):** duplicate starts, unbounded or
  non-cancellable waits (`Thread.sleep` exit poll), API 24–25 fallbacks, orphaned core after app
  death, cleanup hitting the wrong process or port, unbounded output buffering, crash loops,
  `MulticastLock` release.
- **Config and data integrity:** `ConfigXml` edits racing the core; identity or API key regenerated
  after recoverable errors; folder/device removal vs. data deletion; import/export completeness.
- **Coroutines and lifecycle:** blocking on main (incl. `Thread.sleep` backoff in
  `SyncthingHttpClients`); scopes outliving owners; swallowed `CancellationException`;
  `SharedPreferenceFlow` listener cleanup and its write-back vs. direct `SharedPreferences` writers;
  `EventsPoller` stopping with its owner; off-main `WebView` mutation.
- **Camera:** `QRScannerActivityScreen` analyzer closes every `ImageProxy` and unbinds on dispose;
  `QRScannerActivityViewModel` executor shutdown; `PhotoShootActivity` capture lifecycle.
- **Background execution:** `specialUse` FGS start from boot/background, `BootReceiver`,
  `SyncTriggerJobService` / `JobUtils` unique-work policy, `RunConditionMonitor` receivers via
  `ReceiverManager`.
- **Platform config:** `network_security_config.xml`, `data_extraction_rules.xml`,
  `allowBackup`, requested permissions vs. actual use; runtime permission flows in
  `RootDestinations` and `onboarding/` (background location as a separate step, permanent denial).
- **UI platform:** only `MainActivity` calls `enableEdgeToEdge()`, so check `ShareActivity` and
  `PhotoShootActivity` insets below and on API 35; IME over text fields (only `ShareActivity`
  declares `adjustResize`); each `BackHandler` (`OnboardingScreen`, `MainActivityScreen`,
  `WebViewActivityScreen`, `DeviceActivityScreen`, `FolderActivityScreen`) enabled only while it
  consumes back; edit drafts surviving recreation.
- **Release build:** every Gson-mapped type is covered by the field-name keeps in
  `app/proguard-rules.pro` (BestPractice §5); debug builds cannot show this failure.
- **Conventions:** `AGENTS.md` rules in reviewed code, as Requirement/Style violation, Low unless
  runtime harm is established.

## Android skills

From [android/skills](https://github.com/android/skills), installed with
`android skills add --all` or the Claude plugin `android-skills@android-skills`. A skill supplies
checks and fix shapes. BestPractice decides what is reportable (§1), severity (§3), and the report
format (this file). Skip any skill step that edits files, installs packages, raises SDK levels, or
uses the network, unless approved.

- `android-intent-security`: exported components, intents, PendingIntents (decision logic,
  checklist). An `IntentSanitizer` rewrite is advice.
- `android-permissions-security`: custom permissions, broadcasts, runtime flows (audit playbook
  table). Photo Picker migration is advice.
- `anr-audit-and-fix`: Path A (`risk_analysis_guide`) to prove or dismiss main-thread blocking.
- `r8-analyzer`: Gson and global-rule checks; `./gradlew :app:analyzeReleaseR8Config` if Python
  and `protobuf` >= 6.33.4 exist. Skip Path B (edits `settings.gradle.kts`) and size-only results.
- `edge-to-edge`: insets, IME, system bars (checklist). Skip its SDK bump and `./gradlew build`.
- `navigation-event`: back handling (manifest flag, handler scoping). `NavigationBackHandler`
  migration is advice.
- `jetpack-compose-performance`: effects, backwards writes, `remember` keys. Skip stability
  annotations and unmeasured performance.
- `adaptive`: Step 6, state across configuration changes. Layout and Navigation 3 rewrites are
  advice.
- `camerax`: QR scanner and photo capture lifecycle, threading, `ImageProxy` cleanup.
  `MlKitAnalyzer` is advice.
- `play-policy-insights`: restricted permissions and data safety. Needs approval: runs Python and
  fetches the Play listing.
- `android-profiler`, `android-cli`: traces and device runs; only with a device and approval.
- `testing-setup`: only when fixes are authorized; JVM tests with fakes, no Hilt, no new
  dependencies.

Not applicable here: `android-jni-security` (no `System.loadLibrary` or `external fun`; the core
is a child process, §8), `agp-9-upgrade` (already AGP 9, built-in Kotlin, KSP),
`leanback-to-compose-tv-migration` (no leanback library), `navigation-3`,
`migrate-xml-views-to-jetpack-compose`, Glance, Wear, XR, Cars, Media3, identity, device AI, Play
Billing, Engage.

## Candidate searches

Results are candidates, not verdicts. `rg` honors `.gitignore`; an empty search says nothing about
packaged output.

```bash
rg -n -g '*.kt' '!!|GlobalScope|runBlocking|Thread\.sleep|Executors|Thread\(' app/src
rg -n -g '*.kt' 'catch\s*\([^)]*:\s*(Exception|Throwable|Error)|runCatching' app/src
rg -n -g '*.kt' 'ProcessBuilder|waitFor|destroy(Forcibly)?\(|EventsPoller|\.execute\(' app/src
rg -n -g '*.kt' 'onReceivedSslError|proceed\(|X509TrustManager|HostnameVerifier|forceLoopbackHost|toLoopback' app/src
rg -n -g '*.kt' 'addJavascriptInterface|javaScriptEnabled|allowFileAccess|allowContentAccess|mixedContentMode|http://' app/src
rg -n -g '*.kt' 'Log\.[dewiv]\(.*(apiKey|api_key|password|token|X-API-Key)' app/src
rg -n -g '*.kt' 'getParcelableExtra|getStringExtra|EXTRA_STREAM|PendingIntent\.get|FLAG_MUTABLE' app/src
rg -n -g '*.kt' 'onNewIntent|setIntent|selector|FLAG_GRANT_|getCallingUid|CallingOrSelf|getCreatorPackage|send(Sticky)?Broadcast' app/src
rg -n -g '*.kt' 'RequestPermission|Permissions?State|shouldShow\w*Rationale|checkSelfPermission|BACKGROUND_LOCATION|APPLICATION_DETAILS_SETTINGS|SecurityException' app/src
rg -n -g '*.kt' 'enableEdgeToEdge|BackHandler|OnBackPressedCallback|onBackPressed|KEYCODE_BACK|imePadding|WindowInsets|contentPadding|decorFitsSystemWindows' app/src
rg -n -g '*.kt' 'LaunchedEffect\((Unit|true)\)|rememberUpdatedState|remember \{\s*mutableStateOf' app/src
rg -n -g '*.kt' 'ImageProxy|bindToLifecycle|unbind(All)?\(|setAnalyzer|clearAnalyzer|shutdown(Now)?\(' app/src
rg -n -g '*.kt' 'Gson|TypeToken' app/src
rg -n 'dont(optimize|shrink|obfuscate)|keep\S* class !|assumenosideeffects' app/proguard-rules.pro
rg -n -g '*.kt' 'registerReceiver|WakeLock|WifiLock|MulticastLock|startForeground|enqueueUnique' app/src
rg -n -g '*.kt' 'SharedPreferences|fromJson|toJson|deleteRecursively|renameTo|\.commit\(\)' app/src
rg -n -g '*.kt' 'callbackFlow|awaitClose|stateIn|shareIn|SharingStarted|flatMapLatest|NonCancellable' app/src
rg -n 'exported|permission|foregroundServiceType|allowBackup|usesCleartextTraffic' app/src/main/AndroidManifest.xml
rg -n 'enableOnBackInvokedCallback|windowSoftInputMode|configChanges|screenOrientation|launchMode' app/src/main/AndroidManifest.xml
```

## Rules

- Terse. No emojis, no executive summary.
- One finding per root cause; list every location.
- Report only what code you read or checks you ran support. No guessed line numbers, no invented
  CVEs, no hypothesis stated as confirmed.
- Smallest correct fix; preserve behavior unless defective.
- Skill report templates (hardening updates, R8 or ANR reports) do not replace this format.
- Order Critical > High > Medium > Low, then impact and likelihood. Omit empty sections.

## Output

Append **Findings**, ordered by risk:

```text
**Title:** specific failure and trigger
**Severity / Type / Confidence:** High / Defect / Strong static evidence
**File/s:** `path/to/File.kt:line` (+ other locations)
**Issue & Impact:** what breaks, and the violated requirement or invariant
**Reachability:** entry point and preconditions
**Fix:** smallest specific correction
```