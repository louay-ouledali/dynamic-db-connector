// src/app/app-routing.module.ts
import { NgModule } from '@angular/core';
import { RouterModule, Routes } from '@angular/router';
import { DashboardComponent } from './dashboard/dashboard.component';
import { ConnectionConfigComponent } from './connection-config/connection-config.component';
import { LoginComponent } from './login/login.component';
import { AuthGuard } from './auth.guard';
// NEW: Import the new components
import { UserManagementComponent } from './user-management/user-management.component';
import { ErrorManagementComponent } from './error-management/error-management.component';
import { InsightsComponent } from './insights/insights.component';
import { RoleGuard } from './role.guard';
import { ShellComponent } from './layout/shell.component';
import { UnauthorizedComponent } from './unauthorized/unauthorized.component';
import { DbTransferComponent } from './db-transfer/db-transfer.component';
import { SqlExplorerComponent } from './sql-explorer/sql-explorer.component';

const routes: Routes = [
    { path: 'login', component: LoginComponent },
    { path: 'unauthorized', component: UnauthorizedComponent },
    {
        path: '',
        component: ShellComponent,
        canActivate: [AuthGuard],
        children: [
            { path: 'dashboard', component: DashboardComponent },
            { path: 'connection-config', component: ConnectionConfigComponent },
            { path: 'insights', component: InsightsComponent },
            { path: 'sql-explorer', component: SqlExplorerComponent },
            { path: 'user-management', component: UserManagementComponent, canActivate: [RoleGuard], data: { roles: ['ROLE_ADMIN'] } },
            { path: 'error-management', component: ErrorManagementComponent, canActivate: [RoleGuard], data: { roles: ['ROLE_ADMIN'] } },
            { path: 'db-transfer', component: DbTransferComponent, canActivate: [RoleGuard], data: { roles: ['ROLE_ADMIN'] } },
            { path: '', redirectTo: '/dashboard', pathMatch: 'full' }
        ]
    },
    { path: '**', redirectTo: '/login' }
];

@NgModule({
    imports: [RouterModule.forRoot(routes)],
    exports: [RouterModule]
})
export class AppRoutingModule { }
