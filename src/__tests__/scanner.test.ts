import { DuplicateFilter, ScannerController, toNativeOptions, type Scan } from '../scanner';
import { createFakeNative, nativeError } from './fakeNative';

describe('toNativeOptions', () => {
  it('fills defaults and flattens the broadcast settings', () => {
    expect(toNativeOptions({})).toEqual({
      keyboardWedge: true,
      wedgeDevices: 'external',
      maxKeyIntervalMs: 60,
      minLength: 4,
      broadcastAction: null,
      broadcastDataExtra: null,
      broadcastSymbologyExtra: null,
    });
    expect(
      toNativeOptions({
        wedgeDevices: 'any',
        broadcast: { action: 'com.example.SCAN', dataExtra: 'data' },
      }),
    ).toMatchObject({
      wedgeDevices: 'any',
      broadcastAction: 'com.example.SCAN',
      broadcastDataExtra: 'data',
      broadcastSymbologyExtra: null,
    });
  });
});

describe('DuplicateFilter', () => {
  it('drops the same code inside the window, from any source', () => {
    const filter = new DuplicateFilter(500);
    expect(filter.accept({ data: 'A', timestamp: 1000 })).toBe(true);
    expect(filter.accept({ data: 'A', timestamp: 1200 })).toBe(false);
    expect(filter.accept({ data: 'A', timestamp: 1600 })).toBe(true);
    expect(filter.accept({ data: 'B', timestamp: 1601 })).toBe(true);
    expect(filter.accept({ data: 'A', timestamp: 1602 })).toBe(true);
  });

  it('measures from the last accepted scan, so a held trigger still repeats', () => {
    const filter = new DuplicateFilter(500);
    const times = [0, 300, 600, 900, 1200];
    expect(times.map(t => filter.accept({ data: 'A', timestamp: t }))).toEqual([
      true,
      false,
      true,
      false,
      true,
    ]);
  });
});

describe('ScannerController', () => {
  it('runs the native scanner while anyone holds a claim', async () => {
    const fake = createFakeNative();
    const scanner = new ScannerController(fake.module);
    const a = scanner.claim();
    const b = scanner.claim();
    await b.ready;
    await a.release();
    expect(fake.calls).toEqual(['start', 'start', 'start']);
    await b.release();
    expect(fake.calls).toEqual(['start', 'start', 'start', 'stop']);
    expect(scanner.active).toBe(false);
  });

  it('uses the newest claim\'s options, and goes back when it is released', async () => {
    const fake = createFakeNative();
    const scanner = new ScannerController(fake.module);
    const list = scanner.claim({ wedgeDevices: 'external' });
    const dialog = scanner.claim({ wedgeDevices: 'any', minLength: 8 });
    await dialog.ready;
    expect(fake.started.at(-1)).toMatchObject({ wedgeDevices: 'any', minLength: 8 });
    await dialog.release();
    expect(fake.started.at(-1)).toMatchObject({ wedgeDevices: 'external', minLength: 4 });
    await list.release();
  });

  it('releasing twice is harmless', async () => {
    const fake = createFakeNative();
    const scanner = new ScannerController(fake.module);
    const a = scanner.claim();
    const b = scanner.claim();
    await a.release();
    await a.release();
    expect(scanner.active).toBe(true);
    await b.release();
  });

  it('reports a failed start as a HardwareError and keeps working', async () => {
    const fake = createFakeNative();
    const scanner = new ScannerController(fake.module);
    fake.failNextStart(nativeError('E_SCANNER', 'minLength must be in 1..100'));
    const bad = scanner.claim({ minLength: 0 });
    await expect(bad.ready).rejects.toMatchObject({ code: 'E_SCANNER' });
    const good = scanner.claim();
    await expect(good.ready).resolves.toBeUndefined();
  });

  it('delivers scans once to each listener, and unsubscribes natively when the last one leaves', () => {
    const fake = createFakeNative();
    const scanner = new ScannerController(fake.module);
    const seen: Scan[] = [];
    const removeA = scanner.addListener(s => seen.push(s));
    const removeB = scanner.addListener(s => seen.push(s));
    expect(fake.scanListeners()).toBe(1);

    fake.scan('4006381333931', 'wedge', 1000);
    fake.scan('4006381333931', 'broadcast', 1100); // the same trigger pull, twice
    expect(seen.map(s => s.source)).toEqual(['wedge', 'wedge']);

    removeA();
    removeB();
    expect(fake.scanListeners()).toBe(0);
  });

  it('simulate() goes through the native module', () => {
    const fake = createFakeNative();
    const scanner = new ScannerController(fake.module);
    const seen: string[] = [];
    scanner.addListener(s => seen.push(s.data));
    scanner.simulate('96385074');
    expect(fake.module.simulateScan).toHaveBeenCalledWith('96385074');
    expect(seen).toEqual(['96385074']);
  });
});
