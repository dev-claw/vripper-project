export type LogLevel = 'TRACE' | 'DEBUG' | 'INFO' | 'WARN' | 'ERROR' | 'OFF';
export type AutomationMode = 'AUTO' | 'REVIEW';
export type TriggerAction = 'NONE' | 'MOVE' | 'WEBHOOK' | 'SCRIPT';
export type WebhookMethod = 'GET' | 'POST';
export type ProxyType = 'NONE' | 'SOCKS5' | 'HTTP' | 'HTTPS';

export interface Settings {
  connectionSettings: ConnectionSettings;
  downloadSettings: DownloadSettings;
  viperSettings: ViperSettings;
  systemSettings: SystemSettings;
  hostSettings: Record<string, Record<string, string>>;
  automationSettings: AutomationSettings;
}

export interface ConnectionSettings {
  maxConcurrentPerHost: number;
  maxGlobalConcurrent: number;
  timeout: number;
  maxAttempts: number;
  proxyType: ProxyType;
  proxyHost: string;
  proxyPort: number;
}

export interface DownloadSettings {
  downloadPath: string;
  autoStart: boolean;
  autoQueueThreshold: number;
  forceOrder: boolean;
  forumSubDirectory: boolean;
  siteSubDirectory: boolean;
  threadSubLocation: boolean;
  clearCompleted: boolean;
  appendPostId: boolean;
  lowercaseExtensions: boolean;
}

export interface ViperSettings {
  login: boolean;
  username: string;
  password: string;
  thanks: boolean;
  thanksThreshold: number;
  host: string;
  requestLimit: number;
  fetchMetadata: boolean;
  watchSubscriptions: boolean;
  watchIntervalMinutes: number;
  watchThreads: boolean;
}

export interface SystemSettings {
  tempPath: string;
  maxEventLog: number;
  enableClipboardMonitoring: boolean;
  clipboardPollingRate: number;
  logLevel: LogLevel;
}

export interface AutomationSettings {
  enabled: boolean;
  mode: AutomationMode;
  compress: boolean;
  action: TriggerAction;
  moveDestination: string;
  moveOverride: boolean;
  webhookUrl: string;
  webhookMethod: WebhookMethod;
  webhookPayload: string;
  scriptPath: string;
  scriptArguments: string;
  requiredCustomFields: string[];
}
