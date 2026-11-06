// Trading phases from the exchange's depth feed. Pure — see phase.test.ts.
import type { Book } from './types';

export function inAuction(book: Pick<Book, 'phase'>): boolean {
  return !!book.phase && book.phase !== 'CONTINUOUS';
}

export interface PhaseInfo {
  title: string;
  detail: string;
  secondsLeft: number | null;
  halted: boolean;
}

/** What to tell the user about the instrument's phase, or null when it trades normally. */
export function phaseInfo(book: Book, now: number): PhaseInfo | null {
  if (!inAuction(book)) return null;
  const secondsLeft = book.phaseEndsAt ? Math.max(0, Math.ceil((book.phaseEndsAt - now) / 1000)) : null;
  if (book.phase === 'HALTED') {
    return {
      title: 'Trading halted',
      detail: `${book.phaseReason ? `${capitalise(book.phaseReason)}. ` : ''}Limit orders are collected and trade together when it reopens; market orders are refused.`,
      secondsLeft,
      halted: true,
    };
  }
  return {
    title: 'Opening auction',
    detail: 'Limit orders are collected and trade together at one price when the auction ends; market orders are refused.',
    secondsLeft,
    halted: false,
  };
}

function capitalise(s: string): string {
  return s.charAt(0).toUpperCase() + s.slice(1);
}
