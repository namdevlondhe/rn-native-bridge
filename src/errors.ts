/** The codes a native call can fail with. Kept in step with `ErrorCode` in `BridgeErrors.kt`. */
export type HardwareErrorCode =
  | 'E_BAD_RECEIPT'
  | 'E_UNKNOWN_PRINTER'
  | 'E_NO_PERMISSION'
  | 'E_PAPER_OUT'
  | 'E_COVER_OPEN'
  | 'E_OFFLINE'
  | 'E_TIMEOUT'
  | 'E_IO'
  | 'E_UNSUPPORTED'
  | 'E_SCANNER'
  | 'E_UNKNOWN';

const KNOWN: ReadonlySet<string> = new Set<HardwareErrorCode>([
  'E_BAD_RECEIPT',
  'E_UNKNOWN_PRINTER',
  'E_NO_PERMISSION',
  'E_PAPER_OUT',
  'E_COVER_OPEN',
  'E_OFFLINE',
  'E_TIMEOUT',
  'E_IO',
  'E_UNSUPPORTED',
  'E_SCANNER',
]);

/** Codes where trying again later can work without the app changing anything. */
const RETRYABLE: ReadonlySet<HardwareErrorCode> = new Set<HardwareErrorCode>([
  'E_OFFLINE',
  'E_TIMEOUT',
  'E_PAPER_OUT',
  'E_COVER_OPEN',
]);

export class HardwareError extends Error {
  readonly code: HardwareErrorCode;

  constructor(code: HardwareErrorCode, message: string) {
    super(message);
    this.name = 'HardwareError';
    this.code = code;
  }

  /** Paper out, cover open, offline: fix the printer and press Print again. */
  get retryable(): boolean {
    return RETRYABLE.has(this.code);
  }

  /**
   * E_IO means the connection broke while sending: part of the receipt may already be on paper, so retrying
   * blindly can print it twice. Ask the user first.
   */
  get mayHavePrinted(): boolean {
    return this.code === 'E_IO';
  }
}

/** React Native rejects native promises with an Error that carries the native `code`. */
export function toHardwareError(error: unknown): HardwareError {
  if (error instanceof HardwareError) {
    return error;
  }
  const code = (error as { code?: unknown } | null)?.code;
  const message =
    error instanceof Error ? error.message : String(error ?? 'Unknown error');
  return new HardwareError(
    typeof code === 'string' && KNOWN.has(code)
      ? (code as HardwareErrorCode)
      : 'E_UNKNOWN',
    message,
  );
}

/** Awaits a native call and turns its rejection into a [HardwareError]. */
export async function native<T>(call: () => Promise<T>): Promise<T> {
  try {
    return await call();
  } catch (e) {
    throw toHardwareError(e);
  }
}
