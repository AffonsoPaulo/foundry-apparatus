// Crawls the static export (out/) and fails on any internal link, image or script that points nowhere, and on any
// published schema whose `$id` does not match the address it is served at.
import fs from 'node:fs';
import path from 'node:path';

const out = path.resolve(import.meta.dirname, '..', 'out');
const site = 'https://foundryapparatus.affonso.dev';
if (!fs.existsSync(out)) {
  console.error('verify-links: run `npm run build` first (out/ is missing)');
  process.exit(1);
}

function walk(dir) {
  return fs.readdirSync(dir, { withFileTypes: true }).flatMap((d) => (d.isDirectory() ? walk(path.join(dir, d.name)) : [path.join(dir, d.name)]));
}

const files = walk(out);
const exists = (urlPath) => {
  const clean = decodeURIComponent(urlPath.split('#')[0].split('?')[0]).replace(/^\//, '');
  if (clean === '') return true;
  const candidates = [clean, `${clean}.html`, path.join(clean, 'index.html')];
  return candidates.some((c) => fs.existsSync(path.join(out, c)));
};

const broken = [];
for (const file of files.filter((f) => f.endsWith('.html'))) {
  const html = fs.readFileSync(file, 'utf8');
  for (const m of html.matchAll(/\s(?:href|src)="([^"]+)"/g)) {
    const url = m[1];
    if (!url.startsWith('/') || url.startsWith('//')) continue;
    if (!exists(url)) broken.push(`${path.relative(out, file)} -> ${url}`);
  }
}

const badIds = [];
for (const file of files.filter((f) => f.endsWith('.schema.json'))) {
  const id = JSON.parse(fs.readFileSync(file, 'utf8')).$id;
  const expected = `${site}/${path.relative(out, file).split(path.sep).join('/')}`;
  if (id !== expected) badIds.push(`${path.relative(out, file)}: $id ${id} (expected ${expected})`);
}

console.log(`verify-links: ${files.length} files checked, ${broken.length} broken link(s), ${badIds.length} schema id mismatch(es)`);
[...broken, ...badIds].slice(0, 50).forEach((line) => console.log(`  ${line}`));
if (broken.length || badIds.length) process.exit(1);
