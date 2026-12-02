import Link from 'next/link';

const machine = `{
  "schema_version": 1,
  "id": "mypack:iron_smelter",
  "display_name": "Iron Smelter",
  "carrier": {
    "type": "single_block"
  },
  "storages": [
    {
      "id": "input",
      "resource_type": "foundry_apparatus:item",
      "slots": 1,
      "direction": "in"
    }
  ]
}`;

const points = [
  {
    title: 'Plain text files',
    text: 'Describe a machine in a small JSON file: what it holds, what it crafts, how its screen looks. No Java, no mod to build.',
  },
  {
    title: 'Everything is yours to shape',
    text: 'Names, screens, panels, colours, sides, rules: every part has a sensible default and can be changed down to the last detail.',
  },
  {
    title: 'Clear errors',
    text: 'Every problem comes with a code and a page that explains why it happened and how to fix it, in plain words.',
  },
];

export default function HomePage() {
  return (
    <main className="mx-auto flex w-full max-w-6xl flex-1 flex-col gap-14 px-4 py-14 sm:px-8">
      <section className="grid items-center gap-10 lg:grid-cols-2">
        <div>
          <p className="mb-3 font-semibold text-fd-primary">Minecraft 1.21.1 · NeoForge</p>
          <h1 className="mb-4 text-4xl font-bold leading-tight text-balance sm:text-5xl">Build your own machines with a few text files.</h1>
          <p className="mb-8 max-w-xl text-lg text-fd-muted-foreground">
            Foundry Apparatus lets modpack authors add furnaces, mixers, multiblocks and more to Minecraft, with their own screens and
            recipes, without writing code.
          </p>
          <div className="flex flex-wrap gap-3">
            <Link
              href="/docs/getting-started/your-first-machine"
              className="rounded-lg bg-fd-primary px-5 py-3 font-semibold text-fd-primary-foreground"
            >
              Build your first machine
            </Link>
            <Link href="/docs" className="rounded-lg border px-5 py-3 font-semibold">
              Read the docs
            </Link>
          </div>
        </div>
        <pre className="overflow-x-auto rounded-xl border bg-fd-card p-5 text-sm leading-relaxed">
          <code>{machine}</code>
        </pre>
      </section>
      <section className="grid gap-4 md:grid-cols-3">
        {points.map((point) => (
          <div key={point.title} className="rounded-xl border p-5">
            <h2 className="mb-2 text-lg font-semibold">{point.title}</h2>
            <p className="text-fd-muted-foreground">{point.text}</p>
          </div>
        ))}
      </section>
    </main>
  );
}
