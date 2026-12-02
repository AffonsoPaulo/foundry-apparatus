import Link from 'next/link';
import { diagnosticCodes } from '@/lib/repo-data';

const severityLabel: Record<string, string> = {
  ERROR: 'Error: the definition is not loaded',
  WARNING: 'Warning: loaded, but something is probably wrong',
  INFO: 'Info: nothing to fix, just so you know',
};

/** The facts of one diagnostic code, read from the official catalog (never copied by hand). */
export function DiagnosticFacts({ code }: { code: string }) {
  const entry = diagnosticCodes().find((c) => c.code === code);
  if (!entry) {
    throw new Error(`Unknown diagnostic code in the docs: ${code}`);
  }
  return (
    <div className="not-prose my-6 overflow-x-auto rounded-xl border">
      <table className="w-full text-sm">
        <tbody>
          <tr className="border-b">
            <th className="w-36 p-3 text-left font-semibold">Severity</th>
            <td className="p-3">{severityLabel[entry.severity]}</td>
          </tr>
          <tr className="border-b">
            <th className="p-3 text-left font-semibold">Category</th>
            <td className="p-3 capitalize">{entry.category}</td>
          </tr>
          <tr className="border-b">
            <th className="p-3 text-left font-semibold">Message</th>
            <td className="p-3">
              <code>{entry.message}</code>
            </td>
          </tr>
          {entry.suggestion && (
            <tr className="border-b">
              <th className="p-3 text-left font-semibold">Suggestion</th>
              <td className="p-3">
                <code>{entry.suggestion}</code>
              </td>
            </tr>
          )}
          <tr>
            <th className="p-3 text-left font-semibold">Since</th>
            <td className="p-3">{entry.since}</td>
          </tr>
        </tbody>
      </table>
    </div>
  );
}

/** Every diagnostic code, grouped by category, linking to its page. */
export function ErrorIndex() {
  const byCategory = new Map<string, ReturnType<typeof diagnosticCodes>>();
  for (const entry of diagnosticCodes()) {
    byCategory.set(entry.category, [...(byCategory.get(entry.category) ?? []), entry]);
  }
  return (
    <div className="not-prose space-y-8">
      {[...byCategory.entries()].map(([category, entries]) => (
        <section key={category}>
          <h3 className="mb-3 text-lg font-semibold capitalize">{category}</h3>
          <ul className="grid gap-2 sm:grid-cols-2">
            {entries.map((entry) => (
              <li key={entry.code} className="rounded-lg border p-3 text-sm">
                <Link href={`/docs/errors/${entry.docs_slug}`} className="font-mono font-semibold text-fd-primary">
                  {entry.code}
                </Link>
                <p className="mt-1 text-fd-muted-foreground">{entry.message.replace(/\{[a-zA-Z]+\}/g, '…')}</p>
              </li>
            ))}
          </ul>
        </section>
      ))}
    </div>
  );
}
