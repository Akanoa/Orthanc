// WebAuthn registration and authentication module

// --- Base64URL helpers ---

function base64urlToBytes(base64url) {
  const base64 = base64url.replace(/-/g, '+').replace(/_/g, '/');
  const pad = base64.length % 4 === 0 ? '' : '='.repeat(4 - (base64.length % 4));
  const binary = atob(base64 + pad);
  return Uint8Array.from(binary, c => c.charCodeAt(0));
}

function bytesToBase64url(bytes) {
  const binary = String.fromCharCode(...new Uint8Array(bytes));
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

export function checkWebAuthnSupport() {
  return !!window.PublicKeyCredential;
}

export async function register() {
  const beginRes = await fetch('/webauthn/register/begin', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({}),
  });
  if (!beginRes.ok) {
    const err = await beginRes.json();
    throw new Error('Begin registration failed: ' + err.message);
  }
  const beginData = await beginRes.json();
  const creationOptions = beginData.publicKeyCredentialCreationOptions;
  const options = creationOptions.publicKey || creationOptions;

  options.challenge = base64urlToBytes(options.challenge);
  options.user.id = base64urlToBytes(options.user.id);
  if (options.excludeCredentials) {
    options.excludeCredentials = options.excludeCredentials.map(c => ({
      ...c,
      id: base64urlToBytes(c.id),
    }));
  }

  const credential = await navigator.credentials.create({ publicKey: options });

  const credentialData = {
    id: credential.id,
    rawId: bytesToBase64url(credential.rawId),
    type: credential.type,
    response: {
      attestationObject: bytesToBase64url(credential.response.attestationObject),
      clientDataJSON: bytesToBase64url(credential.response.clientDataJSON),
    },
    clientExtensionResults: credential.getClientExtensionResults(),
  };

  const finishRes = await fetch('/webauthn/register/finish', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      challengeId: beginData.challengeId,
      credential: credentialData,
    }),
  });
  if (!finishRes.ok) {
    const err = await finishRes.json();
    throw new Error('Finish registration failed: ' + err.message);
  }
  return finishRes.json();
}

export async function authenticate() {
  const beginRes = await fetch('/webauthn/authenticate/begin', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
  });
  if (!beginRes.ok) {
    const err = await beginRes.json();
    throw new Error('Begin authentication failed: ' + err.message);
  }
  const beginData = await beginRes.json();
  const requestOptions = beginData.publicKeyCredentialRequestOptions;
  const options = requestOptions.publicKey || requestOptions;

  options.challenge = base64urlToBytes(options.challenge);
  if (options.allowCredentials) {
    options.allowCredentials = options.allowCredentials.map(c => ({
      ...c,
      id: base64urlToBytes(c.id),
    }));
  }

  const assertion = await navigator.credentials.get({ publicKey: options });

  const assertionData = {
    id: assertion.id,
    rawId: bytesToBase64url(assertion.rawId),
    type: assertion.type,
    response: {
      authenticatorData: bytesToBase64url(assertion.response.authenticatorData),
      clientDataJSON: bytesToBase64url(assertion.response.clientDataJSON),
      signature: bytesToBase64url(assertion.response.signature),
      userHandle: assertion.response.userHandle
        ? bytesToBase64url(assertion.response.userHandle)
        : null,
    },
    clientExtensionResults: assertion.getClientExtensionResults(),
  };

  const finishRes = await fetch('/webauthn/authenticate/finish', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      challengeId: beginData.challengeId,
      credential: assertionData,
    }),
  });
  if (!finishRes.ok) {
    const err = await finishRes.json();
    throw new Error('Authentication failed: ' + err.message);
  }
  return finishRes.json();
}
