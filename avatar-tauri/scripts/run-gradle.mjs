import { spawnSync } from "node:child_process";
import path from "node:path";

const isWindows = process.platform === "win32";
const gradleWrapper = path.resolve(
  process.cwd(),
  isWindows ? "gradlew.bat" : "gradlew",
);
const args = process.argv.slice(2);

const result = spawnSync(gradleWrapper, args, {
  stdio: "inherit",
  shell: isWindows,
});

if (result.error) {
  console.error(result.error);
  process.exit(1);
}

process.exit(result.status ?? 1);
