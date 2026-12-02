// Links the library from the repository root, so the example always runs the code next to it.
const path = require('path');
const pkg = require('../package.json');

module.exports = {
  project: {
    android: { sourceDir: './android' },
  },
  dependencies: {
    [pkg.name]: {
      root: path.join(__dirname, '..'),
    },
  },
};
