import { Injectable } from '@angular/core';
import { BehaviorSubject, Observable } from 'rxjs';

export interface AppState {
  isLoading: boolean;
  error: string | null;
  databases: any[];
  currentUser: any;
  notifications: Notification[];
}

export interface Notification {
  id: string;
  type: 'success' | 'error' | 'warning' | 'info';
  message: string;
  timestamp: Date;
  autoClose?: boolean;
}

@Injectable({
  providedIn: 'root'
})
export class StateService {
  private state = new BehaviorSubject<AppState>({
    isLoading: false,
    error: null,
    databases: [],
    currentUser: null,
    notifications: []
  });

  state$ = this.state.asObservable();

  // Loading state management
  setLoading(loading: boolean): void {
    this.updateState({ isLoading: loading });
  }

  // Error state management
  setError(error: string | null): void {
    this.updateState({ error });
    if (error) {
      this.addNotification({
        id: Date.now().toString(),
        type: 'error',
        message: error,
        timestamp: new Date(),
        autoClose: false
      });
    }
  }

  // Notification management
  addNotification(notification: Notification): void {
    const currentState = this.state.value;
    const notifications = [...currentState.notifications, notification];
    this.updateState({ notifications });

    // Auto-remove notification after 5 seconds if autoClose is true
    if (notification.autoClose !== false) {
      setTimeout(() => {
        this.removeNotification(notification.id);
      }, 5000);
    }
  }

  removeNotification(id: string): void {
    const currentState = this.state.value;
    const notifications = currentState.notifications.filter(n => n.id !== id);
    this.updateState({ notifications });
  }

  // Database state management
  updateDatabases(databases: any[]): void {
    this.updateState({ databases });
  }

  // User state management
  updateUser(user: any): void {
    this.updateState({ currentUser: user });
  }

  // Generic state update method
  private updateState(partialState: Partial<AppState>): void {
    const currentState = this.state.value;
    this.state.next({ ...currentState, ...partialState });
  }

  // Selectors
  getState(): AppState {
    return this.state.value;
  }

  isLoading(): Observable<boolean> {
    return new Observable(observer => {
      this.state$.subscribe(state => observer.next(state.isLoading));
    });
  }
}
