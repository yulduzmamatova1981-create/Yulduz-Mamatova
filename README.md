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

## Step 2: Deploy the Cloudflare Workers MCP Server

```bash
cd mcp-server
npm install

# Verify TypeScript compilation
npm run typecheck

# Set required Cloudflare Worker secrets
npx wrangler secret put FIREBASE_DB_URL
# Paste: https://your-project-default-rtdb.firebaseio.com

npx wrangler secret put FIREBASE_AUTH_TOKEN
# Paste: <your Firebase Database Secret>

# Optional: global fallback MCP bearer token
# npx wrangler secret put MCP_AUTH_TOKEN

# Deploy to Cloudflare Workers
npx wrangler deploy
```

Note the deployed `*.workers.dev` URL printed by Wrangler.

---

## Step 3: Build & Configure the Android App

1. Open the project in Android Studio (or build via Gradle: `./gradlew :app:assembleDebug`).
2. Install and open **AI Folder** on your Android device.
3. Tap **Setup** (or the gear icon) and enter:
   - **Firebase RTDB URL**: `https://your-project-default-rtdb.firebaseio.com`
   - **Firebase DB Auth Secret**: your Database Secret from Step 1
   - **Cloudflare Worker URL**: your deployed `https://ai-folder-mcp.<subdomain>.workers.dev`
4. Tap **Enable** on **Scoped Accessibility Service** and enable **AI Folder** in Android Accessibility Settings.
5. Toggle **Firebase Bridge Listener** ON.
6. Tap **+** to select installed apps to place in your AI Folder (and optionally tap the widget icon to pin the **AI Folder** widget to your Home Screen).
7. Tap **Copy MCP URL** (`https://<worker-url>/mcp?deviceId=...&token=...`) and paste it into your MCP client (with `Authorization: Bearer <token>` or query `?token=...`).
