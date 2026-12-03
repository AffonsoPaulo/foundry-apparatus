// Checks the Error Encyclopedia against the official catalog: every code has a page, no page exists for an unknown code,
// and every page has the four sections "Why this happened", "Wrong", "Fixed" and "How to fix". Informative until the
// shared validator exists (spec 008, T005c makes it blocking); pass --strict to fail on missing sections too.
import fs from 'node:fs';
import path from 'node:path';

const root = path.resolve(import.meta.dirname, '..');
const codes = JSON.parse(fs.readFileSync(path.join(root, '..', 'schemas', 'v1', 'diagnostics', 'codes.json'), 'utf8')).codes;
const folder = path.join(root, 'content', 'docs', 'errors');
const strict = process.argv.includes('--strict');
const sections = ['## Why this happened', '## Wrong', '## Fixed', '## How to fix'];

const slugs = new Set(codes.map((c) => c.docs_slug));
const pages = fs.existsSync(folder) ? fs.readdirSync(folder).filter((f) => f.endsWith('.mdx') && f !== 'index.mdx') : [];
const missing = codes.filter((c) => !pages.includes(`${c.docs_slug}.mdx`)).map((c) => c.code);
const orphans = pages.filter((p) => !slugs.has(p.replace(/\.mdx$/, '')));
const incomplete = pages.filter((p) => {
  const text = fs.readFileSync(path.join(folder, p), 'utf8');
  return slugs.has(p.replace(/\.mdx$/, '')) && sections.some((s) => !text.includes(s));
});

console.log(`verify-errors: ${codes.length} codes, ${pages.length} pages, ${missing.length} missing, ${orphans.length} orphan, `
  + `${incomplete.length} without all four sections`);
if (missing.length) console.log(`  missing pages: ${missing.join(', ')}`);
if (orphans.length) console.log(`  orphan pages: ${orphans.join(', ')}`);
if (incomplete.length && strict) console.log(`  incomplete: ${incomplete.join(', ')}`);
if (missing.length || orphans.length || (strict && incomplete.length)) {
  process.exit(1);
}
