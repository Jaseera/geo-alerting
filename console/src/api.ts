import type { Problem } from './types';

let token: string | null = sessionStorage.getItem('token');
let onUnauthorized: () => void = () => {};

export function setToken(t: string | null): void {
  token = t;
  if (t) sessionStorage.setItem('token', t); else sessionStorage.removeItem('token');
}
export function getToken(): string | null { return token; }
export function setUnauthorizedHandler(f: () => void): void { onUnauthorized = f; }

export class ApiError extends Error {
  constructor(public readonly status: number, public readonly problem: Problem | null) {
    super(problem?.detail ?? problem?.title ?? `HTTP ${status}`);
  }
  get code(): string | undefined { return this.problem?.code; }
}

// Same origin only: the console never calls another host.
export async function api<T>(path: string, init: RequestInit = {}): Promise<T> {
  const headers = new Headers(init.headers);
  if (token) headers.set('Authorization', `Bearer ${token}`);
  if (init.body && !headers.has('Content-Type')) headers.set('Content-Type', 'application/json');
  const res = await fetch(path, { ...init, headers });
  if (!res.ok) {
    let problem: Problem | null = null;
    try { problem = (await res.json()) as Problem; } catch { /* not JSON */ }
    if (res.status === 401 && path !== '/api/v1/auth/login') onUnauthorized();
    throw new ApiError(res.status, problem);
  }
  return (await res.json()) as T;
}
