// The spec module looks the Turbo Module up as soon as it is imported. Tests get a fake instead; the hook tests
// reach it with jest.requireMock('../NativeHardwareBridge').fake.
jest.mock('./src/NativeHardwareBridge', () => {
  const { createFakeNative } = require('./src/__tests__/fakeNative');
  const fake = createFakeNative();
  return { __esModule: true, default: fake.module, fake };
});
