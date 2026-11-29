/**
 * Fractional order keys for the custom note order (issue #66) — the web's copy of the server's
 * `Notes/SortKeys.cs`, itself a port of the `fractional-indexing` npm package. A key between any two
 * others can always be made, so a moved note gets one new key and nothing else is renumbered.
 *
 * The web never sends a key: a move names the note's new neighbours and the server makes the key
 * it stores. This copy only places a note *optimistically* (a drop, a new note) until the server's
 * answer arrives, so it has to make the same key the server will or the card would jump; all three
 * ports are held to `keepITCore.Tests/SortKeyCases.json`, made by the reference package.
 *
 * Keys compare by code unit (`<` on strings), never `localeCompare`, which puts `a0` before `Zz`.
 */

const DIGITS = '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz';
const ZERO = DIGITS[0];
const SMALLEST_INTEGER = 'A' + ZERO.repeat(26);

/** Orders two keys by code unit; null (no key yet) sorts after every key. */
export function compareSortKeys(a: string | null | undefined, b: string | null | undefined): number {
  if (a == null || b == null) return a == null ? (b == null ? 0 : 1) : -1;
  return a < b ? -1 : a > b ? 1 : 0;
}

/**
 * A key strictly between `a` and `b`: null for `a` means "before everything", null for `b` "after
 * everything". Throws on a malformed key or when `a >= b`.
 */
export function keyBetween(a: string | null, b: string | null): string {
  if (a !== null) validate(a);
  if (b !== null) validate(b);
  if (a !== null && b !== null && a >= b) throw new Error(`${a} >= ${b}`);

  if (a === null) {
    if (b === null) return 'a' + ZERO;
    const ib = integerPart(b);
    const fb = b.slice(ib.length);
    if (ib === SMALLEST_INTEGER) return ib + midpoint('', fb);
    if (ib < b) return ib;
    const lower = decrement(ib);
    if (lower === null) throw new Error(`No key fits before ${b}`);
    return lower;
  }

  if (b === null) {
    const ia = integerPart(a);
    return increment(ia) ?? ia + midpoint(a.slice(ia.length), null);
  }

  const ia = integerPart(a);
  const fa = a.slice(ia.length);
  const ib = integerPart(b);
  if (ia === ib) return ia + midpoint(fa, b.slice(ib.length));
  const next = increment(ia);
  if (next === null) throw new Error(`No key fits after ${a}`);
  return next < b ? next : ia + midpoint(fa, null);
}

function midpoint(a: string, b: string | null): string {
  if (b !== null && a >= b) throw new Error(`${a} >= ${b}`);
  if (a.endsWith(ZERO) || (b !== null && b.endsWith(ZERO))) throw new Error('Trailing zero');

  if (b !== null) {
    // The common prefix, reading a short `a` as padded with zeros.
    let n = 0;
    while (n < b.length && (a[n] ?? ZERO) === b[n]) n++;
    if (n > 0) return b.slice(0, n) + midpoint(a.slice(n), b.slice(n));
  }

  const digitA = a ? DIGITS.indexOf(a[0]) : 0;
  const digitB = b !== null ? DIGITS.indexOf(b[0]) : DIGITS.length;
  if (digitB - digitA > 1) return DIGITS[Math.round(0.5 * (digitA + digitB))];
  if (b !== null && b.length > 1) return b.slice(0, 1);
  return DIGITS[digitA] + midpoint(a.slice(1), null);
}

function validate(key: string): void {
  if (!key) throw new Error('Empty key');
  for (const c of key) if (!DIGITS.includes(c)) throw new Error(`Invalid character in key: ${key}`);
  if (key === SMALLEST_INTEGER) throw new Error(`Invalid key: ${key}`);
  if (key.slice(integerPart(key).length).endsWith(ZERO)) throw new Error(`Trailing zero: ${key}`);
}

function integerLength(head: string): number {
  if (head >= 'a' && head <= 'z') return head.charCodeAt(0) - 'a'.charCodeAt(0) + 2;
  if (head >= 'A' && head <= 'Z') return 'Z'.charCodeAt(0) - head.charCodeAt(0) + 2;
  throw new Error(`Invalid key head: ${head}`);
}

function integerPart(key: string): string {
  const length = integerLength(key[0]);
  if (length > key.length) throw new Error(`Invalid key: ${key}`);
  return key.slice(0, length);
}

function increment(integer: string): string | null {
  const [head, ...digits] = integer.split('');
  let carry = true;
  for (let i = digits.length - 1; carry && i >= 0; i--) {
    const d = DIGITS.indexOf(digits[i]) + 1;
    if (d === DIGITS.length) digits[i] = ZERO;
    else {
      digits[i] = DIGITS[d];
      carry = false;
    }
  }
  if (!carry) return head + digits.join('');
  if (head === 'Z') return 'a' + ZERO;
  if (head === 'z') return null;
  const next = String.fromCharCode(head.charCodeAt(0) + 1);
  if (next > 'a') digits.push(ZERO);
  else digits.pop();
  return next + digits.join('');
}

function decrement(integer: string): string | null {
  const [head, ...digits] = integer.split('');
  const last = DIGITS[DIGITS.length - 1];
  let borrow = true;
  for (let i = digits.length - 1; borrow && i >= 0; i--) {
    const d = DIGITS.indexOf(digits[i]) - 1;
    if (d === -1) digits[i] = last;
    else {
      digits[i] = DIGITS[d];
      borrow = false;
    }
  }
  if (!borrow) return head + digits.join('');
  if (head === 'a') return 'Z' + last;
  if (head === 'A') return null;
  const previous = String.fromCharCode(head.charCodeAt(0) - 1);
  if (previous < 'Z') digits.push(last);
  else digits.pop();
  return previous + digits.join('');
}
