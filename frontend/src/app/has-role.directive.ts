import { Directive, Input, OnDestroy, TemplateRef, ViewContainerRef } from '@angular/core';
import { AuthService } from './services/auth.service';
import { Subscription } from 'rxjs';

@Directive({ selector: '[appHasRole]', standalone: false })
export class HasRoleDirective implements OnDestroy {
  private currentRoles: string[] = [];
  private required: string[] = [];
  private sub: Subscription;

  constructor(private tpl: TemplateRef<any>, private vcr: ViewContainerRef, private auth: AuthService) {
    this.currentRoles = this.auth.getUserRoles();
    this.sub = this.auth.user$.subscribe(user => {
      this.currentRoles = user?.roles || [];
      this.updateView();
    });
  }

  @Input()
  set appHasRole(roles: string[] | string) {
    this.required = Array.isArray(roles) ? roles : [roles];
    this.updateView();
  }

  private updateView() {
    const ok = !!this.currentRoles?.length && (!this.required.length || this.required.some(r => this.currentRoles.includes(r)));
    this.vcr.clear();
    if (ok) this.vcr.createEmbeddedView(this.tpl);
  }

  ngOnDestroy(): void {
    this.sub?.unsubscribe();
  }
}
