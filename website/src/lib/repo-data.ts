import fs from 'node:fs';
import path from 'node:path';

/**
 * Reads the project's single sources of truth (schemas, limits, diagnostic codes) from `schemas/v1/` at build time,
 * so the documentation never copies them by hand.
 */
const schemasRoot = path.join(process.cwd(), '..', 'schemas', 'v1');

export interface DiagnosticCode {
  code: string;
  severity: 'ERROR' | 'WARNING' | 'INFO';
  category: string;
  message: string;
  suggestion?: string;
  docs_slug: string;
  since: string;
  scope: string;
}

export function readSchema(file: string): Record<string, unknown> {
  return JSON.parse(fs.readFileSync(path.join(schemasRoot, file), 'utf8')) as Record<string, unknown>;
}

export function diagnosticCodes(): DiagnosticCode[] {
  const data = JSON.parse(fs.readFileSync(path.join(schemasRoot, 'diagnostics', 'codes.json'), 'utf8')) as {
    codes: DiagnosticCode[];
  };
  return data.codes;
}
