// Loaded by every page before its own scripts.
// 1. Sends the CSRF token (from the XSRF-TOKEN cookie) on every state-changing request.
// 2. Sends the user back to the start page when the server says the session is gone.
(function () {
  const originalFetch = window.fetch.bind(window);

  function csrfToken() {
    const match = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]+)/);
    return match ? decodeURIComponent(match[1]) : null;
  }

  window.fetch = async function (input, init = {}) {
    const method = (init.method || 'GET').toUpperCase();
    if (!['GET', 'HEAD', 'OPTIONS'].includes(method)) {
      const headers = new Headers(init.headers || {});
      const token = csrfToken();
      if (token) headers.set('X-XSRF-TOKEN', token);
      init = { ...init, headers };
    }
    const response = await originalFetch(input, init);
    const onLoginPage = /(^|\/)(index|login_\w+|signup)\.html$|\/$/.test(location.pathname);
    if (response.status === 401 && !onLoginPage) {
      sessionStorage.clear();
      location.href = 'index.html';
    }
    return response;
  };

  window.smartstoreLogout = async function () {
    try { await window.fetch('/api/auth/logout', { method: 'POST' }); } catch (e) { /* already gone */ }
    sessionStorage.clear();
    location.href = 'index.html';
  };
})();
