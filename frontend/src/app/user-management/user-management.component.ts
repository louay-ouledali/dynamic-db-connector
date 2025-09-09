import { Component, OnInit, ViewChild, ElementRef, AfterViewInit } from '@angular/core';
import { FormBuilder, FormGroup, Validators } from '@angular/forms';
import { UserManagementService } from './user-management.service';
import { User } from './user.interface';
import { ToastService } from '../shared/toast.service';
import { environment } from '../../environments/environment';
import { DomSanitizer, SafeResourceUrl } from '@angular/platform-browser';

@Component({
  selector: 'app-user-management',
  templateUrl: './user-management.component.html',
  styleUrls: ['./user-management.component.css'],
  standalone: false // not standalone
})
export class UserManagementComponent implements OnInit, AfterViewInit {

  users: User[] = [];
  addUserForm: FormGroup;
  
  loading = false;
  message = '';
  messageType: 'success' | 'error' | 'info' = 'info';
  
  // PowerBI
  powerBiUrl: SafeResourceUrl | null = null;
  @ViewChild('powerbiIframe') powerbiIframe?: ElementRef;

  constructor(
    private fb: FormBuilder,
    private userManagementService: UserManagementService,
    private toastService: ToastService,
    private sanitizer: DomSanitizer
  ) {
    this.addUserForm = this.fb.group({
      username: ['', Validators.required],
      password: ['', [Validators.required, Validators.minLength(6)]],
      roleUser: [true], // Checkbox for ROLE_USER
  roleAdmin: [false]
    });
  }

  ngOnInit(): void {
    this.loadUsers();
    this.initializePowerBI();
  }
  
  ngAfterViewInit(): void {
    setTimeout(() => {
      this.hideNavigationElements();
    }, 2000);
  }
  
  initializePowerBI(): void {
    try {
      const config = environment.powerBi?.userManagement;
      
      if (!config) {
        throw new Error('Power BI configuration for User Management not found');
      }

  // iframe approach
      if (config.iframeUrl) {
        this.powerBiUrl = this.sanitizer.bypassSecurityTrustResourceUrl(config.iframeUrl);
        return;
      }
      
    } catch (err: any) {
      console.error('Power BI initialization error:', err);
    }
  }
  
  private hideNavigationElements(): void {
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

  loadUsers(): void {
    this.setLoading(true);
    this.userManagementService.getUsers().subscribe({
      next: (data: User[]) => {
        this.users = data;
        this.setLoading(false);
      },
      error: (err: any) => {
        this.setMessage(err.message || 'Failed to load users.', 'error');
        this.setLoading(false);
      }
    });
  }

  handleAddUser(): void {
    if (this.addUserForm.invalid) {
      this.setMessage('Please fill in all fields correctly.', 'error');
      return;
    }

    const formValue = this.addUserForm.value;
    const roles: string[] = [];
    if (formValue.roleUser) {
      roles.push('ROLE_USER');
    }
    if (formValue.roleAdmin) {
      roles.push('ROLE_ADMIN');
    }

    if (roles.length === 0) {
      this.setMessage('A user must have at least one role.', 'error');
      return;
    }

    const newUser = {
      username: formValue.username,
      password: formValue.password,
      roles: roles
    };

    this.setLoading(true);
    this.userManagementService.addUser(newUser).subscribe({
      next: (response: string) => {
  this.setMessage(response, 'success');
  this.loadUsers();
        this.addUserForm.reset({ roleUser: true, roleAdmin: false });
      },
      error: (err: any) => {
        this.setMessage(err.error || 'Failed to add user.', 'error');
      }
    }).add(() => this.setLoading(false));
  }

  handleDeleteUser(username: string): void {
    if (!confirm(`Are you sure you want to delete the user '${username}'? This action is permanent.`)) {
      return;
    }

    this.setLoading(true);
    this.userManagementService.deleteUser(username).subscribe({
      next: (response: string) => {
  this.setMessage(response, 'success');
  this.loadUsers();
      },
      error: (err: any) => {
        this.setMessage(err.error || `Failed to delete user '${username}'.`, 'error');
      }
    }).add(() => this.setLoading(false));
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
}
