export interface Env {
  FIREBASE_DB_URL: string;
  FIREBASE_AUTH_TOKEN?: string;
  MCP_AUTH_TOKEN?: string;
  DEFAULT_DEVICE_ID?: string;
  ALLOWED_ORIGINS?: string;
  COMMAND_TIMEOUT_MS?: string;
}

export interface FolderAppRecord {
  packageName: string;
  label: string;
}

export interface UiNodeInfo {
  index: number;
  id?: string | null;
  className: string;
  text?: string | null;
  contentDesc?: string | null;
  clickable: boolean;
  editable: boolean;
  scrollable: boolean;
  focused: boolean;
  checked: boolean;
  bounds: number[];
  center: number[];
}

export interface ScreenHierarchyPayload {
  packageName: string;
  nodeCount: number;
  nodes: UiNodeInfo[];
}

export interface RemoteCommand {
  id: string;
  action:
    | "list_folder_apps"
    | "open_app"
    | "get_screen_ui"
    | "tap"
    | "type_text"
    | "scroll"
    | "go_back";
  packageName?: string;
  query?: string;
  text?: string;
  direction?: "up" | "down";
  createdAt: number;
}

export interface RemoteResponse {
  commandId: string;
  success: boolean;
  message?: string | null;
  error?: string | null;
  apps?: FolderAppRecord[] | null;
  screen?: ScreenHierarchyPayload | null;
  timestamp: number;
}

export interface DeviceStatusPayload {
  online: boolean;
  accessibilityEnabled: boolean;
  folderAppCount: number;
  mcpToken?: string;
  updatedAt: number;
}

export interface JsonRpcRequest {
  jsonrpc: "2.0";
  id?: string | number | null;
  method: string;
  params?: Record<string, unknown>;
}

export interface JsonRpcResponse {
  jsonrpc: "2.0";
  id: string | number | null;
  result?: unknown;
  error?: {
    code: number;
    message: string;
    data?: unknown;
  };
}
