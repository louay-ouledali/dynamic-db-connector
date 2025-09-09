// src/app/dashboard/dashboard.component.ts
import { Component, OnInit, OnDestroy } from '@angular/core';
import { UserInputService } from '../services/user-input.service';
import { DatabaseStatusResponse } from '../database-status.interface';
import { interval, Subscription } from 'rxjs';
import { AuthService } from '../services/auth.service';
import { ToastService } from '../shared/toast.service';

interface DisplayMessage {
    id: number;
    text: string;
    type: 'success' | 'error' | 'info';
}

@Component({
    selector: 'app-dashboard',
    templateUrl: './dashboard.component.html',
    styleUrls: ['./dashboard.component.css'],
    standalone: false // Correct: Not standalone
})
export class DashboardComponent implements OnInit, OnDestroy {
    databaseStatuses: DatabaseStatusResponse[] = [];
    messages: DisplayMessage[] = [];
    private messageIdCounter: number = 0;

    loading: boolean = false;
    alertRecipientEmail: string = '';

    managedDatabases: { [key: string]: string } = {};
    selectedDbIdentifier: string = '';

    // Removed: sqlQuery field (execute update feature moved to SQL Explorer)

    autoCheckIntervalSeconds: number = 10;
    private autoCheckSubscription: Subscription | null = null;
    isAutoChecking: boolean = false;
    private previousDatabaseStatuses: Map<string, string> = new Map();
    private restartInProgress: Map<string, boolean> = new Map();

    isAdminUser: boolean = false; // Property to track admin status
    private authSub?: Subscription;

    // NEW: Properties for log viewing
    showLogModal = false;
    logModalTitle = '';
    logModalContent = '';

        constructor(
      private userInputService: UserInputService,
            private authService: AuthService,
            private toastService: ToastService
    ) { }

    ngOnInit(): void {
        this.isAdminUser = this.authService.isAdmin(); // Set admin status on init
        this.authSub = this.authService.user$.subscribe(u => {
            this.isAdminUser = !!u?.roles?.includes('ROLE_ADMIN');
        });
        this.fetchDatabaseStatuses();
        this.fetchManagedDatabasesForList();
    }

    ngOnDestroy(): void {
        this.stopAutoCheck();
        this.authSub?.unsubscribe();
    }

    

    /**
     * Fetches the current status of all managed databases from the backend.
     * This method also triggers the logic to detect status changes,
     * attempt automated connection pool restarts, and send comprehensive alerts.
     */
    fetchDatabaseStatuses(): void {
        this.setLoading(true);
        this.userInputService.listManagedDatabases().subscribe({
            next: (currentStatuses) => {
                this.detectAndHandleStatusChanges(currentStatuses);
                this.databaseStatuses = currentStatuses;
            },
            error: (err) => {
                this.setMessage(`Failed to fetch database statuses: ${err.message}`, 'error');
                this.simulateDisconnectionsOnFetchFailure();
            }
        }).add(() => this.setLoading(false));
    }

