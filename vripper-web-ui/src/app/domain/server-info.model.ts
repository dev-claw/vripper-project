export interface ServerInfo {
  version: string;
  applicationFolder: string;
  databasePath: string;
  databaseExists: boolean;
  databaseSize: number;
  logPath: string;
  logExists: boolean;
  logSize: number;
  settingsPath: string;
  settingsExists: boolean;
  settingsSize: number;
  operatingSystem: string;
  javaVersion: string;
  javaVendor: string;
  uptimeMillis: number;
  threadCount: number;
  heapUsed: number;
  heapCommitted: number;
  heapMax: number;
  processors: number;
  gcCount: number;
  gcTimeMillis: number;
  downloadPath: string;
  tempPath: string;
}
