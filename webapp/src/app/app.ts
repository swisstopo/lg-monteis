import { Component, inject, signal } from '@angular/core';
import { MatIcon } from '@angular/material/icon';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import translationsEN from '@public/i18n/en.json';
import { WorkbenchComponent } from '@scion/workbench';
import { ToastComponent } from '@ui/toast/toast.component';
import { OAuthService } from 'angular-oauth2-oidc';

@Component({
  selector: 'app-root',
  imports: [WorkbenchComponent, MatIcon, ToastComponent, TranslatePipe],
  templateUrl: './app.html',
  styleUrl: './app.scss',
})
export class App {
  private readonly oauthService = inject(OAuthService);
  private readonly translate = inject(TranslateService);
  protected title = signal('MONTEIS');

  constructor() {
    this.translate.setTranslation('en', translationsEN);
    this.translate.setFallbackLang('en');
  }

  logout(): void {
    this.oauthService.logOut();
  }
}
