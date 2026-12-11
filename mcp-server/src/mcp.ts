import { dispatchCommandAndWait } from "./firebase";
import type {
  Env,
  JsonRpcRequest,
  JsonRpcResponse,
  RemoteCommand,
  RemoteResponse,
} from "./types";

const MCP_PROTOCOL_VERSION = "2025-03-26";
const PACKAGE_NAME_REGEX = /^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z][a-zA-Z0-9_]*)+$/;

const TOOL_DEFINITIONS = [
  {
    name: "list_folder_apps",
    description:
      "Returns the list of installed Android apps currently added to the user's AI App Folder.",
    inputSchema: {
      type: "object",
      properties: {},
      additionalProperties: false,
    },
  },
  {
    name: "open_app",
    description:
      "Launches an Android app that belongs to the user's AI App Folder by its package name.",
    inputSchema: {
      type: "object",
      properties: {
        package_name: {
          type: "string",
          description:
            "Android application package name from list_folder_apps (e.g. com.whatsapp).",
        },
      },
      required: ["package_name"],
      additionalProperties: false,
    },
  },
  {
    name: "get_screen_ui",
    description:
      "Reads the active screen UI hierarchy (clickable elements, text, content descriptions, resource IDs, and bounds) of the currently open AI Folder app.",
    inputSchema: {
      type: "object",
      properties: {},
      additionalProperties: false,
    },
  },
  {
    name: "tap_element",
    description:
      "Taps a UI element inside the currently open AI Folder app by visible text, content description, resource ID, or 'x,y' screen coordinates.",
    inputSchema: {
      type: "object",
      properties: {
        query: {
          type: "string",
          description:
            "Button text, accessibility label, resource ID, or 'x,y' coordinates (e.g. 'Send' or '540,1200').",
        },
      },
      required: ["query"],
      additionalProperties: false,
    },
  },
  {
    name: "type_text",
    description:
      "Types text into the currently focused or first editable input field inside the active AI Folder app.",
    inputSchema: {
      type: "object",
      properties: {
        text: {
          type: "string",
          description: "Text string to enter into the input field.",
        },
      },
      required: ["text"],
      additionalProperties: false,
    },
  },
  {
    name: "scroll_screen",
    description:
      "Scrolls the currently active AI Folder app screen up or down.",
    inputSchema: {
      type: "object",
      properties: {
        direction: {
          type: "string",
          enum: ["up", "down"],
          description: "Scroll direction: 'up' or 'down'.",
        },
      },
      required: ["direction"],
      additionalProperties: false,
    },
  },
  {
    name: "go_back",
    description:
      "Performs the Android system Back action while inside an AI Folder app.",
    inputSchema: {
      type: "object",
      properties: {},
      additionalProperties: false,
    },
  },
];

export async function handleJsonRpcMessage(
  env: Env,
  deviceId: string,
  req: JsonRpcRequest
): Promise<JsonRpcResponse | null> {
  const hasId = req.id !== undefined && req.id !== null;
  const responseId = req.id ?? null;

  if (req.jsonrpc !== "2.0" || typeof req.method !== "string") {
    return {
      jsonrpc: "2.0",
      id: responseId,
      error: { code: -32600, message: "Invalid JSON-RPC 2.0 request." },
    };
  }

  switch (req.method) {
    case "initialize": {
      return {
        jsonrpc: "2.0",
        id: responseId,
        result: {
          protocolVersion: MCP_PROTOCOL_VERSION,
          capabilities: {
            tools: { listChanged: false },
          },
          serverInfo: {
            name: "ai-folder-mcp",
            version: "1.0.0",
          },
        },
      };
    }

    case "notifications/initialized":
    case "notifications/cancelled": {
      return hasId
        ? { jsonrpc: "2.0", id: responseId, result: {} }
        : null;
    }

    case "ping": {
      return {
        jsonrpc: "2.0",
        id: responseId,
        result: {},
      };
    }

    case "tools/list": {
      return {
        jsonrpc: "2.0",
        id: responseId,
        result: {
          tools: TOOL_DEFINITIONS,
        },
      };
    }

    case "tools/call": {
      const params = req.params ?? {};
      const toolName = typeof params.name === "string" ? params.name : "";
      const args =
        params.arguments && typeof params.arguments === "object"
          ? (params.arguments as Record<string, unknown>)
          : {};

      const toolResult = await executeToolCall(env, deviceId, toolName, args);
      return {
        jsonrpc: "2.0",
        id: responseId,
        result: toolResult,
      };
    }

    default: {
      if (!hasId) return null;
      return {
        jsonrpc: "2.0",
        id: responseId,
        error: {
          code: -32601,
          message: `Method '${req.method}' not found.`,
        },
      };
    }
  }
}

async function executeToolCall(
  env: Env,
  deviceId: string,
  toolName: string,
  args: Record<string, unknown>
): Promise<{
  content: Array<{ type: "text"; text: string }>;
  isError?: boolean;
}> {
  let command: Omit<RemoteCommand, "id" | "createdAt">;

  switch (toolName) {
    case "list_folder_apps": {
      command = { action: "list_folder_apps" };
      break;
    }
    case "open_app": {
      const pkg = typeof args.package_name === "string" ? args.package_name.trim() : "";
      if (!PACKAGE_NAME_REGEX.test(pkg)) {
        return toolError("Invalid or missing 'package_name' argument.");
      }
      command = { action: "open_app", packageName: pkg };
      break;
    }
    case "get_screen_ui": {
      command = { action: "get_screen_ui" };
      break;
    }
    case "tap_element": {
      const query = typeof args.query === "string" ? args.query.trim() : "";
      if (!query || query.length > 256) {
        return toolError("Invalid or missing 'query' argument.");
      }
      command = { action: "tap", query };
      break;
    }
    case "type_text": {
      const text = typeof args.text === "string" ? args.text : "";
      if (!text || text.length > 4000) {
        return toolError("Invalid or missing 'text' argument.");
      }
      command = { action: "type_text", text };
      break;
    }
    case "scroll_screen": {
      const direction =
        typeof args.direction === "string" ? args.direction.trim().toLowerCase() : "";
      if (direction !== "up" && direction !== "down") {
        return toolError("Argument 'direction' must be 'up' or 'down'.");
      }
      command = { action: "scroll", direction };
      break;
    }
    case "go_back": {
      command = { action: "go_back" };
      break;
    }
    default: {
      return toolError(`Unknown MCP tool '${toolName}'.`);
    }
  }

  try {
    const response = await dispatchCommandAndWait(env, deviceId, command);
    return formatDeviceResponse(response);
  } catch (err) {
    const message = err instanceof Error ? err.message : "Bridge dispatch error";
    return toolError(message);
  }
}

function formatDeviceResponse(response: RemoteResponse): {
  content: Array<{ type: "text"; text: string }>;
  isError?: boolean;
} {
  if (!response.success) {
    return toolError(response.error || "Command execution failed on device.");
  }

  if (response.apps) {
    return {
      content: [
        {
          type: "text",
          text: JSON.stringify(
            {
              message: response.message,
              apps: response.apps,
            },
            null,
            2
          ),
        },
      ],
    };
  }

  if (response.screen) {
    return {
      content: [
        {
          type: "text",
          text: JSON.stringify(response.screen, null, 2),
        },
      ],
    };
  }

  return {
    content: [
      {
        type: "text",
        text: response.message || "Success",
      },
    ],
  };
}

function toolError(message: string): {
  content: Array<{ type: "text"; text: string }>;
  isError: boolean;
} {
  return {
    content: [{ type: "text", text: message }],
    isError: true,
  };
}
