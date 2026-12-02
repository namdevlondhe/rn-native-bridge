import { useEffect, useRef } from 'react';
import type { EventSubscription } from 'react-native';
import NativeHardwareBridge, {
  type NativeScanEvent,
  type NativeScannerOptions,
  type Spec,
} from './NativeHardwareBridge';
import { native } from './errors';

export type ScanSource = 'wedge' | 'broadcast' | 'simulated';

export type Scan = {
  data: string;
  /** `ean13`, `upca`, `ean8`, `code128`, `gs1-128`, `qr`, `datamatrix`, … or `unknown`. */
  symbology: string;
  source: ScanSource;
  deviceName: string;
  timestamp: number;
};

export type ScannerOptions = {
  /** Read scanners that type like a keyboard (USB, or Bluetooth HID). Default: true. */
  keyboardWedge?: boolean;
  /**
   * `external` (default): only physical keyboards plugged in or paired. `any`: also virtual keyboards, which is
   * what the emulator and `adb shell input` use.
   */
  wedgeDevices?: 'external' | 'any';
  /** A gap longer than this between keys means a person is typing. Default: 60 ms. */
  maxKeyIntervalMs?: number;
  /** Ignore shorter codes. Default: 4. */
  minLength?: number;
  /** A device's built-in scanner, configured to broadcast each code as an intent. */
  broadcast?: {
    action: string;
    dataExtra: string;
    symbologyExtra?: string;
  } | null;
  /**
   * The same code arriving twice within this window counts once. Rugged devices often send each scan both as
   * keys and as a broadcast. Default: 500 ms; 0 turns it off.
   */
  duplicateWindowMs?: number;
};

export const DEFAULT_SCANNER_OPTIONS = {
  keyboardWedge: true,
  wedgeDevices: 'external',
  maxKeyIntervalMs: 60,
  minLength: 4,
  broadcast: null,
  duplicateWindowMs: 500,
} as const satisfies Required<ScannerOptions>;

export function toNativeOptions(options: ScannerOptions): NativeScannerOptions {
  const o = { ...DEFAULT_SCANNER_OPTIONS, ...options };
  return {
    keyboardWedge: o.keyboardWedge,
    wedgeDevices: o.wedgeDevices,
    maxKeyIntervalMs: o.maxKeyIntervalMs,
    minLength: o.minLength,
    broadcastAction: o.broadcast?.action ?? null,
    broadcastDataExtra: o.broadcast?.dataExtra ?? null,
    broadcastSymbologyExtra: o.broadcast?.symbologyExtra ?? null,
  };
}

/** Drops a code seen again within [windowMs], whatever the source. */
export class DuplicateFilter {
  private last: { data: string; at: number } | null = null;

  constructor(private readonly windowMs: number) {}

  accept(scan: Pick<Scan, 'data' | 'timestamp'>): boolean {
    const duplicate =
      this.last !== null &&
      this.last.data === scan.data &&
      scan.timestamp - this.last.at < this.windowMs;
    if (!duplicate) {
      this.last = { data: scan.data, at: scan.timestamp };
    }
    return !duplicate;
  }
}

type Listener = (scan: Scan) => void;
type Claim = { options: ScannerOptions };

/**
 * One native scanner, shared by every screen that wants scans. Each user [claim]s it; the native scanner runs
 * while anyone holds a claim and uses the options of the newest one, so a screen that opens on top can change
 * them and the screen below gets its own back when it closes.
 */
export class ScannerController {
  private claims: Claim[] = [];
  private listeners = new Set<Listener>();
  private subscription: EventSubscription | null = null;
  private filter = new DuplicateFilter(DEFAULT_SCANNER_OPTIONS.duplicateWindowMs);
  /** Serialises start/stop so a quick unmount and remount cannot leave them out of order. */
  private queue: Promise<void> = Promise.resolve();

  constructor(private readonly module: Spec) {}

  /** Calls [listener] for every scan. Returns a function that removes it. */
  addListener(listener: Listener): () => void {
    this.listeners.add(listener);
    this.subscription ??= this.module.onScan(event => this.dispatch(event));
    return () => {
      this.listeners.delete(listener);
      if (this.listeners.size === 0) {
        this.subscription?.remove();
        this.subscription = null;
      }
    };
  }

  /** Starts the scanner with [options] until the returned release function is called. */
  claim(options: ScannerOptions = {}): { ready: Promise<void>; release: () => Promise<void> } {
    const claim: Claim = { options };
    this.claims.push(claim);
    const ready = this.apply();
    let released = false;
    return {
      ready,
      release: () => {
        if (released) {
          return this.queue;
        }
        released = true;
        this.claims = this.claims.filter(c => c !== claim);
        return this.apply();
      },
    };
  }

  /** Feeds a code through the native scan path, as if it were scanned. */
  simulate(data: string): void {
    this.module.simulateScan(data);
  }

  get active(): boolean {
    return this.claims.length > 0;
  }

  private apply(): Promise<void> {
    const top = this.claims[this.claims.length - 1];
    const run = async () => {
      if (top) {
        this.filter = new DuplicateFilter(
          top.options.duplicateWindowMs ?? DEFAULT_SCANNER_OPTIONS.duplicateWindowMs,
        );
        await native(() => this.module.startScanner(toNativeOptions(top.options)));
      } else {
        this.module.stopScanner();
      }
    };
    const next = this.queue.then(run);
    // A failed start must not block later ones; the caller still sees the error through `next`.
    this.queue = next.catch(() => undefined);
    return next;
  }

  private dispatch(event: NativeScanEvent): void {
    const scan = { ...event, source: event.source as ScanSource };
    if (!this.filter.accept(scan)) {
      return;
    }
    this.listeners.forEach(listener => listener(scan));
  }
}

let shared: ScannerController | null = null;

/** The app-wide scanner. */
export function getScanner(): ScannerController {
  shared ??= new ScannerController(NativeHardwareBridge);
  return shared;
}

/**
 * Receives scans while the component is mounted and [enabled]. The latest [onScan] is always used, so it can be
 * an inline function without restarting the scanner on every render.
 */
export function useScanner(
  onScan: (scan: Scan) => void,
  options: ScannerOptions = {},
  enabled = true,
  onError?: (error: Error) => void,
): void {
  const handler = useRef(onScan);
  handler.current = onScan;
  const errorHandler = useRef(onError);
  errorHandler.current = onError;
  const key = JSON.stringify(options);

  useEffect(() => {
    if (!enabled) {
      return;
    }
    const scanner = getScanner();
    const remove = scanner.addListener(scan => handler.current(scan));
    const claim = scanner.claim(JSON.parse(key) as ScannerOptions);
    claim.ready.catch(e => errorHandler.current?.(e));
    return () => {
      remove();
      claim.release().catch(() => undefined);
    };
  }, [enabled, key]);
}
