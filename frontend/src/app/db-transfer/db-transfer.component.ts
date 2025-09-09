import { Component, OnDestroy, OnInit } from '@angular/core';
import { UserInputService } from '../services/user-input.service';
import { DatabaseStatusResponse } from '../database-status.interface';
import { ToastService } from '../shared/toast.service';

@Component({
  selector: 'app-db-transfer',
  templateUrl: './db-transfer.component.html',
  styleUrls: ['./db-transfer.component.css'],
  standalone: false
})
export class DbTransferComponent implements OnInit, OnDestroy {
  connections: DatabaseStatusResponse[] = [];
  source: string | null = null;
  target: string | null = null;

  selectSql = '';
  previewLimit = 200;
  previewRows: any[] = [];
  columns: string[] = [];
  // Column mapping for rename/reorder/select
  mapping: { sourceIndex: number; sourceName: string; targetName: string; include: boolean }[] = [];

  targetTable = '';
  mode: 'APPEND' | 'TRUNCATE' = 'APPEND';
  batchSize = 5000; // Fixed batch size for optimal performance

  // DDL
  ddlEngine = 'mysql';
  ddlSql = '';
  ddlVisible = false;

  // Async transfer state
  transferId: string | null = null;
  status: { state: string; processed: number; inserted: number; error?: string } | null = null;
  private statusTimer: any;

  // UI state
  showValidation = false;
  previewLoading = false;
  tableCheckLoading = false;
  transferStarting = false;

  // Error tracking
  lastError: { message: string; details?: string; timestamp: Date } | null = null;
  previewError: { message: string; details?: string } | null = null;
  transferError: { message: string; details?: string } | null = null;

  constructor(private api: UserInputService, private toastService: ToastService) {}

  ngOnInit(): void {
    this.api.listManagedDatabases().subscribe({
      next: (list) => this.connections = list,
      error: (err: any) => this.toast(err.message, 'error')
    });
  }

  ngOnDestroy(): void {
    if (this.statusTimer) clearInterval(this.statusTimer);
  }

  onSourceChange() {
    this.previewRows = [];
    this.columns = [];
  this.mapping = [];
  this.transferId = null;
  this.status = null;
  }

  preview() {
    if (!this.source || !this.selectSql) {
      this.showValidation = true;
      return;
    }

    // Validate that only SELECT statements are allowed
    const validationResult = this.validateSelectQuery(this.selectSql);
    if (!validationResult.isValid) {
      this.showValidation = true;
      this.previewError = { 
        message: validationResult.error,
        details: 'Only SELECT statements are allowed for data transfer operations.'
      };
      this.toast(validationResult.error, 'error');
      return;
    }
    
    this.previewLoading = true;
    this.clearErrors();
    
    this.api.executeQuery(this.source, this.selectSql, this.previewLimit).subscribe({
      next: (rows: any[]) => {
        this.previewRows = rows || [];
        this.columns = this.previewRows.length ? Object.keys(this.previewRows[0]) : [];
  // initialize mapping from columns, restore persisted if compatible
        const fresh = this.columns.map((name, idx) => ({ sourceIndex: idx + 1, sourceName: name, targetName: name, include: true }));
  const restored = this.restoreMapping();
        this.mapping = restored && this.isMappingCompatible(restored, this.columns)
          ? this.normalizeMapping(restored, this.columns)
          : fresh;
        // suggest a table name when possible
        if (!this.targetTable || !this.targetTable.trim().length) {
          const suggested = this.parseTableFromSelect(this.selectSql);
          if (suggested) this.targetTable = suggested;
        }
  this.persistMapping();
        this.toast(`Preview loaded (${this.previewRows.length} rows)`, 'success');
        this.previewLoading = false;
      },
      error: (err: any) => {
        this.handleDetailedError(err, 'Failed to preview data');
        this.previewLoading = false;
      }
    });
  }

