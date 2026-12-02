export { HardwareError, type HardwareErrorCode } from './errors';
export {
  receipt,
  ReceiptBuilder,
  type Align,
  type BarcodeSymbology,
  type Receipt,
  type TextStyle,
} from './receipt';
export {
  DEFAULT_SCANNER_OPTIONS,
  getScanner,
  useScanner,
  type Scan,
  type ScannerController,
  type ScannerOptions,
  type ScanSource,
} from './scanner';
export {
  getPrinters,
  type PaperEvent,
  type Printer,
  type PrinterKind,
  type Printers,
  type PrinterStatus,
  type PrintResult,
} from './printers';
export type { NativePaperLine as PaperLine } from './NativeHardwareBridge';
