// Login view — register/signin buttons with WebAuthn

import { register, authenticate, checkWebAuthnSupport } from '../webauthn.js';
import { navigate } from '../router.js';

export function renderLogin(app) {
  const supported = checkWebAuthnSupport();

  app.innerHTML = `
    <h1>Orthanc</h1>
    ${!supported ? '<div id="no-webauthn">Your browser does not support WebAuthn. Please use a modern browser.</div>' : ''}
    <div id="login-controls" ${!supported ? 'class="hidden"' : ''}>
      <button id="registerBtn" class="primary">Register</button>
      <button id="signinBtn">Sign in</button>
    </div>
    <div id="login-error" class="error"></div>
  `;

  if (!supported) return;

  app.querySelector('#registerBtn').addEventListener('click', async () => {
    clearError();
    disableButtons(true);
    try {
      await register();
      navigate('#/tenants');
    } catch (e) {
      showError(e.message);
    } finally {
      disableButtons(false);
    }
  });

  app.querySelector('#signinBtn').addEventListener('click', async () => {
    clearError();
    disableButtons(true);
    try {
      await authenticate();
      navigate('#/tenants');
    } catch (e) {
      showError(e.message);
    } finally {
      disableButtons(false);
    }
  });

  function showError(msg) {
    app.querySelector('#login-error').textContent = msg;
  }

  function clearError() {
    app.querySelector('#login-error').textContent = '';
  }

  function disableButtons(disabled) {
    app.querySelectorAll('button').forEach(b => b.disabled = disabled);
  }
}
