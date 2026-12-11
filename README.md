# AI App Folder + Serverless MCP Bridge

A production-structured MVP consisting of:
1. **Android App (`app/`)** — Kotlin + Jetpack Compose app with a Home Screen App Folder Widget, a strictly scoped Accessibility Service, and a real-time Firebase Realtime Database SSE/REST bridge.
2. **MCP Server (`mcp-server/`)** — Cloudflare Workers + TypeScript Streamable HTTP (`POST /mcp`) server exposing Android folder controls to any MCP-compatible AI client.

---

## Step 1: Create a Free Firebase Spark Project

1. Open the [Firebase Console](https://console.firebase.google.com/) and create a new project (Spark free plan).
2. In the left sidebar, go to **Build → Realtime Database → Create Database**.
3. Choose a region and start in **Locked mode** (`.read: false`, `.write: false` — matching `mcp-server/firebase.database.rules.json`).
4. Copy your **Database URL** (e.g. `https://your-project-default-rtdb.firebaseio.com`).
5. Go to **Project Settings → Service accounts → Database secrets** and create/copy a **Database Secret** (`FIREBASE_AUTH_TOKEN`).

---

## Step 2: Configure Private GitHub Secrets and Deploy the MCP Server

In this GitHub repository, open **Settings → Secrets and variables → Actions → New repository secret**. Add the following four repository secrets. Enter the values only in GitHub's secret-value form; do not add them to source files, commits, or chat messages.

| Secret name | Value to store |
| --- | --- |
| `CLOUDFLARE_API_TOKEN` | Cloudflare API token with permission to deploy Workers and manage Worker secrets |
| `CLOUDFLARE_ACCOUNT_ID` | Cloudflare account ID |
| `FIREBASE_DB_URL` | Firebase Realtime Database URL |
| `FIREBASE_AUTH_TOKEN` | Firebase Realtime Database auth secret/token |

The `Deploy MCP Worker` workflow installs dependencies, runs `npm run typecheck`, sends the two Firebase values to `wrangler secret put` through standard input, and deploys the Worker. It runs after changes to `mcp-server/` reach `main`; it can also be started from **Actions → Deploy MCP Worker → Run workflow**. Secret values are not stored in the repository or APK.

After a successful deployment, copy the `https://...workers.dev` URL from the **Deploy Worker** step in that workflow's run log.

---

## Step 3: Build & Configure the Android App

1. The `Build Android APK` workflow builds `app/build/outputs/apk/debug/app-debug.apk` and uploads it as the **`ai-folder-debug-apk`** artifact. Open **Actions → Build Android APK → latest successful run → Artifacts** to download it. Alternatively, build locally with `./gradlew :app:assembleDebug`.
2. Install and open **AI Folder** on your Android device.
3. Tap **Setup** (or the gear icon) and privately enter the Firebase RTDB URL and Firebase DB Auth Secret on your phone, then enter the deployed Cloudflare Worker URL. These Firebase values are not needed in GitHub Actions for the APK build and are not packaged into the APK.
4. Tap **Enable** on **Scoped Accessibility Service** and enable **AI Folder** in Android Accessibility Settings.
5. Toggle **Firebase Bridge Listener** ON.
6. Tap **+** to select installed apps to place in your AI Folder (and optionally tap the widget icon to pin the **AI Folder** widget to your Home Screen).
7. Tap **Copy MCP URL** (`https://<worker-url>/mcp?deviceId=...&token=...`) and paste it into your MCP client (with `Authorization: Bearer <token>` or query `?token=...`).
