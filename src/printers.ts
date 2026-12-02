import { PermissionsAndroid, Platform } from 'react-native';
import NativeHardwareBridge, {
  type NativePaperEvent,
  type NativePrinterInfo,
  type NativePrinterStatus,
  type Spec,
} from './NativeHardwareBridge';
import { native } from './errors';
import type { Receipt } from './receipt';

export type PrinterKind = 'simulator' | 'network' | 'usb' | 'bluetooth';
export type Printer = Omit<NativePrinterInfo, 'kind'> & { kind: PrinterKind };
export type PrinterStatus = NativePrinterStatus;
export type PaperEvent = NativePaperEvent;
export type PrintResult = { jobId: number; bytes: number; durationMs: number };

const RAW_TCP_PORT = 9100;
const WIDE_PAPER_COLUMNS = 48;
const ANDROID_17 = 37;
/** Not in React Native's permission list yet. */
const LOCAL_NETWORK = 'android.permission.ACCESS_LOCAL_NETWORK';

/**
 * Receipt printers: the in-app simulator, network printers on raw TCP, USB printers (printer class) and paired
 * Bluetooth printers. Every call rejects with a `HardwareError`.
 */
export function createPrinters(module: Spec) {
  return {
    /** The simulated printer's ID: always present, on any device. */
    simulatorId: module.getConstants().simulatorPrinterId,

    async list(): Promise<Printer[]> {
      const printers = await native(() => module.listPrinters());
      return printers.map(p => ({ ...p, kind: p.kind as PrinterKind }));
    },

    /** Adds a printer at [host]:[port]. Not stored: add it again after the app restarts. */
    async addNetwork(
      host: string,
      port: number = RAW_TCP_PORT,
      columns: number = WIDE_PAPER_COLUMNS,
    ): Promise<Printer> {
      const p = await native(() => module.addNetworkPrinter(host, port, columns));
      return { ...p, kind: p.kind as PrinterKind };
    },

    /** Shows the system dialog for a USB printer. Resolves to whether the user allowed it. */
    requestUsbPermission(printerId: string): Promise<boolean> {
      return native(() => module.requestUsbPermission(printerId));
    },

    /** Android 12+ asks for "Nearby devices" before paired Bluetooth printers can be listed or used. */
    async requestBluetoothAccess(): Promise<boolean> {
      if (Platform.OS !== 'android' || Platform.Version < 31) {
        return true;
      }
      const result = await PermissionsAndroid.request(
        PermissionsAndroid.PERMISSIONS.BLUETOOTH_CONNECT,
      );
      return result === PermissionsAndroid.RESULTS.GRANTED;
    },

    /**
     * Android 17 makes local network access a runtime permission ("Nearby devices") for apps that target it.
     * Ask before the first network print. Earlier versions need nothing.
     */
    async requestNetworkAccess(): Promise<boolean> {
      if (Platform.OS !== 'android' || Platform.Version < ANDROID_17) {
        return true;
      }
      const result = await PermissionsAndroid.request(
        LOCAL_NETWORK as Parameters<typeof PermissionsAndroid.request>[0],
      );
      return result === PermissionsAndroid.RESULTS.GRANTED;
    },

    /** Resolves when the whole receipt has been handed to the printer. Jobs for one printer print in order. */
    print(printerId: string, receipt: Receipt): Promise<PrintResult> {
      return native(() => module.print(printerId, [...receipt.blocks]));
    },

    openCashDrawer(printerId: string): Promise<void> {
      return native(() => module.openCashDrawer(printerId));
    },

    status(printerId: string): Promise<PrinterStatus> {
      return native(() => module.getPrinterStatus(printerId));
    },

    /** Status as it is learned: before each job, on request, and when the simulator's paper changes. */
    onStatus(listener: (status: PrinterStatus) => void): () => void {
      const sub = module.onPrinterStatus(listener);
      return () => sub.remove();
    },

    /** What the simulated printer printed, decoded from the ESC/POS bytes it received. */
    onPaper(listener: (paper: PaperEvent) => void): () => void {
      const sub = module.onPaper(listener);
      return () => sub.remove();
    },

    /** Demo control: the simulated printer runs out of paper, or is refilled. */
    setSimulatorPaperOut(paperOut: boolean): void {
      module.setSimulatorPaperOut(paperOut);
    },
  };
}

export type Printers = ReturnType<typeof createPrinters>;

let shared: Printers | null = null;

export function getPrinters(): Printers {
  shared ??= createPrinters(NativeHardwareBridge);
  return shared;
}
