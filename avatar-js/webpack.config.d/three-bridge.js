// Ponte entre o Kotlin/JS (que gera UMD) e os exports nomeados de three/three-vrm.
config.resolve = config.resolve || {};
config.resolve.alias = config.resolve.alias || {};
config.resolve.alias['kate-three-bridge'] = require('path').resolve(
  __dirname,
  '../../../../avatar-js/src/jsMain/resources/three-bridge.js'
);
config.resolve.modules = (config.resolve.modules || []).concat([
  require('path').resolve(__dirname, '../../node_modules'),
  'node_modules'
]);
