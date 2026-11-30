import { useCallback, useId, useRef, useState } from 'react';
import { CheckIcon, ChevronDownIcon, SortIcon } from '../../components/icons';
import { useDismiss } from '../../lib/useDismiss';
import { cn } from '../../lib/cn';
import type { NoteOrder } from './noteOrder';

const ORDERS: { key: NoteOrder; label: string; hint: string }[] = [
  { key: 'updated', label: 'Latest first', hint: 'Recently edited notes on top' },
  { key: 'custom', label: 'Custom order', hint: 'Drag notes where you want them' },
];

/**
 * Picks how the notes are ordered: latest first, or the user's own arrangement (issue #66). The
 * choice is a server setting, so every device the user signs in on shows the same order.
 *
 * In the custom order the button says how to arrange notes, in a tooltip while it is hovered or
 * has keyboard focus: out of the way of the grid, and still read out to a screen reader, which
 * gets it as the button's description.
 */
export function NoteOrderMenu({ order, onChange }: { order: NoteOrder; onChange: (order: NoteOrder) => void }) {
  const [open, setOpen] = useState(false);
  const ref = useRef<HTMLDivElement>(null);
  const close = useCallback(() => setOpen(false), []);
  useDismiss(ref, open, close);
  const current = ORDERS.find((o) => o.key === order) ?? ORDERS[0];
  const hintId = useId();
  const custom = order === 'custom';

  return (
    <div className="relative" ref={ref}>
      <button
        type="button"
        aria-haspopup="menu"
        aria-expanded={open}
        aria-describedby={custom ? hintId : undefined}
        onClick={() => setOpen((o) => !o)}
        className="focus-ring peer flex h-9 items-center gap-2 rounded-lg border border-border-subtle bg-surface px-3 text-sm text-text transition hover:bg-surface-hover"
      >
        <SortIcon className="text-base text-text-muted" />
        <span>{current.label}</span>
        <ChevronDownIcon className="text-sm text-text-faint" />
      </button>

      {custom && !open && (
        <span
          id={hintId}
          role="tooltip"
          className="pointer-events-none absolute right-0 top-full z-30 mt-2 hidden w-64 rounded-lg border border-border-subtle bg-elevated px-3 py-2 text-xs text-text-muted elev-panel peer-hover:block peer-focus-visible:block"
        >
          Drag a note to move it, or across the line to pin or unpin it. With the keyboard, focus it and press Alt+Shift+arrow keys.
        </span>
      )}

      {open && (
        <div
          role="menu"
          aria-label="Sort notes"
          className="pop-in absolute right-0 z-40 mt-2 w-72 rounded-xl border border-border-subtle bg-elevated p-1.5 elev-panel"
        >
          {ORDERS.map((o) => (
            <button
              key={o.key}
              type="button"
              role="menuitemradio"
              aria-checked={order === o.key}
              onClick={() => {
                onChange(o.key);
                setOpen(false);
              }}
              className={cn(
                'focus-ring flex w-full items-start gap-2.5 rounded-lg p-2.5 text-left transition hover:bg-surface-hover',
                order === o.key && 'bg-surface',
              )}
            >
              <span className="mt-0.5 w-4 shrink-0 text-accent-ink">{order === o.key && <CheckIcon />}</span>
              <span className="flex flex-col gap-0.5">
                <span className="text-sm font-medium text-text">{o.label}</span>
                <span className="text-xs text-text-muted">{o.hint}</span>
              </span>
            </button>
          ))}
          <p className="mx-1 mt-1.5 border-t border-border-subtle px-1.5 pb-1 pt-2 text-xs text-text-faint">
            Saved to your account — the same order on every device.
          </p>
        </div>
      )}
    </div>
  );
}
