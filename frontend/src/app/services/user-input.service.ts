import { Injectable } from '@angular/core';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Observable, throwError } from 'rxjs';
import { catchError } from 'rxjs/operators';
import { DatabaseConfig } from '../database-config.interface';
import { DatabaseStatusResponse } from '../database-status.interface';
import { AuthService } from './auth.service';


@Injectable({
    providedIn: 'root'
})
export class UserInputService {
    private apiBaseUrl = '/api/db-config';
    private errorsApiBase = '/api/errors';

    constructor(private http: HttpClient, private auth: AuthService) { }

    // clean payload
    private cleanPayload(payload: DatabaseConfig): any {
        const cleanedPayload: any = { ...payload };

        // drop empty fields
        for (const key in cleanedPayload) {
            if (key !== 'connectorType' && (cleanedPayload[key] === '' || cleanedPayload[key] === null || cleanedPayload[key] === undefined)) {
                delete cleanedPayload[key];
            }
        }

        // SSH off -> drop SSH fields
        if (!cleanedPayload.useSshTunnel) {
            delete cleanedPayload.sshHost;
            delete cleanedPayload.sshPort;
            delete cleanedPayload.sshUsername;
            delete cleanedPayload.sshPassword;
            delete cleanedPayload.sshPrivateKeyPath;
            delete cleanedPayload.sshPassphrase;
            delete cleanedPayload.sshLogFilePath;
        }

        // non-Oracle
        if (cleanedPayload.connectorType !== 'oracle') {
            delete cleanedPayload.sidOrServiceName;
            delete cleanedPayload.connectionType;
        }

        // non-SQL Server
        if (cleanedPayload.connectorType !== 'sqlserver') {
            delete cleanedPayload.instanceName;
        }

        // Oracle/SQL Server -> no databaseName
        if (cleanedPayload.connectorType === 'oracle' || cleanedPayload.connectorType === 'sqlserver') {
            delete cleanedPayload.databaseName;
        }
        return cleanedPayload;
    }

    // test connection
    testConnection(config: DatabaseConfig): Observable<string> {
        const payload = this.cleanPayload(config);
        return this.http.post(`${this.apiBaseUrl}/test-connection`, payload, { responseType: 'text' })
            .pipe(
                catchError(this.handleError.bind(this))
            );
    }

    // add db
    addDatabase(identifier: string, config: DatabaseConfig): Observable<string> {
        const payload = this.cleanPayload(config);
        return this.http.post(`${this.apiBaseUrl}/add-database/${identifier}`, payload, { responseType: 'text' })
            .pipe(
                catchError(this.handleError.bind(this))
            );
    }

    // list dbs
    listManagedDatabases(): Observable<DatabaseStatusResponse[]> {
        return this.http.get<DatabaseStatusResponse[]>(`${this.apiBaseUrl}/list-databases`)
            .pipe(
                catchError(this.handleError.bind(this))
            );
    }

    // update query
    executeUpdateQuery(identifier: string, sqlQuery: string): Observable<string> {
        return this.http.post(`${this.apiBaseUrl}/${identifier}/execute-update`, sqlQuery, { responseType: 'text' })
            .pipe(
                catchError(this.handleError.bind(this))
            );
    }

    // read-only query
    executeQuery(identifier: string, sqlQuery: string, limit: number = 1000): Observable<any[]> {
        return this.http.post<any[]>(`${this.apiBaseUrl}/${identifier}/execute-query?limit=${limit}`, sqlQuery)
            .pipe(catchError(this.handleError.bind(this)));
    }

    // transfer data
    transfer(body: { source: string; target: string; selectSql: string; targetTable: string; mode?: string; batchSize?: number; }): Observable<{ inserted: number }> {
        return this.http.post<{ inserted: number }>(`${this.apiBaseUrl}/transfer`, body)
            .pipe(catchError(this.handleError.bind(this)));
    }

