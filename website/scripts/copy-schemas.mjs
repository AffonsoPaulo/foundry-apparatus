// Publishes the official schemas at /schemas/v1/ (their `$id` points there): every *.schema.json, limits.json, the
// bundled catalogs and the diagnostic catalog. Runs before every build; the copies are generated, never edited.
import fs from 'node:fs';
import path from 'node:path';

const source = path.resolve(import.meta.dirname, '..', '..', 'schemas', 'v1');
const target = path.resolve(import.meta.dirname, '..', 'public', 'schemas', 'v1');

fs.rmSync(target, { recursive: true, force: true });
let copied = 0;

function copy(relative) {
  const from = path.join(source, relative);
  const to = path.join(target, relative);
  fs.mkdirSync(path.dirname(to), { recursive: true });
  fs.copyFileSync(from, to);
  copied++;
}

for (const name of fs.readdirSync(source)) {
  if (name.endsWith('.schema.json') || name === 'limits.json') copy(name);
}
for (const folder of ['catalogs', 'diagnostics']) {
  for (const name of fs.readdirSync(path.join(source, folder))) {
    if (name.endsWith('.json')) copy(path.join(folder, name));
  }
}
console.log(`copy-schemas: published ${copied} files to public/schemas/v1/`);
