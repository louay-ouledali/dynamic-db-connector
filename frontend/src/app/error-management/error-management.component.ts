import { Component, OnInit, OnDestroy, ViewChild, ElementRef, AfterViewChecked } from '@angular/core';
import { UserInputService } from '../services/user-input.service';
import { ToastService } from '../shared/toast.service';
import { environment } from '../../environments/environment';
import { DomSanitizer, SafeResourceUrl } from '@angular/platform-browser';

@Component({
  selector: 'app-error-management',
  templateUrl: './error-management.component.html',
  styleUrls: ['./error-management.component.css'],
  standalone: false // not standalone
})
export class ErrorManagementComponent implements OnInit, OnDestroy, AfterViewChecked {

  @ViewChild('chatMessagesContainer') private chatContainer!: ElementRef;
  @ViewChild('powerbiIframe') powerbiIframe?: ElementRef;
  private shouldScrollDown = false;

  loading = false;
  message = '';
  messageType: 'success' | 'error' | 'info' = 'info';
  // PowerBI
  powerBiUrl: SafeResourceUrl | null = null;
  showDashboard: boolean = true; // toggle
  // chat
  selectedRow: any | null = null;
  chatOpen = false;
  chatInput = '';
  chatMessages: { role: 'user' | 'assistant'; text: string }[] = [];
  isChatLoading = false;
  private typingTimer: any = null;
  private typingSpeedMs = 12; // typing speed
  private chatSub: any = null;
  streamEnabled = true; // stream toggle
  // analysis
  isAnalyzing = false;

  // filters/paging
  filter = {
    from: '',
    to: '',
    topicId: null as number | null,
    q: ''
  };
  topics: any[] = []; // for filter
  common: any[] = [];
  page = 1;
  pageSize = 25;
  sortBy: 'time' | 'timestamp' | 'serverType' | 'title' | 'confidence' | 'topicId' = 'timestamp';
  sortDir: 'asc' | 'desc' = 'desc';
  total = 0;
  items: any[] = [];

  get totalPages(): number {
    if (!this.total || !this.pageSize) return 1;
    return Math.ceil(this.total / this.pageSize);
  }

  constructor(
    private userInputService: UserInputService,
    private toastService: ToastService,
    private sanitizer: DomSanitizer
  ) { }

  ngOnInit(): void {
    this.loadErrors();
    this.userInputService.fetchErrorTopics(200).subscribe({
      next: (t) => this.topics = Array.isArray(t) ? t : [],
      error: () => { /* silent */ }
    });
    this.chatOpen = false;
    this.selectedRow = null;
    this.initializePowerBI();
  }
  
  initializePowerBI(): void {
    try {
      const config = environment.powerBi?.errorManagement;
      
      if (!config) {
        console.warn('Power BI configuration for Error Management not found');
        return;
      }

  // iframe approach
      if (config.iframeUrl) {
        this.powerBiUrl = this.sanitizer.bypassSecurityTrustResourceUrl(config.iframeUrl);
        setTimeout(() => {
          this.hideNavigationElements();
        }, 2000);
        return;
      }
      
    } catch (err: any) {
      console.error('Power BI initialization error:', err);
    }
  }
  
  hideNavigationElements(): void {
    try {
      if (this.powerbiIframe?.nativeElement) {
        const iframe = this.powerbiIframe.nativeElement;
        
        iframe.onload = () => {
          try {
            const iframeDoc = iframe.contentDocument || iframe.contentWindow?.document;
            if (iframeDoc) {
              const navElements = iframeDoc.querySelectorAll('.navbar, .footer, [id*="navigation"], [class*="navigation"]');
              navElements.forEach((el: any) => {
                el.style.display = 'none';
              });
            }
          } catch (e) {
            console.warn('Could not access iframe content due to same-origin policy', e);
          }
        };
      }
    } catch (err) {
      console.warn('Error trying to hide navigation elements:', err);
    }
  }
  
  toggleDashboard(): void {
    this.showDashboard = !this.showDashboard;
  }

  ngAfterViewChecked(): void {
    if (this.shouldScrollDown) {
      this.scrollToBottom();
      this.shouldScrollDown = false;
    }
  }

