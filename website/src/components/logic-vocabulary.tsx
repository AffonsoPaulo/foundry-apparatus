import { readSchema } from '@/lib/repo-data';
import { SchemaFields } from './schema-fields';

type Json = Record<string, unknown>;

const CARRIERS = ['single_block', 'multiblock', 'item'] as const;

/** Machine shapes that cannot use each built-in trigger or action, read from the generated rules of machine.schema.json. */
function unsupported(): Map<string, Set<string>> {
  const machine = readSchema('machine.schema.json');
  const result = new Map<string, Set<string>>();
  for (const rule of (machine.allOf as Json[] | undefined) ?? []) {
    const comment = typeof rule.$comment === 'string' ? rule.$comment : '';
    const match = /^logic-carriers \((\w+)\)/.exec(comment);
    if (!match) continue;
    const text = JSON.stringify(rule.then);
    for (const name of text.match(/foundry_apparatus:[a-z_]+/g) ?? []) {
      const set = result.get(name) ?? new Set<string>();
      set.add(match[1]);
      result.set(name, set);
    }
  }
  return result;
}

const LABEL: Record<string, string> = { single_block: 'single blocks', multiblock: 'multiblocks', item: 'item machines' };

/** Every built-in type of one kind (trigger, condition or action), with its parameters, from logic.schema.json. */
export function LogicVocabulary({ kind }: { kind: 'trigger' | 'condition' | 'action' }) {
  const defs = readSchema('logic.schema.json').$defs as Record<string, Json>;
  const missing = unsupported();
  const names = Object.keys(defs)
    .filter((k) => k.startsWith(`${kind}.`))
    .map((k) => k.slice(kind.length + 1))
    .sort();
  return (
    <>
      {names.map((name) => {
        const id = `foundry_apparatus:${name}`;
        const blocked = missing.get(id);
        const works = CARRIERS.filter((c) => !blocked?.has(c)).map((c) => LABEL[c]);
        return (
          <section key={name} id={`${kind}-${name.replaceAll('_', '-')}`}>
            <h3>
              <code>{id}</code>
            </h3>
            {kind !== 'condition' && blocked ? <p>Works on {works.join(' and ')} only.</p> : null}
            <SchemaFields file="logic.schema.json" def={`${kind}.${name}`} params />
          </section>
        );
      })}
    </>
  );
}
