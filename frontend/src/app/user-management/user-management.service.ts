// src/app/user-management/user-management.service.ts
import { Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { User } from './user.interface';

@Injectable({
  providedIn: 'root'
})
export class UserManagementService {
  private apiUrl = '/api/users';

  constructor(private http: HttpClient) { }

  getUsers(): Observable<User[]> {
    return this.http.get<User[]>(this.apiUrl);
  }

  addUser(user: any): Observable<string> {
    return this.http.post(this.apiUrl, user, { responseType: 'text' });
  }

  deleteUser(username: string): Observable<string> {
    return this.http.delete(`${this.apiUrl}/${username}`, { responseType: 'text' });
  }
}
