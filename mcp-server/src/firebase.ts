import type {
  DeviceStatusPayload,
  Env,
  RemoteCommand,
  RemoteResponse,
} from "./types";

const DEVICE_ID_REGEX = /^[a-zA-Z0-9_-]{3,64}$/;

export function isValidDeviceId(deviceId: string): boolean {
  return DEVICE_ID_REGEX.test(deviceId);
}

function buildFirebaseUrl(env: Env, deviceId: string, subPath: string): string {
  const base = (env.FIREBASE_DB_URL || "").trim().replace(/\/+$/, "");
  if (!base.startsWith("https://")) {
    throw new Error("FIREBASE_DB_URL is not configured or invalid.");
  }
  const cleanSubPath = subPath.replace(/^\/+/, "");
  const encodedDevice = encodeURIComponent(deviceId);
  const url = `${base}/devices/${encodedDevice}/${cleanSubPath}.json`;
  const authToken = env.FIREBASE_AUTH_TOKEN?.trim();
  return authToken ? `${url}?auth=${encodeURIComponent(authToken)}` : url;
}

export async function getDeviceStatus(
  env: Env,
  deviceId: string
): Promise<DeviceStatusPayload | null> {
  const url = buildFirebaseUrl(env, deviceId, "status");
  const res = await fetch(url, { method: "GET" });
  if (!res.ok) {
    throw new Error(`Firebase status read failed (${res.status})`);
  }
  const data = (await res.json()) as DeviceStatusPayload | null;
  return data;
}

export async function dispatchCommandAndWait(
  env: Env,
  deviceId: string,
  commandInput: Omit<RemoteCommand, "id" | "createdAt">
): Promise<RemoteResponse> {
  const commandId = `cmd_${crypto.randomUUID().replace(/-/g, "")}`;
  const command: RemoteCommand = {
    id: commandId,
    createdAt: Date.now(),
    ...commandInput,
  };

  const commandUrl = buildFirebaseUrl(env, deviceId, `commands/${commandId}`);
  const putRes = await fetch(commandUrl, {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(command),
  });

  if (!putRes.ok) {
    const errText = await putRes.text().catch(() => "");
    throw new Error(`Failed to queue command in Firebase (${putRes.status}): ${errText}`);
  }

  const timeoutMs = Math.min(
    Math.max(Number(env.COMMAND_TIMEOUT_MS || 12000), 2000),
    25000
  );
  const deadline = Date.now() + timeoutMs;
  const responseUrl = buildFirebaseUrl(env, deviceId, `responses/${commandId}`);

  while (Date.now() < deadline) {
    await sleep(250);
    const pollRes = await fetch(responseUrl, { method: "GET" });
    if (!pollRes.ok) {
      continue;
    }
    const payload = (await pollRes.json()) as RemoteResponse | null;
    if (payload && typeof payload.success === "boolean") {
      await Promise.allSettled([
        fetch(responseUrl, { method: "DELETE" }),
        fetch(commandUrl, { method: "DELETE" }),
      ]);
      return payload;
    }
  }

  // Clean up orphaned command on timeout
  await fetch(commandUrl, { method: "DELETE" }).catch(() => undefined);

  return {
    commandId,
    success: false,
    error: `Timed out after ${timeoutMs}ms waiting for Android device '${deviceId}'. Ensure AI Folder Bridge is running and online.`,
    timestamp: Date.now(),
  };
}

function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}
