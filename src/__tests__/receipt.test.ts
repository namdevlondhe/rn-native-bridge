import { HardwareError, toHardwareError, native } from '../errors';
import { receipt } from '../receipt';
import { nativeError } from './fakeNative';

describe('receipt()', () => {
  it('builds flat blocks the native side reads', () => {
    const r = receipt()
      .title('Corner Shop')
      .text('12 Market Street', { align: 'center' })
      .divider('=')
      .row('Coffee beans', '$9.80')
      .row('Total', '$9.80', { bold: true })
      .feed(2)
      .barcode('2000000000107')
      .qr('https://example.com/r/1', 'right')
      .cut()
      .openDrawer()
      .build();

    expect(r.blocks).toEqual([
      { kind: 'text', text: 'Corner Shop', align: 'center', bold: true, large: true },
      { kind: 'text', text: '12 Market Street', align: 'center' },
      { kind: 'divider', char: '=' },
      { kind: 'row', text: 'Coffee beans', right: '$9.80' },
      { kind: 'row', text: 'Total', right: '$9.80', bold: true },
      { kind: 'feed', lines: 2 },
      { kind: 'barcode', text: '2000000000107', symbology: 'ean13', align: 'center' },
      { kind: 'qr', text: 'https://example.com/r/1', align: 'right' },
      { kind: 'cut' },
      { kind: 'drawer' },
    ]);
  });

  it('gives each build its own copy', () => {
    const builder = receipt().text('a');
    const first = builder.build();
    builder.text('b');
    expect(first.blocks).toHaveLength(1);
    expect(builder.build().blocks).toHaveLength(2);
  });
});

describe('HardwareError', () => {
  it('keeps the native code and message', () => {
    const e = toHardwareError(nativeError('E_PAPER_OUT', 'The printer is out of paper'));
    expect(e).toBeInstanceOf(HardwareError);
    expect(e.code).toBe('E_PAPER_OUT');
    expect(e.message).toBe('The printer is out of paper');
    expect(e.retryable).toBe(true);
    expect(e.mayHavePrinted).toBe(false);
  });

  it('marks a broken connection as possibly printed, and not safe to retry blindly', () => {
    const e = toHardwareError(nativeError('E_IO', 'broke'));
    expect(e.mayHavePrinted).toBe(true);
    expect(e.retryable).toBe(false);
  });

  it('maps anything else to E_UNKNOWN', () => {
    expect(toHardwareError(nativeError('E_SOMETHING_NEW', 'x')).code).toBe('E_UNKNOWN');
    expect(toHardwareError('plain string').message).toBe('plain string');
    expect(toHardwareError(null).code).toBe('E_UNKNOWN');
  });

  it('native() rethrows rejections as HardwareError', async () => {
    await expect(
      native(() => Promise.reject(nativeError('E_OFFLINE', 'Can\'t connect'))),
    ).rejects.toMatchObject({ name: 'HardwareError', code: 'E_OFFLINE' });
    await expect(native(() => Promise.resolve(42))).resolves.toBe(42);
  });
});
