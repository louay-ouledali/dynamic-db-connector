import { Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';

@Injectable({ providedIn: 'root' })
export class DashboardService {
  private base = '/api/dashboard';
  constructor(private http: HttpClient) {}

  summary(): Observable<any> { return this.http.get(`${this.base}/summary`); }
  timeSeries(severity?: string, days: number = 30, server?: string): Observable<any[]> {
    const params: any = { days };
    if (severity) params.severity = severity;
    if (server) params.server = server;
    return this.http.get<any[]>(`${this.base}/time-series`, { params });
  }
  topTopics(limit: number = 10): Observable<any[]> {
    return this.http.get<any[]>(`${this.base}/top-topics`, { params: { limit } });
  }
  topServers(limit: number = 10): Observable<any[]> {
    return this.http.get<any[]>(`${this.base}/top-servers`, { params: { limit } });
  }
}
