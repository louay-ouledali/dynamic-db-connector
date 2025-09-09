import { Component } from '@angular/core';
import { AuthService } from '../services/auth.service';
import { Router } from '@angular/router';

@Component({
  selector: 'app-shell',
  templateUrl: './shell.component.html',
  styleUrls: ['./shell.component.css'],
  standalone: false
})
export class ShellComponent {
  username: string | null = null;

  constructor(private auth: AuthService, private router: Router) {
    this.username = this.auth.getUsername();
    this.auth.user$.subscribe(u => this.username = u?.username ?? null);
  }

  logout() {
    this.auth.logout().subscribe({
      next: () => this.router.navigate(['/login']),
      error: () => this.router.navigate(['/login'])
    });
  }
}
