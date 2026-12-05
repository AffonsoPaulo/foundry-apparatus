import defaultMdxComponents from 'fumadocs-ui/mdx';
import { Callout } from 'fumadocs-ui/components/callout';
import { File, Files, Folder } from 'fumadocs-ui/components/files';
import { Step, Steps } from 'fumadocs-ui/components/steps';
import { Tab, Tabs } from 'fumadocs-ui/components/tabs';
import type { MDXComponents } from 'mdx/types';
import { DiagnosticFacts, ErrorIndex } from './diagnostics';
import { SchemaFields } from './schema-fields';
import { LogicVocabulary } from './logic-vocabulary';

export function getMDXComponents(components?: MDXComponents) {
  return {
    ...defaultMdxComponents,
    Callout,
    Files,
    File,
    Folder,
    Steps,
    Step,
    Tabs,
    Tab,
    DiagnosticFacts,
    ErrorIndex,
    SchemaFields,
    LogicVocabulary,
    ...components,
  } satisfies MDXComponents;
}

export const useMDXComponents = getMDXComponents;

declare global {
  type MDXProvidedComponents = ReturnType<typeof getMDXComponents>;
}