    // generate DDL
    generateDdl(source: string, selectSql: string, targetEngine: string, tableName: string): Observable<{ ddl: string }> {
        return this.http.post<{ ddl: string }>(`${this.apiBaseUrl}/ddl`, { source, selectSql, targetEngine, tableName })
            .pipe(catchError(this.handleError.bind(this)));
    }

    // table exists
    tableExists(identifier: string, table: string): Observable<{ exists: boolean }> {
        return this.http.get<{ exists: boolean }>(`${this.apiBaseUrl}/${identifier}/table-exists?table=${encodeURIComponent(table)}`)
            .pipe(catchError(this.handleError.bind(this)));
    }

    // execute DDL
    executeDdl(identifier: string, ddl: string): Observable<{ applied: boolean; updateCount: number }> {
        return this.http.post<{ applied: boolean; updateCount: number }>(`${this.apiBaseUrl}/${identifier}/execute-ddl`, { ddl })
            .pipe(catchError(this.handleError.bind(this)));
    }

    // start async transfer
    startTransfer(body: { source: string; target: string; selectSql: string; targetTable: string; mode?: string; batchSize?: number; mapping?: any[] }): Observable<{ transferId: string }> {
        return this.http.post<{ transferId: string }>(`${this.apiBaseUrl}/transfer/start`, body)
            .pipe(catchError(this.handleError.bind(this)));
    }

    // poll status
    getTransferStatus(id: string): Observable<{ state: string; processed: number; inserted: number; error?: string }> {
        return this.http.get<{ state: string; processed: number; inserted: number; error?: string }>(`${this.apiBaseUrl}/transfer/status/${id}`)
            .pipe(catchError(this.handleError.bind(this)));
    }

    // cancel
    cancelTransfer(id: string): Observable<{ canceled: boolean }> {
        return this.http.post<{ canceled: boolean }>(`${this.apiBaseUrl}/transfer/cancel/${id}`, {})
            .pipe(catchError(this.handleError.bind(this)));
    }

    // remove db
    removeDatabase(identifier: string): Observable<string> {
        return this.http.delete(`${this.apiBaseUrl}/remove-database/${identifier}`, { responseType: 'text' })
            .pipe(
                catchError(this.handleError.bind(this))
            );
    }

    // send alert
    sendAlert(identifier: string, recipientEmail: string, subject: string, body: string = "No specific message provided."): Observable<string> {
        const payload = {
            recipientEmail: recipientEmail,
            subject: subject,
            body: body
        };
        return this.http.post(`${this.apiBaseUrl}/${identifier}/send-alert`, payload, { responseType: 'text' })
            .pipe(
                catchError(this.handleError.bind(this))
            );
    }

    // restart pool
    restartDatabase(identifier: string): Observable<string> {
        return this.http.post(`${this.apiBaseUrl}/${identifier}/restart`, {}, { responseType: 'text' })
            .pipe(
                catchError(this.handleError.bind(this))
            );
    }
 
    // start DB server
    startDatabaseServer(identifier: string): Observable<string> {
        return this.http.post(`${this.apiBaseUrl}/${identifier}/start-server`, {}, { responseType: 'text' })
            .pipe(
                catchError(this.handleError.bind(this))
            );
    }

    // server log (one)
    getServerLog(identifier: string): Observable<string> {
        return this.http.get(`${this.apiBaseUrl}/${identifier}/server-log`, { responseType: 'text' })
            .pipe(catchError(this.handleError.bind(this)));
    }

    // server logs (all)
    getAllServerLogs(): Observable<{ [key: string]: string }> {
        return this.http.get<{ [key: string]: string }>(`${this.apiBaseUrl}/all-server-logs`)
            .pipe(catchError(this.handleError.bind(this)));
    }

