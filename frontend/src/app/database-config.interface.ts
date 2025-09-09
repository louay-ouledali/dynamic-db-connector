// src/app/database-config.interface.ts
export interface DatabaseConfig {
    identifier?: string; // Optional, used for managed connections
    username: string;
    password?: string;
    port: number | null;
    connectorType: string; // e.g., 'mysql', 'postgresql', 'oracle', 'sqlserver', 'h2'
    host: string;
    databaseName?: string; // For MySQL, PostgreSQL, H2, SQL Server
    sidOrServiceName?: string; // For Oracle
    connectionType?: 'sid' | 'service'; // For Oracle
    instanceName?: string; // For SQL Server

    // SSH Tunneling properties
    useSshTunnel: boolean;
    sshHost?: string;
    sshPort?: number;
    sshUsername?: string;
    sshPassword?: string;
    sshPrivateKeyPath?: string;
    sshPassphrase?: string;
    serverLogFilePath?: string; // RENAMED from sshLogFilePath
    assignedLocalPort?: number; // Used internally by backend for SSH forwarded port
}
