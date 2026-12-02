import type {
  NativePaperEvent,
  NativePrinterStatus,
  NativeScanEvent,
  NativeScannerOptions,
  Spec,
} from '../NativeHardwareBridge';

type Handler<T> = (value: T) => void;

class Emitter<T> {
  handlers = new Set<Handler<T>>();
  subscribe = (handler: Handler<T>) => {
    this.handlers.add(handler);
    return { remove: () => this.handlers.delete(handler) };
  };
  emit(value: T) {
    this.handlers.forEach(h => h(value));
  }
}

/** Rejects like React Native does: an Error with the native code attached. */
export function nativeError(code: string, message: string): Error {
  return Object.assign(new Error(message), { code });
}

/** A stand-in for the Turbo Module that records calls and lets tests emit events. */
export function createFakeNative() {
  const scans = new Emitter<NativeScanEvent>();
  const paper = new Emitter<NativePaperEvent>();
  const status = new Emitter<NativePrinterStatus>();
  const calls: string[] = [];
  const started: NativeScannerOptions[] = [];
  let startError: Error | null = null;

  const module = {
    getConstants: () => ({
      simulatorPrinterId: 'simulator',
      usbHostSupported: true,
      bluetoothSupported: true,
    }),
    startScanner: jest.fn(async (options: NativeScannerOptions) => {
      calls.push('start');
      if (startError) {
        const e = startError;
        startError = null;
        throw e;
      }
      started.push(options);
    }),
    stopScanner: jest.fn(() => {
      calls.push('stop');
    }),
    simulateScan: jest.fn((data: string) =>
      scans.emit({
        data,
        symbology: 'unknown',
        source: 'simulated',
        deviceName: 'Simulator',
        timestamp: Date.now(),
      }),
    ),
    listPrinters: jest.fn(async () => [
      {
        id: 'simulator',
        name: 'Simulated printer (80 mm)',
        kind: 'simulator',
        address: 'in app',
        columns: 48,
        needsPermission: false,
      },
    ]),
    addNetworkPrinter: jest.fn(async (host: string, port: number, columns: number) => ({
      id: `network:${host}:${port}`,
      name: `Network printer ${host}`,
      kind: 'network',
      address: `${host}:${port}`,
      columns,
      needsPermission: false,
    })),
    requestUsbPermission: jest.fn(async () => true),
    print: jest.fn(async () => ({ jobId: 1, bytes: 100, durationMs: 5 })),
    openCashDrawer: jest.fn(async () => undefined),
    getPrinterStatus: jest.fn(async (printerId: string) => ({
      printerId,
      online: true,
      paperOut: false,
      paperLow: false,
      coverOpen: false,
      known: true,
    })),
    setSimulatorPaperOut: jest.fn(),
    onScan: scans.subscribe,
    onPaper: paper.subscribe,
    onPrinterStatus: status.subscribe,
  } satisfies Spec;

  return {
    module,
    calls,
    started,
    failNextStart: (e: Error) => {
      startError = e;
    },
    scan: (data: string, source = 'wedge', timestamp = Date.now()) =>
      scans.emit({ data, symbology: 'ean13', source, deviceName: 'Scanner', timestamp }),
    paper,
    status,
    scanListeners: () => scans.handlers.size,
  };
}
