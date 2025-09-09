// src/app/app.module.ts
import { NgModule } from '@angular/core';
import { BrowserModule } from '@angular/platform-browser';
import { HttpClientModule, HTTP_INTERCEPTORS } from '@angular/common/http';
import { FormsModule, ReactiveFormsModule } from '@angular/forms';
import { CommonModule } from '@angular/common';
import { BrowserAnimationsModule } from '@angular/platform-browser/animations';

import { AppRoutingModule } from './app-routing.module';
import { AppComponent } from './app.component';
import { ConnectionConfigComponent } from './connection-config/connection-config.component';
import { DashboardComponent } from './dashboard/dashboard.component';
import { LoginComponent } from './login/login.component';

import { authInterceptorProviders } from './auth.interceptor';

// NEW: Import the new components
import { UserManagementComponent } from './user-management/user-management.component';
import { ErrorManagementComponent } from './error-management/error-management.component';
import { InsightsComponent } from './insights/insights.component';
import { UnauthorizedComponent } from './unauthorized/unauthorized.component';
import { HasRoleDirective } from './has-role.directive';
import { ShellComponent } from './layout/shell.component';
import { DbTransferComponent } from './db-transfer/db-transfer.component';
import { SqlExplorerComponent } from './sql-explorer/sql-explorer.component';
import { ToastContainerComponent } from './shared/toast-container/toast-container.component';
import { ToastService } from './shared/toast.service';
import { SafeUrlPipe } from './safe-url.pipe';

@NgModule({
  declarations: [
    AppComponent,
    ConnectionConfigComponent,
    DashboardComponent,
    LoginComponent,
    // NEW: Declare the new components
    UserManagementComponent,
    ErrorManagementComponent,
    InsightsComponent,
    UnauthorizedComponent,
    HasRoleDirective,
    ShellComponent,
    DbTransferComponent,
    SqlExplorerComponent,
    ToastContainerComponent,
    SafeUrlPipe
  ],
imports: [
    BrowserModule,
    AppRoutingModule,
    HttpClientModule,
    FormsModule,
    ReactiveFormsModule,
    CommonModule,
    BrowserAnimationsModule
],
  providers: [
    authInterceptorProviders,
    ToastService
  ],
bootstrap: [AppComponent]
})
export class AppModule { }
