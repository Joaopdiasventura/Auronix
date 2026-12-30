import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { of, Subject, throwError } from 'rxjs';
import { configureAxe } from 'vitest-axe';
import { vi } from 'vitest';
import { AuthService } from '../../core/services/auth/auth.service';
import { UserService } from '../../core/services/user/user.service';
import { WebAuthnService } from '../../core/services/webauthn/webauthn.service';
import { WebAuthnBrowserService } from '../../core/services/webauthn/webauthn-browser.service';
import { ProfilePage } from './profile-page';

const axe = configureAxe({
  rules: {
    'color-contrast': { enabled: false },
  },
});

describe('ProfilePage', () => {
  let fixture: ComponentFixture<ProfilePage>;
  let router: Router;

  const authService = {
    clear: vi.fn(),
    account: signal({
      id: 'account-id',
      balance: 125000,
      user: {
        id: 'user-id',
        email: 'joao@auronix.com',
        name: 'Joao',
        createdAt: '2026-03-29T00:00:00.000Z',
      },
    }),
    balance: vi.fn(() => authService.account()?.balance ?? 0),
    data: signal({
      id: 'user-id',
      email: 'joao@auronix.com',
      name: 'Joao',
      createdAt: '2026-03-29T00:00:00.000Z',
    }),
    update: vi.fn(),
    updateAccount: vi.fn((account) => authService.account.set(account)),
  };

  const userService = {
    logout: vi.fn().mockReturnValue(of(void 0)),
    update: vi.fn().mockReturnValue(of(void 0)),
  };
  const webAuthnService = {
    findCredentials: vi.fn().mockReturnValue(of([])),
    registrationOptions: vi.fn(),
    verifyRegistration: vi.fn(),
    revokeCredential: vi.fn(),
  };
  const webAuthnBrowser = {
    supportsWebAuthn: vi.fn(() => true),
    createCredential: vi.fn(),
  };

  async function createComponent(): Promise<void> {
    await TestBed.configureTestingModule({
      imports: [ProfilePage],
      providers: [
        provideRouter([]),
        { provide: AuthService, useValue: authService },
        { provide: UserService, useValue: userService },
        { provide: WebAuthnService, useValue: webAuthnService },
        { provide: WebAuthnBrowserService, useValue: webAuthnBrowser },
      ],
    }).compileComponents();

    router = TestBed.inject(Router);
    vi.spyOn(router, 'navigate').mockResolvedValue(true);

    fixture = TestBed.createComponent(ProfilePage);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  beforeEach(() => {
    TestBed.resetTestingModule();
    vi.clearAllMocks();

    authService.data.set({
      id: 'user-id',
      email: 'joao@auronix.com',
      name: 'Joao',
      createdAt: '2026-03-29T00:00:00.000Z',
    });
    authService.account.set({
      id: 'account-id',
      balance: 125000,
      user: {
        id: 'user-id',
        email: 'joao@auronix.com',
        name: 'Joao',
        createdAt: '2026-03-29T00:00:00.000Z',
      },
    });
    userService.logout.mockReturnValue(of(void 0));
    userService.update.mockReturnValue(of(void 0));
    webAuthnService.findCredentials.mockReturnValue(of([]));
    webAuthnBrowser.supportsWebAuthn.mockReturnValue(true);
  });

  it('renders the account data', async () => {
    await createComponent();

    const nativeElement = fixture.nativeElement as HTMLElement;

    expect(nativeElement.textContent).toContain('Dados da conta');
    expect(nativeElement.textContent).toContain('joao@auronix.com');
  });

  it('saves the profile and updates the authenticated user', async () => {
    await createComponent();

    fillInput('name', '  Joao Silva  ');
    fillInput('email', 'joao.silva@auronix.com');

    const form = fixture.nativeElement.querySelector('form') as HTMLFormElement;
    form.dispatchEvent(new Event('submit'));
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(userService.update).toHaveBeenCalledWith({
      email: 'joao.silva@auronix.com',
      name: 'Joao Silva',
    });
    expect(authService.update).toHaveBeenCalledWith({
      id: 'user-id',
      email: 'joao.silva@auronix.com',
      name: 'Joao Silva',
      createdAt: '2026-03-29T00:00:00.000Z',
    });
    expect(authService.updateAccount).toHaveBeenCalledWith({
      id: 'account-id',
      balance: 125000,
      user: {
        id: 'user-id',
        email: 'joao.silva@auronix.com',
        name: 'Joao Silva',
        createdAt: '2026-03-29T00:00:00.000Z',
      },
    });
    expect((fixture.nativeElement as HTMLElement).textContent).toContain(
      'Perfil atualizado com sucesso',
    );
  });

  it('shows the loading state while the profile update is pending', async () => {
    const updateResponse$ = new Subject<void>();
    userService.update.mockReturnValue(updateResponse$.asObservable());

    await createComponent();

    fillInput('name', 'Joao Silva');
    fillInput('email', 'joao.silva@auronix.com');

    const form = fixture.nativeElement.querySelector('form') as HTMLFormElement;
    form.dispatchEvent(new Event('submit'));
    fixture.detectChanges();

    const button = fixture.nativeElement.querySelector(
      'button[type="submit"]',
    ) as HTMLButtonElement;

    expect(button.disabled).toBe(true);
    expect(button.textContent).toContain('Salvando perfil...');

    updateResponse$.next();
    updateResponse$.complete();
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(button.disabled).toBe(false);
  });

  it('shows the backend error message when saving fails', async () => {
    userService.update.mockReturnValue(
      throwError(() => ({
        error: {
          message: 'Não foi possível atualizar o perfil',
        },
      })),
    );

    await createComponent();

    fillInput('name', 'Joao Silva');
    fillInput('email', 'joao.silva@auronix.com');

    const form = fixture.nativeElement.querySelector('form') as HTMLFormElement;
    form.dispatchEvent(new Event('submit'));
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect((fixture.nativeElement as HTMLElement).textContent).toContain(
      'Não foi possível atualizar o perfil',
    );
  });

  it('requires the current password for passkey enrollment and clears it after rejection', async () => {
    webAuthnService.registrationOptions.mockReturnValue(
      throwError(() => ({ status: 401, error: { message: 'Email ou senha inválidos' } })),
    );

    await createComponent();
    const openButton = [...(fixture.nativeElement as HTMLElement).querySelectorAll('button')]
      .find((button) => button.textContent?.includes('Cadastrar chave de acesso'));
    openButton?.click();
    fixture.detectChanges();

    fillInput('credential-current-password', 'Password1!');
    const registrationForm = fixture.nativeElement.querySelector('.profile-security__registration') as HTMLFormElement;
    registrationForm.dispatchEvent(new Event('submit'));
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(webAuthnService.registrationOptions).toHaveBeenCalledWith('Password1!');
    expect((fixture.nativeElement as HTMLElement).textContent).toContain(
      'Senha incorreta. Confira sua senha atual e tente novamente.',
    );
    expect(fixture.nativeElement.querySelector('.profile-security__registration')).toBeNull();
  });

  it('shows an empty state that points to passkey registration', async () => {
    await createComponent();

    const security = fixture.nativeElement.querySelector('.profile-security') as HTMLElement;
    expect(security.textContent).toContain('Nenhuma chave de acesso cadastrada');
    expect(security.textContent).toContain('acima para começar');
    expect(security.querySelector('.profile-qr-card')).toBeNull();
    expect(security.querySelector('button.profile-security__register')).not.toBeNull();
  });

  it('shows formatted credential dates and a clear label when a key has not been used', async () => {
    const createdAt = '2026-03-29T00:00:00.000Z';
    const lastUsedAt = '2026-04-02T18:30:00.000Z';
    webAuthnService.findCredentials.mockReturnValue(of([
      { id: 'private-credential-id', createdAt, lastUsedAt },
      { id: 'unused-credential-id', createdAt, lastUsedAt: null },
    ]));

    await createComponent();

    const security = fixture.nativeElement.querySelector('.profile-security') as HTMLElement;
    const text = security.textContent ?? '';
    const dateTime = new Intl.DateTimeFormat('pt-BR', { dateStyle: 'medium', timeStyle: 'short' });
    expect(text).toContain('Criada em');
    expect(text).toContain(dateTime.format(new Date(createdAt)));
    expect(text).toContain(dateTime.format(new Date(lastUsedAt)));
    expect(text).toContain('Ainda não utilizada');
    expect(text).not.toContain('private-credential-id');
    expect(text).not.toContain('unused-credential-id');
  });

  it('announces credential loading and then shows the empty state', async () => {
    const credentialsResponse$ = new Subject<{ id: string; createdAt: string; lastUsedAt: string | null }[]>();
    webAuthnService.findCredentials.mockReturnValue(credentialsResponse$.asObservable());

    await createComponent();
    expect(fixture.nativeElement.querySelector('[role="status"]')?.textContent).toContain('Carregando chaves de acesso');
    expect(fixture.nativeElement.querySelector('.profile-security__empty')).toBeNull();

    credentialsResponse$.next([]);
    fixture.detectChanges();

    expect(fixture.nativeElement.querySelector('.profile-security__loading')).toBeNull();
    expect(fixture.nativeElement.querySelector('.profile-security__empty')).not.toBeNull();
  });

  it('shows a credential loading error without presenting it as an empty account', async () => {
    webAuthnService.findCredentials.mockReturnValue(
      throwError(() => ({ error: { message: 'Não foi possível carregar as chaves de acesso.' } })),
    );

    await createComponent();

    const security = fixture.nativeElement.querySelector('.profile-security') as HTMLElement;
    expect(security.querySelector('[role="alert"]')?.textContent).toContain('Não foi possível carregar');
    expect(security.querySelector('.profile-security__empty')).toBeNull();
    expect(security.querySelector('.profile-security__loading')).toBeNull();
  });

  it('runs the password-confirmed WebAuthn registration flow', async () => {
    const options = { challengeId: 'challenge-1', options: { publicKey: {} } };
    const createdCredential = { id: 'credential-result' };
    webAuthnService.registrationOptions.mockReturnValue(of(options));
    webAuthnService.verifyRegistration.mockReturnValue(of(void 0));
    webAuthnBrowser.createCredential.mockResolvedValue(createdCredential);

    await createComponent();
    const registerButton = [...(fixture.nativeElement as HTMLElement).querySelectorAll('button')]
      .find((button) => button.textContent?.includes('Cadastrar chave de acesso'));
    registerButton?.click();
    fixture.detectChanges();
    fillInput('credential-current-password', 'Password1!');

    const registrationForm = fixture.nativeElement.querySelector('.profile-security__registration') as HTMLFormElement;
    registrationForm.dispatchEvent(new Event('submit'));
    fixture.detectChanges();
    await fixture.whenStable();
    await vi.waitFor(() => expect(webAuthnService.verifyRegistration).toHaveBeenCalled());
    fixture.detectChanges();

    expect(webAuthnService.registrationOptions).toHaveBeenCalledWith('Password1!');
    expect(webAuthnBrowser.createCredential).toHaveBeenCalledWith(options);
    expect(webAuthnService.verifyRegistration).toHaveBeenCalledWith('challenge-1', createdCredential);
    expect(fixture.nativeElement.querySelector('[role="status"]')?.textContent).toContain('Chave de acesso cadastrada');
    expect(fixture.nativeElement.querySelector('.profile-security__registration')).toBeNull();
  });

  it('asks for confirmation before revoking a passkey', async () => {
    const credential = { id: 'private-credential-id', createdAt: '2026-03-29T00:00:00.000Z', lastUsedAt: null };
    webAuthnService.findCredentials.mockReturnValue(of([credential]));
    webAuthnService.revokeCredential.mockReturnValue(of(void 0));

    await createComponent();
    const getButton = (label: string): HTMLButtonElement =>
      [...(fixture.nativeElement as HTMLElement).querySelectorAll('button')]
        .find((button) => button.textContent?.trim().includes(label)) as HTMLButtonElement;

    getButton('Revogar').click();
    fixture.detectChanges();
    expect(webAuthnService.revokeCredential).not.toHaveBeenCalled();
    expect(fixture.nativeElement.querySelector('[role="group"]')?.textContent).toContain('Revogar esta chave de acesso?');

    getButton('Manter chave').click();
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[role="group"]')).toBeNull();
    expect(webAuthnService.revokeCredential).not.toHaveBeenCalled();

    getButton('Revogar').click();
    fixture.detectChanges();
    getButton('Sim, revogar').click();
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(webAuthnService.revokeCredential).toHaveBeenCalledWith('private-credential-id');
    expect(fixture.nativeElement.querySelector('[role="status"]')?.textContent).toContain('Chave de acesso revogada');
  });

  it('logs out the current user and redirects to the login page', async () => {
    await createComponent();

    fixture.componentInstance.logout();
    fixture.detectChanges();
    await fixture.whenStable();

    expect(userService.logout).toHaveBeenCalledTimes(1);
    expect(authService.clear).toHaveBeenCalledTimes(1);
    expect(router.navigate).toHaveBeenCalledWith(['/user/login']);
  });

  it('does not submit another save while the profile is already saving', async () => {
    await createComponent();

    fixture.componentInstance['isSaving'].set(true);
    fixture.componentInstance.save(new Event('submit'));

    expect(userService.update).not.toHaveBeenCalled();
  });

  it('has no critical accessibility violations in the profile page', async () => {
    await createComponent();

    const results = await axe(fixture.nativeElement as HTMLElement);
    expect(results.violations).toHaveLength(0);
  });

  function fillInput(id: string, value: string): void {
    const input = fixture.nativeElement.querySelector(`#${id}`) as HTMLInputElement;
    input.value = value;
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }
});
