module.exports = {
  preset: '@react-native/jest-preset',
  roots: ['<rootDir>/src', '<rootDir>/example'],
  setupFiles: ['<rootDir>/jest.setup.js'],
  testMatch: ['**/*.test.ts', '**/*.test.tsx'],
  modulePathIgnorePatterns: ['<rootDir>/example/android', '<rootDir>/android'],
  moduleNameMapper: {
    '^react-native-hardware-bridge$': '<rootDir>/src/index.ts',
  },
};
