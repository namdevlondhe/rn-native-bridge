import { receipt, type Receipt } from 'react-native-hardware-bridge';

export type Product = { code: string; name: string; priceCents: number };

/**
 * Invented products. Their EAN-13 codes start with 20, the GS1 prefix kept for in-store use, so none of them
 * belongs to a real product.
 */
export const CATALOG: readonly Product[] = [
  { code: '2000000000107', name: 'Espresso beans 250 g', priceCents: 890 },
  { code: '2000000000206', name: 'Oat milk 1 L', priceCents: 240 },
  { code: '2000000000305', name: 'Sourdough loaf', priceCents: 450 },
  { code: '2000000000404', name: 'Dark chocolate 100 g', priceCents: 295 },
  { code: '2000000000503', name: 'Sparkling water 1.5 L', priceCents: 120 },
  { code: '2000000000602', name: 'Notebook A5, dotted', priceCents: 375 },
];

export const TAX_RATE = 0.05;

export type CartLine = { product: Product; quantity: number };
export type Cart = readonly CartLine[];

export type CartAction =
  | { type: 'scan'; code: string }
  | { type: 'change'; code: string; by: number }
  | { type: 'clear' };

export function findProduct(code: string): Product | undefined {
  return CATALOG.find(p => p.code === code);
}

/** Newest item on top; scanning an item again adds one more of it. Unknown codes leave the cart as it is. */
export function cartReducer(cart: Cart, action: CartAction): Cart {
  switch (action.type) {
    case 'scan': {
      const product = findProduct(action.code);
      if (!product) {
        return cart;
      }
      const existing = cart.find(l => l.product.code === action.code);
      const others = cart.filter(l => l.product.code !== action.code);
      return [{ product, quantity: (existing?.quantity ?? 0) + 1 }, ...others];
    }
    case 'change':
      return cart
        .map(l =>
          l.product.code === action.code ? { ...l, quantity: l.quantity + action.by } : l,
        )
        .filter(l => l.quantity > 0);
    case 'clear':
      return [];
  }
}

export type Totals = { items: number; subtotalCents: number; taxCents: number; totalCents: number };

/** Prices include tax; the receipt shows how much of the total is tax. */
export function totals(cart: Cart): Totals {
  const totalCents = cart.reduce((sum, l) => sum + l.product.priceCents * l.quantity, 0);
  const taxCents = Math.round(totalCents - totalCents / (1 + TAX_RATE));
  return {
    items: cart.reduce((n, l) => n + l.quantity, 0),
    subtotalCents: totalCents - taxCents,
    taxCents,
    totalCents,
  };
}

export function money(cents: number): string {
  const sign = cents < 0 ? '-' : '';
  const abs = Math.abs(cents);
  return `${sign}$${Math.floor(abs / 100)}.${String(abs % 100).padStart(2, '0')}`;
}

function pad(n: number) {
  return String(n).padStart(2, '0');
}

/** The order number as EAN-13 in the in-store range, so the printed barcode can be scanned back in. */
export function orderBarcode(order: number): string {
  const body = `29${String(order).padStart(10, '0')}`;
  const sum = [...body]
    .reverse()
    .reduce((s, d, i) => s + Number(d) * (i % 2 === 0 ? 3 : 1), 0);
  return body + ((10 - (sum % 10)) % 10);
}

export function buildReceipt(cart: Cart, order: number, at: Date): Receipt {
  const t = totals(cart);
  const r = receipt()
    .title('Corner Shop')
    .text('12 Market Street', { align: 'center' })
    .text(
      `Order ${order}  ${at.getFullYear()}-${pad(at.getMonth() + 1)}-${pad(at.getDate())} ${pad(
        at.getHours(),
      )}:${pad(at.getMinutes())}`,
      { align: 'center' },
    )
    .divider();
  cart.forEach(l => {
    const label = l.quantity > 1 ? `${l.quantity} x ${l.product.name}` : l.product.name;
    r.row(label, money(l.product.priceCents * l.quantity));
  });
  return r
    .divider()
    .row(`Subtotal (${t.items} ${t.items === 1 ? 'item' : 'items'})`, money(t.subtotalCents))
    .row(`Tax ${Math.round(TAX_RATE * 100)}% (included)`, money(t.taxCents))
    .row('TOTAL', money(t.totalCents), { bold: true })
    .feed()
    .barcode(orderBarcode(order))
    .text('Thank you! Keep this receipt for returns.', { align: 'center' })
    .qr(`https://example.com/receipts/${order}`)
    .cut()
    .build();
}
