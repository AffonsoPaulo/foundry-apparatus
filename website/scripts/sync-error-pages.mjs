// Creates a page for every diagnostic code of schemas/v1/diagnostics/codes.json that has none yet, at
// content/docs/errors/<docs_slug>.mdx. Existing pages are never touched: authors enrich them by hand with the sections
// "Why this happened", "Wrong", "Fixed" and "How to fix" (checked by `npm run verify:errors`).
import fs from 'node:fs';
import path from 'node:path';

const root = path.resolve(import.meta.dirname, '..');
const codes = JSON.parse(fs.readFileSync(path.join(root, '..', 'schemas', 'v1', 'diagnostics', 'codes.json'), 'utf8')).codes;
const folder = path.join(root, 'content', 'docs', 'errors');
fs.mkdirSync(folder, { recursive: true });

const yaml = (text) => JSON.stringify(text);
// MDX reads { } < > as code: escape them in prose.
const prose = (text) => text.replace(/\{[a-zA-Z]+\}/g, '…').replace(/[{}<>]/g, (c) => ({ '{': '&#123;', '}': '&#125;', '<': '&lt;', '>': '&gt;' })[c]);
let created = 0;
for (const entry of codes) {
  const file = path.join(folder, `${entry.docs_slug}.mdx`);
  if (fs.existsSync(file)) continue;
  const readable = entry.message.replace(/\{[a-zA-Z]+\}/g, '…');
  fs.writeFileSync(file, `---
title: ${yaml(entry.code)}
description: ${yaml(readable)}
since: ${yaml(entry.since)}
---

<DiagnosticFacts code=${yaml(entry.code)} />

## How to fix

${entry.suggestion ? prose(entry.suggestion) : 'Follow the message: it names the file, the field and what is expected there.'}

Then save the file and run \`/reload\` in game (or restart the game if you changed a machine, block or item).
`);
  created++;
}
console.log(`sync-error-pages: ${created} page(s) created, ${codes.length - created} already existed`);
