import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { expect, it } from 'vitest';

const read = (path: string) =>
  readFileSync(new URL(`../${path}`, import.meta.url), 'utf8').replace(/\r\n/g, '\n');

// The Content-Security-Policy allows inline scripts by hash, so an edit of the theme script in
// index.html that forgets the hash would only show as a flash of the wrong theme, behind nginx.
it('the CSP allows exactly the inline scripts of index.html', () => {
  const scripts = [...read('index.html').matchAll(/<script>([\s\S]*?)<\/script>/g)].map((m) => m[1]);
  const hashes = scripts.map((s) => `'sha256-${createHash('sha256').update(s).digest('base64')}'`);

  const csp = /^add_header Content-Security-Policy "(.*)" always;$/m.exec(read('security-headers.conf'))?.[1];
  const scriptSrc = csp?.split('; ').find((d) => d.startsWith('script-src '));

  expect(scripts).toHaveLength(1);
  expect(scriptSrc).toBe(`script-src 'self' ${hashes.join(' ')}`);
});
