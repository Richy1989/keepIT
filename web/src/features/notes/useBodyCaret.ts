import { useEffect, useLayoutEffect, useRef, type RefObject } from 'react';
import { moveCaret, type DraftSaver } from './draftSaver';

/** Keeps the caret where the user is typing when someone else's text comes into the textarea. */
export function useBodyCaret(textarea: RefObject<HTMLTextAreaElement | null>, saver: DraftSaver, body: string) {
  const before = useRef<{ value: string; start: number; end: number } | null>(null);

  useEffect(
    () =>
      saver.onAdopt(() => {
        const el = textarea.current;
        before.current =
          el && document.activeElement === el
            ? { value: el.value, start: el.selectionStart, end: el.selectionEnd }
            : null;
      }),
    [saver, textarea],
  );

  useLayoutEffect(() => {
    const was = before.current;
    before.current = null;
    if (was)
      textarea.current?.setSelectionRange(moveCaret(was.value, body, was.start), moveCaret(was.value, body, was.end));
  }, [body, textarea]);
}
