import { Component } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { AuthService } from '../services/auth.service';
import { ToastService } from '../shared/toast.service';

@Component({
  selector: 'app-sql-explorer',
  templateUrl: './sql-explorer.component.html',
  styleUrls: ['./sql-explorer.component.css'],
  standalone: false
})
export class SqlExplorerComponent {
  identifier = '';
  query = 'SELECT TOP 100 * FROM fact_logs';
  result: any[] = [];
  columns: string[] = [];
  loading = false;
  error: string | null = null;
  isAdmin = false;
  identifiers: { id: string, type: string }[] = [];
  // paging
  page = 1;
  pageSize = 50;
  pageSizes = [25, 50, 100, 200, 500];

  constructor(private http: HttpClient, private auth: AuthService, private toastService: ToastService) {
    this.isAdmin = this.auth.isAdmin();
    this.loadIdentifiers();
  }

  loadIdentifiers() {
    this.http.get<any[]>(`/api/db-config/list-databases`).subscribe({
      next: (rows) => {
        this.identifiers = (rows || []).map(r => ({ id: r.identifier, type: r.connectorType }));
        if (!this.identifier && this.identifiers.length) {
          this.identifier = this.identifiers[0].id;
        }
      },
  error: () => { /* ignore */ }
    });
  }

  run() {
    this.error = null;
    if (!this.identifier) {
      this.error = 'Please choose a connection identifier';
      this.toastService.showError('Please choose a connection identifier');
      return;
    }
    const isSelect = this.isSelect(this.query);
    this.loading = true;
    if (!this.isAdmin) {
      // always backend (read-only + audit)
      this.http.post<any[]>(`/api/db-config/${encodeURIComponent(this.identifier)}/execute-query`, this.query, {
        headers: { 'Content-Type': 'text/plain' }
      }).subscribe({
        next: rows => {
          this.result = rows || [];
          this.columns = this.result.length ? Object.keys(this.result[0]) : [];
          this.loading = false;
          this.toastService.showSuccess('Query executed successfully');
          this.page = 1;
        },
        error: err => {
          const e = err?.error || {};
          let errorMessage = '';
          if (e && typeof e === 'object' && (e.error || e.sqlState || e.errorCode)) {
            const parts = [] as string[];
            if (e.error) parts.push(String(e.error));
            if (e.sqlState) parts.push(`SQLState=${e.sqlState}`);
            if (e.errorCode != null) parts.push(`Code=${e.errorCode}`);
            if (e.db) parts.push(`[${e.db}]`);
            errorMessage = parts.join(' | ');
          } else {
            errorMessage = err?.message || 'Query failed';
          }
          this.error = errorMessage;
          this.toastService.showError(errorMessage);
          this.loading = false;
        }
      });
    } else {
      // admin DDL path
      if (isSelect) {
        this.http.post<any[]>(`/api/db-config/${encodeURIComponent(this.identifier)}/execute-query`, this.query, {
          headers: { 'Content-Type': 'text/plain' }
        }).subscribe({
          next: rows => {
            this.result = rows || [];
            this.columns = this.result.length ? Object.keys(this.result[0]) : [];
            this.loading = false;
            this.toastService.showSuccess('Query executed successfully');
            this.page = 1;
          },
          error: err => {
            const e = err?.error || {};
            let errorMessage = '';
            if (e && typeof e === 'object' && (e.error || e.sqlState || e.errorCode)) {
              const parts = [] as string[];
              if (e.error) parts.push(String(e.error));
              if (e.sqlState) parts.push(`SQLState=${e.sqlState}`);
              if (e.errorCode != null) parts.push(`Code=${e.errorCode}`);
              if (e.db) parts.push(`[${e.db}]`);
              errorMessage = parts.join(' | ');
            } else {
              errorMessage = err?.message || 'Query failed';
            }
            this.error = errorMessage;
            this.toastService.showError(errorMessage);
            this.loading = false;
          }
        });
      } else {
        this.http.post(`/api/db-config/${encodeURIComponent(this.identifier)}/execute-update`, this.query, {
          headers: { 'Content-Type': 'text/plain' }, responseType: 'text'
        }).subscribe({
          next: msg => {
            const successMessage = typeof msg === 'string' ? msg : 'Executed successfully';
            this.toastService.showSuccess(successMessage);
            this.result = [];
            this.columns = [];
            this.loading = false;
          },
          error: err => {
            const e = err?.error || {};
            let errorMessage = '';
            if (typeof e === 'object' && (e.error || e.sqlState || e.errorCode)) {
              const parts = [] as string[];
              if (e.error) parts.push(String(e.error));
              if (e.sqlState) parts.push(`SQLState=${e.sqlState}`);
              if (e.errorCode != null) parts.push(`Code=${e.errorCode}`);
              if (e.db) parts.push(`[${e.db}]`);
              errorMessage = parts.join(' | ');
            } else {
              errorMessage = (typeof e === 'string' ? e : e?.error) || err?.message || 'Execution failed';
            }
            this.error = errorMessage;
            this.toastService.showError(errorMessage);
            this.loading = false;
          }
        });
      }
    }
  }

  // Pagination helpers
  // paging helpers
  get totalPages(): number {
    const total = this.result ? this.result.length : 0;
    return Math.max(1, Math.ceil(total / this.pageSize));
  }

  get showingFrom(): number {
    if (!this.result?.length) return 0;
    return (this.page - 1) * this.pageSize + 1;
  }

  get showingTo(): number {
    if (!this.result?.length) return 0;
    return Math.min(this.result.length, this.page * this.pageSize);
  }

  get pagedRows(): any[] {
    if (!this.result) return [];
    const start = (this.page - 1) * this.pageSize;
    return this.result.slice(start, start + this.pageSize);
  }

  changePageSize() {
    this.page = 1;
  }

  prevPage() {
    if (this.page > 1) this.page--;
  }

  nextPage() {
    if (this.page < this.totalPages) this.page++;
  }

  isSelect(sql: string): boolean {
    if (!sql) return false;
    return /^\s*with\s+|^\s*select\s+/i.test(sql);
  }

  format() {
    this.query = this.simpleFormat(this.query);
  }

  exportJson() {
    const blob = new Blob([JSON.stringify(this.result ?? [], null, 2)], { type: 'application/json' });
    this.downloadBlob(blob, 'result.json');
  }

  exportCsv() {
    const rows = this.result ?? [];
    const cols = this.columns ?? [];
    const esc = (v: any) => {
      const s = v == null ? '' : String(v);
      return /[",\n]/.test(s) ? '"' + s.replace(/"/g, '""') + '"' : s;
    };
    const header = cols.map(esc).join(',');
    const lines = rows.map(r => cols.map(c => esc(r[c])).join(','));
    const csv = [header, ...lines].join('\n');
    const blob = new Blob([csv], { type: 'text/csv;charset=utf-8;' });
    this.downloadBlob(blob, 'result.csv');
  }

  private downloadBlob(blob: Blob, filename: string) {
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = filename;
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
    URL.revokeObjectURL(url);
  }

  private simpleFormat(sql: string): string {
    if (!sql) return sql;
  // tiny formatter
    return sql
      .replace(/\s+/g, ' ')
      .replace(/\s*,\s*/g, ', ')
      .replace(/\(\s+/g, '(')
      .replace(/\s+\)/g, ')')
      .replace(/\s*;\s*$/g, ';')
      .trim();
  }
}