  private scrollToBottom(): void {
    try {
      if (this.chatContainer) {
        this.chatContainer.nativeElement.scrollTop = this.chatContainer.nativeElement.scrollHeight;
      }
    } catch (err) {
      // ignore
    }
  }

  private setLoading(isLoading: boolean): void {
    this.loading = isLoading;
  }

  private setMessage(msg: string, type: 'success' | 'error' | 'info', duration: number = 7000): void {
    // toast
    if (type === 'error') {
      this.toastService.showError(msg);
    } else if (type === 'success') {
      this.toastService.showSuccess(msg);
    } else {
      this.toastService.showInfo(msg);
    }
  }

  onSelectRow(row: any): void {
    console.log('Row selected:', row);
    this.selectedRow = row;
    this.chatOpen = true;
    this.chatMessages = [];
    this.chatInput = '';
    this.isChatLoading = false;
    this.toastService.showInfo(`Selected error log from ${this.formatTimestamp(row.timestamp)}`);
  }

  sendChat(): void {
    const text = this.chatInput?.trim();
    if (!text) return;
    this.chatMessages.push({ role: 'user', text });
    this.chatInput = '';
    this.shouldScrollDown = true;
    // build context
    const r = this.selectedRow;
    const context = r ? `Log ID: ${r.log_id}\n` +
      `Timestamp: ${r.timestamp}\n` +
      `Level: ${r.log_level}\n` +
      `Server Type: ${r.server_type}\n` +
      `Topic ID: ${r.topic_id}\n` +
      `Topic Title: ${r.mistral_title}\n` +
      `Severity: ${r.mistral_severity}\n` +
      `Confidence: ${r.confidence_score}\n` +
      `Message:\n${r.message}` : '';
    this.isChatLoading = true;
    if (this.streamEnabled) {
      // stream
      const assistant = { role: 'assistant' as const, text: '' };
      this.chatMessages.push(assistant);
      this.shouldScrollDown = true;
      if (this.chatSub) { this.chatSub.unsubscribe?.(); this.chatSub = null; }
      this.chatSub = this.userInputService.chatStream([text], context).subscribe({
        next: (chunk: string) => {
          assistant.text += chunk;
          this.shouldScrollDown = true;
        },
        error: (err: any) => {
          this.isChatLoading = false;
          this.setMessage(`Chat failed: ${err.message || err}`, 'error');
        },
        complete: () => {
          this.isChatLoading = false;
          this.shouldScrollDown = true;
        }
      });
    } else {
      // non-streaming
      this.userInputService.chatWithMistral([text], context).subscribe({
        next: (res: any) => {
          const reply = res?.reply || JSON.stringify(res);
          this.isChatLoading = false;
          this.chatMessages.push({ role: 'assistant', text: reply });
          this.shouldScrollDown = true;
        },
        error: (err: any) => {
          this.isChatLoading = false;
          this.setMessage(`Chat failed: ${err.message}`, 'error');
        }
      });
    }
  }

  private typeReply(fullText: string): void {
    // clear timers
    if (this.typingTimer) {
      clearInterval(this.typingTimer);
      this.typingTimer = null;
    }
    const msg = { role: 'assistant' as const, text: '' };
    this.chatMessages.push(msg);
    let i = 0;
    const len = fullText?.length || 0;
    const step = () => {
      // smooth typing
      const chunkSize = len > 400 ? 3 : 1;
      const next = fullText.slice(i, i + chunkSize);
      msg.text += next;
      i += chunkSize;
      if (i >= len) {
        clearInterval(this.typingTimer);
        this.typingTimer = null;
      }
    };
    this.typingTimer = setInterval(step, this.typingSpeedMs);
  }

  ngOnDestroy(): void {
    if (this.typingTimer) {
      clearInterval(this.typingTimer);
      this.typingTimer = null;
    }
    if (this.chatSub) {
      this.chatSub.unsubscribe?.();
      this.chatSub = null;
    }
  }

