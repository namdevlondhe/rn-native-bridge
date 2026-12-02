import React, { useState } from 'react';
import { StyleSheet, Text, View, type TextStyle } from 'react-native';
import type { PaperEvent, PaperLine } from 'react-native-hardware-bridge';

const MODULE_WIDTH = 2;

/** Bars drawn from the modules the simulated printer decoded: what a real printer would put on paper. */
function Bars({ modules }: { modules: string }) {
  const runs: { black: boolean; width: number }[] = [];
  for (const m of modules) {
    const black = m === '1';
    const last = runs[runs.length - 1];
    if (last && last.black === black) {
      last.width += MODULE_WIDTH;
    } else {
      runs.push({ black, width: MODULE_WIDTH });
    }
  }
  return (
    <View style={styles.bars} accessibilityLabel="barcode">
      {runs.map((r, i) => (
        <View key={i} style={[{ width: r.width }, r.black && styles.black]} />
      ))}
    </View>
  );
}

const ALIGN: Record<string, TextStyle['textAlign']> = {
  left: 'left',
  center: 'center',
  right: 'right',
};

/** Monospace glyphs are about 0.62 em wide on Android; lines must fit without wrapping, like on paper. */
const GLYPH_EM = 0.62;

function Line({ line, fontSize }: { line: PaperLine; fontSize: number }) {
  const alignSelf =
    line.align === 'center' ? 'center' : line.align === 'right' ? 'flex-end' : 'flex-start';
  switch (line.kind) {
    case 'barcode':
      return (
        <View style={[styles.block, { alignSelf }]}>
          {line.modules ? <Bars modules={line.modules} /> : null}
          <Text style={[styles.mono, styles.hri]}>{line.text}</Text>
        </View>
      );
    case 'qr':
      return (
        <View style={[styles.block, { alignSelf }]}>
          <View style={styles.qr}>
            <Text style={styles.qrLabel}>QR</Text>
          </View>
          <Text style={[styles.mono, styles.hri]} numberOfLines={1}>
            {line.text}
          </Text>
        </View>
      );
    case 'cut':
      return <Text style={styles.cut}>✂ - - - - - - - - - - - - - - - - - - -</Text>;
    default:
      return (
        <Text
          numberOfLines={1}
          style={[
            styles.mono,
            {
              textAlign: ALIGN[line.align] ?? 'left',
              fontSize: line.large ? fontSize * 2 : fontSize,
              lineHeight: (line.large ? fontSize * 2 : fontSize) * 1.4,
            },
            line.bold && styles.bold,
            line.underline && styles.underline,
          ]}>
          {line.text.length ? line.text : ' '}
        </Text>
      );
  }
}

/** The last job the simulated printer received, as it would come out of a printer [columns] characters wide. */
export function PaperView({ paper, columns = 48 }: { paper: PaperEvent; columns?: number }) {
  const [width, setWidth] = useState(0);
  const fontSize = width > 0 ? width / (columns * GLYPH_EM) : 10;
  return (
    <View style={styles.paper} testID="paper">
      <View onLayout={e => setWidth(e.nativeEvent.layout.width)}>
        {width > 0
          ? paper.lines.map((line, i) => <Line key={i} line={line} fontSize={fontSize} />)
          : null}
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  paper: {
    backgroundColor: '#fffdf7',
    paddingHorizontal: 10,
    paddingVertical: 14,
    borderRadius: 2,
    alignSelf: 'stretch',
    elevation: 3,
    shadowColor: '#000',
    shadowOpacity: 0.2,
    shadowRadius: 4,
    shadowOffset: { width: 0, height: 2 },
  },
  mono: { fontFamily: 'monospace', color: '#1d1d1d' },
  bold: { fontWeight: '700' },
  underline: { textDecorationLine: 'underline' },
  block: { alignItems: 'center', marginVertical: 6 },
  bars: { flexDirection: 'row', height: 46 },
  black: { backgroundColor: '#111' },
  hri: { fontSize: 10, letterSpacing: 2 },
  qr: {
    width: 64,
    height: 64,
    borderWidth: 6,
    borderColor: '#111',
    alignItems: 'center',
    justifyContent: 'center',
  },
  qrLabel: { fontWeight: '700', color: '#111' },
  cut: { color: '#999', textAlign: 'center', marginTop: 6, fontSize: 10 },
});
