import { Component, OnInit } from '@angular/core';
import { ToastService, Toast } from '../toast.service';
import { Observable } from 'rxjs';

@Component({
  selector: 'app-toast-container',
  template: `
    <div class="toast-container">
      <div *ngFor="let toast of toasts$ | async" 
           class="toast" 
           [class.toast-success]="toast.type === 'success'"
           [class.toast-error]="toast.type === 'error'"
           [class.toast-warning]="toast.type === 'warning'"
           [class.toast-info]="toast.type === 'info'">
        <div class="toast-content">
          <span class="toast-icon">{{toastService.getToastIcon(toast.type)}}</span>
          <span class="toast-message">{{toast.message}}</span>
          <button class="toast-close" (click)="toastService.removeToast(toast.id)">×</button>
        </div>
      </div>
    </div>
  `,
  styleUrls: ['./toast-container.component.css'],
  standalone: false
})
export class ToastContainerComponent implements OnInit {
  toasts$: Observable<Toast[]>;

  constructor(public toastService: ToastService) {
    this.toasts$ = this.toastService.toasts;
  }

  ngOnInit(): void {}
}