    // http error handler
    private handleError(error: HttpErrorResponse) {
        let userMessage: string;

        // client/network
        if (error.error instanceof ErrorEvent) {
            userMessage = `Network error: ${error.error.message}. Please check your internet connection.`;
        } else {
            console.error(
                `Backend returned code ${error.status}, ` +
                `body was: ${error.error}`
            );

            const backendErrorDetail = error.error || error.statusText;

            switch (error.status) {
                case 0:
                    userMessage = `Could not connect to the backend server. Please ensure your Spring Boot application is running on ${this.apiBaseUrl}.`;
                    break;
                case 400:
                    userMessage = `Bad Request: ${backendErrorDetail}. Please check your input details.`;
                    break;
                case 401:
                    userMessage = `Authentication required: You are not authorized to perform this action. Please log in.`;
                    break;
                case 403:
                    userMessage = `Access Denied: ${backendErrorDetail}. You do not have permission to perform this action.`;
                    break;
                case 404:
                    userMessage = `Resource Not Found: ${backendErrorDetail}. The requested item or endpoint does not exist.`;
                    break;
                case 409:
                    userMessage = `Conflict: ${backendErrorDetail}. This resource already exists or there's a conflict.`;
                    break;
                case 500:
                    userMessage = `Internal Server Error: ${backendErrorDetail}. Something went wrong on the server. Please try again later.`;
                    break;
                default:
                    userMessage = `An unexpected error occurred (Status: ${error.status}): ${backendErrorDetail}.`;
                    break;
            }
        }
        // throw
        return throwError(() => new Error(userMessage));
    }
       triggerNlpAnalysis(): Observable<any> {
        return this.http.post(`/api/analysis/trigger`, {}, { responseType: 'json' })
            .pipe(catchError(this.handleError.bind(this)));
    }

    // enhanced NLP analysis
    runEnhancedAnalysis(logLevel: string = 'ERROR', limit: number = 1000, topicMargin: number = 0.0): Observable<any> {
        const params = new URLSearchParams({ logLevel: logLevel || 'ERROR', limit: String(limit || 1000), topicMargin: String(topicMargin ?? 0) });
        return this.http.post(`/api/analysis/enhanced?${params.toString()}`, {}, { responseType: 'json' })
            .pipe(catchError(this.handleError.bind(this)));
    }

    // topics/logs via proxy
    queryTopics(type: 'all_topics' | 'logs_with_topics' | 'topic_summary' = 'logs_with_topics'): Observable<any> {
        return this.http.get(`/api/analysis/topics?type=${type}`, { responseType: 'json' })
            .pipe(catchError(this.handleError.bind(this)));
    }

    // chat via proxy
    chatWithMistral(messages: string[] | string, context?: string): Observable<any> {
        const payload: any = { messages };
        if (context) payload.context = context;
        return this.http.post(`/api/analysis/chat`, payload, { responseType: 'json' })
            .pipe(catchError(this.handleError.bind(this)));
    }

