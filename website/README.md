# Foundry Apparatus documentation portal

The public documentation at `foundryapparatus.affonso.dev`, built with [Fumadocs](https://fumadocs.dev) on Next.js as a
static export.

## Working on the docs

```bash
npm install
npm run dev
```

Open http://localhost:3000. Pages live in `content/docs/` as MDX; the sidebar order comes from each folder's `meta.json`.

## Generated content

Never copy facts by hand: they come from `schemas/v1/` at build time.

- `<SchemaFields file="machine.schema.json" def="storage" />` renders the fields of a schema object.
- `<DiagnosticFacts code="FA-SCH-004" />` renders the facts of a diagnostic code; `<ErrorIndex />` lists all of them.
- `npm run errors:sync` creates a page under `content/docs/errors/` for every new code in `codes.json` (existing pages
  are never touched).
- `npm run build` publishes the schemas at `/schemas/v1/` (see `scripts/copy-schemas.mjs`).

## Checks

```bash
npm run lint
npm run types:check
npm run build
npm run verify:links
npm run verify:errors
```

All of them run in CI on every pull request.
