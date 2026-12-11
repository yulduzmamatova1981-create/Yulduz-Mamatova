import { getDeviceStatus, isValidDeviceId } from "./firebase";
import { handleJsonRpcMessage } from "./mcp";
import type { Env, JsonRpcRequest, JsonRpcResponse } from "./types";

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const url = new URL(request.url);
    const corsHeaders = buildCorsHeaders(request, env);

    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: corsHeaders });
    }

    if (url.pathname === "/health" && request.method === "GET") {
      return jsonResponse({ ok: true, service: "ai-folder-mcp" }, 200, corsHeaders);
    }

    if (url.pathname !== "/mcp") {
      return jsonResponse({ error: "Not Found. Use POST /mcp." }, 404, corsHeaders);
    }

    if (request.method === "DELETE") {
      return new Response(null, { status: 204, headers: corsHeaders });
    }

    if (request.method === "GET") {
      return jsonResponse(
        {
          error: "Method Not Allowed. Send MCP JSON-RPC 2.0 requests via POST /mcp.",
        },
        405,
        { ...corsHeaders, Allow: "POST, DELETE, OPTIONS" }
      );
    }

    if (request.method !== "POST") {
      return jsonResponse({ error: "Method Not Allowed" }, 405, corsHeaders);
    }

    const deviceId =
      url.searchParams.get("deviceId")?.trim() ||
      request.headers.get("X-Device-Id")?.trim() ||
      env.DEFAULT_DEVICE_ID?.trim() ||
      "";

    if (!isValidDeviceId(deviceId)) {
      return jsonResponse(
        {
          jsonrpc: "2.0",
          id: null,
          error: {
            code: -32602,
            message: "Missing or invalid deviceId query parameter.",
          },
        },
        400,
        corsHeaders
      );
    }

    const token = extractAuthToken(request, url);
    const authorized = await verifyToken(env, deviceId, token);
    if (!authorized) {
      return jsonResponse(
        {
          jsonrpc: "2.0",
          id: null,
          error: {
            code: -32001,
            message: "Unauthorized: invalid or missing Bearer/query token.",
          },
        },
        401,
        corsHeaders
      );
    }

    let body: unknown;
    try {
      body = await request.json();
    } catch {
      return jsonResponse(
        {
          jsonrpc: "2.0",
          id: null,
          error: { code: -32700, message: "Parse error: invalid JSON body." },
        },
        400,
        corsHeaders
      );
    }

    if (Array.isArray(body)) {
      if (body.length === 0 || body.length > 20) {
        return jsonResponse(
          {
            jsonrpc: "2.0",
            id: null,
            error: { code: -32600, message: "Invalid JSON-RPC batch size." },
          },
          400,
          corsHeaders
        );
      }
      const results: JsonRpcResponse[] = [];
      for (const item of body) {
        const res = await handleJsonRpcMessage(env, deviceId, item as JsonRpcRequest);
        if (res !== null) results.push(res);
      }
      if (results.length === 0) {
        return new Response(null, { status: 202, headers: corsHeaders });
      }
      return jsonResponse(results, 200, corsHeaders);
    }

    const singleResult = await handleJsonRpcMessage(
      env,
      deviceId,
      body as JsonRpcRequest
    );
    if (singleResult === null) {
      return new Response(null, { status: 202, headers: corsHeaders });
    }

    return jsonResponse(singleResult, 200, corsHeaders);
  },
};

function extractAuthToken(request: Request, url: URL): string {
  const authHeader = request.headers.get("Authorization") || "";
  if (authHeader.toLowerCase().startsWith("bearer ")) {
    return authHeader.slice(7).trim();
  }
  return url.searchParams.get("token")?.trim() || "";
}

async function verifyToken(
  env: Env,
  deviceId: string,
  providedToken: string
): Promise<boolean> {
  if (!providedToken) return false;

  const globalSecret = env.MCP_AUTH_TOKEN?.trim();
  if (globalSecret && timingSafeEqual(providedToken, globalSecret)) {
    return true;
  }

  try {
    const status = await getDeviceStatus(env, deviceId);
    const deviceToken = status?.mcpToken?.trim();
    if (deviceToken && timingSafeEqual(providedToken, deviceToken)) {
      return true;
    }
  } catch {
    return false;
  }

  return false;
}

function timingSafeEqual(a: string, b: string): boolean {
  const encoder = new TextEncoder();
  const aBytes = encoder.encode(a);
  const bBytes = encoder.encode(b);
  if (aBytes.length !== bBytes.length) {
    return false;
  }
  let diff = 0;
  for (let i = 0; i < aBytes.length; i++) {
    diff |= aBytes[i]! ^ bBytes[i]!;
  }
  return diff === 0;
}

function buildCorsHeaders(request: Request, env: Env): Record<string, string> {
  const origin = request.headers.get("Origin");
  const allowed = (env.ALLOWED_ORIGINS || "")
    .split(",")
    .map((o) => o.trim())
    .filter(Boolean);

  const headers: Record<string, string> = {
    "Access-Control-Allow-Methods": "POST, GET, DELETE, OPTIONS",
    "Access-Control-Allow-Headers": "Content-Type, Authorization, X-Device-Id, Mcp-Session-Id",
  };

  if (origin && allowed.includes(origin)) {
    headers["Access-Control-Allow-Origin"] = origin;
    headers["Vary"] = "Origin";
  }

  return headers;
}

function jsonResponse(
  payload: unknown,
  status: number,
  extraHeaders: Record<string, string>
): Response {
  return new Response(JSON.stringify(payload), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      ...extraHeaders,
    },
  });
}
