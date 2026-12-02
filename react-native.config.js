// Autolinking: where the Android package lives inside this library.
module.exports = {
  dependency: {
    platforms: {
      android: {
        sourceDir: './android',
        packageImportPath: 'import dev.namdev.nativebridge.HardwareBridgePackage;',
        packageInstance: 'new HardwareBridgePackage()',
      },
      ios: null,
    },
  },
};