    /**
     * Compares current database statuses with previously known statuses.
     * If a disconnection is detected for a previously CONNECTED database,
     * it attempts an automated connection pool restart and sends a detailed email report.
     * @param currentStatuses The latest fetched database statuses.
     */
    private detectAndHandleStatusChanges(currentStatuses: DatabaseStatusResponse[]): void {
        const currentStatusMap: Map<string, DatabaseStatusResponse> = new Map();
        currentStatuses.forEach(db => {
            currentStatusMap.set(db.identifier, db);
        });

        currentStatuses.forEach(currentDb => {
            const previousStatus = this.previousDatabaseStatuses.get(currentDb.identifier);

            if (previousStatus === 'CONNECTED' && currentDb.status === 'DISCONNECTED' && this.alertRecipientEmail && !this.restartInProgress.get(currentDb.identifier)) {
                this.setMessage(`Detected disconnection for ${currentDb.identifier}. Attempting connection pool restart...`, 'info');
                this.restartInProgress.set(currentDb.identifier, true);

                this.userInputService.restartDatabase(currentDb.identifier).subscribe({
                    next: (restartResult) => {
                        this.setMessage(`Connection pool restart attempt for ${currentDb.identifier}: ${restartResult}`, 'info');
                        setTimeout(() => {
                            this.userInputService.listManagedDatabases().subscribe({
                                next: (updatedStatuses) => {
                                    const updatedDb = updatedStatuses.find(db => db.identifier === currentDb.identifier);
                                    let finalStatus = updatedDb ? updatedDb.status : 'UNKNOWN';
                                    let finalErrorMessage = updatedDb ? updatedDb.lastErrorMessage : 'N/A';

                                    const alertSubject = `REPORT: Database ${currentDb.identifier} Disconnection & Connection Pool Restart Attempt`;
                                    let alertBody = `The database connection pool for '${currentDb.identifier}' (${currentDb.connectorType} at ${currentDb.host}:${currentDb.port}) was detected as DISCONNECTED.\n\n`;
                                    alertBody += `Initial Disconnection Error: ${currentDb.lastErrorMessage || 'N/A'}\n\n`;
                                    alertBody += `Connection Pool Restart Attempt Result: ${restartResult}\n\n`;
                                    alertBody += `Current Status After Connection Pool Restart Attempt: ${finalStatus}\n`;
                                    if (finalStatus === 'DISCONNECTED') {
                                        alertBody += `Current Error After Connection Pool Restart Attempt: ${finalErrorMessage || 'N/A'}\n`;
                                    }

                                    this.sendAlert(currentDb.identifier, this.alertRecipientEmail, alertSubject, alertBody);
                                    this.restartInProgress.delete(currentDb.identifier);
                                },
                                error: (err) => {
                                    this.setMessage(`Failed to get updated status after connection pool restart attempt for ${currentDb.identifier}: ${err.message}`, 'error');
                                    const alertSubject = `CRITICAL REPORT: Database ${currentDb.identifier} Disconnection & Connection Pool Restart Attempt (Status Check Failed)`;
                                    let alertBody = `The database connection pool for '${currentDb.identifier}' (${currentDb.connectorType} at ${currentDb.host}:${currentDb.port}) was detected as DISCONNECTED.\n\n`;
                                    alertBody += `Initial Disconnection Error: ${currentDb.lastErrorMessage || 'N/A'}\n\n`;
                                    alertBody += `Connection Pool Restart Attempt Result: ${restartResult}\n\n`;
                                    alertBody += `Failed to retrieve updated status after connection pool restart attempt: ${err.message}\n`;
                                    this.sendAlert(currentDb.identifier, this.alertRecipientEmail, alertSubject, alertBody);
                                    this.restartInProgress.delete(currentDb.identifier);
                                }
                            });
                        }, 2000);
                    },
                    error: (err) => {
                        this.setMessage(`Failed to initiate connection pool restart for ${currentDb.identifier}: ${err.message}`, 'error');
                        const alertSubject = `ALERT: Database ${currentDb.identifier} Disconnection (Connection Pool Restart Failed)`;
                        let alertBody = `The database connection pool for '${currentDb.identifier}' (${currentDb.connectorType} at ${currentDb.host}:${currentDb.port}) was detected as DISCONNECTED.\n\n`;
                        alertBody += `Initial Disconnection Error: ${currentDb.lastErrorMessage || 'N/A'}\n\n`;
                        alertBody += `Automated connection pool restart attempt failed: ${err.message}\n`;
                        this.sendAlert(currentDb.identifier, this.alertRecipientEmail, alertSubject, alertBody);
                        this.restartInProgress.delete(currentDb.identifier);
                    }
                });
            }
        });

        this.previousDatabaseStatuses.clear();
        currentStatuses.forEach(db => {
            this.previousDatabaseStatuses.set(db.identifier, db.status);
        });

        this.previousDatabaseStatuses.forEach((status, identifier) => {
            if (!currentStatusMap.has(identifier) && status === 'CONNECTED' && this.alertRecipientEmail) {
                 this.setMessage(`Database ${identifier} is no longer being reported. Sending alert.`, 'info');
                 const alertSubject = `ALERT: Database ${identifier} is UNREACHABLE/REMOVED!`;
                 const alertBody = `The database '${identifier}' was previously CONNECTED but is no longer reported by the system. It might have been removed or is completely unreachable.`;
                 this.sendAlert(identifier, this.alertRecipientEmail, alertSubject, alertBody);
            }
        });
    }

