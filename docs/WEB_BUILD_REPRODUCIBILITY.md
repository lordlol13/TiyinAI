# Canonical Web SPA Build & Reproducibility

GitHub Actions CI (`web-spa` job in `.github/workflows/ci.yml`) runs on Linux (`ubuntu-latest`, `x86_64`) with Node.js 22 and enforces two strict byte-for-byte comparisons:

```bash
diff -r /tmp/committed-ui-dist ui/dist
diff -r ui/dist android/app/src/main/assets/web
```

## Why Windows and Linux Bundles Differ

`ui/web` uses Tailwind CSS v4 (`@tailwindcss/vite`), Vite 8, and platform-native LightningCSS binaries (`lightningcss-win32-x64-msvc` on Windows vs `lightningcss-linux-x64-gnu` on Linux). Because native optimizer binaries and line-ending/CSS serialization differ slightly between platforms, building `ui/web` directly on Windows produces different CSS/JS bytes and content hashes than Linux CI.

## Canonical Build Procedure (Linux Node.js 22)

### On Linux / macOS / CI

```bash
bash scripts/build-web-linux.sh
```

This runs inside `ui/web`:
1. `npm ci`
2. `npm run lint`
3. `npm test`
4. `npm run test:ui`
5. `npm run build`
6. Replaces `android/app/src/main/assets/web` with the fresh `ui/dist` (removing obsolete hashed files only)
7. Verifies `diff -r ui/dist android/app/src/main/assets/web` exits `0`

### On Windows (via Docker Desktop)

```powershell
powershell -ExecutionPolicy Bypass -File scripts/build-web-linux.ps1
```

The script launches a clean `linux/amd64` `node:22-slim` container, copies `ui/web` sources without Windows `node_modules`, runs `npm ci`, `npm run lint`, `npm test`, `npm run test:ui`, and `npm run build`, and replaces both `ui/dist` and `android/app/src/main/assets/web` with the canonical Linux output (removing obsolete hashed assets).

## Rules

- Always regenerate `ui/dist` and `android/app/src/main/assets/web` together from Linux Node.js 22 before committing frontend changes.
- Never disable or loosen the `diff -r` CI verification checks.
- Never hand-edit generated bundles inside `ui/dist` or `android/app/src/main/assets/web`.
