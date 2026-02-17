// Hash-based router module

const routes = [];

export function onRoute(pattern, handler) {
  // Convert pattern like '#/tenants/:id/projects' to regex
  const paramNames = [];
  const regexStr = pattern.replace(/:([^/]+)/g, (_, name) => {
    paramNames.push(name);
    return '([^/]+)';
  });
  routes.push({ regex: new RegExp('^' + regexStr + '$'), paramNames, handler });
}

export function navigate(hash) {
  window.location.hash = hash;
}

export function start() {
  window.addEventListener('hashchange', dispatch);
  dispatch();
}

function dispatch() {
  const hash = window.location.hash || '#/login';
  for (const route of routes) {
    const match = hash.match(route.regex);
    if (match) {
      const params = {};
      route.paramNames.forEach((name, i) => {
        params[name] = match[i + 1];
      });
      route.handler(params);
      return;
    }
  }
  // No match — redirect to login
  navigate('#/login');
}
