const path = require('path');
const { getDefaultConfig, mergeConfig } = require('@react-native/metro-config');

const root = path.resolve(__dirname, '..');

/**
 * The library is the repository root. Metro watches it, resolves `react-native-hardware-bridge` to its
 * TypeScript source, and finds packages in the root node_modules (npm workspaces put them there).
 */
const config = {
  watchFolders: [root],
  resolver: {
    nodeModulesPaths: [path.join(root, 'node_modules')],
    extraNodeModules: {
      'react-native-hardware-bridge': root,
    },
  },
};

module.exports = mergeConfig(getDefaultConfig(__dirname), config);
