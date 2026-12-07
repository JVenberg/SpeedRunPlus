// Usage:
//   node tools/build.mjs                         regenerate the packwiz files from pack.json
//   node tools/build.mjs srp-client <jar>        point srp-client at <jar>, then regenerate
import { createHash } from "node:crypto";
import { readFileSync, writeFileSync, mkdirSync, readdirSync, rmSync } from "node:fs";
import { basename, join } from "node:path";

const ROOT = new URL("..", import.meta.url).pathname;
const RELEASE = "https://github.com/JVenberg/SpeedRunPlus/releases/download/client-pack/";
const sha256 = (data) => createHash("sha256").update(data).digest("hex");
const str = (value) => JSON.stringify(value);

const pack = JSON.parse(readFileSync(join(ROOT, "pack.json"), "utf8"));

const [command, jar] = process.argv.slice(2);
if (command === "srp-client") {
  const filename = basename(jar);
  const version = filename.match(/^srp-client-(.+)\.jar$/)?.[1];
  if (!version) throw new Error(`expected srp-client-<version>.jar, got ${filename}`);
  const mod = pack.mods.find((m) => m.id === "srp-client");
  Object.assign(mod, { filename, url: RELEASE + filename, sha256: sha256(readFileSync(jar)) });
  pack.version = version;
  writeFileSync(join(ROOT, "pack.json"), JSON.stringify(pack, null, 2) + "\n");
} else if (command) {
  throw new Error(`unknown command ${command}`);
}

const modsDir = join(ROOT, "mods");
rmSync(modsDir, { recursive: true, force: true });
mkdirSync(modsDir);
const files = pack.mods.map((mod) => {
  const toml = [
    `name = ${str(mod.name)}`,
    `filename = ${str(mod.filename)}`,
    `side = "client"`,
    ``,
    `[download]`,
    `url = ${str(mod.url)}`,
    `hash-format = "sha256"`,
    `hash = ${str(mod.sha256)}`,
    ``,
  ].join("\n");
  const file = `mods/${mod.id}.pw.toml`;
  writeFileSync(join(ROOT, file), toml);
  return { file, hash: sha256(toml) };
});

const index = ['hash-format = "sha256"', ""]
  .concat(files.flatMap(({ file, hash }) => ["[[files]]", `file = ${str(file)}`, `hash = ${str(hash)}`, "metafile = true", ""]))
  .join("\n");
writeFileSync(join(ROOT, "index.toml"), index);

writeFileSync(join(ROOT, "pack.toml"), [
  `name = ${str(pack.name)}`,
  `version = ${str(pack.version)}`,
  `pack-format = "packwiz:1.1.0"`,
  ``,
  `[index]`,
  `file = "index.toml"`,
  `hash-format = "sha256"`,
  `hash = ${str(sha256(index))}`,
  ``,
  `[versions]`,
  `minecraft = ${str(pack.minecraft)}`,
  `fabric = ${str(pack.fabric)}`,
  ``,
].join("\n"));

console.log(`pack ${pack.version}: ${readdirSync(modsDir).length} mods`);
