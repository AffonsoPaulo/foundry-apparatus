import { TypeTable, type TypeNode } from 'fumadocs-ui/components/type-table';
import { readSchema } from '@/lib/repo-data';

type Json = Record<string, unknown>;

function describeType(node: Json): string {
  if (Array.isArray(node.enum)) {
    return node.enum.map((v) => JSON.stringify(v)).join(' | ');
  }
  if (typeof node.$ref === 'string') {
    return node.$ref.split('/').pop() ?? 'reference';
  }
  if (Array.isArray(node.oneOf)) {
    return node.oneOf.map((o) => describeType(o as Json)).join(' | ');
  }
  if (Array.isArray(node.allOf)) {
    return node.allOf.map((o) => describeType(o as Json)).filter((t) => t !== 'value').join(' & ') || 'value';
  }
  if (node.type === 'array' && node.items) {
    return `${describeType(node.items as Json)}[]`;
  }
  if (typeof node.type === 'string') {
    return node.type;
  }
  if (Array.isArray(node.type)) {
    return node.type.join(' | ');
  }
  return 'value';
}

function limits(node: Json): string {
  const parts: string[] = [];
  if (typeof node.minimum === 'number') parts.push(`min ${node.minimum}`);
  if (typeof node.maximum === 'number') parts.push(`max ${node.maximum}`);
  if (typeof node.maxItems === 'number') parts.push(`at most ${node.maxItems} items`);
  if (typeof node.pattern === 'string') parts.push(`pattern ${node.pattern}`);
  return parts.length ? ` (${parts.join(', ')})` : '';
}

/**
 * The fields of a schema object, read from `schemas/v1/<file>` at build time: `def` names an entry of `$defs`
 * (omit it for the file's top level).
 */
export function SchemaFields({ file, def, params }: { file: string; def?: string; params?: boolean }) {
  const schema = readSchema(file);
  let target = (def ? (schema.$defs as Record<string, Json>)[def] : schema) as Json | undefined;
  if (params && target?.properties) {
    target = (target.properties as Record<string, Json>).params;
  }
  if (!target || !target.properties) {
    throw new Error(`No properties at ${file}${def ? `#/$defs/${def}` : ''}`);
  }
  if (Object.keys(target.properties as Json).length === 0) {
    return <p>No parameters.</p>;
  }
  const required = new Set((target.required as string[] | undefined) ?? []);
  const type: Record<string, TypeNode> = {};
  for (const [name, raw] of Object.entries(target.properties as Record<string, Json>)) {
    if (raw === (false as unknown)) continue;
    type[name] = {
      type: describeType(raw) + limits(raw),
      description: typeof raw.description === 'string' ? raw.description : undefined,
      default: raw.default !== undefined ? JSON.stringify(raw.default) : undefined,
      required: required.has(name),
    };
  }
  return <TypeTable type={type} />;
}
