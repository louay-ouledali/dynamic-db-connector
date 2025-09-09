// src/app/login/login.component.ts
import { Component, OnInit } from '@angular/core';
import { Router } from '@angular/router';
import { AuthService } from '../services/auth.service';
import { ToastService } from '../shared/toast.service';

@Component({
  selector: 'app-login',
  templateUrl: './login.component.html',
  styleUrls: ['./login.component.css'],
  standalone: false // Correct: Not standalone
})
export class LoginComponent implements OnInit {
  username = '';
  password = '';

  constructor(private authService: AuthService, private router: Router, private toastService: ToastService) { }

  ngOnInit(): void {
    // If already logged in, redirect to dashboard
    if (this.authService.isLoggedIn()) {
      this.router.navigate(['/dashboard']);
    }
  }

  /**
   * Handles the login form submission.
   * Calls AuthService to authenticate and navigates on success.
   */
  onSubmit(): void {
    this.authService.login(this.username, this.password).subscribe({
      next: data => {
        console.log('Login successful:', data);
        this.toastService.showSuccess('Login successful! Welcome back.');
        // Navigate to the main application page (e.g., connection config list)
        this.router.navigate(['/connection-config']);
      },
      error: err => {
        console.error('Login failed:', err);
        // Display a user-friendly error message using toast
        const errorMessage = 'Login Failed! ' + (err.error.message || err.statusText || 'Unknown error');
        this.toastService.showError(errorMessage);
      }
    });
  }
}
