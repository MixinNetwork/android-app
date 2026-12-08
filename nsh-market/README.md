# Mixin Market (`nsh-market`)

Shared Native Shell (NSH) TSX UI embedded into the Mixin Markets tab on Android (`NshView`, host-driven mode).

## Prerequisites (Git-ignored Artifacts)

The NSH binary SDKs and compiled bytecode assets are intentionally git-ignored (`app/libs/nsh/` and `app/src/main/assets/nsh/`):

1. **Android NSH AARs** (`v0.8.1` from `longbridge/nsh` releases):
   - Place `nsh-dev.aar` (debug/staging) and `nsh.aar` (release) under `app/libs/nsh/`.
2. **Compiled TSX bytecode bundle**:
   - Run `./scripts/build-bundles.sh` to generate `app/src/main/assets/nsh/` (`bundle.nshc`, `app.json`, `capabilities.json`).

## Commands

```bash
# Run headless TSX tests
nsh test App.test.tsx

# Build release bytecode bundle into app/src/main/assets/nsh/
./scripts/build-bundles.sh
```

## Live Hot Reload (`nsh dev`)

1. Start the NSH dev server from this directory:

   ```bash
   nsh dev --server-only --port 8790
   ```

2. Forward the port and install Debug APK pointing to the dev server:

   ```bash
   adb reverse tcp:8790 tcp:8790
   ./gradlew :app:installGooglePlayDebug -PnshDevServer=ws://127.0.0.1:8790/ws
   ```

Edits under `nsh-market/` hot-reload in ~20-30ms without rebuilding Gradle.
