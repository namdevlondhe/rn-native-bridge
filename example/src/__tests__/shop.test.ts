import {
  buildReceipt,
  cartReducer,
  CATALOG,
  money,
  orderBarcode,
  totals,
  type Cart,
} from '../shop';

const [beans, milk] = CATALOG;

function gs1Valid(code: string) {
  const digits = [...code].map(Number);
  const check = digits.pop()!;
  const sum = digits.reverse().reduce((s, d, i) => s + d * (i % 2 === 0 ? 3 : 1), 0);
  return (10 - (sum % 10)) % 10 === check;
}

describe('the demo shop', () => {
  it('has valid in-store EAN-13 codes', () => {
    CATALOG.forEach(p => {
      expect(p.code).toMatch(/^20\d{11}$/);
      expect(gs1Valid(p.code)).toBe(true);
    });
    expect(gs1Valid(orderBarcode(1042))).toBe(true);
    expect(orderBarcode(1042)).toMatch(/^290000001042\d$/);
  });

  it('adds scanned items on top and counts repeats', () => {
    let cart: Cart = [];
    cart = cartReducer(cart, { type: 'scan', code: beans.code });
    cart = cartReducer(cart, { type: 'scan', code: milk.code });
    cart = cartReducer(cart, { type: 'scan', code: beans.code });
    expect(cart.map(l => [l.product.name, l.quantity])).toEqual([
      ['Espresso beans 250 g', 2],
      ['Oat milk 1 L', 1],
    ]);
    expect(cartReducer(cart, { type: 'scan', code: '1234' })).toBe(cart);
    expect(cartReducer(cart, { type: 'change', code: milk.code, by: -1 })).toHaveLength(1);
  });

  it('works out tax included in the price', () => {
    const cart = [{ product: beans, quantity: 2 }];
    expect(totals(cart)).toEqual({ items: 2, subtotalCents: 1695, taxCents: 85, totalCents: 1780 });
    expect(money(1780)).toBe('$17.80');
    expect(money(5)).toBe('$0.05');
  });

  it('builds a receipt the native side accepts', () => {
    const r = buildReceipt(
      [
        { product: beans, quantity: 2 },
        { product: milk, quantity: 1 },
      ],
      1042,
      new Date(2026, 11, 2, 9, 5),
    );
    const kinds = r.blocks.map(b => b.kind);
    expect(kinds[0]).toBe('text');
    expect(kinds.slice(-3)).toEqual(['text', 'qr', 'cut']);
    expect(r.blocks).toContainEqual({ kind: 'text', text: 'Order 1042  2026-12-02 09:05', align: 'center' });
    expect(r.blocks).toContainEqual({ kind: 'row', text: '2 x Espresso beans 250 g', right: '$17.80' });
    expect(r.blocks).toContainEqual({ kind: 'row', text: 'TOTAL', right: '$20.20', bold: true });
  });
});
