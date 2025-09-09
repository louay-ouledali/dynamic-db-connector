// src/app/app.component.ts
import { Component, OnInit } from '@angular/core';
import { Router } from '@angular/router';
import { AuthService } from './services/auth.service';

@Component({
  selector: 'app-root',
  templateUrl: './app.component.html',
  styleUrls: ['./app.component.css'],
  standalone: false
})
export class AppComponent implements OnInit {
  title = 'Dynamic DB Connector';
  isLoggedIn = false;
  isAdmin = false;

  constructor(private authService: AuthService, private router: Router) { }

  ngOnInit(): void {
    this.updateAuthStatus();

    this.router.events.subscribe(() => {
      this.updateAuthStatus();
    });
  }

  updateAuthStatus(): void {
    this.isLoggedIn = this.authService.isLoggedIn();
    this.isAdmin = this.authService.isAdmin();
  }

  /**
   * UPDATED: This is the corrected logout method.
   * It now subscribes to the asynchronous logout call from AuthService.
   */
  logout(): void {
    this.authService.logout().subscribe({
      next: () => {
        // This code runs after the backend confirms the logout.
        this.updateAuthStatus(); // Update isLoggedIn and isAdmin flags
        this.router.navigate(['/login']);
        console.log("Logout successful on backend and frontend.");
      },
      error: err => {
        console.error('Backend logout failed, but proceeding with frontend logout as a fallback:', err);
        // As a safety measure, if the backend call fails, we still log the user out on the frontend.
        this.authService.clearLocalStorage();
        this.updateAuthStatus();
        this.router.navigate(['/login']);
      }
    });
  }
}
