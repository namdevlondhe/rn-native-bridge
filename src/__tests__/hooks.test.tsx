import React from 'react';
import ReactTestRenderer, { act } from 'react-test-renderer';
import type { createFakeNative } from './fakeNative';
import { useScanner, type Scan, type ScannerOptions } from '../scanner';
import { getPrinters } from '../printers';
import { receipt } from '../receipt';

/** The fake that jest.setup.js put in place of the Turbo Module. */
const mockFake: ReturnType<typeof createFakeNative> =
  jest.requireMock('../NativeHardwareBridge').fake;

function Probe(props: {
  onScan: (scan: Scan) => void;
  options?: ScannerOptions;
  enabled?: boolean;
}) {
  useScanner(props.onScan, props.options, props.enabled);
  return null;
}

async function flush() {
  await act(async () => {
    await Promise.resolve();
  });
}

describe('useScanner', () => {
  beforeEach(() => {
    mockFake.calls.length = 0;
  });

  it('starts on mount, delivers scans to the latest callback, and stops on unmount', async () => {
    const first = jest.fn();
    const second = jest.fn();
    let root!: ReactTestRenderer.ReactTestRenderer;
    await act(async () => {
      root = ReactTestRenderer.create(<Probe onScan={first} />);
    });
    expect(mockFake.calls).toEqual(['start']);

    // A new inline callback must not restart the scanner.
    await act(async () => root.update(<Probe onScan={second} />));
    expect(mockFake.calls).toEqual(['start']);

    act(() => mockFake.scan('2000000000107', 'wedge', 5_000));
    expect(first).not.toHaveBeenCalled();
    expect(second).toHaveBeenCalledWith(expect.objectContaining({ data: '2000000000107' }));

    await act(async () => root.unmount());
    await flush();
    expect(mockFake.calls).toEqual(['start', 'stop']);
    expect(mockFake.scanListeners()).toBe(0);
  });

  it('restarts only when the options really change, and pauses while disabled', async () => {
    const onScan = jest.fn();
    let root!: ReactTestRenderer.ReactTestRenderer;
    await act(async () => {
      root = ReactTestRenderer.create(<Probe onScan={onScan} options={{ minLength: 6 }} />);
    });
    await act(async () => root.update(<Probe onScan={onScan} options={{ minLength: 6 }} />));
    expect(mockFake.calls).toEqual(['start']);

    await act(async () => root.update(<Probe onScan={onScan} options={{ minLength: 8 }} />));
    expect(mockFake.started.at(-1)).toMatchObject({ minLength: 8 });

    await act(async () => root.update(<Probe onScan={onScan} options={{ minLength: 8 }} enabled={false} />));
    expect(mockFake.calls.at(-1)).toBe('stop');
    await act(async () => root.unmount());
  });
});

describe('getPrinters', () => {
  it('passes receipts through and turns rejections into HardwareError', async () => {
    const printers = getPrinters();
    expect(printers.simulatorId).toBe('simulator');

    const r = receipt().text('hello').cut().build();
    await printers.print('simulator', r);
    expect(mockFake.module.print).toHaveBeenCalledWith('simulator', [
      { kind: 'text', text: 'hello' },
      { kind: 'cut' },
    ]);

    mockFake.module.print.mockRejectedValueOnce(
      Object.assign(new Error('The printer is out of paper'), { code: 'E_PAPER_OUT' }),
    );
    await expect(printers.print('simulator', r)).rejects.toMatchObject({
      name: 'HardwareError',
      code: 'E_PAPER_OUT',
      retryable: true,
    });
  });

  it('adds network printers on port 9100 with 48 columns by default', async () => {
    const printer = await getPrinters().addNetwork('10.0.2.2');
    expect(mockFake.module.addNetworkPrinter).toHaveBeenCalledWith('10.0.2.2', 9100, 48);
    expect(printer.kind).toBe('network');
  });

  it('forwards paper and status events until unsubscribed', () => {
    const printers = getPrinters();
    const statuses: boolean[] = [];
    const stop = printers.onStatus(s => statuses.push(s.paperOut));
    const status = {
      printerId: 'simulator',
      online: false,
      paperOut: true,
      paperLow: true,
      coverOpen: false,
      known: true,
    };
    mockFake.status.emit(status);
    stop();
    mockFake.status.emit(status);
    expect(statuses).toEqual([true]);
  });
});