    // SSE chat stream
    chatStream(messages: string[] | string, context?: string): Observable<string> {
        const payload: any = { messages };
        if (context) payload.context = context;
        const token = this.auth.getToken();
        return new Observable<string>((observer) => {
            const controller = new AbortController();
            const headers: Record<string, string> = {
                'Accept': 'text/event-stream',
                'Content-Type': 'application/json'
            };
            if (token) headers['Authorization'] = `Bearer ${token}`;
            fetch('/api/analysis/chat/stream', {
                method: 'POST',
                headers,
                body: JSON.stringify(payload),
                signal: controller.signal
            }).then(async (response) => {
                if (!response.ok || !response.body) {
                    throw new Error(`HTTP ${response.status}`);
                }
                const reader = response.body.getReader();
                const decoder = new TextDecoder('utf-8');
                let buffer = '';
                while (true) {
                    const { done, value } = await reader.read();
                    if (done) break;
                    buffer += decoder.decode(value, { stream: true });
                    // SSE chunks by blank line
                    let idx;
                    while ((idx = buffer.indexOf('\n\n')) !== -1) {
                        const rawEvent = buffer.slice(0, idx);
                        buffer = buffer.slice(idx + 2);
                        const lines = rawEvent.split(/\r?\n/);
                        let dataLines: string[] = [];
                        for (const line of lines) {
                            if (line.startsWith('data:')) {
                                dataLines.push(line.slice(5).trimStart());
                            }
                        }
                        if (dataLines.length === 0) continue;
                        const dataStr = dataLines.join('\n').trim();
                        if (!dataStr || dataStr === '[DONE]') continue;
                        // parse JSON or raw
                        let chunk = '';
                        try {
                            const obj = JSON.parse(dataStr);
                            if (obj.error) {
                                observer.error(new Error(obj.error));
                                controller.abort();
                                return;
                            }
                            chunk = obj.delta || obj.token || obj.content || obj.reply || obj.message || '';
                            // primitive-like
                            if (!chunk && typeof obj === 'string') chunk = obj;
                        } catch {
                            chunk = dataStr;
                        }
                        if (chunk) observer.next(chunk);
                    }
                }
                // flush remaining
                if (buffer) {
                    const b = buffer.trim();
                    if (b && b.startsWith('data:')) {
                        const rest = b.replace(/^data:\s*/m, '');
                        try {
                            const obj = JSON.parse(rest);
                            const chunk = obj.delta || obj.token || obj.content || obj.reply || obj.message || '';
                            if (chunk) observer.next(chunk);
                        } catch {
                            observer.next(rest);
                        }
                    }
                }
                observer.complete();
            }).catch((err) => {
                observer.error(err);
            });
            return () => controller.abort();
        });
    }

    // fetch errors (paged)
    fetchErrors(params: {
        from?: string;
        to?: string;
        topicId?: number;
        q?: string;
    sortBy?: 'time' | 'timestamp' | 'component' | 'serverType' | 'title' | 'confidence' | 'topicId';
        sortDir?: 'asc' | 'desc';
        page?: number;
        pageSize?: number;
    }): Observable<{ items: any[]; page: number; pageSize: number; total: number }>{
        const httpParams: any = {};
        if (params.from) httpParams.from = params.from;
        if (params.to) httpParams.to = params.to;
        if (params.topicId != null) httpParams.topicId = params.topicId;
        if (params.q) httpParams.q = params.q;
        // errors only
        httpParams.level = 'ERROR';
        if (params.sortBy) httpParams.sortBy = params.sortBy;
        if (params.sortDir) httpParams.sortDir = params.sortDir;
        httpParams.page = params.page ?? 1;
        httpParams.pageSize = params.pageSize ?? 25;
        return this.http.get<{ items: any[]; page: number; pageSize: number; total: number }>(`${this.errorsApiBase}`, { params: httpParams })
            .pipe(catchError(this.handleError.bind(this)));
    }

    // export CSV
    exportErrorsCsv(params: {
        from?: string;
        to?: string;
        topicId?: number;
        q?: string;
        sortBy?: 'time' | 'timestamp' | 'component' | 'serverType' | 'title' | 'confidence' | 'topicId';
        sortDir?: 'asc' | 'desc';
        limit?: number;
    }): Observable<Blob> {
        const httpParams: any = {};
        if (params.from) httpParams.from = params.from;
        if (params.to) httpParams.to = params.to;
        if (params.topicId != null) httpParams.topicId = params.topicId;
        if (params.q) httpParams.q = params.q;
        httpParams.level = 'ERROR';
        if (params.sortBy) httpParams.sortBy = params.sortBy;
        if (params.sortDir) httpParams.sortDir = params.sortDir;
        if (params.limit) httpParams.limit = params.limit;
        return this.http.get(`${this.errorsApiBase}/export`, { params: httpParams, responseType: 'blob' })
            .pipe(catchError(this.handleError.bind(this)));
    }

    // list topics
    fetchErrorTopics(limit: number = 100): Observable<any[]> {
        return this.http.get<any[]>(`${this.errorsApiBase}/topics`, { params: { limit } })
            .pipe(catchError(this.handleError.bind(this)));
    }

}
