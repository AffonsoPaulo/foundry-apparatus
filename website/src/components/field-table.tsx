'use client';

import { ChevronDown } from 'lucide-react';
import { useState } from 'react';
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from 'fumadocs-ui/components/ui/collapsible';
import { cn } from '@/lib/cn';

export interface Field {
  type: string;
  description?: string;
  default?: string;
  required: boolean;
}

/**
 * A field table in the look of Fumadocs' TypeTable, except that a row opens only when there is something to show (a
 * description or a default): self-explanatory fields stay a plain row, with no chevron and no empty box.
 */
export function FieldTable({ fields }: { fields: Record<string, Field> }) {
  return (
    <div className="@container flex flex-col p-1 bg-fd-card text-fd-card-foreground rounded-2xl border my-6 text-sm overflow-hidden">
      <div className="flex font-medium items-center px-3 py-1 not-prose text-fd-muted-foreground">
        <p className="w-1/4">Prop</p>
        <p className="@max-xl:hidden">Type</p>
      </div>
      {Object.entries(fields).map(([name, field]) => (
        <Row key={name} name={name} field={field} />
      ))}
    </div>
  );
}

function Label({ name, field }: { name: string; field: Field }) {
  return (
    <>
      <code className="text-fd-primary min-w-fit w-1/4 font-mono font-medium pe-2">
        {name}
        {!field.required && '?'}
      </code>
      <span className="@max-xl:hidden">{field.type}</span>
    </>
  );
}

function Row({ name, field }: { name: string; field: Field }) {
  const [open, setOpen] = useState(false);
  if (!field.description && !field.default) {
    return (
      <div className="flex flex-row items-center w-full px-3 py-2 not-prose">
        <Label name={name} field={field} />
      </div>
    );
  }
  return (
    <Collapsible
      open={open}
      onOpenChange={setOpen}
      className={cn(
        'rounded-xl border overflow-hidden transition-all',
        open ? 'shadow-sm bg-fd-background not-last:mb-2' : 'border-transparent',
      )}
    >
      <CollapsibleTrigger className="relative flex flex-row items-center w-full group text-start px-3 py-2 not-prose hover:bg-fd-accent">
        <Label name={name} field={field} />
        <ChevronDown className="absolute inset-e-2 size-4 text-fd-muted-foreground transition-transform group-data-[open]:rotate-180" />
      </CollapsibleTrigger>
      <CollapsibleContent>
        <div className="grid grid-cols-[1fr_3fr] gap-y-4 text-sm p-3 border-t">
          {field.description && <div className="prose prose-sm col-span-full prose-no-margin">{field.description}</div>}
          {field.default && (
            <>
              <p className="text-fd-muted-foreground not-prose pe-2">Default</p>
              <p className="my-auto not-prose">
                <code>{field.default}</code>
              </p>
            </>
          )}
        </div>
      </CollapsibleContent>
    </Collapsible>
  );
}
