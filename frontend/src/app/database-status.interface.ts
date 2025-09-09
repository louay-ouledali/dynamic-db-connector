// src/app/database-status.interface.ts
export interface DatabaseStatusResponse {
    identifier: string;
    connectorType: string;
    host: string;
    port: number;
    databaseName?: string;
    sidOrServiceName?: string;
    instanceName?: string;
    useSshTunnel: boolean;
    status: 'CONNECTED' | 'DISCONNECTED' | 'UNKNOWN';
    lastCheckTime: string; // Formatted date-time string
    lastErrorMessage?: string;
}
