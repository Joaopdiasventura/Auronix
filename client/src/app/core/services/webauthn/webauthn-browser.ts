import { WebAuthnChallengeOptions } from './webauthn.service';

interface CredentialDescriptorJson {
  id: string;
  type: 'public-key';
  transports?: string[];
}

interface CreationUserJson {
  id: string;
  name: string;
  displayName: string;
}

function decodeBase64Url(value: string): ArrayBuffer {
  const normalized = value.replace(/-/g, '+').replace(/_/g, '/');
  const padded = normalized.padEnd(Math.ceil(normalized.length / 4) * 4, '=');
  const binary = window.atob(padded);
  const bytes = Uint8Array.from(binary, (character) => character.charCodeAt(0));
  return bytes.buffer;
}

function encodeBase64Url(value: ArrayBuffer): string {
  const bytes = new Uint8Array(value);
  let binary = '';
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return window.btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '');
}

function decodeDescriptors(value: unknown): PublicKeyCredentialDescriptor[] | undefined {
  if (!Array.isArray(value)) return undefined;
  return value.map((item) => {
    const descriptor = item as CredentialDescriptorJson;
    return {
      id: decodeBase64Url(descriptor.id),
      type: descriptor.type,
      transports: descriptor.transports as AuthenticatorTransport[] | undefined,
    };
  });
}

function publicKeyCredential(credential: PublicKeyCredential): Record<string, unknown> {
  const response = credential.response;
  const encodedResponse: Record<string, unknown> = {
    clientDataJSON: encodeBase64Url(response.clientDataJSON),
  };

  if (response instanceof AuthenticatorAttestationResponse) {
    encodedResponse['attestationObject'] = encodeBase64Url(response.attestationObject);
    if (typeof response.getTransports === 'function') encodedResponse['transports'] = response.getTransports();
  } else if (response instanceof AuthenticatorAssertionResponse) {
    encodedResponse['authenticatorData'] = encodeBase64Url(response.authenticatorData);
    encodedResponse['signature'] = encodeBase64Url(response.signature);
    encodedResponse['userHandle'] = response.userHandle ? encodeBase64Url(response.userHandle) : null;
  } else {
    throw new Error('O navegador retornou uma resposta WebAuthn desconhecida.');
  }

  return {
    id: credential.id,
    rawId: encodeBase64Url(credential.rawId),
    type: credential.type,
    authenticatorAttachment: credential.authenticatorAttachment,
    clientExtensionResults: credential.getClientExtensionResults(),
    response: encodedResponse,
  };
}

export function supportsWebAuthn(): boolean {
  return typeof window !== 'undefined' && window.isSecureContext &&
    typeof PublicKeyCredential !== 'undefined' && typeof navigator.credentials !== 'undefined';
}

export async function createWebAuthnCredential(
  response: WebAuthnChallengeOptions,
): Promise<Record<string, unknown>> {
  const json = response.options.publicKey;
  const user = json['user'] as CreationUserJson;
  const publicKey: PublicKeyCredentialCreationOptions = {
    ...(json as unknown as PublicKeyCredentialCreationOptions),
    challenge: decodeBase64Url(String(json['challenge'])),
    user: { ...user, id: decodeBase64Url(user.id) },
    excludeCredentials: decodeDescriptors(json['excludeCredentials']),
  };
  const credential = await navigator.credentials.create({ publicKey });
  if (!(credential instanceof PublicKeyCredential)) throw new Error('A criação da chave foi cancelada.');
  return publicKeyCredential(credential);
}

export async function getWebAuthnCredential(
  response: WebAuthnChallengeOptions,
): Promise<Record<string, unknown>> {
  const json = response.options.publicKey;
  const publicKey: PublicKeyCredentialRequestOptions = {
    ...(json as unknown as PublicKeyCredentialRequestOptions),
    challenge: decodeBase64Url(String(json['challenge'])),
    allowCredentials: decodeDescriptors(json['allowCredentials']),
    userVerification: 'required',
  };
  const credential = await navigator.credentials.get({ publicKey });
  if (!(credential instanceof PublicKeyCredential)) throw new Error('A autenticação foi cancelada.');
  return publicKeyCredential(credential);
}
