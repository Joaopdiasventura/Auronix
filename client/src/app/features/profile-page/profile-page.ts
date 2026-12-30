import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { email, form, maxLength, minLength, required } from '@angular/forms/signals';
import { Router, RouterLink } from '@angular/router';
import { AuthService } from '../../core/services/auth/auth.service';
import { UserService } from '../../core/services/user/user.service';
import { CustomInput } from '../../shared/components/ui/custom-input/custom-input';
import { PageHeader } from '../../shared/components/ui/page-header/page-header';
import { formatCurrency } from '../../shared/utils/format-currency';
import { formatDateTime } from '../../shared/utils/format-date-time';
import { httpErrorMessage } from '../../shared/utils/http-error-message';
import { firstValueFrom } from 'rxjs';
import {
  WebAuthnCredentialSummary,
  WebAuthnRequiresHttpsError,
  WebAuthnService,
} from '../../core/services/webauthn/webauthn.service';
import { WebAuthnBrowserService } from '../../core/services/webauthn/webauthn-browser.service';

interface ProfileFormValue {
  email: string;
  name: string;
}

@Component({
  selector: 'app-profile-page',
  imports: [CustomInput, PageHeader, RouterLink],
  templateUrl: './profile-page.html',
  styleUrl: './profile-page.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ProfilePage {
  private readonly authService = inject(AuthService);
  private readonly router = inject(Router);
  private readonly userService = inject(UserService);
  private readonly webAuthnService = inject(WebAuthnService);
  private readonly webAuthnBrowser = inject(WebAuthnBrowserService);

  protected readonly errorMessage = signal<string | null>(null);
  protected readonly isLoggingOut = signal(false);
  protected readonly isSaving = signal(false);
  protected readonly successMessage = signal<string | null>(null);
  protected readonly credentialError = signal<string | null>(null);
  protected readonly credentialMessage = signal<string | null>(null);
  protected readonly credentials = signal<WebAuthnCredentialSummary[]>([]);
  protected readonly isLoadingCredentials = signal(true);
  protected readonly hasLoadedCredentials = signal(false);
  protected readonly isRegisteringCredential = signal(false);
  protected readonly isCredentialPasswordFormOpen = signal(false);
  protected readonly credentialPasswordValue = signal({ password: '' });
  protected readonly revokingCredentialId = signal<string | null>(null);
  protected readonly credentialToRevokeId = signal<string | null>(null);
  protected readonly user = this.authService.data;
  protected readonly account = this.authService.account;

  private readonly profileFormValue = signal<ProfileFormValue>({
    email: this.user()?.email ?? '',
    name: this.user()?.name ?? '',
  });

  protected readonly balanceLabel = computed(() => formatCurrency(this.authService.balance()));
  protected readonly profileForm = form(this.profileFormValue, (schema) => {
    required(schema.name, { message: 'Digite seu nome' });
    minLength(schema.name, 2, { message: 'Digite um nome com pelo menos 2 caracteres' });
    maxLength(schema.name, 150, { message: 'Digite um nome com até 150 caracteres' });

    required(schema.email, { message: 'Digite um e-mail' });
    email(schema.email, { message: 'Digite um e-mail válido' });
  });
  protected readonly credentialPasswordForm = form(this.credentialPasswordValue, (schema) => {
    required(schema.password, { message: 'Digite sua senha atual' });
  });
  protected readonly userCreatedAt = computed(() => {
    const createdAt = this.user()?.createdAt;
    return createdAt ? formatDateTime(createdAt) : '-';
  });

  public constructor() {
    this.loadCredentials();
  }

  protected formatCredentialDate(value: string): string {
    return formatDateTime(value);
  }

  public async registerCredential(event: Event): Promise<void> {
    event.preventDefault();
    if (this.isRegisteringCredential()) return;
    if (this.credentialPasswordForm().invalid()) return;

    if (!this.credentialPasswordValue().password) return;
    this.credentialError.set(null);
    this.credentialMessage.set(null);
    if (!this.webAuthnBrowser.supportsWebAuthn()) {
      this.clearCredentialPassword();
      this.isCredentialPasswordFormOpen.set(false);
      this.credentialError.set('Este navegador não consegue cadastrar uma chave de acesso. Tente em outro navegador ou dispositivo.');
      return;
    }

    this.isRegisteringCredential.set(true);
    try {
      const optionsRequest = firstValueFrom(
        this.webAuthnService.registrationOptions(this.credentialPasswordValue().password),
      );
      this.clearCredentialPassword();
      const options = await optionsRequest;
      const credential = await this.webAuthnBrowser.createCredential(options);
      await firstValueFrom(this.webAuthnService.verifyRegistration(options.challengeId, credential));
      this.credentialMessage.set('Chave de acesso cadastrada. Ela pode confirmar transferências em revisão.');
      this.loadCredentials();
    } catch (error: unknown) {
      if (error instanceof WebAuthnRequiresHttpsError) {
        this.credentialError.set(error.message);
      } else if (this.isIncorrectPassword(error)) {
        this.credentialError.set('Senha incorreta. Confira sua senha atual e tente novamente.');
      } else if (error instanceof DOMException && (error.name === 'NotAllowedError' || error.name === 'AbortError')) {
        this.credentialError.set('O cadastro da chave foi cancelado.');
      } else {
        const responseBody = this.responseBody(error);
        this.credentialError.set(httpErrorMessage(responseBody, 'Não foi possível cadastrar a chave de acesso.'));
      }
    } finally {
      this.clearCredentialPassword();
      this.isCredentialPasswordFormOpen.set(false);
      this.isRegisteringCredential.set(false);
    }
  }

  public openCredentialPasswordForm(): void {
    this.credentialError.set(null);
    this.credentialPasswordValue.set({ password: '' });
    this.isCredentialPasswordFormOpen.set(true);
  }

  public cancelCredentialRegistration(): void {
    this.clearCredentialPassword();
    this.isCredentialPasswordFormOpen.set(false);
  }

  protected requestCredentialRevocation(credentialId: string): void {
    if (this.revokingCredentialId()) return;
    this.credentialError.set(null);
    this.credentialMessage.set(null);
    this.credentialToRevokeId.set(credentialId);
  }

  protected cancelCredentialRevocation(): void {
    if (this.revokingCredentialId()) return;
    this.credentialToRevokeId.set(null);
  }

  protected confirmCredentialRevocation(): void {
    const credentialId = this.credentialToRevokeId();
    if (!credentialId || this.revokingCredentialId()) return;

    this.revokingCredentialId.set(credentialId);
    this.webAuthnService.revokeCredential(credentialId).subscribe({
      next: () => {
        this.credentialMessage.set('Chave de acesso revogada.');
        this.revokingCredentialId.set(null);
        this.credentialToRevokeId.set(null);
        this.loadCredentials();
      },
      error: ({ error }) => {
        this.credentialError.set(httpErrorMessage(error, 'Não foi possível revogar a chave de acesso.'));
        this.revokingCredentialId.set(null);
        this.credentialToRevokeId.set(null);
      },
    });
  }

  private loadCredentials(): void {
    this.isLoadingCredentials.set(true);
    this.webAuthnService.findCredentials().subscribe({
      next: (credentials) => {
        this.credentials.set(credentials);
        this.hasLoadedCredentials.set(true);
        this.isLoadingCredentials.set(false);
      },
      error: ({ error }) => {
        this.credentialError.set(httpErrorMessage(error, 'Não foi possível carregar as chaves de acesso.'));
        this.isLoadingCredentials.set(false);
      },
    });
  }

  private clearCredentialPassword(): void {
    this.credentialPasswordValue.set({ password: '' });
  }

  private isIncorrectPassword(error: unknown): boolean {
    return typeof error === 'object' && error !== null && 'status' in error && error.status === 401;
  }

  private responseBody(error: unknown): unknown {
    return typeof error === 'object' && error !== null && 'error' in error ? error.error : error;
  }

  public logout(): void {
    if (this.isLoggingOut()) return;

    this.errorMessage.set(null);
    this.successMessage.set(null);
    this.isLoggingOut.set(true);

    this.userService.logout().subscribe({
      next: () => {
        this.authService.clear();
        this.isLoggingOut.set(false);
        this.router.navigate(['/user/login']);
      },
      error: ({ error }) => {
        this.errorMessage.set(httpErrorMessage(error, 'Não foi possível encerrar sua sessão'));
        this.isLoggingOut.set(false);
      },
    });
  }

  public save(event: Event): void {
    event.preventDefault();

    if (this.profileForm().invalid() || this.isSaving()) return;

    const currentUser = this.user();
    if (!currentUser) return;

    const name = this.profileFormValue().name.trim();
    const emailAddress = this.profileFormValue().email.trim();

    this.errorMessage.set(null);
    this.successMessage.set(null);
    this.isSaving.set(true);

    this.userService
      .update({
        email: emailAddress,
        name,
      })
      .subscribe({
        next: () => {
          const updatedUser = {
            ...currentUser,
            email: emailAddress,
            name,
          };

          this.authService.update(updatedUser);
          const account = this.account();
          if (account) this.authService.updateAccount({ ...account, user: updatedUser });
          this.successMessage.set('Perfil atualizado com sucesso');
          this.isSaving.set(false);
        },
        error: ({ error }) => {
          this.errorMessage.set(httpErrorMessage(error, 'Não foi possível atualizar o perfil'));
          this.isSaving.set(false);
        },
      });
  }
}
