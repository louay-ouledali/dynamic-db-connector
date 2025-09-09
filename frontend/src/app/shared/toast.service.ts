import { Injectable } from '@angular/core';
import { BehaviorSubject } from 'rxjs';

export interface Toast {
  id: number;
  message: string;
  type: 'success' | 'error' | 'info' | 'warning';
  timestamp: number;
}

@Injectable({
  providedIn: 'root'
})
export class ToastService {
  private toasts$ = new BehaviorSubject<Toast[]>([]);
  private toastCounter = 0;

  public readonly toasts = this.toasts$.asObservable();

  showSuccess(message: string, duration: number = 5000) {
    this.addToast(message, 'success', duration);
  }

  showError(message: string, duration: number = 7000) {
    this.addToast(message, 'error', duration);
  }

  showWarning(message: string, duration: number = 6000) {
    this.addToast(message, 'warning', duration);
  }

  showInfo(message: string, duration: number = 5000) {
    this.addToast(message, 'info', duration);
  }

  private addToast(message: string, type: Toast['type'], duration: number) {
    const toast: Toast = {
      id: this.toastCounter++,
      message,
      type,
      timestamp: Date.now()
    };

    const currentToasts = this.toasts$.value;
    this.toasts$.next([...currentToasts, toast]);

    // Auto-remove toast after duration
    setTimeout(() => {
      this.removeToast(toast.id);
    }, duration);
  }

  removeToast(id: number) {
    const currentToasts = this.toasts$.value;
    this.toasts$.next(currentToasts.filter(toast => toast.id !== id));
  }

  getToastIcon(type: string): string {
    switch(type) {
      case 'success': return '✅';
      case 'error': return '❌';
      case 'warning': return '⚠️';
      case 'info': return 'ℹ️';
      default: return 'ℹ️';
    }
  }

  clear() {
    this.toasts$.next([]);
  }
}