  transfer() {
    if (!this.canStart) {
      this.showValidation = true;
      return;
    }

    // Validate that only SELECT statements are allowed
    const validationResult = this.validateSelectQuery(this.selectSql);
    if (!validationResult.isValid) {
      this.showValidation = true;
      this.transferError = { 
        message: validationResult.error,
        details: 'Data transfer operations require SELECT statements only.'
      };
      this.toast(validationResult.error, 'error');
      return;
    }
    
    this.transferStarting = true;
    this.clearErrors();
    
    const mapping = this.mapping
      .filter(m => m.include)
      .map(m => ({ sourceIndex: m.sourceIndex > 0 ? m.sourceIndex : (m.sourceIndex + 1), targetName: m.targetName, include: true }));
    const modeToSend = this.mode === 'TRUNCATE' ? 'TRUNCATE_INSERT' : 'APPEND';
    const body = {
  source: this.source!,
  target: this.target!,
      selectSql: this.selectSql,
      targetTable: this.targetTable,
      mode: modeToSend,
      batchSize: this.batchSize,
      mapping
    };
    this.api.startTransfer(body).subscribe({
      next: (res: any) => {
        this.transferId = res.transferId;
        this.toast('Transfer started successfully', 'success');
        this.pollStatus();
        this.transferStarting = false;
      },
      error: (err: any) => {
        this.handleDetailedError(err, 'Failed to start transfer');
        this.transferStarting = false;
      }
    });
  }

  pollStatus() {
    if (!this.transferId) return;
    if (this.statusTimer) clearInterval(this.statusTimer);
    this.statusTimer = setInterval(() => {
      if (!this.transferId) return;
      this.api.getTransferStatus(this.transferId).subscribe({
        next: (st) => {
          this.status = st;
          if (st.state === 'COMPLETED' || st.state === 'FAILED' || st.state === 'CANCELED') {
            clearInterval(this.statusTimer);
          }
        },
        error: () => {}
      });
    }, 1000);
  }

  cancelTransfer() {
    if (!this.transferId) return;
    this.api.cancelTransfer(this.transferId).subscribe({
      next: () => this.toast('Cancellation requested', 'success'),
      error: () => {}
    });
  }

  moveUp(i: number) {
    if (i <= 0) return;
    const t = this.mapping[i - 1];
    this.mapping[i - 1] = this.mapping[i];
    this.mapping[i] = t;
  this.reindex();
  }

  moveDown(i: number) {
    if (i >= this.mapping.length - 1) return;
    const t = this.mapping[i + 1];
    this.mapping[i + 1] = this.mapping[i];
    this.mapping[i] = t;
  this.reindex();
  }

  private reindex() {
  // Preserve original sourceIndex; only order of rows changes
  this.persistMapping();
  }

  openDdl() {
    if (!this.source || !this.selectSql || !this.targetTable) return;
    this.api.generateDdl(this.source, this.selectSql, this.ddlEngine, this.targetTable).subscribe({
      next: (res) => { this.ddlSql = (res.ddl || '').replace(/<EOL>/g, '\n'); this.ddlVisible = true; },
      error: (err) => this.toast(err.message, 'error')
    });
  }

  resetMapping() {
    // Recreate mapping from current columns order
    this.mapping = this.columns.map((name, idx) => ({ sourceIndex: idx + 1, sourceName: name, targetName: name, include: true }));
    this.persistMapping();
  }

  private normalizeMapping(saved: { sourceIndex: number; sourceName: string; targetName: string; include: boolean }[], cols: string[]) {
    if (!saved?.length) return saved;
    const minIdx = Math.min(...saved.map(m => m.sourceIndex || 0));
    const maxIdx = Math.max(...saved.map(m => m.sourceIndex || 0));
    // If indices look 0-based (min 0, max <= cols.length-1), convert to 1-based
    const looksZeroBased = minIdx === 0 && maxIdx <= cols.length - 1;
    return saved.map(m => ({ ...m, sourceIndex: looksZeroBased ? (m.sourceIndex + 1) : m.sourceIndex }));
  }

