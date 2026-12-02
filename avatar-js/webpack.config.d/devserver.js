// O Kotlin/JS define devServer.open = true apenas no config de desenvolvimento.
// Aqui garantimos que ele nunca abra o navegador do sistema.
if (config.devServer) {
  config.devServer.open = false;
} else {
  config.devServer = { open: false };
}