    /**
     * Simulates disconnections for previously connected databases if the backend fetch itself fails.
     * This ensures alerts are sent even if the backend is unreachable or returns an error.
     */
    private simulateDisconnectionsOnFetchFailure(): void {
        this.previousDatabaseStatuses.forEach((status, identifier) => {
            if (status === 'CONNECTED' && this.alertRecipientEmail && !this.restartInProgress.get(identifier)) {
                this.setMessage(`Backend fetch failed. Simulating disconnection for ${identifier}. Sending alert.`, 'info');
                const alertSubject = `CRITICAL ALERT: Backend Unreachable! Database ${identifier} status UNKNOWN.`;
                const alertBody = `The monitoring backend failed to retrieve status for database '${identifier}'. Its current status is unknown, but it was last known to be CONNECTED. Please investigate the backend service.`;
                this.sendAlert(identifier, this.alertRecipientEmail, alertSubject, alertBody);
            }
        });
        this.previousDatabaseStatuses.clear();
        this.restartInProgress.clear();
    }

    /**
     * Fetches the list of managed databases specifically for the radio button selection.
     */
    fetchManagedDatabasesForList(): void {
        this.userInputService.listManagedDatabases().subscribe({
            next: (statuses) => {
                this.managedDatabases = {};
                statuses.forEach(db => {
                    this.managedDatabases[db.identifier] = db.connectorType;
                });
            },
            error: (err) => {
                console.error('Failed to fetch managed databases for list:', err);
            }
        });
    }

    /**
     * Starts the automatic status checking interval.
     */
    startAutoCheck(): void {
        if (this.isAutoChecking) {
            this.setMessage('Auto-checking is already active.', 'info');
            return;
        }
        if (!this.autoCheckIntervalSeconds || this.autoCheckIntervalSeconds <= 0) {
            this.setMessage('Please set a valid auto-check interval (seconds > 0).', 'error');
            return;
        }

        this.fetchDatabaseStatuses();
        this.fetchManagedDatabasesForList();

        this.autoCheckSubscription = interval(this.autoCheckIntervalSeconds * 1000).subscribe(() => {
            this.fetchDatabaseStatuses();
            this.fetchManagedDatabasesForList();
        });
        this.isAutoChecking = true;
        this.setMessage(`Auto-checking started every ${this.autoCheckIntervalSeconds} seconds.`, 'success');
    }

    /**
     * Stops the automatic status checking interval.
     */
    stopAutoCheck(): void {
        if (this.autoCheckSubscription) {
            this.autoCheckSubscription.unsubscribe();
            this.autoCheckSubscription = null;
            this.isAutoChecking = false;
            this.setMessage('Auto-checking stopped.', 'info');
        } else {
            this.setMessage('Auto-checking is not active.', 'info');
        }
    }

    /**
     * Sends a manual email alert for a specific database.
     * @param identifier The identifier of the database to alert for.
     * @param recipientEmail The email address to send the alert to.
     * @param subject The subject of the email.
     * @param body The body text of the email.
     */
    sendAlert(identifier: string, recipientEmail: string, subject: string, body: string = "No specific message provided."): void {
        if (!recipientEmail || recipientEmail.trim() === '') {
            this.setMessage('Please enter a recipient email for the alert.', 'error');
            return;
        }

        if (!recipientEmail.includes('@') || !recipientEmail.includes('.')) {
            this.setMessage('Please enter a valid email address.', 'error');
            return;
        }

        this.setLoading(true);
        this.userInputService.sendAlert(identifier, recipientEmail, subject, body).subscribe({
            next: (res) => {
                this.setMessage(`Alert sent successfully for ${identifier}: ${res}`, 'success');
            },
            error: (err) => {
                this.setMessage(`Failed to send alert for ${identifier}: ${err.message}`, 'error');
            }
        }).add(() => this.setLoading(false));
    }

    // Removed: handleExecuteUpdate (execute update feature moved to SQL Explorer)

    /**
     * Handles the "Remove" button click for a managed database.
     * @param identifier The identifier of the database to remove.
     */
    handleRemoveDatabase(identifier: string): void {
        if (!window.confirm(`Are you sure you want to remove database '${identifier}'? This will close its connection pool.`)) {
            return;
        }

        this.setLoading(true);
        this.userInputService.removeDatabase(identifier).subscribe({
            next: (res) => {
                this.setMessage(`Remove Database Successful: ${res}`, 'success');
                this.fetchDatabaseStatuses();
                this.fetchManagedDatabasesForList();
                if (this.selectedDbIdentifier === identifier) {
                    this.selectedDbIdentifier = '';
                }
            },
            error: (err) => {
                this.setMessage(`Remove Database Failed: ${err.message}`, 'error');
            }
        }).add(() => this.setLoading(false));
    }

