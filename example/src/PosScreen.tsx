import React, { useCallback, useEffect, useReducer, useRef, useState } from 'react';
import {
  Pressable,
  ScrollView,
  StyleSheet,
  Switch,
  Text,
  TextInput,
  View,
  type ScrollViewInstance,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import {
  getPrinters,
  getScanner,
  HardwareError,
  useScanner,
  type PaperEvent,
  type Printer,
  type PrinterStatus,
  type Scan,
  type ScannerOptions,
} from 'react-native-hardware-bridge';
import { PaperView } from './PaperView';
import { buildReceipt, cartReducer, CATALOG, findProduct, money, totals } from './shop';

/**
 * `any` keyboard so the emulator and `adb shell input` count as a scanner. Injected keys arrive up to ~130 ms
 * apart, slower than any hardware scanner, hence the looser limit; with a real scanner keep the 60 ms default.
 * The broadcast is for devices with a built-in scanner set to "scan to intent" (try it with adb, see README).
 */
const SCANNER: ScannerOptions = {
  wedgeDevices: 'any',
  maxKeyIntervalMs: 200,
  broadcast: {
    action: 'dev.namdev.nativebridge.example.SCAN',
    dataExtra: 'data',
    symbologyExtra: 'symbology',
  },
};

const printers = getPrinters();

type Notice = { tone: 'info' | 'error'; text: string };

function Button(props: {
  label: string;
  onPress: () => void;
  kind?: 'primary' | 'plain';
  disabled?: boolean;
  testID?: string;
}) {
  const primary = props.kind === 'primary';
  return (
    <Pressable
      testID={props.testID}
      accessibilityRole="button"
      onPress={props.onPress}
      disabled={props.disabled}
      style={({ pressed }) => [
        styles.button,
        primary ? styles.buttonPrimary : styles.buttonPlain,
        (pressed || props.disabled) && styles.buttonDim,
      ]}>
      <Text style={[styles.buttonText, primary && styles.buttonTextPrimary]}>{props.label}</Text>
    </Pressable>
  );
}

function errorText(e: unknown): string {
  if (e instanceof HardwareError) {
    const hint = e.mayHavePrinted
      ? ' Part of the receipt may have printed: check before printing again.'
      : e.retryable
        ? ' Fix it and press Print again.'
        : '';
    return `${e.message} (${e.code}).${hint}`;
  }
  return String(e);
}

export function PosScreen() {
  const insets = useSafeAreaInsets();
  const scroll = useRef<ScrollViewInstance>(null);
  const [cart, dispatch] = useReducer(cartReducer, []);
  const [lastScan, setLastScan] = useState<Scan | null>(null);
  const [notice, setNotice] = useState<Notice | null>(null);
  const [printerList, setPrinterList] = useState<Printer[]>([]);
  const [printerId, setPrinterId] = useState(printers.simulatorId);
  const [status, setStatus] = useState<PrinterStatus | null>(null);
  const [paper, setPaper] = useState<PaperEvent | null>(null);
  const [printing, setPrinting] = useState(false);
  const [paperOut, setPaperOut] = useState(false);
  const [host, setHost] = useState('10.0.2.2');
  const [order, setOrder] = useState(1042);

  useScanner(
    scan => {
      setLastScan(scan);
      const product = findProduct(scan.data);
      if (product) {
        dispatch({ type: 'scan', code: scan.data });
        setNotice(null);
      } else {
        setNotice({ tone: 'error', text: `No product with barcode ${scan.data}` });
      }
    },
    SCANNER,
    true,
    e => setNotice({ tone: 'error', text: errorText(e) }),
  );

  const refreshPrinters = useCallback(async () => {
    try {
      setPrinterList(await printers.list());
    } catch (e) {
      setNotice({ tone: 'error', text: errorText(e) });
    }
  }, []);

  useEffect(() => {
    refreshPrinters();
    const stopPaper = printers.onPaper(p => {
      setPaper(p);
      setTimeout(() => scroll.current?.scrollToEnd({ animated: true }), 150);
    });
    const stopStatus = printers.onStatus(setStatus);
    return () => {
      stopPaper();
      stopStatus();
    };
  }, [refreshPrinters]);

  const t = totals(cart);
  const selected = printerList.find(p => p.id === printerId);

  async function print() {
    setPrinting(true);
    setNotice(null);
    try {
      const result = await printers.print(printerId, buildReceipt(cart, order, new Date()));
      setNotice({
        tone: 'info',
        text: `Printed order ${order}: ${result.bytes} bytes in ${result.durationMs} ms`,
      });
      setOrder(n => n + 1);
      dispatch({ type: 'clear' });
    } catch (e) {
      setNotice({ tone: 'error', text: errorText(e) });
    } finally {
      setPrinting(false);
    }
  }

  async function openDrawer() {
    try {
      await printers.openCashDrawer(printerId);
      setNotice({ tone: 'info', text: 'Cash drawer opened' });
    } catch (e) {
      setNotice({ tone: 'error', text: errorText(e) });
    }
  }

  async function addNetworkPrinter() {
    try {
      if (!(await printers.requestNetworkAccess())) {
        setNotice({ tone: 'error', text: 'Network printers need local network access' });
        return;
      }
      const p = await printers.addNetwork(host.trim());
      await refreshPrinters();
      setPrinterId(p.id);
    } catch (e) {
      setNotice({ tone: 'error', text: errorText(e) });
    }
  }

  async function choosePrinter(p: Printer) {
    setPrinterId(p.id);
    if (p.kind === 'usb' && p.needsPermission) {
      const allowed = await printers.requestUsbPermission(p.id).catch(() => false);
      await refreshPrinters();
      if (!allowed) {
        setNotice({ tone: 'error', text: 'USB access was not allowed' });
      }
    }
  }

  function simulateScan() {
    const product = CATALOG[Math.floor(Math.random() * CATALOG.length)];
    getScanner().simulate(product.code);
  }

  return (
    <ScrollView
      ref={scroll}
      style={styles.screen}
      contentContainerStyle={[
        styles.content,
        { paddingTop: insets.top + 12, paddingBottom: insets.bottom + 24 },
      ]}
      keyboardShouldPersistTaps="handled">
      <View style={styles.header}>
        <Text style={styles.title}>Corner Shop</Text>
        <View style={styles.pill}>
          <View style={styles.dot} />
          <Text style={styles.pillText}>Scanner ready</Text>
        </View>
      </View>
      <Text style={styles.muted} testID="last-scan">
        {lastScan
          ? `Last scan: ${lastScan.data} · ${lastScan.symbology} · ${lastScan.source} (${lastScan.deviceName})`
          : 'Scan a barcode with a keyboard-wedge scanner, or press Simulate scan.'}
      </Text>

      {notice ? (
        <Text
          testID="notice"
          style={[styles.notice, notice.tone === 'error' ? styles.noticeError : styles.noticeInfo]}>
          {notice.text}
        </Text>
      ) : null}

      <View style={styles.card}>
        {cart.length === 0 ? (
          <Text style={styles.muted}>The basket is empty.</Text>
        ) : (
          cart.map(line => (
            <View key={line.product.code} style={styles.cartRow}>
              <View style={styles.flex}>
                <Text style={styles.item}>{line.product.name}</Text>
                <Text style={styles.small}>
                  {line.product.code} · {money(line.product.priceCents)}
                </Text>
              </View>
              <Pressable
                accessibilityLabel={`One less ${line.product.name}`}
                onPress={() => dispatch({ type: 'change', code: line.product.code, by: -1 })}
                style={styles.qtyButton}>
                <Text style={styles.qtyText}>−</Text>
              </Pressable>
              <Text style={styles.qty}>{line.quantity}</Text>
              <Pressable
                accessibilityLabel={`One more ${line.product.name}`}
                onPress={() => dispatch({ type: 'change', code: line.product.code, by: 1 })}
                style={styles.qtyButton}>
                <Text style={styles.qtyText}>+</Text>
              </Pressable>
              <Text style={styles.lineTotal}>
                {money(line.product.priceCents * line.quantity)}
              </Text>
            </View>
          ))
        )}
        <View style={styles.totalRow}>
          <Text style={styles.totalLabel}>
            Total · {t.items} {t.items === 1 ? 'item' : 'items'}
          </Text>
          <Text style={styles.totalValue}>{money(t.totalCents)}</Text>
        </View>
      </View>

      <View style={styles.actions}>
        <Button label="Simulate scan" onPress={simulateScan} testID="simulate" />
        <Button
          label={printing ? 'Printing…' : 'Print receipt'}
          kind="primary"
          onPress={print}
          disabled={printing || cart.length === 0}
          testID="print"
        />
        <Button label="Open drawer" onPress={openDrawer} />
      </View>

      <Text style={styles.section}>Printer</Text>
      <View style={styles.chips}>
        {printerList.map(p => (
          <Pressable
            key={p.id}
            onPress={() => choosePrinter(p)}
            style={[styles.chip, p.id === printerId && styles.chipOn]}>
            <Text style={[styles.chipText, p.id === printerId && styles.chipTextOn]}>
              {p.name}
              {p.needsPermission ? ' (allow)' : ''}
            </Text>
          </Pressable>
        ))}
      </View>
      <View style={styles.networkRow}>
        <TextInput
          value={host}
          onChangeText={setHost}
          placeholder="Printer IP"
          autoCapitalize="none"
          keyboardType="numbers-and-punctuation"
          style={styles.input}
        />
        <Button label="Add network printer" onPress={addNetworkPrinter} />
      </View>
      <Text style={styles.small}>
        {selected ? `${selected.kind} · ${selected.address} · ${selected.columns} columns` : ''}
        {status && status.printerId === printerId
          ? status.known
            ? ` · ${status.paperOut ? 'out of paper' : status.coverOpen ? 'cover open' : 'ready'}`
            : ' · status unknown'
          : ''}
      </Text>
      {printerId === printers.simulatorId ? (
        <View style={styles.switchRow}>
          <Text style={styles.flex}>Simulated printer is out of paper</Text>
          <Switch
            value={paperOut}
            onValueChange={v => {
              setPaperOut(v);
              printers.setSimulatorPaperOut(v);
            }}
          />
        </View>
      ) : null}

      {paper ? (
        <>
          <Text style={styles.section}>
            Simulated printer · job {paper.jobId}
            {paper.drawerOpened ? ' · drawer kicked' : ''}
          </Text>
          {paper.lines.length > 0 ? <PaperView paper={paper} columns={48} /> : null}
        </>
      ) : null}
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  screen: { flex: 1, backgroundColor: '#f3f1ec' },
  content: { paddingHorizontal: 16, gap: 10 },
  flex: { flex: 1 },
  header: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between' },
  title: { fontSize: 26, fontWeight: '700', color: '#1f2a24' },
  pill: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
    backgroundColor: '#dcefe3',
    paddingHorizontal: 10,
    paddingVertical: 4,
    borderRadius: 12,
  },
  dot: { width: 8, height: 8, borderRadius: 4, backgroundColor: '#2e8b57' },
  pillText: { color: '#1e5e3a', fontWeight: '600', fontSize: 13 },
  muted: { color: '#5b625e', fontSize: 13 },
  small: { color: '#6b716d', fontSize: 12 },
  notice: { padding: 10, borderRadius: 8, fontSize: 13 },
  noticeInfo: { backgroundColor: '#e3edf8', color: '#1f4060' },
  noticeError: { backgroundColor: '#f9e1dd', color: '#7a2318' },
  card: {
    backgroundColor: '#fff',
    borderRadius: 12,
    padding: 12,
    gap: 10,
    elevation: 1,
  },
  cartRow: { flexDirection: 'row', alignItems: 'center', gap: 8 },
  item: { fontSize: 15, color: '#1f2a24', fontWeight: '500' },
  qtyButton: {
    width: 32,
    height: 32,
    borderRadius: 16,
    backgroundColor: '#eef0ed',
    alignItems: 'center',
    justifyContent: 'center',
  },
  qtyText: { fontSize: 18, color: '#1f2a24' },
  qty: { minWidth: 18, textAlign: 'center', fontWeight: '600' },
  lineTotal: { minWidth: 58, textAlign: 'right', fontWeight: '600', color: '#1f2a24' },
  totalRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    borderTopWidth: StyleSheet.hairlineWidth,
    borderTopColor: '#cfd3cf',
    paddingTop: 10,
  },
  totalLabel: { color: '#5b625e', fontSize: 15 },
  totalValue: { fontSize: 20, fontWeight: '700', color: '#1f2a24' },
  actions: { flexDirection: 'row', gap: 8, flexWrap: 'wrap' },
  button: { paddingHorizontal: 14, paddingVertical: 11, borderRadius: 10 },
  buttonPrimary: { backgroundColor: '#1f6f4a' },
  buttonPlain: { backgroundColor: '#fff', borderWidth: 1, borderColor: '#cfd3cf' },
  buttonDim: { opacity: 0.5 },
  buttonText: { fontWeight: '600', color: '#1f2a24' },
  buttonTextPrimary: { color: '#fff' },
  section: { marginTop: 8, fontSize: 13, fontWeight: '700', color: '#3c4440', letterSpacing: 0.5 },
  chips: { flexDirection: 'row', flexWrap: 'wrap', gap: 8 },
  chip: {
    paddingHorizontal: 12,
    paddingVertical: 7,
    borderRadius: 16,
    borderWidth: 1,
    borderColor: '#cfd3cf',
    backgroundColor: '#fff',
  },
  chipOn: { backgroundColor: '#1f2a24', borderColor: '#1f2a24' },
  chipText: { color: '#1f2a24', fontSize: 13 },
  chipTextOn: { color: '#fff' },
  networkRow: { flexDirection: 'row', gap: 8, alignItems: 'center' },
  input: {
    flex: 1,
    backgroundColor: '#fff',
    borderWidth: 1,
    borderColor: '#cfd3cf',
    borderRadius: 10,
    paddingHorizontal: 10,
    paddingVertical: 8,
    color: '#1f2a24',
  },
  switchRow: { flexDirection: 'row', alignItems: 'center' },
});
