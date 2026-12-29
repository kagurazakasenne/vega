export class ApiError extends Error {
  status: number;
  constructor(message: string, status: number) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
  }
}

type Options = Omit<RequestInit, 'body'> & { body?: unknown };

export async function api<T>(path: string, options: Options = {}): Promise<T> {
  const { body, headers: rawHeaders, ...rest } = options;
  const isForm = typeof FormData !== 'undefined' && body instanceof FormData;
  const method = (rest.method || (body !== undefined ? 'POST' : 'GET')).toUpperCase();
  const headers = new Headers(rawHeaders || {});
  if (body !== undefined && !isForm && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json');
  }
  if (method !== 'GET' && method !== 'HEAD') {
    headers.set('X-Requested-With', 'vega');
  }
  let res: Response;
  try {
    res = await fetch(`/api${path}`, {
      credentials: 'same-origin',
      ...rest,
      method,
      headers,
      body: body === undefined ? undefined : isForm ? (body as FormData) : JSON.stringify(body),
    });
  } catch {
    throw new ApiError('无法连接服务器，请检查网络后重试', 0);
  }
  if (res.status === 204) return undefined as T;
  const contentType = res.headers.get('content-type') || '';
  const data = contentType.includes('application/json') ? await res.json() : await res.text();
  if (!res.ok) {
    const message =
      typeof data === 'object' && data && 'error' in data
        ? String((data as { error: unknown }).error)
        : `请求失败（${res.status}）`;
    if (res.status === 401 && !path.startsWith('/auth/')) {
      window.dispatchEvent(new CustomEvent('vega:unauthorized'));
    }
    throw new ApiError(message, res.status);
  }
  return data as T;
}

/** URL of a stored image key (thumbnail / cover). Returns "" when key is empty. */
export function imageUrl(key?: string | null): string {
  if (!key) return '';
  return `/api/images/${key}`;
}
