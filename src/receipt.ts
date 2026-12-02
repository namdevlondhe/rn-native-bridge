import type { NativeReceiptBlock } from './NativeHardwareBridge';

export type Align = 'left' | 'center' | 'right';
export type BarcodeSymbology = 'ean13' | 'ean8' | 'upca' | 'code128';

export type TextStyle = {
  align?: Align;
  bold?: boolean;
  /** Double width and height: half as many characters fit on a line. */
  large?: boolean;
  underline?: boolean;
};

/** A receipt, ready to print. Build one with [receipt]. */
export type Receipt = { readonly blocks: readonly NativeReceiptBlock[] };

/**
 * Builds a receipt as data. Nothing printer-specific happens here: the native side lays it out for the printer's
 * width, turns it into ESC/POS, and checks every block first (barcode check digits too), so a mistake is an
 * `E_BAD_RECEIPT` error rather than a garbled printout.
 *
 * ```ts
 * const r = receipt()
 *   .title('Corner Shop')
 *   .row('Coffee beans', '$9.80')
 *   .divider()
 *   .row('Total', '$9.80', { bold: true })
 *   .barcode('2000000000107')
 *   .cut()
 *   .build();
 * ```
 */
export class ReceiptBuilder {
  private readonly blocks: NativeReceiptBlock[] = [];

  text(text: string, style: TextStyle = {}): this {
    return this.add({ kind: 'text', text, ...style });
  }

  /** Centred, bold and large: a shop name or a heading. */
  title(text: string): this {
    return this.text(text, { align: 'center', bold: true, large: true });
  }

  /** Label on the left, amount on the right; a long label wraps beside the amount. */
  row(left: string, right: string, style: { bold?: boolean } = {}): this {
    return this.add({ kind: 'row', text: left, right, ...style });
  }

  divider(char = '-'): this {
    return this.add({ kind: 'divider', char });
  }

  feed(lines = 1): this {
    return this.add({ kind: 'feed', lines });
  }

  barcode(
    data: string,
    symbology: BarcodeSymbology = 'ean13',
    align: Align = 'center',
  ): this {
    return this.add({ kind: 'barcode', text: data, symbology, align });
  }

  qr(data: string, align: Align = 'center'): this {
    return this.add({ kind: 'qr', text: data, align });
  }

  /** Feeds the paper to the cutter and cuts it. */
  cut(): this {
    return this.add({ kind: 'cut' });
  }

  /** Opens a cash drawer wired to the printer's drawer port. */
  openDrawer(): this {
    return this.add({ kind: 'drawer' });
  }

  build(): Receipt {
    return { blocks: this.blocks.map(block => ({ ...block })) };
  }

  private add(block: NativeReceiptBlock): this {
    this.blocks.push(block);
    return this;
  }
}

export function receipt(): ReceiptBuilder {
  return new ReceiptBuilder();
}