    /**
     * Handles the manual "Start Server" button click.
     * Prompts the user for confirmation due to security implications.
     * @param identifier The identifier of the database whose server process to start.
     * @param connectorType The type of database connector (e.g., 'mysql', 'oracle').
     */
    handleStartDatabaseServer(identifier: string, connectorType: string): void {
        const confirmMessage = `WARNING: This action attempts to start the database server process '${identifier}' (${connectorType.toUpperCase()}) on the underlying operating system.\n\nThis requires elevated permissions for the application and is generally NOT recommended for production environments due to security risks.\n\nAre you sure you want to proceed?`;

        if (!window.confirm(confirmMessage)) {
            this.setMessage('Database server start cancelled by user.', 'info');
            return;
        }

        this.setLoading(true);
        this.userInputService.startDatabaseServer(identifier).subscribe({
            next: (res) => {
                this.setMessage(`Database server start initiated for '${identifier}': ${res}. Please check backend logs for details.`, 'success');
                setTimeout(() => {
                    this.setMessage(`Attempting to re-establish connection pool for ${identifier}...`, 'info');
                    this.userInputService.restartDatabase(identifier).subscribe({
                        next: (restartRes) => {
                            this.setMessage(`Connection pool re-establishment for ${identifier}: ${restartRes}`, 'success');
                            this.fetchDatabaseStatuses();
                            this.fetchManagedDatabasesForList();
                        },
                        error: (restartErr) => {
                            this.setMessage(`Failed to re-establish connection pool for ${identifier}: ${restartErr.message}`, 'error');
                            this.fetchDatabaseStatuses();
                            this.fetchManagedDatabasesForList();
                        }
                    });
                }, 5000);
            },
            error: (err) => {
                this.setMessage(`Failed to initiate database server start for '${identifier}': ${err.message}. Check backend logs and permissions.`, 'error');
            }
        }).add(() => this.setLoading(false));
    }

    // NEW: Fetch and display a single server log
    handleGetServerLog(identifier: string): void {
        this.setLoading(true);
        this.userInputService.getServerLog(identifier).subscribe({
            next: (logContent) => {
                this.logModalTitle = `Server Log: ${identifier}`;
                this.logModalContent = logContent;
                this.showLogModal = true;
            },
            error: (err) => this.setMessage(`Failed to get log: ${err.message}`, 'error')
        }).add(() => this.setLoading(false));
    }

    // NEW: Fetch and display all server logs
    handleGetAllServerLogs(): void {
        this.setLoading(true);
        this.userInputService.getAllServerLogs().subscribe({
            next: (logs) => {
                this.logModalTitle = 'All Server Logs';
                let combinedContent = '';
                for (const identifier in logs) {
                    combinedContent += `--- LOGS FOR: ${identifier} ---\n\n${logs[identifier]}\n\n\n`;
                }
                this.logModalContent = combinedContent;
                this.showLogModal = true;
            },
            error: (err) => this.setMessage(`Failed to get all logs: ${err.message}`, 'error')
        }).add(() => this.setLoading(false));
    }

    // NEW: Close the log viewer modal
    closeLogModal(): void {
        this.showLogModal = false;
        this.logModalTitle = '';
        this.logModalContent = '';
    }

    private setMessage(msg: string, type: 'success' | 'error' | 'info', duration: number = 7000): void {
        // Use shared toast service
        if (type === 'error') {
            this.toastService.showError(msg);
        } else if (type === 'success') {
            this.toastService.showSuccess(msg);
        } else {
            this.toastService.showInfo(msg);
        }
    }

    private setLoading(isLoading: boolean): void {
        this.loading = isLoading;
    }

    canStartServer(status: string, connectorType: string): boolean {
        const supportedTypes = ['mysql', 'oracle', 'postgresql', 'sqlserver'];
        return this.isAdminUser && status === 'DISCONNECTED' && supportedTypes.includes(connectorType.toLowerCase());
    }

    // UPDATED: Check if log can be fetched (is admin)
    canFetchLog(): boolean {
        return this.isAdminUser;
    }

    Object = Object;
}
