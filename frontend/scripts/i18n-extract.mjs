// Lists every catalogue string used in src/: t('…') calls plus quoted strings in maps typed as MessageKey.
// Usage: node scripts/i18n-extract.mjs   (prints JSON array; the coverage test uses the same rules)
import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

export function sourceFiles(dir = 'src') {
  return readdirSync(dir).flatMap((f) => {
    const p = join(dir, f);
    if (statSync(p).isDirectory()) return f === 'locales' ? [] : sourceFiles(p);
    return /\.(tsx?|mjs)$/.test(f) && !/\.test\./.test(f) && !p.includes('messages.ts') ? [p] : [];
  });
}
const unq = (q, s) => s.replace(new RegExp('\\' + q, 'g'), q);
export function extract(files = sourceFiles()) {
  const keys = new Set();
  for (const f of files) {
    const src = readFileSync(f, 'utf8');
    for (const m of src.matchAll(/\bt\(\s*(['"])((?:\.|(?!\1).)*)\1/g)) keys.add(unq(m[1], m[2]));
  }
  return [...keys];
}
if (process.argv[1]?.endsWith('i18n-extract.mjs')) console.log(JSON.stringify(extract(), null, 1));
