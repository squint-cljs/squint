// Type checks the squint output of cljs files against core.d.ts and counts the errors by code.
// Run: node test/ts/check_lib.js [--strict] file.cljs...
import { mkdtempSync, writeFileSync, copyFileSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { dirname, join, basename, resolve } from 'node:path';
import { tmpdir } from 'node:os';

const root = join(dirname(fileURLToPath(import.meta.url)), '../..');
const strict = process.argv.includes('--strict');
const files = process.argv.slice(2).filter((a) => a !== '--strict').map((f) => resolve(f));
const work = mkdtempSync(join(tmpdir(), 'squint-ts-'));
for (const f of files) copyFileSync(f, join(work, basename(f)));

spawnSync(join(root, 'node_cli.js'), ['compile', '--paths', '.', '--output-dir', 'out'], { cwd: work, stdio: 'inherit' });
writeFileSync(join(work, 'tsconfig.json'), JSON.stringify({
  compilerOptions: {
    allowJs: true, checkJs: true, noEmit: true, strict, target: 'es2022', module: 'esnext',
    moduleResolution: 'bundler', lib: ['es2022', 'dom', 'dom.iterable'],
    paths: { 'squint-cljs/core.js': [join(root, 'src/squint/core.d.ts')] },
  },
  include: ['out/**/*.mjs'],
}));
const out = spawnSync(join(root, 'node_modules/.bin/tsc'), ['-p', '.', '--pretty', 'false'], { cwd: work, encoding: 'utf8' }).stdout;
const errors = out.split('\n').filter((l) => / error TS\d+/.test(l));
const counts = {};
for (const e of errors) { const c = e.match(/error (TS\d+)/)[1]; counts[c] = (counts[c] ?? 0) + 1; }
console.log(out);
console.log(`${errors.length} errors${strict ? ' (strict)' : ''}`, counts, `\noutput in ${work}`);
