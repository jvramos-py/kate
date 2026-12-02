/* Ponte JS: o Kotlin/JS gera UMD e não consegue importar exports nomeados
   diretamente. Aqui todas as construções viram funções simples. */
const THREE = require('three');
const { GLTFLoader } = require('three/examples/jsm/loaders/GLTFLoader.js');
const { VRMLoaderPlugin, VRMUtils } = require('@pixiv/three-vrm');
const tauriCore = require('@tauri-apps/api/core');
const tauriPath = require('@tauri-apps/api/path');

exports.scene = () => new THREE.Scene();
exports.perspectiveCamera = (fov, aspect, near, far) =>
  new THREE.PerspectiveCamera(fov, aspect, near, far);
exports.webGLRenderer = (options) => new THREE.WebGLRenderer(options);
exports.color = (value) => new THREE.Color(value);
exports.ambientLight = (color, intensity) => new THREE.AmbientLight(color, intensity);
exports.directionalLight = (color, intensity) => new THREE.DirectionalLight(color, intensity);
exports.gltfLoader = () => new GLTFLoader();
exports.vrmLoaderPlugin = (parser) => new VRMLoaderPlugin(parser);
exports.deepDispose = (object3D) => VRMUtils.deepDispose(object3D);
exports.resolveResource = (path) => tauriPath.resolveResource(path);
exports.convertFileSrc = (path) => tauriCore.convertFileSrc(path);