  private toast(msg: string, type: 'success' | 'error' | '') {
    // Use shared toast service
    if (type === 'error') {
      this.toastService.showError(msg);
    } else if (type === 'success') {
      this.toastService.showSuccess(msg);
    } else {
      this.toastService.showInfo(msg);
    }
  }

  // UX helpers
  get canStart(): boolean {
    if (!this.source || !this.target || !this.targetTable || !this.selectSql) return false;
    if (this.status?.state === 'RUNNING') return false;
    const included = this.mapping.filter(m => m.include);
    if (!included.length) return false;
  if (!included.every(m => !!(m.targetName && m.targetName.trim().length))) return false;
  if (this.hasDuplicateTargets) return false;
  return true;
  }

  onMappingChange() {
    this.persistMapping();
  }

  includeAll(v: boolean) {
    this.mapping = this.mapping.map(m => ({ ...m, include: v }));
    this.persistMapping();
  }

  copyDdl() {
    if (!this.ddlSql) return;
    if (navigator?.clipboard?.writeText) {
      navigator.clipboard.writeText(this.ddlSql).then(() => this.toast('DDL copied', 'success'));
    }
  }

  checkTableExists() {
    if (!this.target || !this.targetTable) return;
    
    this.tableCheckLoading = true;
    this.clearErrors();
    
    this.api.tableExists(this.target, this.targetTable).subscribe({
      next: (r) => {
        const message = r.exists 
          ? `Table '${this.targetTable}' exists on target database` 
          : `Table '${this.targetTable}' does not exist on target database`;
        if (r.exists) {
          this.toastService.showSuccess(message);
        } else {
          this.toastService.showWarning(message);
        }
        this.tableCheckLoading = false;
      },
      error: (err) => {
        this.handleDetailedError(err, 'Failed to check table existence');
        this.tableCheckLoading = false;
      }
    });
  }

  applyDdlToTarget() {
    if (!this.target || !this.ddlSql) return;
    this.api.executeDdl(this.target, this.ddlSql).subscribe({
      next: () => this.toast('DDL applied on target', 'success'),
      error: (err) => this.toast(err.message, 'error')
    });
  }

  private storageKey(): string {
    const base = `${this.source || ''}|${this.selectSql || ''}`;
    try { return 'dbTransferMapping:' + btoa(base); } catch { return 'dbTransferMapping:' + base; }
  }

  private persistMapping() {
    try {
      const payload = { columns: this.columns, mapping: this.mapping, targetTable: this.targetTable, ddlEngine: this.ddlEngine, batchSize: this.batchSize };
      localStorage.setItem(this.storageKey(), JSON.stringify(payload));
    } catch {}
  }

  private restoreMapping(): { sourceIndex: number; sourceName: string; targetName: string; include: boolean }[] | null {
    try {
      const raw = localStorage.getItem(this.storageKey());
      if (!raw) return null;
      const parsed = JSON.parse(raw);
      if (parsed?.mapping) {
        // Also restore minor settings
        if (parsed.targetTable) this.targetTable = parsed.targetTable;
        if (parsed.ddlEngine) this.ddlEngine = parsed.ddlEngine;
        if (parsed.batchSize) this.batchSize = parsed.batchSize;
        return parsed.mapping;
      }
    } catch {}
    return null;
  }

  private isMappingCompatible(saved: { sourceIndex: number; sourceName: string; targetName: string; include: boolean }[], cols: string[]): boolean {
    if (!saved || !cols?.length) return false;
    const savedSources = saved.map(m => m.sourceName);
    // compatible if same set of column names
    return savedSources.length === cols.length && savedSources.every((n, i) => n === cols[i]);
  }

