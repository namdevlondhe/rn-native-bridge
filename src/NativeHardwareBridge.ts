/**
 * The codegen spec: the one contract between JavaScript and Kotlin. React Native's codegen turns it into the
 * abstract Java class `NativeHardwareBridgeSpec`, which `HardwareBridgeModule` implements. Nothing else in the
 * library talks to the native side directly; apps use the typed wrappers in `index.ts`.
 *
 * Codegen has no tagged unions, so a receipt block is one flat record with a `kind` and optional fields. The
 * Kotlin side checks each block before anything is sent to a printer.
 */
import type { CodegenTypes, TurboModule } from 'react-native';
import { TurboModuleRegistry } from 'react-native';

export type NativeScannerOptions = {
  /** Listen to scanners that type like a USB/Bluetooth keyboard ("keyboard wedge"). */
  keyboardWedge: boolean;
  /** `external`: only keys from external keyboards; `any`: also virtual ones (emulator, adb). */
  wedgeDevices: string;
  /** Scanners type a whole code in a few milliseconds; a longer gap means a person is typing. */
  maxKeyIntervalMs: number;
  /** Shorter codes are ignored. */
  minLength: number;
  /** Intent action broadcast by a device's built-in scanner ("scan to intent"), or null. */
  broadcastAction: string | null;
  broadcastDataExtra: string | null;
  broadcastSymbologyExtra: string | null;
};

export type NativeScanEvent = {
  data: string;
  /** `ean13`, `upca`, `ean8`, `code128`, `gs1-128`, `qr`, `datamatrix`, … or `unknown`. */
  symbology: string;
  /** `wedge`, `broadcast` or `simulated`. */
  source: string;
  deviceName: string;
  timestamp: number;
};

export type NativePrinterInfo = {
  id: string;
  name: string;
  /** `simulator`, `network`, `usb` or `bluetooth`. */
  kind: string;
  address: string;
  /** Characters per line in the normal font: 32 for 58 mm paper, 48 for 80 mm. */
  columns: number;
  /** USB printers need the user's permission before the first print. */
  needsPermission: boolean;
};

export type NativeReceiptBlock = {
  /** `text`, `row`, `divider`, `feed`, `barcode`, `qr`, `cut` or `drawer`. */
  kind: string;
  text?: string;
  /** Right-hand column of a `row`. */
  right?: string;
  /** `left`, `center` or `right`. */
  align?: string;
  bold?: boolean;
  large?: boolean;
  underline?: boolean;
  /** Blank lines for `feed`. */
  lines?: number;
  /** For `barcode`: `ean13`, `ean8`, `upca` or `code128`. */
  symbology?: string;
  /** For `divider`. */
  char?: string;
};

export type NativePrintResult = {
  jobId: number;
  bytes: number;
  durationMs: number;
};

export type NativePrinterStatus = {
  printerId: string;
  online: boolean;
  paperOut: boolean;
  paperLow: boolean;
  coverOpen: boolean;
  /** False for printers that cannot report status (most Bluetooth ones); the flags are then guesses. */
  known: boolean;
};

/** One printed line, decoded back from the ESC/POS bytes by the simulated printer. */
export type NativePaperLine = {
  /** `text`, `barcode`, `qr` or `cut`. */
  kind: string;
  text: string;
  align: string;
  bold: boolean;
  large: boolean;
  underline: boolean;
  /** Barcode bars as `1` (black) and `0` (white) modules, for drawing. Empty when not a drawable barcode. */
  modules: string;
};

export type NativePaperEvent = {
  printerId: string;
  jobId: number;
  lines: NativePaperLine[];
  drawerOpened: boolean;
};

export interface Spec extends TurboModule {
  readonly getConstants: () => {
    simulatorPrinterId: string;
    usbHostSupported: boolean;
    bluetoothSupported: boolean;
  };

  startScanner(options: NativeScannerOptions): Promise<void>;
  stopScanner(): void;
  /** Feeds a code through the same path as a real scan, for demos and tests. */
  simulateScan(data: string): void;

  listPrinters(): Promise<NativePrinterInfo[]>;
  addNetworkPrinter(
    host: string,
    port: number,
    columns: number,
  ): Promise<NativePrinterInfo>;
  requestUsbPermission(printerId: string): Promise<boolean>;
  print(
    printerId: string,
    blocks: NativeReceiptBlock[],
  ): Promise<NativePrintResult>;
  openCashDrawer(printerId: string): Promise<void>;
  getPrinterStatus(printerId: string): Promise<NativePrinterStatus>;
  /** Makes the simulated printer run out of paper (or refills it). */
  setSimulatorPaperOut(paperOut: boolean): void;

  readonly onScan: CodegenTypes.EventEmitter<NativeScanEvent>;
  readonly onPaper: CodegenTypes.EventEmitter<NativePaperEvent>;
  readonly onPrinterStatus: CodegenTypes.EventEmitter<NativePrinterStatus>;
}

export default TurboModuleRegistry.getEnforcing<Spec>('HardwareBridge');
