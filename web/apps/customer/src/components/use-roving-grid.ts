import { type KeyboardEvent, useCallback, useRef, useState } from "react";

/**
 * Klavye ile ızgarada gezinme (WAI-ARIA grid deseni): tek sekme durağı, ok tuşları hücreler arasında dolaşır, Home/End
 * satırın başı ve sonu. Hücre düğmeleri `register(row, col)` ile kaydolur; odak `focus(row, col)` ile taşınır.
 */
export function useRovingGrid(rowLengths: readonly number[]) {
  const [focused, setFocused] = useState<[number, number]>([0, 0]);
  const cells = useRef(new Map<string, HTMLElement>());

  const register = useCallback(
    (row: number, col: number) => (element: HTMLElement | null) => {
      const key = `${row}:${col}`;
      if (element) {
        cells.current.set(key, element);
      } else {
        cells.current.delete(key);
      }
    },
    [],
  );

  const moveTo = useCallback((row: number, col: number) => {
    setFocused([row, col]);
    cells.current.get(`${row}:${col}`)?.focus();
  }, []);

  const onKeyDown = useCallback(
    (event: KeyboardEvent<HTMLElement>) => {
      const [row, col] = focused;
      const clampCol = (r: number, c: number) => Math.max(0, Math.min(c, (rowLengths[r] ?? 1) - 1));
      let next: [number, number] | null = null;
      switch (event.key) {
        case "ArrowRight":
          next = [row, clampCol(row, col + 1)];
          break;
        case "ArrowLeft":
          next = [row, clampCol(row, col - 1)];
          break;
        case "ArrowDown":
          next = row + 1 < rowLengths.length ? [row + 1, clampCol(row + 1, col)] : null;
          break;
        case "ArrowUp":
          next = row > 0 ? [row - 1, clampCol(row - 1, col)] : null;
          break;
        case "Home":
          next = [row, 0];
          break;
        case "End":
          next = [row, clampCol(row, Number.MAX_SAFE_INTEGER)];
          break;
        default:
          return;
      }
      event.preventDefault();
      if (next) {
        moveTo(next[0], next[1]);
      }
    },
    [focused, moveTo, rowLengths],
  );

  const tabIndex = useCallback(
    (row: number, col: number) => (focused[0] === row && focused[1] === col ? 0 : -1),
    [focused],
  );

  return { register, onKeyDown, tabIndex, setFocused: moveTo };
}