  // Duplicate targets
  get hasDuplicateTargets(): boolean {
    const names = this.mapping.filter(m => m.include).map(m => (m.targetName || '').trim().toLowerCase()).filter(Boolean);
    const set = new Set(names);
    return set.size !== names.length;
  }

  // Suggest target table from SQL
  suggestTargetTable() {
    const t = this.parseTableFromSelect(this.selectSql || '');
    if (t) {
      this.targetTable = t;
      this.persistMapping();
      this.toast(`Target table set to '${t}'`, 'success');
    }
  }

  private parseTableFromSelect(sql: string): string | null {
    if (!sql) return null;
    const m = /\bfrom\s+([^\s,]+)\b/i.exec(sql);
    if (!m || !m[1]) return null;
    let token = m[1];
    token = token.replace(/^[`"\[]|[`"\]]$/g, '');
    const parts = token.split('.');
    let base = parts[parts.length - 1];
    base = base.replace(/[^\w$#]/g, '');
    return base || null;
  }

  // Helper Methods for Enhanced Error Handling
  private clearErrors() {
    // Clear any existing error states
    this.showValidation = false;
    this.previewError = null;
    this.transferError = null;
  }

  private handleDetailedError(error: any, defaultMessage: string) {
    let errorMessage = defaultMessage;
    let errorDetails = '';

    if (error?.error) {
      if (typeof error.error === 'string') {
        errorMessage = error.error;
      } else if (error.error.message) {
        errorMessage = error.error.message;
        errorDetails = error.error.details || '';
      }
    } else if (error?.message) {
      errorMessage = error.message;
    }

    // Set error state for UI display
    this.showValidation = true;
    if (defaultMessage.includes('preview')) {
      this.previewError = { message: errorMessage, details: errorDetails };
    } else if (defaultMessage.includes('Transfer')) {
      this.transferError = { message: errorMessage, details: errorDetails };
    }

    this.toast(errorMessage, 'error');
  }

  // Enhanced validation method with detailed error messages
  validateSelectQuery(query: string): { isValid: boolean; error: string } {
    if (!query || !query.trim()) {
      return { isValid: false, error: 'Query cannot be empty' };
    }
    
    const trimmedQuery = query.trim().toLowerCase();
    
    // Check if it starts with SELECT
    if (!trimmedQuery.startsWith('select')) {
      const firstWord = trimmedQuery.split(' ')[0].toUpperCase();
      return { 
        isValid: false, 
        error: `❌ ${firstWord} statements are not allowed. Only SELECT statements are permitted for data transfer operations.`
      };
    }

    // Check for dangerous keywords that shouldn't be in SELECT statements
    const dangerousKeywords = [
      { keyword: 'insert', message: 'INSERT operations are not allowed in data transfer queries' },
      { keyword: 'update', message: 'UPDATE operations are not allowed in data transfer queries' },
      { keyword: 'delete', message: 'DELETE operations are not allowed in data transfer queries' },
      { keyword: 'drop', message: 'DROP operations are not allowed in data transfer queries' },
      { keyword: 'create', message: 'CREATE operations are not allowed in data transfer queries' },
      { keyword: 'alter', message: 'ALTER operations are not allowed in data transfer queries' },
      { keyword: 'truncate', message: 'TRUNCATE operations are not allowed in data transfer queries' },
      { keyword: 'grant', message: 'GRANT operations are not allowed in data transfer queries' },
      { keyword: 'revoke', message: 'REVOKE operations are not allowed in data transfer queries' }
    ];
    
    for (const item of dangerousKeywords) {
      // Use word boundaries to avoid false positives (e.g., "selected" containing "select")
      const regex = new RegExp(`\\b${item.keyword}\\b`, 'i');
      if (regex.test(trimmedQuery)) {
        return { 
          isValid: false, 
          error: `❌ ${item.message}`
        };
      }
    }

    return { isValid: true, error: '' };
  }

  isValidSelectQuery(query: string): boolean {
    return this.validateSelectQuery(query).isValid;
  }
}