  loadErrors(page: number = this.page): void {
    this.setLoading(true);
    console.log('Loading errors with params:', { 
      from: this.filter.from, 
      to: this.filter.to, 
      topicId: this.filter.topicId, 
      q: this.filter.q,
      sortBy: this.sortBy,
      sortDir: this.sortDir,
      page, 
      pageSize: this.pageSize 
    });
    
    this.userInputService.fetchErrors({
      from: this.filter.from || undefined,
      to: this.filter.to || undefined,
      topicId: this.filter.topicId ?? undefined,
      q: this.filter.q || undefined,
      sortBy: this.sortBy,
      sortDir: this.sortDir,
      page,
      pageSize: this.pageSize
    }).subscribe({
      next: (res) => {
        console.log('Received error data:', res);
        this.items = res.items || [];
        this.page = res.page || 1;
        this.pageSize = res.pageSize || this.pageSize;
        this.total = res.total || 0;
        console.log(`Loaded ${this.items.length} errors out of ${this.total} total`);
      },
      error: (err) => {
        console.error('Error loading data:', err);
        this.setMessage(`Failed to load errors: ${err.message}`, 'error');
      }
    }).add(() => this.setLoading(false));
  }

  applyFilters(): void {
    this.page = 1;
    this.loadErrors(1);
  }

  clearFilters(): void {
  this.filter = { from: '', to: '', topicId: null, q: '' };
    this.page = 1;
    this.loadErrors(1);
  }

  nextPage(): void { if (this.page * this.pageSize < this.total) { this.loadErrors(this.page + 1); } }
  prevPage(): void { if (this.page > 1) { this.loadErrors(this.page - 1); } }

  onChangePageSize(newSize: number): void {
    const s = Number(newSize) || 25;
    this.pageSize = Math.max(1, Math.min(200, s));
    this.page = 1;
    this.loadErrors(1);
  }

  closeChat(): void {
    this.chatOpen = false;
    this.selectedRow = null;
    this.chatMessages = [];
    this.chatInput = '';
    this.isChatLoading = false;
  }

  sendChatMessage(): void {
  this.sendChat();
  }

  openChat(row: any): void {
    this.selectedRow = row;
    this.chatOpen = true;
    this.chatMessages = [];
    this.chatInput = '';
    this.isChatLoading = false;
  }

  onTopicChange(topicId: number | null): void {
    this.filter.topicId = topicId;
    this.page = 1;
    this.loadErrors(1);
  }

  // run model
  runModelAnalysis(): void {
    if (this.isAnalyzing) return;
    this.isAnalyzing = true;
    this.userInputService.runEnhancedAnalysis('ERROR', 1000, 0.0).subscribe({
      next: (res) => {
        this.setMessage('Analysis triggered successfully.', 'success');
        // refresh
        this.loadErrors(this.page);
      },
      error: (err) => {
        this.setMessage(`Analysis failed: ${err.message}`, 'error');
      }
    }).add(() => this.isAnalyzing = false);
  }

  formatTimestamp(timestamp: any): string {
    if (!timestamp) return 'N/A';
    try {
      return new Date(timestamp).toLocaleString();
    } catch {
      return String(timestamp);
    }
  }

  truncateMessage(message: string, maxLength: number = 100): string {
    if (!message) return '';
    if (message.length <= maxLength) return message;
    return message.substring(0, maxLength) + '...';
  }

  get displayedRows(): any[] {
    return this.items;
  }

  exportCsv(): void {
    const params = {
      from: this.filter.from || undefined,
      to: this.filter.to || undefined,
      topicId: this.filter.topicId ?? undefined,
      q: this.filter.q || undefined,
      sortBy: this.sortBy,
      sortDir: this.sortDir,
      limit: 1000
    } as const;
    
    this.setLoading(true);
    this.userInputService.exportErrorsCsv(params).subscribe({
      next: (blob) => {
        const url = window.URL.createObjectURL(blob);
        const a = document.createElement('a');
        a.href = url;
        a.download = `errors_export_${new Date().toISOString().slice(0,19).replace(/[:T]/g,'-')}.csv`;
        document.body.appendChild(a);
        a.click();
        a.remove();
        window.URL.revokeObjectURL(url);
        this.setMessage('Export started. Check your downloads.', 'success');
      },
      error: (err) => this.setMessage(`Export failed: ${err.message}`, 'error')
    }).add(() => this.setLoading(false));
  }

  selectTopic(topic: any): void {
    console.log('Topic selected:', topic);
    this.filter.topicId = topic.topic_id;
    this.loadErrors(1);
  }

  getKeywordArray(keywords: string): string[] {
    if (!keywords) return [];
    return keywords.split(',').map(k => k.trim()).filter(k => k);
  }
}
