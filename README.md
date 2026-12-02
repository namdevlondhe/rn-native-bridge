# React Native Turbo Module for barcode scanners and receipt printers

![CI](https://github.com/namdevlondhe/rn-native-bridge/actions/workflows/ci.yml/badge.svg)
![React Native](https://img.shields.io/badge/React%20Native-0.88%20New%20Architecture-61DAFB?logo=react&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.2-7F52FF?logo=kotlin&logoColor=white)
![TypeScript](https://img.shields.io/badge/TypeScript-strict-3178C6?logo=typescript&logoColor=white)
![License](https://img.shields.io/badge/license-MIT-blue)

`react-native-hardware-bridge` connects a React Native app to point-of-sale hardware on Android:

- **barcode scanners** that type like a keyboard, or that broadcast each scan;
- **ESC/POS receipt printers** on the network, USB or Bluetooth.

It is a **Turbo Module**. A typed codegen spec is the only contract between JavaScript and Kotlin, and native
events reach JavaScript without the old bridge. A simulated printer is built in, so the example till app runs
on any phone or emulator with no hardware at all.

![Demo: three scans from a keyboard wedge, a broadcast and the simulator; out of paper; printed receipt](docs/demo.gif)

*Recorded on an Android 17 emulator by `scripts/record_demo.sh`:*
- *The scans are real key events and a real intent broadcast.*
- *The receipt is the simulated printer reading back the ESC/POS bytes it was sent. The bars are drawn from the
  decoded EAN-13 modules.*

## What it does

### Scanning

- **Keyboard-wedge scanners** (USB or Bluetooth HID) type the code and press Enter.
  - The library takes those keys before React Native's views see them, so a scan never lands in a text field.
  - A code counts only if every key came within `maxKeyIntervalMs` (default 60 ms) of the one before. A person
    typing is never mistaken for a scanner.
  - While a text field has focus, keys pass through and scanning pauses.
  - Rejected input is logged with its slowest gap, to help tune the limit. The code itself is never logged.
- **Scan to intent.** Rugged handhelds with a built-in scanner can broadcast each scan. Give the action and the
  extra names; vendor label types such as `LABEL-TYPE-EAN13` or `EAN_13` are understood.
- **Symbology:**
  - from an AIM identifier when the scanner sends one (`]E0`, `]C1`, `]Q1`…);
  - otherwise from the broadcast's label type;
  - otherwise from the data: 8, 12 or 13 digits with a valid GS1 check digit are EAN-8, UPC-A or EAN-13.
- **One scanner, many screens.** Each screen *claims* the scanner, and the newest claim's options apply. When a
  dialog closes, the screen below gets its own options back.
  - The same code arriving twice within 500 ms counts once. Many devices send each scan both as keys and as a
    broadcast.

### Printing

- **Receipts are data:** `receipt().title(…).row(…).barcode(…).qr(…).cut()`. The native side:
  - lays it out for the printer's width (32 or 48 columns);
  - wraps long item names beside their price;
  - converts the text to what code page 437 can print (`Crème` → `Creme`, `€` → `EUR`).
- **Everything is checked before anything is sent:** block kinds, alignment, barcode digits and check digits,
  QR size. A mistake is an `E_BAD_RECEIPT` error naming the block, not a garbled printout.
- **Printers:**

  | Connection | Discovery | Notes |
  |---|---|---|
  | Simulator | always there | Decodes the bytes it receives and sends the lines to JS (`onPaper`). |
  | Network | added by IP | Raw TCP, port 9100. |
  | USB | printer-class devices | The system permission dialog is one call. |
  | Bluetooth | paired devices of class *imaging* | SPP. |

- **Status before printing.** `DLE EOT` real-time status means "out of paper" or "cover open" is reported
  before a byte is sent. A printer that doesn't answer is not blocked.
- **Never print twice.** Jobs for one printer run one at a time, and different printers print in parallel.
  - A connection that fails to open (busy printer, timeout) is retried twice.
  - A failure after sending started is reported, never retried. `HardwareError.mayHavePrinted` tells the app to
    ask the user first.
- **Typed errors.** Every promise rejects with a `HardwareError` whose `code` is one of the codes in
  `ErrorCode`:
  - `E_PAPER_OUT`, `E_COVER_OPEN`, `E_OFFLINE`, `E_TIMEOUT`, `E_IO`;
  - `E_NO_PERMISSION`, `E_UNKNOWN_PRINTER`, `E_BAD_RECEIPT`, `E_UNSUPPORTED`, `E_SCANNER`.

  `retryable` says when pressing Print again can help.

## Architecture

```mermaid
flowchart LR
    subgraph JS["TypeScript (src/)"]
        API["receipt() · useScanner()<br/>getPrinters() · HardwareError"]
        Ctl["ScannerController<br/>claims · duplicate filter"]
        Spec["NativeHardwareBridge.ts<br/>codegen spec"]
    end
    subgraph Kotlin["Android (android/)"]
        Mod["HardwareBridgeModule<br/>implements generated spec"]
        Scan["KeyboardWedge · ScannerSession<br/>broadcast receiver"]
        Reg["PrinterRegistry<br/>TCP · USB · Bluetooth · simulator"]
        subgraph Core["core (plain Kotlin, JVM-tested)"]
            Asm["WedgeAssembler<br/>SymbologyDetector"]
            Enc["ReceiptParser → ReceiptEncoder<br/>ESC/POS"]
            Sp["PrintSpooler<br/>StatusQuery"]
            Sim["SimulatedPrinter<br/>EscPosInterpreter"]
        end
    end
    API --> Ctl --> Spec
    Spec -- "JSI: methods, promises" --> Mod
    Mod -- "onScan · onPaper · onPrinterStatus" --> Spec
    Mod --> Scan --> Asm
    Mod --> Enc --> Sp --> Reg
    Reg -. simulator .-> Sim
    Activity["MainActivity.dispatchKeyEvent"] --> Scan
```

- **`core` imports neither Android nor React Native**, and a test keeps it that way. All the logic that decides
  something runs in plain JVM tests: scan timing, symbologies, layout, ESC/POS, status bits, retries and
  ordering. The Android layer only adapts devices to it.
- **Codegen has no tagged unions**, so a receipt block crosses as one flat record with a `kind`. Both sides
  check it, and the TypeScript builder keeps apps from writing those records by hand.
- **Threading:**
  - Module methods return at once on the JS thread.
  - Printer work runs on `Dispatchers.IO` and settles its promise from there.
  - Key events stay on the main thread.
  - `invalidate()` (a reload, or the app closing) stops the scanner and cancels pending work.

## Use it in an app

```tsx
import { getPrinters, receipt, useScanner, HardwareError } from 'react-native-hardware-bridge';

function Till() {
  useScanner(scan => addToBasket(scan.data), {
    broadcast: { action: 'com.example.SCAN', dataExtra: 'data' }, // optional: built-in scanner
  });

  async function print(printerId: string) {
    const r = receipt()
      .title('Corner Shop')
      .row('Oat milk 1 L', '$2.40')
      .divider()
      .row('TOTAL', '$2.40', { bold: true })
      .barcode('2900000010420')
      .cut()
      .build();
    try {
      await getPrinters().print(printerId, r);
    } catch (e) {
      if (e instanceof HardwareError && e.mayHavePrinted) {
        // ask before printing again
      }
    }
  }
}
```

One line goes in `MainActivity`, because wedge scanners must be read before views get the keys:

```kotlin
override fun dispatchKeyEvent(event: KeyEvent): Boolean =
    HardwareBridge.dispatchKeyEvent(event) || super.dispatchKeyEvent(event)
```

**Permissions:**
- **Merged from the library's manifest:** `INTERNET`, `BLUETOOTH_CONNECT` and `ACCESS_LOCAL_NETWORK`.
- **Asked at run time:**
  - Bluetooth: `getPrinters().requestBluetoothAccess()` (Android 12+).
  - Network printers: `requestNetworkAccess()`. Android 17 makes local network access a runtime permission for
    apps that target it.
  - USB: `requestUsbPermission(id)`.

## Run it

Requirements:
- Node 22.13 or newer;
- JDK 17;
- the Android SDK (platform 37).

The NDK version React Native needs is downloaded by Gradle.

```bash
npm install
npm run example start                 # Metro, in one terminal
npm run example android               # build and install the example, in another
```

Without any hardware:

- **Simulate scan** picks a product.
- **Out of paper:** the switch makes the simulated printer run out, and printing then fails with `E_PAPER_OUT`.
- **Keyboard-wedge scan**, sent as real key events:

  ```bash
  adb shell input keyevent $(echo 2000000000107 | sed 's/./KEYCODE_& /g') KEYCODE_ENTER
  ```

- **Scan-to-intent broadcast:**

  ```bash
  adb shell am broadcast -a dev.namdev.nativebridge.example.SCAN --es data 2000000000206 --es symbology LABEL-TYPE-EAN13
  ```

- **Network printer**, using the stand-in printer on your computer. In the app, add printer `10.0.2.2` (the host
  as the emulator sees it) and print.

  ```bash
  python3 scripts/fake_printer.py
  ```

The example accepts `any` keyboard with a 200 ms key gap, because keys injected through adb arrive up to
~130 ms apart. With a real scanner, keep the defaults (`external`, 60 ms). The products are invented, and their
EAN-13 codes use the in-store prefix 20, so none belongs to a real product.

**Checked on an Android 17 (API 37) phone emulator:**

- **Scanning:** keyboard-wedge scans from injected key events. A slow one was rejected, and the log gave its gap.
- **Broadcast:** a scan-to-intent broadcast with a vendor label type.
- **Out of paper:** reported before sending, and the basket is kept.
- **Printing:** receipts printed to the simulator.
- **Network:** a receipt printed over TCP to `scripts/fake_printer.py`, status query included. The printer
  decoded the same layout.
- **Debug builds:** on Android 17, React Native 0.88 itself asks for *Nearby devices* (local network) access so
  it can reach Metro. Release builds don't.

**Not yet checked** with a physical scanner, USB printer or Bluetooth printer. Those paths follow the
platform APIs and the ESC/POS commands, which the tests check byte for byte, but they have not met real
hardware here. iOS is not implemented: the spec is ready for it, but the native side is Android only.

## Tests

```bash
npm run typecheck && npm run lint && npm test          # TypeScript, ESLint, Jest
./scripts/detekt.sh                                     # Kotlin static analysis
cd example/android && ./gradlew :react-native-hardware-bridge:testDebugUnitTest :app:assembleDebug
```

67 tests:

- **Kotlin, JVM (43):**
  - **Symbology:**
    - GS1 check digits against published examples;
    - EAN-13, UPC-A and EAN-8 detection;
    - AIM identifiers and vendor label types.
  - **Wedge timing:** a fast burst scans; a person typing, one slow key or a late Enter doesn't; short codes
    are rejected.
  - **Receipt parsing:** every error message names its block.
  - **Layout:** word wrap; rows fill the line exactly; a long amount moves to its own line; conversion to
    ASCII before measuring.
  - **ESC/POS:**
    - barcode and QR bytes as documented, including QR data over 252 bytes;
    - the decoder refuses unknown or truncated commands;
    - encode → decode round trips;
    - EAN-13 bars decoded back to the same digits by an independent decoder.
  - **Status bits:** a silent printer doesn't block printing, and the simulator answers like a printer.
  - **Spooler:**
    - a busy printer is retried;
    - missing permission is not retried;
    - a write failure is never retried;
    - paper out is reported before sending;
    - one job at a time per printer, printers in parallel;
    - the simulator sees each job's ID.
  - **TCP:** against a real socket, the receipt is sent and the status answered; nobody listening gives
    `E_OFFLINE` after the retries.
  - **Architecture:** `core` has no Android imports.
- **TypeScript, Jest (24):**
  - the receipt builder;
  - error mapping (`retryable`, `mayHavePrinted`);
  - scanner options and the duplicate filter;
  - claims: newest options win, the stop comes after the last release, a failed start doesn't block the next;
  - `useScanner`: doesn't restart for a new inline callback, only when options change; stops on unmount;
  - printers;
  - the example's basket and receipt.

## Versions

React Native 0.88.1 (New Architecture only) sets the Android toolchain, and the example follows its template:
- AGP 9.2;
- Gradle 9.4.1;
- Kotlin 2.2;
- compileSdk 37 and minSdk 24;
- NDK 27.1.

The library declares no plugin versions of its own: it builds with whatever the host app uses, like any React
Native library. Other dependencies: kotlinx-coroutines 1.10.2, and detekt 1.23.8 (run as a CLI).

## Project layout

```text
src/                     NativeHardwareBridge.ts (codegen spec), scanner.ts, printers.ts, receipt.ts, errors.ts
android/src/main/.../    HardwareBridgeModule, HardwareBridgePackage, HardwareBridge (key hook)
  core/                  WedgeAssembler, Symbology, Receipt, EscPos (encoder, layout, text), EscPosInterpreter,
                         Printers (status), PrintSpooler, TcpPrinterTransport, SimulatedPrinter, ScannerConfig
  scanner/               KeyboardWedge, ScannerSession
  printer/               PrinterRegistry, UsbPrinterTransport, BluetoothPrinterTransport
example/                 the till app: App.tsx, src/PosScreen.tsx, src/PaperView.tsx, src/shop.ts
scripts/                 fake_printer.py, record_demo.sh, detekt.sh
```

## License

[MIT](LICENSE) © Namdev Londhe
